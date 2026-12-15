import Foundation

@MainActor
final class PartPolling {
    static let choiceTimeoutInitialDelay: Duration = .milliseconds(500)
    static let choiceTimeoutRepeatDelay: Duration = .seconds(2)
    static let generatingInterval: Duration = .milliseconds(1500)

    enum Mode: Equatable {
        case idle
        case generating(partId: PartID)
        case choiceExpired(partId: PartID)
    }

    private let clock: any EngineClock
    private let attemptId: String?
    private let realtimeHub: RealtimeHub?
    private let onPoll: @MainActor () async -> Void

    private(set) var mode: Mode = .idle
    private var pollTask: Task<Void, Never>?
    private var realtimeTask: Task<Void, Never>?
    private var healthTask: Task<Void, Never>?
    private var sleepTask: Task<Void, Never>?
    private var generation: UInt64 = 0
    private var currentHealth: Health = .idle
    private var wasDilated = false
    private var pendingFallbackFromHealthy = false
    private var isPollInFlight = false
    private var pendingSync = false
    private var disposed = false

    init(
        clock: any EngineClock,
        attemptId: String? = nil,
        realtimeHub: RealtimeHub? = RealtimeHubRegistry.shared.defaultHub,
        onPoll: @escaping @MainActor () async -> Void
    ) {
        self.clock = clock
        self.attemptId = attemptId
        self.realtimeHub = realtimeHub
        self.onPoll = onPoll
    }

    func configure(_ nextMode: Mode) {
        guard !disposed else { return }
        if nextMode == mode {
            return
        }
        stop()
        mode = nextMode
        switch nextMode {
        case .idle:
            return
        case .generating:
            let activeGen = generation
            startRealtimeSubscriptions(generation: activeGen)
            pollTask = Task { @MainActor [weak self] in
                await self?.runGeneratingLoop(generation: activeGen)
            }
        case .choiceExpired:
            let activeGen = generation
            startRealtimeSubscriptions(generation: activeGen)
            pollTask = Task { @MainActor [weak self] in
                await self?.runChoiceExpiredLoop(generation: activeGen)
            }
        }
    }

    func stop() {
        generation &+= 1
        sleepTask?.cancel()
        sleepTask = nil
        pollTask?.cancel()
        pollTask = nil
        realtimeTask?.cancel()
        realtimeTask = nil
        healthTask?.cancel()
        healthTask = nil
        isPollInFlight = false
        pendingSync = false
        wasDilated = false
        pendingFallbackFromHealthy = false
        mode = .idle
    }

    func dispose() {
        disposed = true
        stop()
    }

    private func startRealtimeSubscriptions(generation activeGen: UInt64) {
        guard let realtimeHub, let attemptId else { return }
        realtimeTask = Task { @MainActor [weak self] in
            let stream = await realtimeHub.subscribe(topic: .attempt, key: attemptId)
            if Task.isCancelled { return }
            for await _ in stream {
                guard let self, !Task.isCancelled, !self.disposed, self.generation == activeGen else {
                    return
                }
                self.requestImmediateSync()
            }
        }
        healthTask = Task { @MainActor [weak self] in
            let stream = await realtimeHub.healthStream()
            if Task.isCancelled { return }
            for await nextHealth in stream {
                guard let self, !Task.isCancelled, !self.disposed, self.generation == activeGen else {
                    return
                }
                self.currentHealth = nextHealth
                switch nextHealth {
                case .healthy:
                    self.wasDilated = true
                    self.pendingFallbackFromHealthy = true
                case .unhealthy:
                    if self.pendingFallbackFromHealthy {
                        self.pendingFallbackFromHealthy = false
                        self.requestImmediateSync()
                    }
                case .idle, .connecting:
                    break
                }
            }
        }
    }

    private func requestImmediateSync() {
        guard !disposed, mode != .idle else { return }
        pendingSync = true
        if !isPollInFlight {
            sleepTask?.cancel()
            sleepTask = nil
        }
    }

    private func syncInitialHealthIfNeeded() async {
        guard let realtimeHub else { return }
        let health = await realtimeHub.health()
        currentHealth = health
        if health.isHealthy {
            wasDilated = true
            pendingFallbackFromHealthy = true
        }
    }

    private func runGeneratingLoop(generation activeGen: UInt64) async {
        await syncInitialHealthIfNeeded()
        guard !disposed, !Task.isCancelled, generation == activeGen else { return }

        while !disposed && !Task.isCancelled && generation == activeGen {
            if !pendingSync {
                let interval = effectiveInterval(Self.generatingInterval, currentHealth)
                if currentHealth.isHealthy && interval > Self.generatingInterval {
                    wasDilated = true
                    pendingFallbackFromHealthy = true
                }
                await interruptibleSleep(for: interval, generation: activeGen)
                guard !disposed, !Task.isCancelled, generation == activeGen else { break }
            }
            pendingSync = false
            isPollInFlight = true
            await onPoll()
            guard !disposed, !Task.isCancelled, generation == activeGen else { return }
            isPollInFlight = false
        }
    }

    private func runChoiceExpiredLoop(generation activeGen: UInt64) async {
        // Keep the initial 0.5s choice-timeout milestone undilated even when SSE is healthy.
        do {
            try await clock.sleep(for: Self.choiceTimeoutInitialDelay)
        } catch {
            return
        }
        guard !disposed, !Task.isCancelled, generation == activeGen else { return }

        await syncInitialHealthIfNeeded()
        guard !disposed, !Task.isCancelled, generation == activeGen else { return }

        pendingSync = false
        isPollInFlight = true
        await onPoll()
        guard !disposed, !Task.isCancelled, generation == activeGen else { return }
        isPollInFlight = false

        while !disposed && !Task.isCancelled && generation == activeGen {
            if !pendingSync {
                let interval = effectiveInterval(Self.choiceTimeoutRepeatDelay, currentHealth)
                if currentHealth.isHealthy && interval > Self.choiceTimeoutRepeatDelay {
                    wasDilated = true
                    pendingFallbackFromHealthy = true
                }
                await interruptibleSleep(for: interval, generation: activeGen)
                guard !disposed, !Task.isCancelled, generation == activeGen else { break }
            }
            pendingSync = false
            isPollInFlight = true
            await onPoll()
            guard !disposed, !Task.isCancelled, generation == activeGen else { return }
            isPollInFlight = false
        }
    }

    private func interruptibleSleep(for duration: Duration, generation activeGen: UInt64) async {
        guard !disposed, !Task.isCancelled, generation == activeGen else { return }
        let task = Task<Void, Never> { [clock] in
            _ = try? await clock.sleep(for: duration)
        }
        sleepTask = task
        await task.value
        if generation == activeGen, sleepTask == task {
            sleepTask = nil
        }
    }
}
