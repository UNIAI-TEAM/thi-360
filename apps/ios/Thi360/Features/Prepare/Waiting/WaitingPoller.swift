import Foundation

protocol PrepareClock: Sendable {
    var nowSeconds: TimeInterval { get }
    func sleep(seconds: TimeInterval) async throws
}

struct SystemPrepareClock: PrepareClock {
    private let clock = ContinuousClock()
    private let origin: ContinuousClock.Instant

    init() {
        self.origin = ContinuousClock().now
    }

    var nowSeconds: TimeInterval {
        let elapsed = origin.duration(to: clock.now)
        let components = elapsed.components
        return TimeInterval(components.seconds) + TimeInterval(components.attoseconds) / 1_000_000_000_000_000_000.0
    }

    func sleep(seconds: TimeInterval) async throws {
        let clamped = max(0, seconds)
        try await clock.sleep(for: .milliseconds(Int64((clamped * 1000.0).rounded())))
    }
}

@MainActor
final class WaitingPoller {
    static let fastIntervalSeconds: TimeInterval = 1.0
    static let slowIntervalSeconds: TimeInterval = 5.0
    static let busyThresholdSeconds: TimeInterval = 90.0

    let attemptId: String
    private let clock: any PrepareClock
    private let api: any PrepareAPIClientProtocol
    private let realtimeHub: RealtimeHub?
    private let initialElapsedSeconds: TimeInterval
    private let onReady: @MainActor (String) -> Void
    private let onAborted: @MainActor (String?) -> Void
    private let onPhaseChanged: @MainActor (WaitingPhase) -> Void

    private(set) var phase: WaitingPhase
    private var startedAtSeconds: TimeInterval = 0
    private var hasStarted = false
    private var isForeground = true
    private var isTerminated = false
    private var pollTask: Task<Void, Never>?
    private var busyTask: Task<Void, Never>?
    private var realtimeTask: Task<Void, Never>?
    private var healthTask: Task<Void, Never>?
    private var sleepTask: Task<Void, Never>?
    private var loopGeneration: UInt64 = 0
    private var currentHealth: Health = .idle
    private var wasDilated = false
    private var pendingFallbackFromHealthy = false
    private var isPollInFlight = false
    private var pendingSync = false

    init(
        attemptId: String,
        clock: any PrepareClock = SystemPrepareClock(),
        api: any PrepareAPIClientProtocol,
        initialElapsedSeconds: TimeInterval = 0,
        realtimeHub: RealtimeHub? = RealtimeHubRegistry.shared.defaultHub,
        onReady: @escaping @MainActor (String) -> Void = { _ in },
        onAborted: @escaping @MainActor (String?) -> Void = { _ in },
        onPhaseChanged: @escaping @MainActor (WaitingPhase) -> Void = { _ in }
    ) {
        self.attemptId = attemptId
        self.clock = clock
        self.api = api
        self.realtimeHub = realtimeHub
        let clampedInitial = max(0, initialElapsedSeconds)
        self.initialElapsedSeconds = clampedInitial
        self.onReady = onReady
        self.onAborted = onAborted
        self.onPhaseChanged = onPhaseChanged
        self.phase = clampedInitial >= Self.busyThresholdSeconds
            ? .busy
            : .polling(elapsed: clampedInitial)
    }

    var currentElapsedSeconds: TimeInterval {
        guard hasStarted else { return initialElapsedSeconds }
        return max(0, initialElapsedSeconds + (clock.nowSeconds - startedAtSeconds))
    }

    func start(initiallyForeground: Bool = true) {
        guard !hasStarted, !isTerminated else { return }
        hasStarted = true
        startedAtSeconds = clock.nowSeconds
        isForeground = initiallyForeground
        emitPhase(phase)
        if isForeground {
            launchLoops(immediateFirstPoll: false)
        }
    }

    func setForeground(_ foreground: Bool) {
        guard !isTerminated else { return }
        if !hasStarted {
            isForeground = foreground
            return
        }
        guard isForeground != foreground else { return }
        isForeground = foreground
        if foreground {
            launchLoops(immediateFirstPoll: true)
        } else {
            cancelLoops()
        }
    }

    func stop() {
        isTerminated = true
        cancelLoops()
    }

    private func cancelLoops() {
        loopGeneration &+= 1
        sleepTask?.cancel()
        sleepTask = nil
        pollTask?.cancel()
        pollTask = nil
        busyTask?.cancel()
        busyTask = nil
        realtimeTask?.cancel()
        realtimeTask = nil
        healthTask?.cancel()
        healthTask = nil
        isPollInFlight = false
        pendingSync = false
        pendingFallbackFromHealthy = false
    }

