import Foundation
import Observation

struct AnalysisViewState: Equatable, Sendable {
    var loadState: LoadState<PracticeAnalysisModel> = .loading
    var selectedKindCode: String?
    var selectedSubjectItemId: String?
    var selectedRange: AnalysisRange = .d90
    var selectedProgressTopicId: String?
    var commentaryState: AiBlockState<AnalysisCommentaryContent> = .hidden
    var commentaryFingerprint: String?
    var commentaryLocale: String = "vi"
    var noBenefitErrorCode: String?
    var isRefreshingFilter: Bool = false

    var currentModel: PracticeAnalysisModel? {
        if case let .loaded(model, _) = loadState {
            return model
        }
        return nil
    }
}

@Observable
@MainActor
final class AnalysisViewModel {
    private(set) var state: AnalysisViewState

    @ObservationIgnored private let api: any AnalysisAPIClient
    @ObservationIgnored private let connectivityMonitor: ConnectivityMonitor?
    @ObservationIgnored private let realtimeHub: RealtimeHub?
    @ObservationIgnored private let pollClock: (any RealtimeClock)?
    @ObservationIgnored private let pollInterval: Duration
    @ObservationIgnored private let pollSleep: @Sendable (Duration) async throws -> Void
    @ObservationIgnored private var pendingSubjectCode: String?
    @ObservationIgnored private var requestGeneration: Int = 0
    @ObservationIgnored private var commentaryGeneration: Int = 0
    @ObservationIgnored private var pollGeneration: Int = 0
    @ObservationIgnored private var isPostingCommentary: Bool = false
    @ObservationIgnored private var postedFingerprints: Set<String> = []
    @ObservationIgnored private var recordedViewIds: Set<String> = []
    @ObservationIgnored private var loadTask: Task<Void, Never>?
    @ObservationIgnored private var commentaryTask: Task<Void, Never>?
    @ObservationIgnored private var pollTask: Task<Void, Never>?
    @ObservationIgnored private var pollRealtimeTask: Task<Void, Never>?
    @ObservationIgnored private var pollHealthTask: Task<Void, Never>?
    @ObservationIgnored private var pollSleepTask: Task<Void, Never>?
    @ObservationIgnored private var pollCurrentHealth: Health = .idle
    @ObservationIgnored private var pollWasDilated: Bool = false
    @ObservationIgnored private var pollPendingFallbackFromHealthy: Bool = false
    @ObservationIgnored private var pollInFlight: Bool = false
    @ObservationIgnored private var pollPendingSync: Bool = false
    @ObservationIgnored private var connectivityObserverId: UUID?
    @ObservationIgnored private var hasLoadedOnce: Bool = false
    @ObservationIgnored private var isVisible: Bool = false

    init(
        api: any AnalysisAPIClient,
        initialTarget: AnalysisRouteTarget = AnalysisRouteTarget(),
        connectivityMonitor: ConnectivityMonitor? = nil,
        pollInterval: Duration = .seconds(2),
        pollSleep: (@Sendable (Duration) async throws -> Void)? = nil,
        realtimeHub: RealtimeHub? = RealtimeHubRegistry.shared.defaultHub,
        pollClock: (any RealtimeClock)? = nil
    ) {
        self.api = api
        self.connectivityMonitor = connectivityMonitor
        self.realtimeHub = realtimeHub
        self.pollClock = pollClock
        self.pollInterval = pollInterval
        self.pollSleep = pollSleep ?? { duration in
            try await Task.sleep(for: duration)
        }
        self.pendingSubjectCode = initialTarget.subjectItemId == nil ? initialTarget.subjectCode : nil
        self.state = AnalysisViewState(
            loadState: .loading,
            selectedKindCode: initialTarget.kindCode,
            selectedSubjectItemId: initialTarget.subjectItemId,
            selectedRange: initialTarget.range ?? .d90
        )
    }

    deinit {
        loadTask?.cancel()
        commentaryTask?.cancel()
        pollTask?.cancel()
        pollRealtimeTask?.cancel()
        pollHealthTask?.cancel()
        pollSleepTask?.cancel()
    }

