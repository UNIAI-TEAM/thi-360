import Foundation

struct AutoRetryPolicy: Equatable, Sendable {
    let maxAttempts: Int
    let delays: [TimeInterval]
    let jitter: Double

    static let standard = AutoRetryPolicy(maxAttempts: 3, delays: [2, 4, 8], jitter: 0.2)

    static func isRetryable(abortReason: String?) -> Bool {
        abortReason == "GENERATION_BUSY"
    }

    /// `attempt` is 1-based; `unitJitter` in [-1, 1] scales the ±`jitter` share of the base delay.
    func delay(forAttempt attempt: Int, unitJitter: Double) -> TimeInterval {
        let base = delays[min(max(attempt, 1), delays.count) - 1]
        return base * (1 + jitter * min(1, max(-1, unitJitter)))
    }
}

/// Counts automatic restarts since the student last pressed start or retry, across every attempt id the chain produces.
@MainActor
final class AutoRetryChain {
    let policy = AutoRetryPolicy.standard
    private(set) var used = 0
    private var delayTask: Task<Void, Never>?

    var isDelaying: Bool {
        delayTask != nil
    }

    /// Starts the delay before the next automatic restart; `false` means the failure must be shown (not busy, or chain exhausted).
    func scheduleRestart(
        after abortReason: String?,
        clock: any PrepareClock,
        restart: @escaping @MainActor () -> Void
    ) -> Bool {
        guard AutoRetryPolicy.isRetryable(abortReason: abortReason), used < policy.maxAttempts else { return false }
        used += 1
        let delay = policy.delay(forAttempt: used, unitJitter: Double.random(in: -1...1))
        delayTask = Task { [weak self] in
            do {
                try await clock.sleep(seconds: delay)
            } catch {
                return
            }
            guard let self, !Task.isCancelled else { return }
            self.delayTask = nil
            restart()
        }
        return true
    }

    func cancel() {
        delayTask?.cancel()
        delayTask = nil
    }
}

/// Carries a live chain from the waiting screen of an aborted attempt to the waiting screen of the attempt that replaced it,
/// because the player tears its waiting view down while it loads the new attempt.
@MainActor
final class AutoRetryChainHandoff {
    static let shared = AutoRetryChainHandoff()

    private var pending: [String: AutoRetryChain] = [:]

    private init() {}

    func hand(_ chain: AutoRetryChain, to attemptId: String) {
        pending[attemptId] = chain
    }

    func claim(attemptId: String) -> AutoRetryChain? {
        pending.removeValue(forKey: attemptId)
    }
}
