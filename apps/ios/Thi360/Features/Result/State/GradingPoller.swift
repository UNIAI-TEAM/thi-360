import Foundation

enum PollPhase: Equatable, Sendable {
    case idle
    case polling(deadline: Duration)
    case paused(deadline: Duration)
    case timedOut
}

enum ResultPollMode: Equatable, Hashable, Sendable {
    case grading
    case pendingReviewAi
    case pendingReviewSlow
}

struct ResultPollSchedule: Equatable, Sendable {
    let mode: ResultPollMode
    let interval: Duration
    let window: Duration?
    let fallback: ResultPollMode?

    static let grading = ResultPollSchedule(
        mode: .grading,
        interval: .seconds(3),
        window: .seconds(120),
        fallback: nil
    )

    static let pendingReviewAi = ResultPollSchedule(
        mode: .pendingReviewAi,
        interval: .seconds(5),
        window: .seconds(120),
        fallback: .pendingReviewSlow
    )

    static let pendingReviewSlow = ResultPollSchedule(
        mode: .pendingReviewSlow,
        interval: .seconds(60),
        window: nil,
        fallback: nil
    )

    static func schedule(for mode: ResultPollMode) -> ResultPollSchedule {
        switch mode {
        case .grading: .grading
        case .pendingReviewAi: .pendingReviewAi
        case .pendingReviewSlow: .pendingReviewSlow
        }
    }

    static func forResult(_ result: AttemptResult) -> ResultPollSchedule? {
        switch result.state {
        case .grading:
            return .grading
        case .pendingReview:
            if !result.regrading && result.essayAiPending {
                return .pendingReviewAi
            }
            return .pendingReviewSlow
        case .scored:
            if result.appeal?.hasOpenCase == true {
                return .pendingReviewSlow
            }
            return nil
        case .gradingError, .unknown:
            return nil
        }
    }
}

private protocol GradingClockDriver: Sendable {
    func elapsed() -> Duration
    func sleep(untilElapsed target: Duration) async throws
}

private struct TypedGradingClockDriver<C: Clock>: GradingClockDriver where C.Duration == Duration {
    let clock: C
    let origin: C.Instant

    init(_ clock: C) {
        self.clock = clock
        self.origin = clock.now
    }

    func elapsed() -> Duration {
        origin.duration(to: clock.now)
    }

    func sleep(untilElapsed target: Duration) async throws {
        try await clock.sleep(until: origin.advanced(by: target), tolerance: nil)
    }
}