    func onAppear() {
        isVisible = true
        installConnectivityObserverIfNeeded()
        if hasLoadedOnce {
            if state.commentaryState.isGenerating {
                startCommentaryPollingIfNeeded(
                    expectedGeneration: requestGeneration,
                    expectedCommentaryGeneration: commentaryGeneration
                )
            }
            return
        }
        triggerLoad()
    }

    func onDisappear() {
        isVisible = false
        stopCommentaryPollTasks()
        removeConnectivityObserver()
    }

    func retry() {
        triggerLoad()
    }

    func selectKind(_ kindCode: String) {
        let trimmed = kindCode.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        guard trimmed != state.selectedKindCode || state.selectedSubjectItemId != nil else { return }
        pendingSubjectCode = nil
        state.selectedKindCode = trimmed
        state.selectedSubjectItemId = nil
        state.selectedProgressTopicId = nil
        state.noBenefitErrorCode = nil
        triggerLoad()
    }

    func selectSubject(_ subjectItemId: String?) {
        let normalized = subjectItemId?.trimmingCharacters(in: .whitespacesAndNewlines)
        let target = (normalized?.isEmpty == false) ? normalized : nil
        guard target != state.selectedSubjectItemId else { return }
        pendingSubjectCode = nil
        state.selectedSubjectItemId = target
        state.selectedProgressTopicId = nil
        state.noBenefitErrorCode = nil
        triggerLoad()
    }

    func selectRange(_ range: AnalysisRange) {
        guard range != state.selectedRange else { return }
        state.selectedRange = range
        state.noBenefitErrorCode = nil
        triggerLoad()
    }

    func selectProgressTopic(_ topicItemId: String?) {
        state.selectedProgressTopicId = topicItemId
    }

    func handleLocaleChanged() {
        guard hasLoadedOnce, !state.isRefreshingFilter, let model = state.currentModel, !model.isEmpty else { return }
        guard let kindCode = model.filters.selectedKindCode else { return }
        _ = startCommentaryLoad(
            kind: kindCode,
            subjectItemId: model.filters.selectedSubjectItemId,
            range: model.filters.selectedRange,
            expectedLoadGeneration: requestGeneration
        )
    }

    func retryCommentary() {
        guard state.noBenefitErrorCode == nil else { return }
        guard !isPostingCommentary, !state.commentaryState.isGenerating else { return }
        guard let kind = state.selectedKindCode else { return }
        let subjectItemId = state.selectedSubjectItemId
        let range = state.selectedRange
        let previous = state.commentaryState.displayedOutput
        let loadGeneration = requestGeneration
        let fingerprint = state.commentaryFingerprint
        let scopeKey = Self.scopeKey(kind: kind, subjectItemId: subjectItemId, range: range)

        cancelCommentaryTasks()
        let currentCommentaryGeneration = commentaryGeneration
        isPostingCommentary = true
        if let fingerprint {
            postedFingerprints.insert(Self.postKey(scopeKey: scopeKey, locale: state.commentaryLocale, fingerprint: fingerprint))
        }
        state.commentaryState = .generating(previous: previous)

        commentaryTask = Task { [weak self] in
            await self?.performCommentaryPost(
                kind: kind,
                subjectItemId: subjectItemId,
                range: range,
                scopeKey: scopeKey,
                previousFallback: previous,
                expectedLoadGeneration: loadGeneration,
                expectedCommentaryGeneration: currentCommentaryGeneration
            )
        }
    }

    func recordCommentaryViewIfNeeded(outputId: String) {
        guard !recordedViewIds.contains(outputId) else { return }
        recordedViewIds.insert(outputId)
        Task { [api] in
            try? await api.recordOutputView(outputId: outputId)
        }
    }

