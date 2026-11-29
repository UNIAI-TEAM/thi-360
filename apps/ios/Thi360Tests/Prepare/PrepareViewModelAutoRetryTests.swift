import Foundation
import XCTest
@testable import Thi360

@MainActor
final class PrepareViewModelAutoRetryTests: XCTestCase {
    private func makeStartedViewModel(
        api: ScriptedStartAPI,
        clock: VirtualPrepareClock
    ) async -> PrepareViewModel {
        let vm = AutoRetryTestKit.makePrepareViewModel(api: api, clock: clock)
        await vm.loadIfNeeded()
        await vm.startAttemptAndWait()
        return vm
    }

    func testBusyAbortRestartsAfterTwoFourEightSecondsWithJitterWhileWaitingScreenStays() async throws {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI(prepareResponse: try AutoRetryTestKit.preparedResponse())
        let vm = await makeStartedViewModel(api: api, clock: clock)
        defer { vm.clear() }

        XCTAssertEqual(api.startCount, 1)
        XCTAssertEqual(vm.state.waitingAttemptId, "att-1")
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(vm.state.waiting), "Waiting screen stays up instead of the failure screen")

        var fireAt: TimeInterval = 0
        for (index, base) in [2.0, 4.0, 8.0].enumerated() {
            let startsBefore = index + 1
            _ = await AutoRetryTestKit.eventually(clock) { clock.sleepDurations.count == startsBefore }
            let delays = clock.sleepDurations
            XCTAssertEqual(delays.count, startsBefore, "Only the chain sleeps: starts return ABORTED directly")
            guard let delay = delays.last else { return }
            XCTAssertGreaterThanOrEqual(delay, base * 0.8 - 1e-9, "Restart \(startsBefore) waits at least \(base)s minus 20%")
            XCTAssertLessThanOrEqual(delay, base * 1.2 + 1e-9, "Restart \(startsBefore) waits at most \(base)s plus 20%")
            fireAt += delay

            await clock.advanceTo(fireAt - 0.05)
            XCTAssertEqual(api.startCount, startsBefore, "No restart before the delay elapses")
            XCTAssertTrue(AutoRetryTestKit.showsWaiting(vm.state.waiting))
            await clock.advanceTo(fireAt + 0.01)
            let started = await AutoRetryTestKit.waitForStarts(api, count: startsBefore + 1, clock: clock)
            XCTAssertTrue(started, "Restart \(startsBefore) fires once its delay elapses")
            await clock.settleAsync()
        }

