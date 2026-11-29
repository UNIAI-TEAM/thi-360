import Foundation
import XCTest
@testable import Thi360

/// Start/poll double: every start opens a fresh attempt id (`att-1`, `att-2`, …) whose open state and later poll state come from the script.
final class ScriptedStartAPI: PrepareAPIClientProtocol, @unchecked Sendable {
    enum StartReply {
        case opened(AttemptOpenState)
        case failure(MobileApiError)
    }

    struct StartCall: Equatable {
        let entitlementId: String
        let idempotencyKey: String
    }

    private let lock = NSLock()
    private let prepareResponse: AttemptPrepareResponse?
    private var startReplies: [StartReply]
    private let defaultStartReply: StartReply
    private let pollState: @Sendable (String) -> AttemptOpenState
    private var calls: [StartCall] = []
    private var openedIds: [String] = []

    init(
        prepareResponse: AttemptPrepareResponse? = nil,
        startReplies: [StartReply] = [],
        defaultStartReply: StartReply = .opened(.aborted(abortReason: "GENERATION_BUSY")),
        pollState: @escaping @Sendable (String) -> AttemptOpenState = { _ in .starting }
    ) {
        self.prepareResponse = prepareResponse
        self.startReplies = startReplies
        self.defaultStartReply = defaultStartReply
        self.pollState = pollState
    }

    var startCalls: [StartCall] {
        lock.withLock { calls }
    }

    var startCount: Int {
        lock.withLock { calls.count }
    }

    var openedAttemptIds: [String] {
        lock.withLock { openedIds }
    }

    func prepare(entitlementId: String) async throws -> AttemptPrepareResponse {
        guard let prepareResponse else {
            throw MobileApiError.network(.notConnectedToInternet)
        }
        return prepareResponse
    }

    func startAttempt(
        entitlementId: String,
        preChoice: PreparePreChoiceInput?,
        idempotencyKey: String
    ) async throws -> StartAttemptResult {
        let (index, reply) = lock.withLock { () -> (Int, StartReply) in
            calls.append(StartCall(entitlementId: entitlementId, idempotencyKey: idempotencyKey))
            let reply = startReplies.isEmpty ? defaultStartReply : startReplies.removeFirst()
            return (calls.count, reply)
        }
        switch reply {
        case let .opened(state):
            let attemptId = "att-\(index)"
            lock.withLock { openedIds.append(attemptId) }
            return StartAttemptResult(attemptId: attemptId, state: state, resumed: false, retryable: false)
        case let .failure(error):
            throw error
        }
    }

    func getAttemptState(attemptId: String) async throws -> AttemptPollResult {
        AttemptPollResult(attemptId: attemptId, state: pollState(attemptId))
    }
}

@MainActor
enum AutoRetryTestKit {
    static let busy = "GENERATION_BUSY"

    static let playerContext = StartContext(
        entitlementId: "ent-auto",
        preChoice: nil,
        examTitle: "Đề tự thử lại",
        examKindLabel: "HSA",
        firstPartName: nil,
        firstPartMinutes: nil,
        timing: "SHARED"
    )

    static func makePrepareViewModel(
        api: ScriptedStartAPI,
        clock: VirtualPrepareClock
    ) -> PrepareViewModel {
        PrepareViewModel(
            entitlementId: "ent-auto",
            api: api,
            clock: clock
        )
    }

    static func preparedResponse() throws -> AttemptPrepareResponse {
        try PrepareTestFixtures.loadPrepareResponse(variant: "shared")
    }

    /// Mirrors the player: each `onRestarted` mounts a fresh controller for the new attempt, seeded from the restart outcome.
    @MainActor
    final class PlayerWaitingHarness {
        let api: ScriptedStartAPI
        let clock: VirtualPrepareClock
        private(set) var controllers: [AttemptWaitingController] = []
        private(set) var restartedIds: [String] = []
        var isForeground = true
        /// Runs on each freshly mounted controller before `startIfNeeded`, like the view applying the current scene phase.
        var beforeStart: ((AttemptWaitingController) -> Void)?

        init(api: ScriptedStartAPI, clock: VirtualPrepareClock) {
            self.api = api
            self.clock = clock
        }

        var current: AttemptWaitingController {
            controllers[controllers.count - 1]
        }

        @discardableResult
        func mount(attemptId: String, initialPhase: WaitingPhase) -> AttemptWaitingController {
            let controller = AttemptWaitingController(
                attemptId: attemptId,
                context: AutoRetryTestKit.playerContext,
                origin: .player,
                initialPhase: initialPhase,
                api: api,
                startContextStore: StartContextStore(storeResolver: { nil }),
                clock: clock,
                onReady: { _ in },
                onRestarted: { [weak self] newId in self?.remount(newId) },
                onOpenPrepare: { _ in },
                onMyExams: {}
            )
            controllers.last?.stop()
            controllers.append(controller)
            beforeStart?(controller)
            controller.startIfNeeded(isForeground: isForeground)
            return controller
        }

        private func remount(_ newId: String) {
            restartedIds.append(newId)
            guard let outcome = current.lastRestartedOutcome, outcome.attemptId == newId else { return }
            let phase: WaitingPhase
            switch outcome.state {
            case let .aborted(reason):
                phase = .failed(abortReason: reason)
            case .starting, .inProgress, .closed:
                phase = .polling(elapsed: 0)
            }
            mount(attemptId: newId, initialPhase: phase)
        }

        func stopAll() {
            controllers.forEach { $0.stop() }
        }
    }

    /// True while the waiting content (not the failure screen) is on screen. `default` keeps this compiling on base_sha for red-first runs.
    static func showsWaiting(_ phase: WaitingPhase?) -> Bool {
        switch phase {
        case nil, .failed?, .retrying?, .retryRefused?:
            return false
        default:
            return true
        }
    }

    static func waitForStarts(_ api: ScriptedStartAPI, count: Int, clock: VirtualPrepareClock) async -> Bool {
        await eventually(clock) { api.startCount >= count }
    }

    /// Lets main-actor tasks run without advancing virtual time until `condition` holds.
    static func eventually(_ clock: VirtualPrepareClock, _ condition: @MainActor () -> Bool) async -> Bool {
        for _ in 0..<50 {
            if condition() { return true }
            await clock.settleAsync()
        }
        return condition()
    }
}