    func loadNow() async {
        requestGeneration += 1
        let generation = requestGeneration
        cancelCommentaryTasks()

        if let connectivityMonitor, !connectivityMonitor.isOnline {
            state.isRefreshingFilter = false
            state.loadState = .failed(kind: .offline, canRetry: true, retryAfter: nil)
            state.commentaryState = .hidden
            return
        }

        let hadLoaded = state.currentModel != nil
        if hadLoaded {
            state.isRefreshingFilter = true
        } else {
            state.loadState = .loading
        }

        do {
            var model = try await api.getPracticeAnalysis(
                kind: state.selectedKindCode,
                subjectItemId: state.selectedSubjectItemId,
                range: state.selectedRange
            )
            guard !Task.isCancelled, generation == requestGeneration else { return }

            if let pendingCode = pendingSubjectCode,
               model.filters.selectedSubjectItemId == nil,
               let matchedSubject = model.filters.availableSubjects.first(where: {
                   $0.code.caseInsensitiveCompare(pendingCode) == .orderedSame
               })
            {
                pendingSubjectCode = nil
                state.selectedKindCode = model.filters.selectedKindCode
                state.selectedSubjectItemId = matchedSubject.subjectItemId
                model = try await api.getPracticeAnalysis(
                    kind: model.filters.selectedKindCode,
                    subjectItemId: matchedSubject.subjectItemId,
                    range: state.selectedRange
                )
                guard !Task.isCancelled, generation == requestGeneration else { return }
            } else {
                pendingSubjectCode = nil
            }

            hasLoadedOnce = true
            state.isRefreshingFilter = false
            state.selectedKindCode = model.filters.selectedKindCode ?? state.selectedKindCode
            state.selectedSubjectItemId = model.filters.selectedSubjectItemId
            state.selectedRange = model.filters.selectedRange

            if let topicId = state.selectedProgressTopicId,
               !model.topicStats.contains(where: { $0.topicItemId == topicId })
            {
                state.selectedProgressTopicId = nil
            }

            if model.isEmpty {
                state.loadState = .loaded(value: model, stale: false)
                state.commentaryState = .hidden
                state.commentaryFingerprint = nil
                return
            }

            state.loadState = .loaded(value: model, stale: false)

            if let resolvedKind = model.filters.selectedKindCode {
                let task = startCommentaryLoad(
                    kind: resolvedKind,
                    subjectItemId: model.filters.selectedSubjectItemId,
                    range: model.filters.selectedRange,
                    expectedLoadGeneration: generation
                )
                await task.value
            } else {
                state.commentaryState = .hidden
                state.commentaryFingerprint = nil
            }
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled, generation == requestGeneration else { return }
            state.isRefreshingFilter = false
            let classified = LoadFailureKind.classify(MobileApiError.classify(error))
            state.loadState = .failed(
                kind: classified.kind,
                canRetry: classified.canRetry,
                retryAfter: classified.retryAfter
            )
            state.commentaryState = .hidden
        }
    }

    func setStateForTesting(_ newState: AnalysisViewState) {
        hasLoadedOnce = true
        state = newState
    }

    private func triggerLoad() {
        loadTask?.cancel()
        loadTask = Task { [weak self] in
            await self?.loadNow()
        }
    }

    @discardableResult
    private func startCommentaryLoad(
        kind: String,
        subjectItemId: String?,
        range: AnalysisRange,
        expectedLoadGeneration: Int
    ) -> Task<Void, Never> {
        cancelCommentaryTasks()
        let currentCommentaryGeneration = commentaryGeneration
        let task: Task<Void, Never> = Task { [weak self] in
            guard let self else { return }
            await self.loadCommentary(
                kind: kind,
                subjectItemId: subjectItemId,
                range: range,
                expectedLoadGeneration: expectedLoadGeneration,
                expectedCommentaryGeneration: currentCommentaryGeneration
            )
        }
        commentaryTask = task
        return task
    }

    private func loadCommentary(
        kind: String,
        subjectItemId: String?,
        range: AnalysisRange,
        expectedLoadGeneration: Int,
        expectedCommentaryGeneration: Int
    ) async {
        let scopeKey = Self.scopeKey(kind: kind, subjectItemId: subjectItemId, range: range)

        do {
            let payload = try await api.getCommentary(
                kind: kind,
                subjectItemId: subjectItemId,
                range: range
            )
            guard !Task.isCancelled,
                  expectedLoadGeneration == requestGeneration,
                  expectedCommentaryGeneration == commentaryGeneration
            else { return }
            state.commentaryFingerprint = payload.fingerprint
            state.commentaryLocale = payload.locale
            await handleCommentaryGetResponse(
                payload: payload,
                kind: kind,
                subjectItemId: subjectItemId,
                range: range,
                scopeKey: scopeKey,
                expectedLoadGeneration: expectedLoadGeneration,
                expectedCommentaryGeneration: expectedCommentaryGeneration
            )
        } catch is CancellationError {
            return
        } catch let error as AiRequestError {
            guard !Task.isCancelled,
                  expectedLoadGeneration == requestGeneration,
                  expectedCommentaryGeneration == commentaryGeneration
            else { return }
            applyCommentaryError(error, previousFallback: nil)
        } catch {
            guard !Task.isCancelled,
                  expectedLoadGeneration == requestGeneration,
                  expectedCommentaryGeneration == commentaryGeneration
            else { return }
            state.commentaryState = .failed(failure: .providerUnavailable, previous: nil)
        }
    }

