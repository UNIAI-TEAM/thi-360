import Foundation
import Observation

@Observable
@MainActor
final class ReviewViewModel {
    let attemptId: String
    let assetSource: AttemptAssetSource

    private(set) var loadState: LoadState<ReviewModel> = .loading
    private(set) var selectedPartIndex: Int = 0
    private(set) var activeGroupId: String?
    /// Câu cần cuộn tới một lần khi màn mở từ nơi khác (ví dụ "Xem câu liên quan" ở Phân tích).
    private(set) var pendingScrollGroupId: String?
    private(set) var isFetching: Bool = false
    private(set) var aiStates: [String: AiBlockState<AiExplanationContent>] = [:]
    private(set) var expandedAiItemIds: Set<String> = []
    private(set) var requestingAiItemIds: Set<String> = []
    private(set) var noBenefitErrorCodes: [String: String] = [:]

    @ObservationIgnored private let repository: ResultRepository
    @ObservationIgnored private let connectivityMonitor: ConnectivityMonitor?
    @ObservationIgnored private let realtimeHub: RealtimeHub?
    @ObservationIgnored private let aiPollClock: (any RealtimeClock)?
    @ObservationIgnored private var aiAPI: (any AiAPIClient)?
    @ObservationIgnored private let aiPollSleep: @Sendable (Duration) async throws -> Void
    @ObservationIgnored private let aiPollInterval: Duration
    @ObservationIgnored private var aiPollTask: Task<Void, Never>?
    @ObservationIgnored private var aiRealtimeTask: Task<Void, Never>?
    @ObservationIgnored private var aiHealthTask: Task<Void, Never>?
    @ObservationIgnored private var aiSleepTask: Task<Void, Never>?
    @ObservationIgnored private var aiPollGeneration: UInt64 = 0
    @ObservationIgnored private var aiCurrentHealth: Health = .idle
    @ObservationIgnored private var aiWasDilated: Bool = false
    @ObservationIgnored private var aiPendingFallbackFromHealthy: Bool = false
    @ObservationIgnored private var aiPollInFlight: Bool = false
    @ObservationIgnored private var aiPendingSync: Bool = false
    @ObservationIgnored private var recordedAiViewIds: Set<String> = []
    @ObservationIgnored private var connectivityObserverId: UUID?
    @ObservationIgnored private var hasLoadedOnce: Bool = false
    @ObservationIgnored private var isVisible: Bool = false
    @ObservationIgnored private var isNavigating: Bool = false

    init(
        attemptId: String,
        repository: ResultRepository,
        assetSource: AttemptAssetSource,
        connectivityMonitor: ConnectivityMonitor? = nil,
        aiAPI: (any AiAPIClient)? = nil,
        aiPollInterval: Duration = .seconds(2),
        aiPollSleep: (@Sendable (Duration) async throws -> Void)? = nil,
        realtimeHub: RealtimeHub? = RealtimeHubRegistry.shared.defaultHub,
        aiPollClock: (any RealtimeClock)? = nil
    ) {
        self.attemptId = attemptId
        self.repository = repository
        self.assetSource = assetSource
        self.connectivityMonitor = connectivityMonitor
        self.realtimeHub = realtimeHub
        self.aiPollClock = aiPollClock
        self.aiAPI = aiAPI
        self.aiPollInterval = aiPollInterval
        self.aiPollSleep = aiPollSleep ?? { duration in
            try await Task.sleep(for: duration)
        }
    }

    deinit {
        aiPollTask?.cancel()
        aiRealtimeTask?.cancel()
        aiHealthTask?.cancel()
        aiSleepTask?.cancel()
        assetSource.purgeAll()
    }

    var currentModel: ReviewModel? {
        guard case let .loaded(model, _) = loadState else { return nil }
        return model
    }

    var selectedPart: ReviewPartItem? {
        guard let model = currentModel, !model.parts.isEmpty else { return nil }
        let clamped = min(max(selectedPartIndex, 0), model.parts.count - 1)
        return model.parts[clamped]
    }

    var currentPartGroups: [ReviewGroup] {
        guard let model = currentModel else { return [] }
        return model.groups(for: selectedPart)
    }

    var paletteSummary: ReviewPaletteSummary {
        ReviewModel.paletteSummary(for: currentPartGroups)
    }

    var activeGroupIndex: Int {
        let groups = currentPartGroups
        guard !groups.isEmpty else { return -1 }
        if let activeGroupId, let idx = groups.firstIndex(where: { $0.id == activeGroupId }) {
            return idx
        }
        return 0
    }