        XCTAssertEqual(clock.sleepDurations.count, 3)
        XCTAssertEqual(vm.state.waiting, .failed(abortReason: AutoRetryTestKit.busy))
        XCTAssertEqual(vm.state.waitingAttemptId, "att-4")
    }

    func testAfterThirdBusyFailureScreenShowsAndRetryButtonOpensNewChain() async throws {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI(prepareResponse: try AutoRetryTestKit.preparedResponse())
        let vm = await makeStartedViewModel(api: api, clock: clock)
        defer { vm.clear() }

        await clock.advance(by: 30, step: 0.25)
        XCTAssertEqual(api.startCount, 4)
        XCTAssertEqual(vm.state.waiting, .failed(abortReason: AutoRetryTestKit.busy))
        XCTAssertEqual(vm.state.waitingAbortReason, AutoRetryTestKit.busy)

        await clock.advance(by: 60, step: 1)
        XCTAssertEqual(api.startCount, 4, "An exhausted chain never restarts on its own")

        await vm.retryFromWaitingAndWait()
        XCTAssertEqual(api.startCount, 5)
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(vm.state.waiting), "The retry button starts a fresh chain")

        await clock.advance(by: 30, step: 0.25)
        XCTAssertEqual(api.startCount, 8, "The new chain again allows three automatic restarts")
        XCTAssertEqual(vm.state.waiting, .failed(abortReason: AutoRetryTestKit.busy))
    }

    func testOtherAbortReasonsShowFailureWithoutAutoRetry() async throws {
        let reasons: [String?] = [
            "GENERATION_TIMEOUT", "GENERATION_FAILED", "STALE_STARTING", "AUDIO_ASSET_MISSING", "AUDIO_ASSET_INVALID", nil
        ]
        for reason in reasons {
            let clock = VirtualPrepareClock()
            let api = ScriptedStartAPI(
                prepareResponse: try AutoRetryTestKit.preparedResponse(),
                defaultStartReply: .opened(.aborted(abortReason: reason))
            )
            let vm = await makeStartedViewModel(api: api, clock: clock)
            XCTAssertEqual(vm.state.waiting, .failed(abortReason: reason), "\(reason ?? "nil")")
            await clock.advance(by: 30, step: 0.5)
            XCTAssertEqual(api.startCount, 1, "\(reason ?? "nil") must not auto-retry")
            vm.clear()
        }

        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI(
            prepareResponse: try AutoRetryTestKit.preparedResponse(),
            defaultStartReply: .opened(.starting),
            pollState: { _ in .aborted(abortReason: "GENERATION_TIMEOUT") }
        )
        let vm = await makeStartedViewModel(api: api, clock: clock)
        defer { vm.clear() }
        await clock.advance(by: 30, step: 0.5)
        XCTAssertEqual(vm.state.waiting, .failed(abortReason: "GENERATION_TIMEOUT"))
        XCTAssertEqual(api.startCount, 1)
    }

    func testFailedStartInsideChainStopsChainAndShowsStartError() async throws {
        let failures: [(MobileApiError, StartRefusal)] = [
            (.network(.notConnectedToInternet), .generic),
            (.unexpectedResponse(statusCode: 409), .generic),
            (.unexpectedResponse(statusCode: 429), .rateLimited),
            (.unexpectedResponse(statusCode: 500), .generic)
        ]
        for (error, refusal) in failures {
            let clock = VirtualPrepareClock()
            let api = ScriptedStartAPI(
                prepareResponse: try AutoRetryTestKit.preparedResponse(),
                startReplies: [.opened(.aborted(abortReason: AutoRetryTestKit.busy)), .failure(error)]
            )
            let vm = await makeStartedViewModel(api: api, clock: clock)
            await clock.advance(by: 2.5, step: 0.5)
            let started = await AutoRetryTestKit.waitForStarts(api, count: 2, clock: clock)
            XCTAssertTrue(started)
            _ = await AutoRetryTestKit.eventually(clock) { vm.state.waiting == .retryRefused(refusal) }
            XCTAssertEqual(vm.state.waiting, .retryRefused(refusal), "\(error)")
            await clock.advance(by: 60, step: 1)
            XCTAssertEqual(api.startCount, 2, "\(error) ends the chain")
            vm.clear()
        }
    }

    func testLeavingStartFlowOrLoggingOutStopsPendingRestart() async throws {
        for leave in ["clear", "stopWaiting"] {
            let clock = VirtualPrepareClock()
            let api = ScriptedStartAPI(prepareResponse: try AutoRetryTestKit.preparedResponse())
            let vm = await makeStartedViewModel(api: api, clock: clock)
            XCTAssertTrue(AutoRetryTestKit.showsWaiting(vm.state.waiting))
            await clock.advance(by: 1)

            if leave == "clear" {
                vm.clear()
            } else {
                vm.stopWaiting()
            }
            await clock.advance(by: 60, step: 0.5)
            XCTAssertEqual(api.startCount, 1, "\(leave): no start after leaving")
            XCTAssertEqual(clock.activeSleeperCount, 0, "\(leave): no pending restart timer survives")
        }
    }

    func testManualRetryDuringPendingAutoRetryStartsOnceAndOpensNewChain() async throws {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI(prepareResponse: try AutoRetryTestKit.preparedResponse())
        let vm = await makeStartedViewModel(api: api, clock: clock)
        defer { vm.clear() }

        await clock.advance(by: 2.5, step: 0.5)
        XCTAssertEqual(api.startCount, 2)
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(vm.state.waiting), "Second automatic restart is pending")

        await clock.advance(by: 1)
        vm.retryFromWaiting()
        let started = await AutoRetryTestKit.waitForStarts(api, count: 3, clock: clock)
        XCTAssertTrue(started)
        _ = await AutoRetryTestKit.eventually(clock) { vm.state.waiting != .retrying }
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(vm.state.waiting))

        // Old 4s±20% timer would fire by t≈7.2; the new chain's 2s restart fires by t≈5.9 and its next waits ≥3.2s more.
        await clock.advance(by: 3.8, step: 0.25)
        XCTAssertEqual(api.startCount, 4, "Exactly one restart from the new chain; the cancelled timer adds none")
        XCTAssertEqual(Set(api.startCalls.map(\.idempotencyKey)).count, api.startCount)
    }
}
