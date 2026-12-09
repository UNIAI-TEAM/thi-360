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
    @ObservationIgnored private let pollInterval: Duration
    @ObservationIgnored private let pollSleep: @Sendable (Duration) async throws -> Void
    @ObservationIgnored private var pendingSubjectCode: String?
    @ObservationIgnored private var requestGeneration: Int = 0
    @ObservationIgnored private var postedFingerprints: Set<String> = []
    @ObservationIgnored private var recordedViewIds: Set<String> = []
    @ObservationIgnored private var loadTask: Task<Void, Never>?
    @ObservationIgnored private var commentaryTask: Task<Void, Never>?
    @ObservationIgnored private var pollTask: Task<Void, Never>?
    @ObservationIgnored private var connectivityObserverId: UUID?
    @ObservationIgnored private var hasLoadedOnce: Bool = false
    @ObservationIgnored private var isVisible: Bool = false

    init(
        api: any AnalysisAPIClient,
        initialTarget: AnalysisRouteTarget = AnalysisRouteTarget(),
        connectivityMonitor: ConnectivityMonitor? = nil,
        pollInterval: Duration = .seconds(2),
        pollSleep: (@Sendable (Duration) async throws -> Void)? = nil
    ) {
        self.api = api
        self.connectivityMonitor = connectivityMonitor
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
    }

    func onAppear() {
        isVisible = true
        installConnectivityObserverIfNeeded()
        if hasLoadedOnce {
            if state.commentaryState.isGenerating {
                startCommentaryPollingIfNeeded(expectedGeneration: requestGeneration)
            }
            return
        }
        triggerLoad()
    }

    func onDisappear() {
        isVisible = false
        pollTask?.cancel()
        pollTask = nil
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
        guard hasLoadedOnce, let model = state.currentModel, !model.isEmpty else { return }
        guard let kindCode = model.filters.selectedKindCode else { return }
        cancelCommentaryTasks()
        let generation = requestGeneration
        commentaryTask = Task { [weak self] in
            await self?.loadCommentary(
                kind: kindCode,
                subjectItemId: model.filters.selectedSubjectItemId,
                range: model.filters.selectedRange,
                generation: generation
            )
        }
    }

    func retryCommentary() {
        guard state.noBenefitErrorCode == nil else { return }
        guard let kind = state.selectedKindCode else { return }
        let subjectItemId = state.selectedSubjectItemId
        let range = state.selectedRange
        let previous = state.commentaryState.displayedOutput
        let generation = requestGeneration
        let fingerprint = state.commentaryFingerprint
        let scopeKey = Self.scopeKey(kind: kind, subjectItemId: subjectItemId, range: range)

        cancelCommentaryTasks()
        if let fingerprint {
            postedFingerprints.insert(Self.postKey(scopeKey: scopeKey, locale: state.commentaryLocale, fingerprint: fingerprint))
        }
        state.commentaryState = .generating(previous: previous)

        commentaryTask = Task { [weak self] in
            await self?.performCommentaryPost(
                kind: kind,
                subjectItemId: subjectItemId,
                range: range,
                previousFallback: previous,
                generation: generation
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
                await loadCommentary(
                    kind: resolvedKind,
                    subjectItemId: model.filters.selectedSubjectItemId,
                    range: model.filters.selectedRange,
                    generation: generation
                )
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

    private func loadCommentary(
        kind: String,
        subjectItemId: String?,
        range: AnalysisRange,
        generation: Int
    ) async {
        let scopeKey = Self.scopeKey(kind: kind, subjectItemId: subjectItemId, range: range)

        do {
            let payload = try await api.getCommentary(
                kind: kind,
                subjectItemId: subjectItemId,
                range: range
            )
            guard !Task.isCancelled, generation == requestGeneration else { return }
            state.commentaryFingerprint = payload.fingerprint
            state.commentaryLocale = payload.locale
            await handleCommentaryGetResponse(
                payload: payload,
                kind: kind,
                subjectItemId: subjectItemId,
                range: range,
                scopeKey: scopeKey,
                generation: generation
            )
        } catch is CancellationError {
            return
        } catch let error as AiRequestError {
            guard !Task.isCancelled, generation == requestGeneration else { return }
            applyCommentaryError(error, previousFallback: nil)
        } catch {
            guard !Task.isCancelled, generation == requestGeneration else { return }
            state.commentaryState = .failed(failure: .providerUnavailable, previous: nil)
        }
    }

    private func handleCommentaryGetResponse(
        payload: AnalysisCommentaryPayload,
        kind: String,
        subjectItemId: String?,
        range: AnalysisRange,
        scopeKey: String,
        generation: Int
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
                generation: generation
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
                    generation: generation
                )
            case .none:
                state.commentaryState = .outdated(previous: previous, refresh: .none)
            }

        case .generating:
            state.commentaryState = payload.state
            startCommentaryPollingIfNeeded(expectedGeneration: generation)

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
        generation: Int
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
        state.commentaryState = .generating(previous: previousFallback)

        await performCommentaryPost(
            kind: kind,
            subjectItemId: subjectItemId,
            range: range,
            previousFallback: previousFallback,
            generation: generation
        )
    }

    private func performCommentaryPost(
        kind: String,
        subjectItemId: String?,
        range: AnalysisRange,
        previousFallback: AiOutput<AnalysisCommentaryContent>?,
        generation: Int
    ) async {
        do {
            let response = try await api.requestCommentary(
                kind: kind,
                subjectItemId: subjectItemId,
                range: range
            )
            guard !Task.isCancelled, generation == requestGeneration else { return }
            state.commentaryFingerprint = response.fingerprint
            state.commentaryLocale = response.locale
            state.commentaryState = response.state
            if response.state.isGenerating {
                startCommentaryPollingIfNeeded(expectedGeneration: generation)
            }
        } catch is CancellationError {
            return
        } catch let error as AiRequestError {
            guard !Task.isCancelled, generation == requestGeneration else { return }
            applyCommentaryError(error, previousFallback: previousFallback)
        } catch {
            guard !Task.isCancelled, generation == requestGeneration else { return }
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

    private func startCommentaryPollingIfNeeded(expectedGeneration: Int) {
        guard pollTask == nil else { return }
        guard let kind = state.selectedKindCode else { return }
        let subjectItemId = state.selectedSubjectItemId
        let range = state.selectedRange
        let scopeKey = Self.scopeKey(kind: kind, subjectItemId: subjectItemId, range: range)

        pollTask = Task { [weak self] in
            defer { self?.pollTask = nil }
            var consecutiveErrors = 0
            for _ in 0..<150 {
                guard let self, !Task.isCancelled, expectedGeneration == self.requestGeneration else { return }
                guard self.state.commentaryState.isGenerating else { return }
                do {
                    try await self.pollSleep(self.pollInterval)
                } catch {
                    return
                }
                guard !Task.isCancelled, expectedGeneration == self.requestGeneration else { return }
                do {
                    let payload = try await self.api.getCommentary(
                        kind: kind,
                        subjectItemId: subjectItemId,
                        range: range
                    )
                    guard !Task.isCancelled, expectedGeneration == self.requestGeneration else { return }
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
                            generation: expectedGeneration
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
                            generation: expectedGeneration
                        )
                        if !self.state.commentaryState.isGenerating {
                            return
                        }
                    default:
                        self.state.commentaryState = payload.state
                        return
                    }
                } catch is CancellationError {
                    return
                } catch {
                    consecutiveErrors += 1
                    if consecutiveErrors >= 5 {
                        let previous = self.state.commentaryState.displayedOutput
                        self.state.commentaryState = .failed(failure: .providerUnavailable, previous: previous)
                        return
                    }
                }
            }
        }
    }

    private func cancelCommentaryTasks() {
        commentaryTask?.cancel()
        commentaryTask = nil
        pollTask?.cancel()
        pollTask = nil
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