    private func launchLoops(immediateFirstPoll: Bool) {
        cancelLoops()
        guard !isTerminated, isForeground else { return }
        let activeGen = loopGeneration

        let elapsedNow = currentElapsedSeconds
        if elapsedNow >= Self.busyThresholdSeconds {
            emitPhase(.busy)
        } else {
            let remaining = max(0, Self.busyThresholdSeconds - elapsedNow)
            busyTask = Task { [weak self] in
                guard let self else { return }
                do {
                    try await self.clock.sleep(seconds: remaining)
                } catch {
                    return
                }
                guard !Task.isCancelled, self.loopGeneration == activeGen, !self.isTerminated, self.isForeground else { return }
                self.emitPhase(.busy)
            }
        }

        if let realtimeHub {
            let attemptId = self.attemptId
            realtimeTask = Task { [weak self] in
                let stream = await realtimeHub.subscribe(topic: .attempt, key: attemptId)
                if Task.isCancelled { return }
                for await _ in stream {
                    guard let self, !Task.isCancelled, self.loopGeneration == activeGen, !self.isTerminated, self.isForeground else {
                        return
                    }
                    self.requestImmediateSync()
                }
            }
            healthTask = Task { [weak self] in
                let stream = await realtimeHub.healthStream()
                if Task.isCancelled { return }
                for await nextHealth in stream {
                    guard let self, !Task.isCancelled, self.loopGeneration == activeGen, !self.isTerminated, self.isForeground else {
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

        pollTask = Task { [weak self] in
            guard let self else { return }
            if let realtimeHub = self.realtimeHub {
                let initialHealth = await realtimeHub.health()
                guard !Task.isCancelled, self.loopGeneration == activeGen, !self.isTerminated, self.isForeground else { return }
                self.currentHealth = initialHealth
                if initialHealth.isHealthy {
                    self.wasDilated = true
                    self.pendingFallbackFromHealthy = true
                }
            }

            var nextDelay: TimeInterval
            if immediateFirstPoll {
                nextDelay = 0
            } else {
                let baseDelay = self.currentElapsedSeconds >= Self.busyThresholdSeconds
                    ? Self.slowIntervalSeconds
                    : Self.fastIntervalSeconds
                nextDelay = effectiveIntervalSeconds(baseDelay, self.currentHealth)
                if self.currentHealth.isHealthy && nextDelay > baseDelay {
                    self.wasDilated = true
                    self.pendingFallbackFromHealthy = true
                }
            }

            while !Task.isCancelled && self.loopGeneration == activeGen && !self.isTerminated && self.isForeground {
                if self.pendingSync {
                    self.pendingSync = false
                    nextDelay = 0
                }
                if nextDelay > 0 {
                    let wokenBySync = await self.interruptibleSleep(seconds: nextDelay, generation: activeGen)
                    guard !Task.isCancelled, self.loopGeneration == activeGen, !self.isTerminated, self.isForeground else { return }
                    if wokenBySync {
                        self.pendingSync = false
                    }
                }
                guard !Task.isCancelled, self.loopGeneration == activeGen, !self.isTerminated, self.isForeground else { return }

                self.isPollInFlight = true
                let pollResult = try? await self.api.getAttemptState(attemptId: self.attemptId)
                guard !Task.isCancelled, self.loopGeneration == activeGen, !self.isTerminated, self.isForeground else { return }
                self.isPollInFlight = false

                if let pollResult {
                    switch pollResult.state {
                    case .starting:
                        break
                    case let .aborted(abortReason):
                        self.isTerminated = true
                        self.cancelLoops()
                        self.emitPhase(.failed(abortReason: abortReason))
                        self.onAborted(abortReason)
                        return
                    case .inProgress, .closed:
                        self.isTerminated = true
                        self.cancelLoops()
                        self.onReady(self.attemptId)
                        return
                    }
                }

                let elapsed = self.currentElapsedSeconds
                let baseDelay: TimeInterval
                if elapsed >= Self.busyThresholdSeconds {
                    self.emitPhase(.busy)
                    baseDelay = Self.slowIntervalSeconds
                } else {
                    self.emitPhase(.polling(elapsed: elapsed))
                    baseDelay = Self.fastIntervalSeconds
                }

                if self.pendingSync {
                    self.pendingSync = false
                    nextDelay = 0
                } else {
                    nextDelay = effectiveIntervalSeconds(baseDelay, self.currentHealth)
                    if self.currentHealth.isHealthy && nextDelay > baseDelay {
                        self.wasDilated = true
                        self.pendingFallbackFromHealthy = true
                    }
                }
            }
        }
    }

    private func requestImmediateSync() {
        guard !isTerminated, isForeground else { return }
        pendingSync = true
        if !isPollInFlight {
            sleepTask?.cancel()
            sleepTask = nil
        }
    }

    private func interruptibleSleep(seconds: TimeInterval, generation activeGen: UInt64) async -> Bool {
        guard !Task.isCancelled, loopGeneration == activeGen else {
            return false
        }
        let task = Task<Void, Never> { [clock] in
            _ = try? await clock.sleep(seconds: seconds)
        }
        sleepTask = task
        await task.value
        if loopGeneration == activeGen, sleepTask == task {
            sleepTask = nil
        }
        guard !Task.isCancelled, loopGeneration == activeGen else {
            return false
        }
        return pendingSync
    }

    private func emitPhase(_ next: WaitingPhase) {
        phase = next
        onPhaseChanged(next)
    }
}