    var activeGroup: ReviewGroup? {
        let groups = currentPartGroups
        let idx = activeGroupIndex
        guard idx >= 0 && idx < groups.count else { return nil }
        return groups[idx]
    }

    var canGoPrevious: Bool {
        activeGroupIndex > 0
    }

    var canGoNext: Bool {
        let groups = currentPartGroups
        return activeGroupIndex >= 0 && activeGroupIndex < groups.count - 1
    }

    func onAppear() {
        isVisible = true
        isNavigating = false
        installConnectivityObserverIfNeeded()
        if hasLoadedOnce {
            if aiStates.values.contains(where: \.isGenerating) {
                startAiPollingIfNeeded()
            }
            return
        }
        Task { [weak self] in
            await self?.loadNow()
        }
    }

    func onDisappear(shouldPurgeAssets: Bool = true) {
        isVisible = false
        stopAiPolling()
        removeConnectivityObserver()
        if shouldPurgeAssets {
            assetSource.purgeAll()
        }
    }

    func bindAiAPIIfNeeded(_ api: any AiAPIClient) {
        guard aiAPI == nil else { return }
        aiAPI = api
    }

    func aiState(for itemId: String) -> AiBlockState<AiExplanationContent>? {
        if requestingAiItemIds.contains(itemId) {
            return .generating(previous: nil)
        }
        return aiStates[itemId]
    }

    func isAiExpanded(for itemId: String) -> Bool {
        expandedAiItemIds.contains(itemId)
    }

    func noBenefitErrorCode(for itemId: String) -> String? {
        noBenefitErrorCodes[itemId]
    }

    func toggleAiExplanation(for itemId: String) {
        if expandedAiItemIds.contains(itemId) {
            expandedAiItemIds.remove(itemId)
            return
        }
        expandedAiItemIds.insert(itemId)
        guard let currentState = aiState(for: itemId) else { return }
        switch currentState {
        case .creatable:
            enqueueAiExplanationRequest(for: itemId)
        case let .ready(output):
            recordAiOutputViewIfNeeded(outputId: output.id)
        case .generating:
            startAiPollingIfNeeded()
        case .failed, .paused, .noBenefit, .outdated, .notEnoughData, .hidden, .mediaUnsupported:
            break
        }
    }

    func collapseAiExplanation(for itemId: String) {
        expandedAiItemIds.remove(itemId)
    }

    func retryAiExplanation(for itemId: String) {
        guard noBenefitErrorCodes[itemId] == nil else { return }
        expandedAiItemIds.insert(itemId)
        enqueueAiExplanationRequest(for: itemId)
    }

    func requestAiExplanation(for itemId: String) async {
        guard !requestingAiItemIds.contains(itemId) else { return }
        await performAiExplanationRequest(for: itemId, alreadyReserved: false)
    }

    func handleLocaleChanged() {
        guard hasLoadedOnce, aiAPI != nil else { return }
        stopAiPolling()
        aiStates = [:]
        expandedAiItemIds = []
        noBenefitErrorCodes = [:]
        Task { [weak self] in
            await self?.refreshAiExplanations()
        }
    }

    private func enqueueAiExplanationRequest(for itemId: String) {
        guard aiAPI != nil else { return }
        guard noBenefitErrorCodes[itemId] == nil else { return }
        guard !requestingAiItemIds.contains(itemId) else { return }
        requestingAiItemIds.insert(itemId)
        Task { [weak self] in
            await self?.performAiExplanationRequest(for: itemId, alreadyReserved: true)
        }
    }

    private func performAiExplanationRequest(for itemId: String, alreadyReserved: Bool) async {
        if !alreadyReserved {
            guard aiAPI != nil else { return }
            guard noBenefitErrorCodes[itemId] == nil else { return }
            guard !requestingAiItemIds.contains(itemId) else { return }
            requestingAiItemIds.insert(itemId)
        }
        defer { requestingAiItemIds.remove(itemId) }
        guard let aiAPI else { return }

        do {
            let rawNextState = try await aiAPI.requestAttemptItemExplanation(
                attemptId: attemptId,
                itemId: itemId
            )
            guard !Task.isCancelled else { return }
            let nextState = ReviewAiDisplayPolicy.normalizeExplanationState(rawNextState)
            aiStates[itemId] = nextState
            if case let .ready(output) = nextState, expandedAiItemIds.contains(itemId) {
                recordAiOutputViewIfNeeded(outputId: output.id)
            } else if nextState.isGenerating {
                startAiPollingIfNeeded()
            }
        } catch let error as AiRequestError {
            guard !Task.isCancelled else { return }
            switch error {
            case let .benefitNotIncluded(code):
                noBenefitErrorCodes[itemId] = code
                aiStates[itemId] = .noBenefit
                expandedAiItemIds.remove(itemId)
            case .mediaNotSupported:
                aiStates[itemId] = .mediaUnsupported
                expandedAiItemIds.remove(itemId)
            case .notFound:
                aiStates[itemId] = .hidden
                expandedAiItemIds.remove(itemId)
            case .conflict, .service:
                aiStates[itemId] = .failed(failure: .providerUnavailable, previous: nil)
            }
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled else { return }
            aiStates[itemId] = .failed(failure: .providerUnavailable, previous: nil)
        }
    }