actor GradingPoller {
    static let defaultInterval: Duration = .seconds(3)
    static let defaultWindow: Duration = .seconds(120)

    private let driver: any GradingClockDriver
    let interval: Duration
    let window: Duration

    private var realtimeHub: RealtimeHub?
    private var attemptId: String?
    private var currentHealth: Health = .idle
    private var wasDilated: Bool = false
    private var pendingFallbackFromHealthy: Bool = false
    private var deadlineMakeupCompleted: Bool = false
    private var isPollInFlight: Bool = false
    private var pendingSync: Bool = false

    private(set) var phase: PollPhase = .idle
    private(set) var activeMode: ResultPollMode?
    private var activeSchedule: ResultPollSchedule?
    private var activeDeadline: Duration?
    private var aiFastWindowExhausted: Bool = false
    private var pollTask: Task<Void, Never>?
    private var sleepTask: Task<Void, Never>?
    private var realtimeTask: Task<Void, Never>?
    private var healthTask: Task<Void, Never>?
    private var schedulePollHandler: (@Sendable () async -> ResultPollSchedule?)?
    private var timeoutHandler: (@Sendable () async -> Void)?
    private var generation: UInt64 = 0
    private var subscriptionGeneration: UInt64 = 0

    init(
        clock: any Clock<Duration> = ContinuousClock(),
        interval: Duration = GradingPoller.defaultInterval,
        window: Duration = GradingPoller.defaultWindow,
        attemptId: String? = nil,
        realtimeHub: RealtimeHub? = nil
    ) {
        self.driver = Self.makeDriver(clock)
        self.interval = interval
        self.window = window
        self.attemptId = attemptId
        self.realtimeHub = realtimeHub
    }

    func configureRealtime(hub: RealtimeHub?, attemptId: String?) {
        self.realtimeHub = hub
        self.attemptId = attemptId
    }

    private static func makeDriver<C: Clock>(_ clock: C) -> any GradingClockDriver where C.Duration == Duration {
        TypedGradingClockDriver(clock)
    }

    private var defaultGradingSchedule: ResultPollSchedule {
        ResultPollSchedule(mode: .grading, interval: interval, window: window, fallback: nil)
    }

    func startIfNeeded(
        isSceneActive: Bool,
        alreadyFreshlyFetched: Bool = false,
        onPoll: @escaping @Sendable () async -> Bool,
        onTimeout: @escaping @Sendable () async -> Void
    ) async {
        let schedule = defaultGradingSchedule
        self.schedulePollHandler = {
            await onPoll() ? schedule : nil
        }
        self.timeoutHandler = onTimeout

        switch phase {
        case .polling, .paused, .timedOut:
            return
        case .idle:
            await startSchedule(
                schedule,
                isSceneActive: isSceneActive,
                alreadyFreshlyFetched: alreadyFreshlyFetched
            )
        }
    }

    func startOrUpdate(
        schedule: ResultPollSchedule,
        isSceneActive: Bool,
        alreadyFreshlyFetched: Bool = false,
        onPoll: @escaping @Sendable () async -> ResultPollSchedule?,
        onTimeout: @escaping @Sendable () async -> Void
    ) async {
        self.schedulePollHandler = onPoll
        self.timeoutHandler = onTimeout
        let resolved = effectiveSchedule(schedule)
        if resolved.mode == .grading {
            aiFastWindowExhausted = false
        }

        switch phase {
        case .polling, .paused:
            if activeSchedule?.mode == resolved.mode {
                return
            }
            await startSchedule(
                resolved,
                isSceneActive: isSceneActive,
                alreadyFreshlyFetched: alreadyFreshlyFetched
            )
        case .timedOut:
            if resolved.mode == .grading {
                return
            }
            await startSchedule(
                resolved,
                isSceneActive: isSceneActive,
                alreadyFreshlyFetched: alreadyFreshlyFetched
            )
        case .idle:
            await startSchedule(
                resolved,
                isSceneActive: isSceneActive,
                alreadyFreshlyFetched: alreadyFreshlyFetched
            )
        }
    }

    func setSceneActive(_ isActive: Bool) {
        if !isActive {
            guard case let .polling(deadline) = phase else { return }
            generation &+= 1
            sleepTask?.cancel()
            sleepTask = nil
            pollTask?.cancel()
            pollTask = nil
            cancelRealtimeSubscriptions()
            currentHealth = .idle
            isPollInFlight = false
            pendingSync = false
            pendingFallbackFromHealthy = false
            phase = .paused(deadline: deadline)
            return
        }

        guard case .paused = phase, let schedule = activeSchedule else { return }
        if let deadline = activeDeadline, driver.elapsed() >= deadline {
            if let fallbackMode = schedule.fallback {
                if schedule.mode == .pendingReviewAi {
                    aiFastWindowExhausted = true
                }
                let fallbackSchedule = ResultPollSchedule.schedule(for: fallbackMode)
                let nextDeadline = fallbackSchedule.window.map { driver.elapsed() + $0 }
                wasDilated = false
                deadlineMakeupCompleted = false
                startRealtimeSubscriptionsIfNeeded()
                beginPolling(schedule: fallbackSchedule, deadline: nextDeadline, pollImmediately: true)
                return
            }
            if wasDilated && !deadlineMakeupCompleted {
                startRealtimeSubscriptionsIfNeeded()
                beginPolling(schedule: schedule, deadline: activeDeadline, pollImmediately: true)
                return
            }
            transitionToTimedOut()
            return
        }
        startRealtimeSubscriptionsIfNeeded()
        beginPolling(schedule: schedule, deadline: activeDeadline, pollImmediately: true)
    }

    func restartWindowAfterReload(
        isSceneActive: Bool,
        alreadyFreshlyFetched: Bool = true,
        onPoll: @escaping @Sendable () async -> Bool,
        onTimeout: @escaping @Sendable () async -> Void
    ) async {
        let schedule = defaultGradingSchedule
        self.schedulePollHandler = {
            await onPoll() ? schedule : nil
        }
        self.timeoutHandler = onTimeout
        await startSchedule(
            schedule,
            isSceneActive: isSceneActive,
            alreadyFreshlyFetched: alreadyFreshlyFetched
        )
    }

    func stop() {
        generation &+= 1
        sleepTask?.cancel()
        sleepTask = nil
        pollTask?.cancel()
        pollTask = nil
        cancelRealtimeSubscriptions()
        phase = .idle
        activeMode = nil
        activeSchedule = nil
        activeDeadline = nil
        aiFastWindowExhausted = false
        wasDilated = false
        pendingFallbackFromHealthy = false
        deadlineMakeupCompleted = false
        isPollInFlight = false
        pendingSync = false
        schedulePollHandler = nil
        timeoutHandler = nil
    }

    private func effectiveSchedule(_ schedule: ResultPollSchedule) -> ResultPollSchedule {
        if schedule.mode == .pendingReviewAi && aiFastWindowExhausted {
            return .pendingReviewSlow
        }
        return schedule
    }

    private func startSchedule(
        _ schedule: ResultPollSchedule,
        isSceneActive: Bool,
        alreadyFreshlyFetched: Bool
    ) async {
        generation &+= 1
        sleepTask?.cancel()
        sleepTask = nil
        pollTask?.cancel()
        pollTask = nil
        cancelRealtimeSubscriptions()
        isPollInFlight = false
        pendingSync = false
        wasDilated = false
        pendingFallbackFromHealthy = false
        deadlineMakeupCompleted = false

        let deadline = schedule.window.map { driver.elapsed() + $0 }
        activeSchedule = schedule
        activeMode = schedule.mode
        activeDeadline = deadline

        var pollImmediately = false
        if let realtimeHub {
            let health = await realtimeHub.health()
            currentHealth = health
            if health.isHealthy {
                if effectiveInterval(schedule.interval, health) > schedule.interval {
                    wasDilated = true
                    pendingFallbackFromHealthy = true
                }
                if !alreadyFreshlyFetched {
                    pollImmediately = true
                }
            }
        } else {
            currentHealth = .idle
        }

        if isSceneActive {
            startRealtimeSubscriptionsIfNeeded()
            beginPolling(schedule: schedule, deadline: deadline, pollImmediately: pollImmediately)
        } else {
            phase = .paused(deadline: deadline ?? .zero)
        }
    }

    private func startRealtimeSubscriptionsIfNeeded() {
        guard let realtimeHub else { return }
        cancelRealtimeSubscriptions()
        subscriptionGeneration &+= 1
        let subGen = subscriptionGeneration
        let key = attemptId

        realtimeTask = Task { [weak self] in
            let stream = await realtimeHub.subscribe(topic: .attempt, key: key)
            if Task.isCancelled { return }
            for await _ in stream {
                guard let self, !Task.isCancelled else { return }
                await self.handleRealtimeSync(subGen: subGen)
            }
        }
        healthTask = Task { [weak self] in
            let stream = await realtimeHub.healthStream()
            if Task.isCancelled { return }
            for await nextHealth in stream {
                guard let self, !Task.isCancelled else { return }
                await self.handleHealthChange(nextHealth, subGen: subGen)
            }
        }
    }

    private func cancelRealtimeSubscriptions() {
        subscriptionGeneration &+= 1
        realtimeTask?.cancel()
        realtimeTask = nil
        healthTask?.cancel()
        healthTask = nil
    }

    private func handleRealtimeSync(subGen: UInt64) {
        guard subGen == subscriptionGeneration, case .polling = phase else { return }
        requestImmediateSync()
    }

    private func handleHealthChange(_ nextHealth: Health, subGen: UInt64) {
        guard subGen == subscriptionGeneration, case .polling = phase else { return }
        currentHealth = nextHealth
        switch nextHealth {
        case .healthy:
            if let activeSchedule, effectiveInterval(activeSchedule.interval, nextHealth) > activeSchedule.interval {
                wasDilated = true
                pendingFallbackFromHealthy = true
            }
        case .unhealthy:
            if pendingFallbackFromHealthy {
                pendingFallbackFromHealthy = false
                requestImmediateSync()
            }
        case .idle, .connecting:
            break
        }
    }

    private func requestImmediateSync() {
        guard case .polling = phase else { return }
        pendingSync = true
        if !isPollInFlight {
            sleepTask?.cancel()
            sleepTask = nil
        }
    }

    private func beginPolling(
        schedule: ResultPollSchedule,
        deadline: Duration?,
        pollImmediately: Bool
    ) {
        generation &+= 1
        let activeGeneration = generation
        sleepTask?.cancel()
        sleepTask = nil
        pollTask?.cancel()
        activeSchedule = schedule
        activeMode = schedule.mode
        activeDeadline = deadline
        if pollImmediately {
            pendingFallbackFromHealthy = false
        }
        phase = .polling(deadline: deadline ?? .zero)

        pollTask = Task { [weak self] in
            await self?.runLoop(
                generation: activeGeneration,
                initialSchedule: schedule,
                initialDeadline: deadline,
                pollImmediately: pollImmediately
            )
        }
    }

    private func runLoop(
        generation activeGeneration: UInt64,
        initialSchedule: ResultPollSchedule,
        initialDeadline: Duration?,
        pollImmediately: Bool
    ) async {
        var currentSchedule = initialSchedule
        var currentDeadline = initialDeadline
        var shouldPollNow = pollImmediately

        while !Task.isCancelled {
            guard activeGeneration == self.generation, case .polling = phase else {
                return
            }

            let now = driver.elapsed()
            if let deadline = currentDeadline, now >= deadline {
                if let fallbackMode = currentSchedule.fallback {
                    if currentSchedule.mode == .pendingReviewAi {
                        aiFastWindowExhausted = true
                    }
                    currentSchedule = ResultPollSchedule.schedule(for: fallbackMode)
                    currentDeadline = currentSchedule.window.map { now + $0 }
                    activeSchedule = currentSchedule
                    activeMode = currentSchedule.mode
                    activeDeadline = currentDeadline
                    wasDilated = false
                    deadlineMakeupCompleted = false
                    phase = .polling(deadline: currentDeadline ?? .zero)
                } else if wasDilated && !deadlineMakeupCompleted {
                    shouldPollNow = true
                } else {
                    transitionToTimedOut()
                    return
                }
            }

            if pendingSync {
                pendingSync = false
                shouldPollNow = true
            }

            if !shouldPollNow {
                let effectiveDelay = effectiveInterval(currentSchedule.interval, currentHealth)
                if currentHealth.isHealthy && effectiveDelay > currentSchedule.interval {
                    wasDilated = true
                    pendingFallbackFromHealthy = true
                }
                let targetWake = driver.elapsed() + effectiveDelay
                let nextWake = currentDeadline.map { min(targetWake, $0) } ?? targetWake
                await interruptibleSleep(untilElapsed: nextWake, generation: activeGeneration)

                guard !Task.isCancelled, activeGeneration == self.generation, case .polling = phase else {
                    return
                }

                if pendingSync {
                    pendingSync = false
                } else if let deadline = currentDeadline, driver.elapsed() >= deadline {
                    if let fallbackMode = currentSchedule.fallback {
                        let hadDilated = wasDilated
                        if currentSchedule.mode == .pendingReviewAi {
                            aiFastWindowExhausted = true
                        }
                        currentSchedule = ResultPollSchedule.schedule(for: fallbackMode)
                        currentDeadline = currentSchedule.window.map { driver.elapsed() + $0 }
                        activeSchedule = currentSchedule
                        activeMode = currentSchedule.mode
                        activeDeadline = currentDeadline
                        wasDilated = false
                        pendingFallbackFromHealthy = false
                        deadlineMakeupCompleted = false
                        phase = .polling(deadline: currentDeadline ?? .zero)
                        if !hadDilated {
                            continue
                        }
                    } else if wasDilated && !deadlineMakeupCompleted {
                        // Fall through to execute the single post-deadline makeup GET.
                    } else {
                        transitionToTimedOut()
                        return
                    }
                }
            }
            shouldPollNow = false

            guard let schedulePollHandler else {
                clearActiveState()
                return
            }

            let pollStartedAt = driver.elapsed()
            let isPostDeadlineMakeup = currentDeadline.map { pollStartedAt >= $0 } ?? false
            isPollInFlight = true
            let rawNextSchedule = await schedulePollHandler()

            guard !Task.isCancelled, activeGeneration == self.generation else {
                return
            }
            isPollInFlight = false

            if isPostDeadlineMakeup {
                deadlineMakeupCompleted = true
            }

            guard let rawNextSchedule else {
                clearActiveState()
                return
            }

            let nextSchedule = effectiveSchedule(rawNextSchedule)
            if nextSchedule.mode != currentSchedule.mode {
                currentSchedule = nextSchedule
                currentDeadline = nextSchedule.window.map { driver.elapsed() + $0 }
                activeSchedule = currentSchedule
                activeMode = currentSchedule.mode
                activeDeadline = currentDeadline
                let nextDilated = currentHealth.isHealthy && effectiveInterval(currentSchedule.interval, currentHealth) > currentSchedule.interval
                wasDilated = nextDilated
                pendingFallbackFromHealthy = nextDilated
                deadlineMakeupCompleted = false
                phase = .polling(deadline: currentDeadline ?? .zero)
            } else if case .polling = phase, let deadline = currentDeadline, driver.elapsed() >= deadline {
                if let fallbackMode = currentSchedule.fallback {
                    if currentSchedule.mode == .pendingReviewAi {
                        aiFastWindowExhausted = true
                    }
                    currentSchedule = ResultPollSchedule.schedule(for: fallbackMode)
                    currentDeadline = currentSchedule.window.map { driver.elapsed() + $0 }
                    activeSchedule = currentSchedule
                    activeMode = currentSchedule.mode
                    activeDeadline = currentDeadline
                    wasDilated = false
                    deadlineMakeupCompleted = false
                    phase = .polling(deadline: currentDeadline ?? .zero)
                } else if wasDilated && !deadlineMakeupCompleted {
                    // A GET started before the deadline does not satisfy the post-deadline makeup debt.
                    shouldPollNow = true
                } else {
                    transitionToTimedOut()
                    return
                }
            }
        }
    }

    private func interruptibleSleep(untilElapsed target: Duration, generation activeGen: UInt64) async {
        guard !Task.isCancelled, activeGen == generation else { return }
        let task = Task<Void, Never> { [driver] in
            _ = try? await driver.sleep(untilElapsed: target)
        }
        sleepTask = task
        await task.value
        if activeGen == generation, sleepTask == task {
            sleepTask = nil
        }
    }

    private func clearActiveState() {
        cancelRealtimeSubscriptions()
        phase = .idle
        activeMode = nil
        activeSchedule = nil
        activeDeadline = nil
        aiFastWindowExhausted = false
        wasDilated = false
        pendingFallbackFromHealthy = false
        deadlineMakeupCompleted = false
        isPollInFlight = false
        pendingSync = false
        pollTask = nil
    }

    private func transitionToTimedOut() {
        generation &+= 1
        sleepTask?.cancel()
        sleepTask = nil
        pollTask?.cancel()
        pollTask = nil
        cancelRealtimeSubscriptions()
        activeMode = nil
        activeSchedule = nil
        activeDeadline = nil
        wasDilated = false
        pendingFallbackFromHealthy = false
        deadlineMakeupCompleted = false
        isPollInFlight = false
        pendingSync = false
        phase = .timedOut
        let handler = timeoutHandler
        if let handler {
            Task {
                await handler()
            }
        }
    }
}
