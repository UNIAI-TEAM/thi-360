import Foundation
import XCTest
@testable import Thi360

@MainActor
final class WaitingAutoRetryLifecycleTests: XCTestCase {
    func testPrepareBackgroundDuringDelayStopsChainAndReturnShowsFailureWithRetry() async throws {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI(prepareResponse: try AutoRetryTestKit.preparedResponse())
        let vm = AutoRetryTestKit.makePrepareViewModel(api: api, clock: clock)
        defer { vm.clear() }
        vm.setSceneActive(true)
        await vm.loadIfNeeded()
        await vm.startAttemptAndWait()
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(vm.state.waiting))

        await clock.advance(by: 1)
        vm.setSceneActive(false)
        await clock.advance(by: 60, step: 0.5)
        XCTAssertEqual(api.startCount, 1, "No start while in background")

        vm.setSceneActive(true)
        await clock.advance(by: 60, step: 0.5)
        XCTAssertEqual(api.startCount, 1, "Returning does not resume the chain")
        XCTAssertEqual(vm.state.waiting, .failed(abortReason: AutoRetryTestKit.busy))

        vm.retryFromWaiting()
        let started = await AutoRetryTestKit.waitForStarts(api, count: 2, clock: clock)
        XCTAssertTrue(started, "Failure screen offers the retry button")
    }

    func testPrepareBackgroundWhilePollingRestartedAttemptEndsChain() async throws {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI(
            prepareResponse: try AutoRetryTestKit.preparedResponse(),
            startReplies: [.opened(.aborted(abortReason: AutoRetryTestKit.busy)), .opened(.starting)],
            pollState: { _ in .aborted(abortReason: AutoRetryTestKit.busy) }
        )
        let vm = AutoRetryTestKit.makePrepareViewModel(api: api, clock: clock)
        defer { vm.clear() }
        vm.setSceneActive(true)
        await vm.loadIfNeeded()
        await vm.startAttemptAndWait()
        await clock.advance(by: 2.5)
        let started = await AutoRetryTestKit.waitForStarts(api, count: 2, clock: clock)
        XCTAssertTrue(started)
        _ = await AutoRetryTestKit.eventually(clock) { vm.state.waitingAttemptId == "att-2" }
        XCTAssertEqual(vm.state.waiting, .polling(elapsed: 0))

        vm.setSceneActive(false)
        vm.setSceneActive(true)
        await clock.advance(by: 30, step: 0.5)
        XCTAssertEqual(vm.state.waiting, .failed(abortReason: AutoRetryTestKit.busy))
        XCTAssertEqual(api.startCount, 2)
    }

    func testPlayerBackgroundDuringDelayStopsChainAndReturnShowsFailure() async {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI()
        let harness = AutoRetryTestKit.PlayerWaitingHarness(api: api, clock: clock)
        defer { harness.stopAll() }

        harness.mount(attemptId: "att-0", initialPhase: .failed(abortReason: AutoRetryTestKit.busy)).retry()
        _ = await AutoRetryTestKit.waitForStarts(api, count: 1, clock: clock)
        _ = await AutoRetryTestKit.eventually(clock) { !harness.restartedIds.isEmpty }
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(harness.current.phase))

        harness.current.setForeground(false)
        await clock.advance(by: 60, step: 0.5)
        XCTAssertEqual(api.startCount, 1)

        harness.current.setForeground(true)
        await clock.advance(by: 60, step: 0.5)
        XCTAssertEqual(api.startCount, 1)
        XCTAssertEqual(harness.current.phase, .failed(abortReason: AutoRetryTestKit.busy))

        harness.current.retry()
        let started = await AutoRetryTestKit.waitForStarts(api, count: 2, clock: clock)
        XCTAssertTrue(started)
    }

    func testPlayerRemountedWhileInBackgroundDoesNotContinueChain() async {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI()
        let harness = AutoRetryTestKit.PlayerWaitingHarness(api: api, clock: clock)
        defer { harness.stopAll() }

        harness.mount(attemptId: "att-0", initialPhase: .failed(abortReason: AutoRetryTestKit.busy))
        harness.isForeground = false
        harness.current.retry()
        _ = await AutoRetryTestKit.waitForStarts(api, count: 1, clock: clock)
        _ = await AutoRetryTestKit.eventually(clock) { !harness.restartedIds.isEmpty }
        XCTAssertEqual(harness.current.attemptId, "att-1")
        XCTAssertEqual(harness.current.phase, .failed(abortReason: AutoRetryTestKit.busy))
        await clock.advance(by: 60, step: 0.5)
        XCTAssertEqual(api.startCount, 1)
    }
}