    func recordAiOutputViewIfNeeded(outputId: String) {
        guard let aiAPI else { return }
        guard !recordedAiViewIds.contains(outputId) else { return }
        recordedAiViewIds.insert(outputId)
        Task {
            try? await aiAPI.recordOutputView(outputId: outputId)
        }
    }

    func refreshAiExplanations() async {
        guard let aiAPI else { return }
        do {
            let payload = try await aiAPI.listAttemptExplanations(attemptId: attemptId)
            guard !Task.isCancelled else { return }
            applyAiStates(payload.statesByItemId)
            if aiStates.values.contains(where: \.isGenerating) {
                startAiPollingIfNeeded()
            }
        } catch {
            // AI explanation errors must never hide or block scores, answers, or solutions.
        }
    }

    func retry() {
        guard !isFetching else { return }
        Task { [weak self] in
            await self?.loadNow()
        }
    }

    func selectPart(at index: Int) {
        guard let model = currentModel, index >= 0, index < model.parts.count else { return }
        selectedPartIndex = index
        let groups = model.groups(for: model.parts[index])
        activeGroupId = groups.first?.id
    }

    func selectGroup(id: String) {
        guard currentPartGroups.contains(where: { $0.id == id }) else { return }
        activeGroupId = id
    }

    /// Chọn câu và yêu cầu danh sách cuộn tới câu đó.
    func focusGroup(id: String) {
        guard currentPartGroups.contains(where: { $0.id == id }) else { return }
        activeGroupId = id
        pendingScrollGroupId = id
    }

    func consumePendingScroll() {
        pendingScrollGroupId = nil
    }

    @discardableResult
    func selectPreviousGroup() -> String? {
        let groups = currentPartGroups
        let idx = activeGroupIndex
        guard idx > 0 else { return nil }
        let target = groups[idx - 1].id
        activeGroupId = target
        return target
    }

    @discardableResult
    func selectNextGroup() -> String? {
        let groups = currentPartGroups
        let idx = activeGroupIndex
        guard idx >= 0, idx < groups.count - 1 else { return nil }
        let target = groups[idx + 1].id
        activeGroupId = target
        return target
    }

    func performNavigationOnce(_ action: () -> Void) {
        guard !isNavigating else { return }
        isNavigating = true
        action()
    }

    func loadNow() async {
        isVisible = true
        installConnectivityObserverIfNeeded()

        if let connectivityMonitor, !connectivityMonitor.isOnline {
            loadState = .failed(kind: .offline, canRetry: true, retryAfter: nil)
            return
        }

        guard !isFetching else { return }
        isFetching = true
        loadState = .loading
        defer { isFetching = false }

        do {
            let wirePayload = try await repository.review(attemptId: attemptId)
            guard !Task.isCancelled else { return }

            let summary = try? await repository.resultForReview(attemptId: attemptId)
            guard !Task.isCancelled else { return }

            let mapped = ReviewMapper.map(
                wirePayload,
                fallbackAttemptId: attemptId,
                resultSummary: summary
            )
            hasLoadedOnce = true
            selectedPartIndex = 0
            let firstGroups = mapped.groups(for: mapped.parts.first)
            activeGroupId = firstGroups.first?.id
            loadState = .loaded(value: mapped, stale: false)
            await refreshAiExplanations()
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled else { return }
            let classified = LoadFailureKind.classify(MobileApiError.classify(error))
            loadState = .failed(
                kind: classified.kind,
                canRetry: classified.canRetry,
                retryAfter: classified.retryAfter
            )
        }
    }

    func setModelForTesting(_ model: ReviewModel, selectedPartIndex: Int = 0) {
        hasLoadedOnce = true
        self.selectedPartIndex = selectedPartIndex
        let selectedPart = (selectedPartIndex >= 0 && selectedPartIndex < model.parts.count)
            ? model.parts[selectedPartIndex]
            : model.parts.first
        self.activeGroupId = model.groups(for: selectedPart).first?.id
        self.loadState = .loaded(value: model, stale: false)
    }

