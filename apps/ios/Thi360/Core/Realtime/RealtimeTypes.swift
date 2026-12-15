import Foundation

enum RealtimeTopic: String, CaseIterable, Hashable, Sendable {
    case attempt = "attempt"
    case practiceCommentary = "practice.commentary"
    case learnerBell = "learner.bell"
    case supportThread = "support.thread"
    case supportUpload = "support.upload"
    case orderStatus = "order.status"
}

enum UnhealthyReason: Equatable, Sendable {
    case error
    case eof
    case closed
    case silent
    case readyTimeout
    case evicted
    case forbidden
}

enum Health: Equatable, Sendable {
    case idle
    case connecting
    case healthy(lastFrameAt: Duration)
    case unhealthy(UnhealthyReason)

    var isHealthy: Bool {
        if case .healthy = self {
            return true
        }
        return false
    }
}

enum SyncReason: Equatable, Hashable, Sendable {
    case signal
    case ready
    case resync
    case foreground
    case push
}

struct SseFrame: Equatable, Sendable {
    let event: String
    let key: String?

    init(event: String, key: String? = nil) {
        self.event = event
        self.key = key
    }
}

func effectiveInterval(_ base: Duration, _ health: Health) -> Duration {
    guard health.isHealthy else { return base }
    let floor: Duration = .seconds(60)
    return base < floor ? floor : base
}

func effectiveIntervalSeconds(_ base: TimeInterval, _ health: Health) -> TimeInterval {
    guard health.isHealthy else { return base }
    return max(base, 60.0)
}

protocol RealtimeClock: Sendable {
    var now: Duration { get }
    func sleep(for duration: Duration) async throws
    func sleep(until target: Duration) async throws
}

struct SystemRealtimeClock: RealtimeClock {
    private let clock = ContinuousClock()
    private let origin: ContinuousClock.Instant

    init() {
        self.origin = ContinuousClock().now
    }

    var now: Duration {
        origin.duration(to: clock.now)
    }

    func sleep(for duration: Duration) async throws {
        guard duration > .zero else { return }
        try await clock.sleep(for: duration)
    }

    func sleep(until target: Duration) async throws {
        try await clock.sleep(until: origin.advanced(by: target), tolerance: nil)
    }
}

struct RealtimeSessionContext: Equatable, Sendable {
    let accountId: String
    let principal: String
    let epoch: UInt64
}

enum RealtimeStreamOpenResult: Sendable {
    case open(
        principal: String?,
        frames: AsyncThrowingStream<SseFrame, Error>,
        close: @Sendable () -> Void
    )
    case rejected(statusCode: Int, code: String?)
    case mismatch
}

typealias RealtimeStreamOpener = @Sendable (RealtimeSessionContext) async throws -> RealtimeStreamOpenResult