    private func handleCommentaryGetResponse(
        payload: AnalysisCommentaryPayload,
        kind: String,
        subjectItemId: String?,
        range: AnalysisRange,
        scopeKey: String,
        expectedLoadGeneration: Int,
        expectedCommentaryGeneration: Int
    ) async {
        switch payload.state {
        case .creatable:
            await triggerSinglePostIfAllowed(
                fingerprint: payload.fingerprint,
                locale: payload.locale,
                previousFallback: nil,
                kind: kind,
                subjectItemId: subjectItemId,
                range: range,
                scopeKey: scopeKey,
                expectedLoadGeneration: expectedLoadGeneration,
                expectedCommentaryGeneration: expectedCommentaryGeneration
            )

        case let .outdated(previous, refresh):
            switch refresh {
            case .create:
                await triggerSinglePostIfAllowed(
                    fingerprint: payload.fingerprint,
                    locale: payload.locale,
                    previousFallback: previous,
                    kind: kind,
                    subjectItemId: subjectItemId,
                    range: range,
                    scopeKey: scopeKey,
                    expectedLoadGeneration: expectedLoadGeneration,
                    expectedCommentaryGeneration: expectedCommentaryGeneration
                )
            case .none:
                state.commentaryState = .outdated(previous: previous, refresh: .none)
            }

        case .generating:
            state.commentaryState = payload.state
            startCommentaryPollingIfNeeded(
                expectedGeneration: expectedLoadGeneration,
                expectedCommentaryGeneration: expectedCommentaryGeneration
            )

        case .ready, .failed, .paused, .noBenefit, .notEnoughData, .hidden, .mediaUnsupported:
            state.commentaryState = payload.state
        }
    }

    private func triggerSinglePostIfAllowed(
        fingerprint: String,
        locale: String,
        previousFallback: AiOutput<AnalysisCommentaryContent>?,
        kind: String,
        subjectItemId: String?,
        range: AnalysisRange,
        scopeKey: String,
        expectedLoadGeneration: Int,
        expectedCommentaryGeneration: Int
    ) async {
        guard state.noBenefitErrorCode == nil else {
            if let previousFallback {
                state.commentaryState = .outdated(previous: previousFallback, refresh: .none)
            } else {
                state.commentaryState = .noBenefit
            }
            return
        }

        let key = Self.postKey(scopeKey: scopeKey, locale: locale, fingerprint: fingerprint)
        guard !postedFingerprints.contains(key) else {
            if let previousFallback {
                state.commentaryState = .outdated(previous: previousFallback, refresh: .create)
            } else {
                state.commentaryState = .creatable
            }
            return
        }

        postedFingerprints.insert(key)
        isPostingCommentary = true
        state.commentaryState = .generating(previous: previousFallback)

        await performCommentaryPost(
            kind: kind,
            subjectItemId: subjectItemId,
            range: range,
            scopeKey: scopeKey,
            previousFallback: previousFallback,
            expectedLoadGeneration: expectedLoadGeneration,
            expectedCommentaryGeneration: expectedCommentaryGeneration
        )
    }