    func setFailedStateForTesting(_ kind: LoadFailureKind) {
        hasLoadedOnce = true
        self.loadState = .failed(kind: kind, canRetry: kind == .offline || kind == .server, retryAfter: nil)
    }

    func setAiStatesForTesting(
        _ states: [String: AiBlockState<AiExplanationContent>],
        expanded: Set<String> = [],
        noBenefitErrorCodes: [String: String] = [:]
    ) {
        self.aiStates = states
        self.expandedAiItemIds = expanded
        self.noBenefitErrorCodes = noBenefitErrorCodes
    }

    private func applyAiStates(_ incoming: [String: AiBlockState<AiExplanationContent>]) {
        let eligibleIds = currentModel.map(ReviewMapper.explanationEligibleItemIds)
        var merged = aiStates
        for (itemId, rawState) in incoming {
            if let eligibleIds, !eligibleIds.contains(itemId) {
                continue
            }
            let state = ReviewAiDisplayPolicy.normalizeExplanationState(rawState)
            if noBenefitErrorCodes[itemId] != nil && state == .noBenefit {
                merged[itemId] = .noBenefit
                continue
            }
            merged[itemId] = state
            if case let .ready(output) = state, expandedAiItemIds.contains(itemId) {
                recordAiOutputViewIfNeeded(outputId: output.id)
            }
        }
        aiStates = merged
    }

    private func stopAiPolling() {
        aiPollGeneration &+= 1
        aiSleepTask?.cancel()
        aiSleepTask = nil
        aiPollTask?.cancel()
        aiPollTask = nil
        aiRealtimeTask?.cancel()
        aiRealtimeTask = nil
        aiHealthTask?.cancel()
        aiHealthTask = nil
        aiPollInFlight = false
        aiPendingSync = false
        aiWasDilated = false
    }

    private func requestAiImmediateSync() {
        guard aiPollTask != nil else { return }
        aiPendingSync = true
        if !aiPollInFlight {
            aiSleepTask?.cancel()
            aiSleepTask = nil
        }
    }

