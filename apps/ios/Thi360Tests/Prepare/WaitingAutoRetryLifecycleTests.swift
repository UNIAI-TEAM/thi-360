import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class WaitingAutoRetryLifecycleTests: XCTestCase {
    private func startedViewModel(_ api: ScriptedStartAPI, _ clock: VirtualPrepareClock) async -> PrepareViewModel {
        let vm = AutoRetryTestKit.makePrepareViewModel(api: api, clock: clock)
        vm.setScenePhase(.active)
        await vm.loadIfNeeded()
        await vm.startAttemptAndWait()
        return vm
    }

    private func startedPlayerChain(_ harness: AutoRetryTestKit.PlayerWaitingHarness) async {
        harness.mount(attemptId: "att-0", initialPhase: .failed(abortReason: AutoRetryTestKit.busy)).retry()
        _ = await AutoRetryTestKit.waitForStarts(harness.api, count: 1, clock: harness.clock)
        _ = await AutoRetryTestKit.eventually(harness.clock) { !harness.restartedIds.isEmpty }
    }

    func testPrepareBackgroundDuringDelayStopsChainAndReturnShowsFailureWithRetry() async throws {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI(prepareResponse: try AutoRetryTestKit.preparedResponse())
        let vm = await startedViewModel(api, clock)
        defer { vm.clear() }
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(vm.state.waiting))

        await clock.advance(by: 1)
        vm.setScenePhase(.inactive)
        vm.setScenePhase(.background)
        await clock.advance(by: 60, step: 0.5)
        XCTAssertEqual(api.startCount, 1, "No start while in background")

        vm.setScenePhase(.inactive)
        vm.setScenePhase(.active)
        await clock.advance(by: 60, step: 0.5)
        XCTAssertEqual(api.startCount, 1, "Returning does not resume the chain")
        XCTAssertEqual(vm.state.waiting, .failed(abortReason: AutoRetryTestKit.busy))

        vm.retryFromWaiting()
        let started = await AutoRetryTestKit.waitForStarts(api, count: 2, clock: clock)
        XCTAssertTrue(started, "Failure screen offers the retry button")
    }

    func testPrepareInactiveSceneDuringDelayKeepsChainAndRestartStillFires() async throws {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI(prepareResponse: try AutoRetryTestKit.preparedResponse())
        let vm = await startedViewModel(api, clock)
        defer { vm.clear() }

        await clock.advance(by: 1)
        vm.setScenePhase(.inactive)
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(vm.state.waiting), "Control Center or a system alert does not show the failure screen")
        vm.setScenePhase(.active)
        await clock.advance(by: 2, step: 0.25)
        let started = await AutoRetryTestKit.waitForStarts(api, count: 2, clock: clock)
        XCTAssertTrue(started, "The pending restart still fires after a brief inactive phase")

        vm.setScenePhase(.inactive)
        await clock.advance(by: 30, step: 0.25)
        XCTAssertEqual(api.startCount, 4, "The chain keeps running while the scene is only inactive")
        XCTAssertEqual(vm.state.waiting, .failed(abortReason: AutoRetryTestKit.busy))
    }

    func testPrepareBackgroundWhilePollingRestartedAttemptEndsChain() async throws {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI(
            prepareResponse: try AutoRetryTestKit.preparedResponse(),
            startReplies: [.opened(.aborted(abortReason: AutoRetryTestKit.busy)), .opened(.starting)],
            pollState: { _ in .aborted(abortReason: AutoRetryTestKit.busy) }
        )
        let vm = await startedViewModel(api, clock)
        defer { vm.clear() }
        await clock.advance(by: 2.5)
        let started = await AutoRetryTestKit.waitForStarts(api, count: 2, clock: clock)
        XCTAssertTrue(started)
        _ = await AutoRetryTestKit.eventually(clock) { vm.state.waitingAttemptId == "att-2" }
        XCTAssertEqual(vm.state.waiting, .polling(elapsed: 0))

        vm.setScenePhase(.background)
        vm.setScenePhase(.active)
        await clock.advance(by: 30, step: 0.5)
        XCTAssertEqual(vm.state.waiting, .failed(abortReason: AutoRetryTestKit.busy))
        XCTAssertEqual(api.startCount, 2)
    }

    func testPlayerBackgroundDuringDelayStopsChainAndReturnShowsFailure() async {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI()
        let harness = AutoRetryTestKit.PlayerWaitingHarness(api: api, clock: clock)
        defer { harness.stopAll() }

        await startedPlayerChain(harness)
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(harness.current.phase))

        harness.current.setScenePhase(.background)
        await clock.advance(by: 60, step: 0.5)
        XCTAssertEqual(api.startCount, 1)

        harness.current.setScenePhase(.active)
        await clock.advance(by: 60, step: 0.5)
        XCTAssertEqual(api.startCount, 1)
        XCTAssertEqual(harness.current.phase, .failed(abortReason: AutoRetryTestKit.busy))

        harness.current.retry()
        let started = await AutoRetryTestKit.waitForStarts(api, count: 2, clock: clock)
        XCTAssertTrue(started)
    }

    func testPlayerInactiveSceneDuringDelayKeepsChainAndRestartStillFires() async {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI()
        let harness = AutoRetryTestKit.PlayerWaitingHarness(api: api, clock: clock)
        defer { harness.stopAll() }

        await startedPlayerChain(harness)
        harness.current.setScenePhase(.inactive)
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(harness.current.phase))
        await clock.advance(by: 2.5, step: 0.25)
        let started = await AutoRetryTestKit.waitForStarts(api, count: 2, clock: clock)
        XCTAssertTrue(started, "An inactive scene does not stop the pending restart")
        _ = await AutoRetryTestKit.eventually(clock) { harness.current.attemptId == "att-2" }
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(harness.current.phase))
    }

    func testPlayerRemountedWhileInBackgroundDoesNotContinueChain() async {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI()
        let harness = AutoRetryTestKit.PlayerWaitingHarness(api: api, clock: clock)
        defer { harness.stopAll() }

        harness.mount(attemptId: "att-0", initialPhase: .failed(abortReason: AutoRetryTestKit.busy))
        harness.isForeground = false
        harness.beforeStart = { $0.setScenePhase(.background) }
        harness.current.retry()
        _ = await AutoRetryTestKit.waitForStarts(api, count: 1, clock: clock)
        _ = await AutoRetryTestKit.eventually(clock) { !harness.restartedIds.isEmpty }
        XCTAssertEqual(harness.current.attemptId, "att-1")
        XCTAssertEqual(harness.current.phase, .failed(abortReason: AutoRetryTestKit.busy))
        await clock.advance(by: 60, step: 0.5)
        XCTAssertEqual(api.startCount, 1)
    }

    func testOnlyRestartsThatStillWaitHandTheChainToTheReplacement() async {
        for (opened, expectsHandoff) in [(AttemptOpenState.inProgress, false), (.closed, false), (.starting, true)] {
            let clock = VirtualPrepareClock()
            let api = ScriptedStartAPI(startReplies: [.opened(opened)])
            let controller = AttemptWaitingController(
                attemptId: "att-0",
                context: AutoRetryTestKit.playerContext,
                origin: .player,
                initialPhase: .failed(abortReason: AutoRetryTestKit.busy),
                api: api,
                startContextStore: StartContextStore(storeResolver: { nil }),
                clock: clock,
                onReady: { _ in },
                onRestarted: { _ in },
                onOpenPrepare: { _ in },
                onMyExams: {}
            )
            controller.startIfNeeded(isForeground: true)
            controller.retry()
            _ = await AutoRetryTestKit.eventually(clock) { controller.lastRestartedOutcome != nil }
            XCTAssertEqual(controller.lastRestartedOutcome?.attemptId, "att-1")
            let handedOff = AutoRetryChainHandoff.shared.claim(attemptId: "att-1") != nil
            XCTAssertEqual(handedOff, expectsHandoff, "\(opened): no waiting screen will claim a chain for an attempt that already opened or closed")
            controller.stop()
        }
    }

    func testHandedOffChainExpiresWhenReplacementIsNotMountedInTime() {
        var now = ContinuousClock.now
        let handoff = AutoRetryChainHandoff(now: { now })

        handoff.hand(AutoRetryChain(), to: "att-fresh")
        now += .seconds(5)
        XCTAssertNotNil(handoff.claim(attemptId: "att-fresh"), "The replacement waiting screen claims the chain while it reloads")
        XCTAssertNil(handoff.claim(attemptId: "att-fresh"), "A chain is claimed once")

        handoff.hand(AutoRetryChain(), to: "att-left")
        now += AutoRetryChainHandoff.claimWindow + .seconds(1)
        XCTAssertNil(handoff.claim(attemptId: "att-left"), "Reopening the attempt later from My Exams starts no chain")
    }

    func testGoingToBackgroundDuringReplacementReloadDropsHandedOffChain() {
        let center = NotificationCenter()
        let handoff = AutoRetryChainHandoff(notificationCenter: center)

        handoff.hand(AutoRetryChain(), to: "att-reloading")
        center.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
        XCTAssertNil(handoff.claim(attemptId: "att-reloading"), "Returning from the background shows the failure screen instead of resuming the chain")

        handoff.hand(AutoRetryChain(), to: "att-after")
        XCTAssertNotNil(handoff.claim(attemptId: "att-after"), "Chains handed off after the return work as before")
    }
}