    private func performCommentaryPost(
        kind: String,
        subjectItemId: String?,
        range: AnalysisRange,
        scopeKey: String,
        previousFallback: AiOutput<AnalysisCommentaryContent>?,
        expectedLoadGeneration: Int,
        expectedCommentaryGeneration: Int
    ) async {
        isPostingCommentary = true
        defer {
            if expectedCommentaryGeneration == commentaryGeneration {
                isPostingCommentary = false
            }
        }

        do {
            let response = try await api.requestCommentary(
                kind: kind,
                subjectItemId: subjectItemId,
                range: range
            )
            guard !Task.isCancelled,
                  expectedLoadGeneration == requestGeneration,
                  expectedCommentaryGeneration == commentaryGeneration
            else { return }
            postedFingerprints.insert(Self.postKey(scopeKey: scopeKey, locale: response.locale, fingerprint: response.fingerprint))
            state.commentaryFingerprint = response.fingerprint
            state.commentaryLocale = response.locale
            state.commentaryState = response.state
            if response.state.isGenerating {
                startCommentaryPollingIfNeeded(
                    expectedGeneration: expectedLoadGeneration,
                    expectedCommentaryGeneration: expectedCommentaryGeneration
                )
            }
        } catch is CancellationError {
            return
        } catch let error as AiRequestError {
            guard !Task.isCancelled,
                  expectedLoadGeneration == requestGeneration,
                  expectedCommentaryGeneration == commentaryGeneration
            else { return }
            applyCommentaryError(error, previousFallback: previousFallback)
        } catch {
            guard !Task.isCancelled,
                  expectedLoadGeneration == requestGeneration,
                  expectedCommentaryGeneration == commentaryGeneration
            else { return }
            state.commentaryState = .failed(failure: .providerUnavailable, previous: previousFallback)
        }
    }

    private func applyCommentaryError(
        _ error: AiRequestError,
        previousFallback: AiOutput<AnalysisCommentaryContent>?
    ) {
        switch error {
        case let .benefitNotIncluded(code):
            state.noBenefitErrorCode = code
            if let previousFallback {
                state.commentaryState = .outdated(previous: previousFallback, refresh: .none)
            } else {
                state.commentaryState = .noBenefit
            }
        case .mediaNotSupported:
            state.commentaryState = .mediaUnsupported
        case .notFound:
            state.commentaryState = .hidden
        case .conflict, .service:
            state.commentaryState = .failed(failure: .providerUnavailable, previous: previousFallback)
        }
    }

    private func stopCommentaryPollTasks() {
        pollGeneration += 1
        pollSleepTask?.cancel()
        pollSleepTask = nil
        pollTask?.cancel()
        pollTask = nil
        pollRealtimeTask?.cancel()
        pollRealtimeTask = nil
        pollHealthTask?.cancel()
        pollHealthTask = nil
        pollInFlight = false
        pollPendingSync = false
        pollWasDilated = false
    }

    private func requestCommentaryImmediateSync() {
        guard pollTask != nil else { return }
        pollPendingSync = true
        if !pollInFlight {
            pollSleepTask?.cancel()
            pollSleepTask = nil
        }
    }