    private func startAiPollingIfNeeded() {
        guard aiAPI != nil, aiPollTask == nil else { return }
        aiPollGeneration &+= 1
        let activeGen = aiPollGeneration
        aiWasDilated = false
        aiPendingFallbackFromHealthy = false
        aiPollInFlight = false
        aiPendingSync = false

        if let realtimeHub {
            let attemptId = self.attemptId
            aiRealtimeTask = Task { @MainActor [weak self] in
                let stream = await realtimeHub.subscribe(topic: .attempt, key: attemptId)
                if Task.isCancelled { return }
                for await _ in stream {
                    guard let self, !Task.isCancelled, self.aiPollGeneration == activeGen else { return }
                    self.requestAiImmediateSync()
                }
            }
            aiHealthTask = Task { @MainActor [weak self] in
                let stream = await realtimeHub.healthStream()
                if Task.isCancelled { return }
                for await nextHealth in stream {
                    guard let self, !Task.isCancelled, self.aiPollGeneration == activeGen else { return }
                    self.aiCurrentHealth = nextHealth
                    switch nextHealth {
                    case .healthy:
                        if effectiveInterval(self.aiPollInterval, nextHealth) > self.aiPollInterval {
                            self.aiWasDilated = true
                            self.aiPendingFallbackFromHealthy = true
                        }
                    case .unhealthy:
                        if self.aiPendingFallbackFromHealthy {
                            self.aiPendingFallbackFromHealthy = false
                            self.requestAiImmediateSync()
                        }
                    case .idle, .connecting:
                        break
                    }
                }
            }
        }

        aiPollTask = Task { [weak self] in
            defer {
                if let self, self.aiPollGeneration == activeGen {
                    self.aiSleepTask?.cancel()
                    self.aiSleepTask = nil
                    self.aiRealtimeTask?.cancel()
                    self.aiRealtimeTask = nil
                    self.aiHealthTask?.cancel()
                    self.aiHealthTask = nil
                    self.aiPollTask = nil
                    self.aiPollInFlight = false
                    self.aiPendingSync = false
                }
            }
            guard let self else { return }

            let clock: (any RealtimeClock)? = self.aiPollClock ?? (self.realtimeHub != nil ? SystemRealtimeClock() : nil)
            let jobStart = clock?.now ?? .zero
            let dilatedDeadline = jobStart + .seconds(300)

            if let realtimeHub = self.realtimeHub {
                let initialHealth = await realtimeHub.health()
                guard !Task.isCancelled, self.aiPollGeneration == activeGen else { return }
                self.aiCurrentHealth = initialHealth
                if initialHealth.isHealthy && effectiveInterval(self.aiPollInterval, initialHealth) > self.aiPollInterval {
                    self.aiWasDilated = true
                    self.aiPendingFallbackFromHealthy = true
                }
            } else {
                self.aiCurrentHealth = .idle
            }

            var consecutiveErrors = 0
            var undilatedIterations = 0
            var deadlineMakeupCompleted = false

            while !Task.isCancelled && self.aiPollGeneration == activeGen {
                guard self.aiStates.values.contains(where: \.isGenerating) else { return }

                if !self.aiWasDilated && undilatedIterations >= 150 {
                    return
                }

                var shouldPollNow = self.aiPendingSync
                self.aiPendingSync = false

                if self.aiWasDilated, let clock, clock.now >= dilatedDeadline {
                    if deadlineMakeupCompleted {
                        return
                    }
                    shouldPollNow = true
                }

                if !shouldPollNow {
                    let baseDelay = effectiveInterval(self.aiPollInterval, self.aiCurrentHealth)
                    if self.aiCurrentHealth.isHealthy && baseDelay > self.aiPollInterval {
                        self.aiWasDilated = true
                        self.aiPendingFallbackFromHealthy = true
                    }
                    let sleepDuration: Duration
                    if self.aiWasDilated, let clock {
                        let remaining = dilatedDeadline - clock.now
                        sleepDuration = remaining <= .zero ? .zero : min(baseDelay, remaining)
                    } else {
                        sleepDuration = baseDelay
                    }
                    if sleepDuration > .zero {
                        await self.interruptibleAiSleep(for: sleepDuration, clock: clock, generation: activeGen)
                        guard !Task.isCancelled, self.aiPollGeneration == activeGen else { return }
                    }
                    self.aiPendingSync = false
                }

                guard !Task.isCancelled, self.aiPollGeneration == activeGen, let api = self.aiAPI else { return }
                guard self.aiStates.values.contains(where: \.isGenerating) else { return }

                let pollStartedAt = clock?.now ?? .zero
                let isPostDeadlineMakeup = self.aiWasDilated && clock != nil && pollStartedAt >= dilatedDeadline
                self.aiPollInFlight = true
                do {
                    let payload = try await api.listAttemptExplanations(attemptId: self.attemptId)
                    guard !Task.isCancelled, self.aiPollGeneration == activeGen else { return }
                    self.aiPollInFlight = false
                    consecutiveErrors = 0
                    self.applyAiStates(payload.statesByItemId)
                } catch is CancellationError {
                    if self.aiPollGeneration == activeGen {
                        self.aiPollInFlight = false
                    }
                    return
                } catch {
                    guard !Task.isCancelled, self.aiPollGeneration == activeGen else { return }
                    self.aiPollInFlight = false
                    consecutiveErrors += 1
                    if consecutiveErrors >= 5 {
                        for (itemId, state) in self.aiStates where state.isGenerating {
                            self.aiStates[itemId] = .failed(failure: .providerUnavailable, previous: nil)
                        }
                        return
                    }
                }

                if isPostDeadlineMakeup {
                    deadlineMakeupCompleted = true
                }
                if !self.aiWasDilated {
                    undilatedIterations += 1
                }
                if self.aiWasDilated && deadlineMakeupCompleted {
                    return
                }
            }
        }
    }

    private func interruptibleAiSleep(
        for duration: Duration,
        clock: (any RealtimeClock)?,
        generation activeGen: UInt64
    ) async {
        guard !Task.isCancelled, aiPollGeneration == activeGen else { return }
        let task = Task<Void, Never> { [aiPollSleep] in
            if let clock {
                _ = try? await clock.sleep(for: duration)
            } else {
                _ = try? await aiPollSleep(duration)
            }
        }
        aiSleepTask = task
        await task.value
        if aiPollGeneration == activeGen, aiSleepTask == task {
            aiSleepTask = nil
        }
    }

    private func installConnectivityObserverIfNeeded() {
        guard let connectivityMonitor, connectivityObserverId == nil else { return }
        connectivityObserverId = connectivityMonitor.addObserver { [weak self] online in
            guard let self, online, self.isVisible else { return }
            if case .failed(kind: .offline, _, _) = self.loadState {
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
}
