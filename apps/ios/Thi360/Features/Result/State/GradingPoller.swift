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
        case .gradingError:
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

    private(set) var phase: PollPhase = .idle
    private(set) var activeMode: ResultPollMode?
    private var activeSchedule: ResultPollSchedule?
    private var activeDeadline: Duration?
    private var aiFastWindowExhausted: Bool = false
    private var pollTask: Task<Void, Never>?
    private var schedulePollHandler: (@Sendable () async -> ResultPollSchedule?)?
    private var timeoutHandler: (@Sendable () async -> Void)?
    private var generation: UInt64 = 0

    init(
        clock: any Clock<Duration> = ContinuousClock(),
        interval: Duration = GradingPoller.defaultInterval,
        window: Duration = GradingPoller.defaultWindow
    ) {
        self.driver = Self.makeDriver(clock)
        self.interval = interval
        self.window = window
    }

    private static func makeDriver<C: Clock>(_ clock: C) -> any GradingClockDriver where C.Duration == Duration {
        TypedGradingClockDriver(clock)
    }

    private var defaultGradingSchedule: ResultPollSchedule {
        ResultPollSchedule(mode: .grading, interval: interval, window: window, fallback: nil)
    }

    func startIfNeeded(
        isSceneActive: Bool,
        onPoll: @escaping @Sendable () async -> Bool,
        onTimeout: @escaping @Sendable () async -> Void
    ) {
        let schedule = defaultGradingSchedule
        self.schedulePollHandler = {
            await onPoll() ? schedule : nil
        }
        self.timeoutHandler = onTimeout

        switch phase {
        case .polling, .paused, .timedOut:
            return
        case .idle:
            startSchedule(schedule, isSceneActive: isSceneActive)
        }
    }

    func startOrUpdate(
        schedule: ResultPollSchedule,
        isSceneActive: Bool,
        onPoll: @escaping @Sendable () async -> ResultPollSchedule?,
        onTimeout: @escaping @Sendable () async -> Void
    ) {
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
            startSchedule(resolved, isSceneActive: isSceneActive)
        case .timedOut:
            if resolved.mode == .grading {
                return
            }
            startSchedule(resolved, isSceneActive: isSceneActive)
        case .idle:
            startSchedule(resolved, isSceneActive: isSceneActive)
        }
    }

    func setSceneActive(_ isActive: Bool) {
        if !isActive {
            guard case let .polling(deadline) = phase else { return }
            generation &+= 1
            pollTask?.cancel()
            pollTask = nil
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
                beginPolling(schedule: fallbackSchedule, deadline: nextDeadline, pollImmediately: true)
                return
            }
            transitionToTimedOut()
            return
        }
        beginPolling(schedule: schedule, deadline: activeDeadline, pollImmediately: true)
    }

    func restartWindowAfterReload(
        isSceneActive: Bool,
        onPoll: @escaping @Sendable () async -> Bool,
        onTimeout: @escaping @Sendable () async -> Void
    ) {
        let schedule = defaultGradingSchedule
        self.schedulePollHandler = {
            await onPoll() ? schedule : nil
        }
        self.timeoutHandler = onTimeout
        startSchedule(schedule, isSceneActive: isSceneActive)
    }

    func stop() {
        generation &+= 1
        pollTask?.cancel()
        pollTask = nil
        phase = .idle
        activeMode = nil
        activeSchedule = nil
        activeDeadline = nil
        aiFastWindowExhausted = false
        schedulePollHandler = nil
        timeoutHandler = nil
    }

    private func effectiveSchedule(_ schedule: ResultPollSchedule) -> ResultPollSchedule {
        if schedule.mode == .pendingReviewAi && aiFastWindowExhausted {
            return .pendingReviewSlow
        }
        return schedule
    }

    private func startSchedule(_ schedule: ResultPollSchedule, isSceneActive: Bool) {
        generation &+= 1
        pollTask?.cancel()
        pollTask = nil
        let deadline = schedule.window.map { driver.elapsed() + $0 }
        activeSchedule = schedule
        activeMode = schedule.mode
        activeDeadline = deadline
        if isSceneActive {
            beginPolling(schedule: schedule, deadline: deadline, pollImmediately: false)
        } else {
            phase = .paused(deadline: deadline ?? .zero)
        }
    }

    private func beginPolling(
        schedule: ResultPollSchedule,
        deadline: Duration?,
        pollImmediately: Bool
    ) {
        generation &+= 1
        let activeGeneration = generation
        pollTask?.cancel()
        activeSchedule = schedule
        activeMode = schedule.mode
        activeDeadline = deadline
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
                    phase = .polling(deadline: currentDeadline ?? .zero)
                } else {
                    transitionToTimedOut()
                    return
                }
            }

            if !shouldPollNow {
                let targetWake = driver.elapsed() + currentSchedule.interval
                let nextWake = currentDeadline.map { min(targetWake, $0) } ?? targetWake
                do {
                    try await driver.sleep(untilElapsed: nextWake)
                } catch {
                    return
                }

                guard !Task.isCancelled, activeGeneration == self.generation, case .polling = phase else {
                    return
                }

                if let deadline = currentDeadline, driver.elapsed() >= deadline {
                    if let fallbackMode = currentSchedule.fallback {
                        if currentSchedule.mode == .pendingReviewAi {
                            aiFastWindowExhausted = true
                        }
                        currentSchedule = ResultPollSchedule.schedule(for: fallbackMode)
                        currentDeadline = currentSchedule.window.map { driver.elapsed() + $0 }
                        activeSchedule = currentSchedule
                        activeMode = currentSchedule.mode
                        activeDeadline = currentDeadline
                        phase = .polling(deadline: currentDeadline ?? .zero)
                        continue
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
            let rawNextSchedule = await schedulePollHandler()

            guard !Task.isCancelled, activeGeneration == self.generation else {
                return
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
                    phase = .polling(deadline: currentDeadline ?? .zero)
                } else {
                    transitionToTimedOut()
                    return
                }
            }
        }
    }

    private func clearActiveState() {
        phase = .idle
        activeMode = nil
        activeSchedule = nil
        activeDeadline = nil
        aiFastWindowExhausted = false
        pollTask = nil
    }

    private func transitionToTimedOut() {
        generation &+= 1
        pollTask?.cancel()
        pollTask = nil
        activeMode = nil
        activeSchedule = nil
        activeDeadline = nil
        phase = .timedOut
        let handler = timeoutHandler
        if let handler {
            Task {
                await handler()
            }
        }
    }
}
