import Foundation
import XCTest
@testable import Thi360

@MainActor
final class WaitingAutoRetryTests: XCTestCase {
    private func startChain(_ harness: AutoRetryTestKit.PlayerWaitingHarness) async {
        harness.mount(attemptId: "att-0", initialPhase: .failed(abortReason: AutoRetryTestKit.busy)).retry()
        _ = await AutoRetryTestKit.waitForStarts(harness.api, count: 1, clock: harness.clock)
        _ = await AutoRetryTestKit.eventually(harness.clock) { !harness.restartedIds.isEmpty }
    }

    func testWaitingScreenDuringAutoRetryShowsPreparingContentNotFailure() async throws {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI(prepareResponse: try AutoRetryTestKit.preparedResponse())
        let vm = AutoRetryTestKit.makePrepareViewModel(api: api, clock: clock)
        defer { vm.clear() }
        await vm.loadIfNeeded()
        await vm.startAttemptAndWait()
        let phase = try XCTUnwrap(vm.state.waiting)

        let rendered = AttemptWaitingView(
            attemptId: try XCTUnwrap(vm.state.waitingAttemptId),
            examTitle: "Đề tự thử lại",
            context: AutoRetryTestKit.playerContext,
            origin: .prepare,
            onReady: { _ in },
            onRestarted: { _ in },
            onOpenPrepare: { _ in },
            onMyExams: {},
            controlledPhase: phase,
            controlledAbortReason: vm.state.waitingAbortReason,
            locale: .vi
        ).rendered
        XCTAssertEqual(rendered.pollingTitle, "Đang chuẩn bị đề")
        XCTAssertNil(rendered.failedHeading, "No failure screen while the chain waits")
        XCTAssertNil(rendered.failedReason)
        XCTAssertNil(rendered.retryTitle)
        XCTAssertNil(rendered.busyTitle)
        XCTAssertNil(rendered.retryError)
    }

    func testPlayerWaitingRestartsAfterPolledBusyAbortWithoutShowingFailure() async {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI(
            defaultStartReply: .opened(.starting),
            pollState: { _ in .aborted(abortReason: AutoRetryTestKit.busy) }
        )
        let harness = AutoRetryTestKit.PlayerWaitingHarness(api: api, clock: clock)
        defer { harness.stopAll() }

        await startChain(harness)
        XCTAssertEqual(harness.current.attemptId, "att-1")
        XCTAssertEqual(harness.current.phase, .polling(elapsed: 0))

        await clock.advance(by: 1)
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(harness.current.phase))

        await clock.advance(by: 1.5)
        XCTAssertEqual(api.startCount, 1, "No restart before the minimum 1.6s delay")
        await clock.advance(by: 1.0)
        let restarted = await AutoRetryTestKit.waitForStarts(api, count: 2, clock: clock)
        XCTAssertTrue(restarted)
        _ = await AutoRetryTestKit.eventually(clock) { harness.current.attemptId == "att-2" }
        XCTAssertEqual(harness.current.attemptId, "att-2")
    }

    func testPlayerFailureAfterThirdBusyAndRetryButtonOpensNewChain() async {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI()
        let harness = AutoRetryTestKit.PlayerWaitingHarness(api: api, clock: clock)
        defer { harness.stopAll() }

        await startChain(harness)
        await clock.advance(by: 30, step: 0.25)
        XCTAssertEqual(api.startCount, 4)
        XCTAssertEqual(harness.current.phase, .failed(abortReason: AutoRetryTestKit.busy))

        harness.current.retry()
        let started = await AutoRetryTestKit.waitForStarts(api, count: 5, clock: clock)
        XCTAssertTrue(started)
        _ = await AutoRetryTestKit.eventually(clock) { harness.current.attemptId == "att-5" }
        XCTAssertEqual(harness.current.attemptId, "att-5")
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(harness.current.phase))
    }

    func testPlayerOtherAbortReasonsDoNotAutoRetry() async {
        for reason in ["GENERATION_TIMEOUT", "GENERATION_FAILED", "STALE_STARTING", "AUDIO_ASSET_MISSING"] {
            let clock = VirtualPrepareClock()
            let api = ScriptedStartAPI(defaultStartReply: .opened(.aborted(abortReason: reason)))
            let harness = AutoRetryTestKit.PlayerWaitingHarness(api: api, clock: clock)
            await startChain(harness)
            XCTAssertEqual(harness.current.phase, .failed(abortReason: reason))
            await clock.advance(by: 30, step: 0.5)
            XCTAssertEqual(api.startCount, 1, reason)
            harness.stopAll()
        }
    }

    func testPlayerStartErrorInsideChainStopsChain() async {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI(startReplies: [
            .opened(.aborted(abortReason: AutoRetryTestKit.busy)),
            .failure(.network(.notConnectedToInternet))
        ])
        let harness = AutoRetryTestKit.PlayerWaitingHarness(api: api, clock: clock)
        defer { harness.stopAll() }

        await startChain(harness)
        await clock.advance(by: 2.5, step: 0.5)
        let started = await AutoRetryTestKit.waitForStarts(api, count: 2, clock: clock)
        XCTAssertTrue(started)
        _ = await AutoRetryTestKit.eventually(clock) { harness.current.phase == .retryRefused(.generic) }
        XCTAssertEqual(harness.current.phase, .retryRefused(.generic))
        await clock.advance(by: 60, step: 1)
        XCTAssertEqual(api.startCount, 2)
    }

    func testLeavingPlayerWaitingStopsPendingRestart() async {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI()
        let harness = AutoRetryTestKit.PlayerWaitingHarness(api: api, clock: clock)

        await startChain(harness)
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(harness.current.phase))
        harness.current.handleBack {}
        await clock.advance(by: 60, step: 0.5)
        XCTAssertEqual(api.startCount, 1)
        XCTAssertEqual(clock.activeSleeperCount, 0)
    }
}