    private func startCommentaryPollingIfNeeded(
        expectedGeneration: Int,
        expectedCommentaryGeneration: Int
    ) {
        guard pollTask == nil else { return }
        guard let kind = state.selectedKindCode else { return }
        let subjectItemId = state.selectedSubjectItemId
        let range = state.selectedRange
        let scopeKey = Self.scopeKey(kind: kind, subjectItemId: subjectItemId, range: range)
        pollGeneration += 1
        let myPollGeneration = pollGeneration
        pollWasDilated = false
        pollPendingFallbackFromHealthy = false
        pollInFlight = false
        pollPendingSync = false

        if let realtimeHub {
            pollRealtimeTask = Task { @MainActor [weak self] in
                let stream = await realtimeHub.subscribe(topic: .practiceCommentary, key: nil)
                if Task.isCancelled { return }
                for await _ in stream {
                    guard let self, !Task.isCancelled, self.pollGeneration == myPollGeneration else { return }
                    self.requestCommentaryImmediateSync()
                }
            }
            pollHealthTask = Task { @MainActor [weak self] in
                let stream = await realtimeHub.healthStream()
                if Task.isCancelled { return }
                for await nextHealth in stream {
                    guard let self, !Task.isCancelled, self.pollGeneration == myPollGeneration else { return }
                    self.pollCurrentHealth = nextHealth
                    switch nextHealth {
                    case .healthy:
                        if effectiveInterval(self.pollInterval, nextHealth) > self.pollInterval {
                            self.pollWasDilated = true
                            self.pollPendingFallbackFromHealthy = true
                        }
                    case .unhealthy:
                        if self.pollPendingFallbackFromHealthy {
                            self.pollPendingFallbackFromHealthy = false
                            self.requestCommentaryImmediateSync()
                        }
                    case .idle, .connecting:
                        break
                    }
                }
            }
        }

        pollTask = Task { [weak self] in
            defer {
                if let self, self.pollGeneration == myPollGeneration {
                    self.pollSleepTask?.cancel()
                    self.pollSleepTask = nil
                    self.pollRealtimeTask?.cancel()
                    self.pollRealtimeTask = nil
                    self.pollHealthTask?.cancel()
                    self.pollHealthTask = nil
                    self.pollTask = nil
                    self.pollInFlight = false
                    self.pollPendingSync = false
                }
            }
            guard let self else { return }

            let clock: (any RealtimeClock)? = self.pollClock ?? (self.realtimeHub != nil ? SystemRealtimeClock() : nil)
            let jobStart = clock?.now ?? .zero
            let dilatedDeadline = jobStart + .seconds(300)

            if let realtimeHub = self.realtimeHub {
                let initialHealth = await realtimeHub.health()
                guard !Task.isCancelled, self.pollGeneration == myPollGeneration else { return }
                self.pollCurrentHealth = initialHealth
                if initialHealth.isHealthy && effectiveInterval(self.pollInterval, initialHealth) > self.pollInterval {
                    self.pollWasDilated = true
                    self.pollPendingFallbackFromHealthy = true
                }
            } else {
                self.pollCurrentHealth = .idle
            }

            var consecutiveErrors = 0
            var undilatedIterations = 0
            var deadlineMakeupCompleted = false

            while !Task.isCancelled {
                guard expectedGeneration == self.requestGeneration,
                      expectedCommentaryGeneration == self.commentaryGeneration,
                      myPollGeneration == self.pollGeneration
                else { return }
                guard self.state.commentaryState.isGenerating else { return }

                if !self.pollWasDilated && undilatedIterations >= 150 {
                    let previous = self.state.commentaryState.displayedOutput
                    self.state.commentaryState = .failed(failure: .timeout, previous: previous)
                    return
                }

                var shouldPollNow = self.pollPendingSync
                self.pollPendingSync = false

                if self.pollWasDilated, let clock, clock.now >= dilatedDeadline {
                    if deadlineMakeupCompleted {
                        let previous = self.state.commentaryState.displayedOutput
                        self.state.commentaryState = .failed(failure: .timeout, previous: previous)
                        return
                    }
                    shouldPollNow = true
                }

                if !shouldPollNow {
                    let baseDelay = effectiveInterval(self.pollInterval, self.pollCurrentHealth)
                    if self.pollCurrentHealth.isHealthy && baseDelay > self.pollInterval {
                        self.pollWasDilated = true
                        self.pollPendingFallbackFromHealthy = true
                    }
                    let sleepDuration: Duration
                    if self.pollWasDilated, let clock {
                        let remaining = dilatedDeadline - clock.now
                        sleepDuration = remaining <= .zero ? .zero : min(baseDelay, remaining)
                    } else {
                        sleepDuration = baseDelay
                    }
                    if sleepDuration > .zero {
                        await self.interruptibleCommentarySleep(
                            for: sleepDuration,
                            clock: clock,
                            generation: myPollGeneration
                        )
                        guard !Task.isCancelled,
                              expectedGeneration == self.requestGeneration,
                              expectedCommentaryGeneration == self.commentaryGeneration,
                              myPollGeneration == self.pollGeneration
                        else { return }
                    }
                    self.pollPendingSync = false
                }

                guard !Task.isCancelled,
                      expectedGeneration == self.requestGeneration,
                      expectedCommentaryGeneration == self.commentaryGeneration,
                      myPollGeneration == self.pollGeneration,
                      self.state.commentaryState.isGenerating
                else { return }

                let pollStartedAt = clock?.now ?? .zero
                let isPostDeadlineMakeup = self.pollWasDilated && clock != nil && pollStartedAt >= dilatedDeadline
                self.pollInFlight = true
                do {
                    let payload = try await self.api.getCommentary(
                        kind: kind,
                        subjectItemId: subjectItemId,
                        range: range
                    )
                    guard !Task.isCancelled,
                          expectedGeneration == self.requestGeneration,
                          expectedCommentaryGeneration == self.commentaryGeneration,
                          myPollGeneration == self.pollGeneration
                    else { return }
                    self.pollInFlight = false
                    consecutiveErrors = 0
                    self.state.commentaryFingerprint = payload.fingerprint
                    self.state.commentaryLocale = payload.locale

                    switch payload.state {
                    case .generating:
                        self.state.commentaryState = payload.state
                    case .creatable:
                        await self.triggerSinglePostIfAllowed(
                            fingerprint: payload.fingerprint,
                            locale: payload.locale,
                            previousFallback: nil,
                            kind: kind,
                            subjectItemId: subjectItemId,
                            range: range,
                            scopeKey: scopeKey,
                            expectedLoadGeneration: expectedGeneration,
                            expectedCommentaryGeneration: expectedCommentaryGeneration
                        )
                        if !self.state.commentaryState.isGenerating {
                            return
                        }
                    case let .outdated(previous, .create):
                        await self.triggerSinglePostIfAllowed(
                            fingerprint: payload.fingerprint,
                            locale: payload.locale,
                            previousFallback: previous,
                            kind: kind,
                            subjectItemId: subjectItemId,
                            range: range,
                            scopeKey: scopeKey,
                            expectedLoadGeneration: expectedGeneration,
                            expectedCommentaryGeneration: expectedCommentaryGeneration
                        )
                        if !self.state.commentaryState.isGenerating {
                            return
                        }
                    default:
                        self.state.commentaryState = payload.state
                        return
                    }
                } catch is CancellationError {
                    if myPollGeneration == self.pollGeneration {
                        self.pollInFlight = false
                    }
                    return
                } catch {
                    guard !Task.isCancelled,
                          expectedGeneration == self.requestGeneration,
                          expectedCommentaryGeneration == self.commentaryGeneration,
                          myPollGeneration == self.pollGeneration
                    else { return }
                    self.pollInFlight = false
                    consecutiveErrors += 1
                    if consecutiveErrors >= 5 {
                        let previous = self.state.commentaryState.displayedOutput
                        self.state.commentaryState = .failed(failure: .providerUnavailable, previous: previous)
                        return
                    }
                }

                if isPostDeadlineMakeup {
                    deadlineMakeupCompleted = true
                }
                if !self.pollWasDilated {
                    undilatedIterations += 1
                }
                if self.pollWasDilated && deadlineMakeupCompleted {
                    if self.state.commentaryState.isGenerating {
                        let previous = self.state.commentaryState.displayedOutput
                        self.state.commentaryState = .failed(failure: .timeout, previous: previous)
                    }
                    return
                }
            }
        }
    }

    private func interruptibleCommentarySleep(
        for duration: Duration,
        clock: (any RealtimeClock)?,
        generation myPollGeneration: Int
    ) async {
        guard !Task.isCancelled, pollGeneration == myPollGeneration else { return }
        let task = Task<Void, Never> { [pollSleep] in
            if let clock {
                _ = try? await clock.sleep(for: duration)
            } else {
                _ = try? await pollSleep(duration)
            }
        }
        pollSleepTask = task
        await task.value
        if pollGeneration == myPollGeneration, pollSleepTask == task {
            pollSleepTask = nil
        }
    }

    private func cancelCommentaryTasks() {
        commentaryGeneration += 1
        isPostingCommentary = false
        commentaryTask?.cancel()
        commentaryTask = nil
        stopCommentaryPollTasks()
    }

    private func installConnectivityObserverIfNeeded() {
        guard let connectivityMonitor, connectivityObserverId == nil else { return }
        connectivityObserverId = connectivityMonitor.addObserver { [weak self] online in
            guard let self, online, self.isVisible else { return }
            if case .failed(kind: .offline, _, _) = self.state.loadState {
                self.retry()
            }
        }
    }

    private func removeConnectivityObserver() {
        if let token = connectivityObserverId {
            connectivityMonitor?.removeObserver(token)
            connectivityObserverId = nil
        }
    }

    private static func scopeKey(kind: String, subjectItemId: String?, range: AnalysisRange) -> String {
        "\(kind)|\(subjectItemId ?? "ALL")|\(range.rawValue)"
    }

    private static func postKey(scopeKey: String, locale: String, fingerprint: String) -> String {
        "\(scopeKey)|\(locale)|\(fingerprint)"
    }
}
