import Foundation
import XCTest
@testable import Thi360

@MainActor
final class AutoRetryChainTests: XCTestCase {
    func testPolicyWaitsTwoFourEightSecondsWithinTwentyPercentJitterAndOnlyForGenerationBusy() async {
        let policy = AutoRetryPolicy.standard
        XCTAssertEqual(policy.maxAttempts, 3)
        XCTAssertEqual(policy.delay(forAttempt: 1, unitJitter: 0), 2, accuracy: 1e-9)
        XCTAssertEqual(policy.delay(forAttempt: 2, unitJitter: 0), 4, accuracy: 1e-9)
        XCTAssertEqual(policy.delay(forAttempt: 3, unitJitter: 0), 8, accuracy: 1e-9)
        XCTAssertEqual(policy.delay(forAttempt: 1, unitJitter: 1), 2.4, accuracy: 1e-9)
        XCTAssertEqual(policy.delay(forAttempt: 1, unitJitter: -1), 1.6, accuracy: 1e-9)
        XCTAssertEqual(policy.delay(forAttempt: 3, unitJitter: 5), 9.6, accuracy: 1e-9, "Jitter never exceeds 20%")

        for _ in 0..<50 {
            let clock = VirtualPrepareClock()
            let chain = AutoRetryChain()
            var restarts = 0
            XCTAssertFalse(chain.scheduleRestart(after: "GENERATION_TIMEOUT", clock: clock) { restarts += 1 })
            XCTAssertEqual(chain.used, 0, "Other abort reasons do not consume the chain")
            for _ in 0..<3 {
                XCTAssertTrue(chain.scheduleRestart(after: "GENERATION_BUSY", clock: clock) { restarts += 1 })
                XCTAssertTrue(chain.isDelaying)
                let registered = await clock.waitUntil { clock.activeSleeperCount == 1 }
                XCTAssertTrue(registered)
                await clock.advance(by: 10)
                XCTAssertFalse(chain.isDelaying)
            }
            XCTAssertEqual(restarts, 3)
            XCTAssertFalse(chain.scheduleRestart(after: "GENERATION_BUSY", clock: clock) { restarts += 1 }, "A chain allows exactly three automatic restarts")
            let delays = clock.sleepDurations
            XCTAssertEqual(delays.count, 3)
            for (delay, base) in zip(delays, [2.0, 4.0, 8.0]) {
                XCTAssertGreaterThanOrEqual(delay, base * 0.8 - 1e-9)
                XCTAssertLessThanOrEqual(delay, base * 1.2 + 1e-9)
            }
        }

        let clock = VirtualPrepareClock()
        let cancelled = AutoRetryChain()
        var cancelledRestarts = 0
        XCTAssertTrue(cancelled.scheduleRestart(after: "GENERATION_BUSY", clock: clock) { cancelledRestarts += 1 })
        cancelled.cancel()
        await clock.advance(by: 10)
        XCTAssertEqual(cancelledRestarts, 0, "A cancelled delay never restarts")

        XCTAssertTrue(AutoRetryPolicy.isRetryable(abortReason: "GENERATION_BUSY"))
        for reason in ["GENERATION_TIMEOUT", "GENERATION_FAILED", "STALE_STARTING", "AUDIO_ASSET_MISSING", "AUDIO_ASSET_INVALID", nil] {
            XCTAssertFalse(AutoRetryPolicy.isRetryable(abortReason: reason), "\(reason ?? "nil") must not auto-retry")
        }
    }

    func testPrepareChainCountsAcrossThreeNewAttemptIdsAndStopsAfterThirdAutoRetry() async throws {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI(
            prepareResponse: try AutoRetryTestKit.preparedResponse(),
            defaultStartReply: .opened(.starting),
            pollState: { _ in .aborted(abortReason: AutoRetryTestKit.busy) }
        )
        let vm = AutoRetryTestKit.makePrepareViewModel(api: api, clock: clock)
        defer { vm.clear() }

        await vm.loadIfNeeded()
        await vm.startAttemptAndWait()
        XCTAssertEqual(vm.state.waitingAttemptId, "att-1")

        await clock.advance(by: 1.0)
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(vm.state.waiting), "First busy abort keeps the waiting screen")

        await clock.advance(by: 60, step: 0.25)

        XCTAssertEqual(api.startCount, 4, "One student start plus exactly three automatic restarts")
        XCTAssertEqual(api.openedAttemptIds, ["att-1", "att-2", "att-3", "att-4"])
        XCTAssertEqual(vm.state.waitingAttemptId, "att-4")
        XCTAssertEqual(vm.state.waiting, .failed(abortReason: AutoRetryTestKit.busy))
        XCTAssertEqual(Set(api.startCalls.map(\.idempotencyKey)).count, 4)
    }

    func testPlayerChainSurvivesWaitingScreenRemountForEachNewAttemptAndStopsAtThird() async {
        let clock = VirtualPrepareClock()
        let api = ScriptedStartAPI()
        let harness = AutoRetryTestKit.PlayerWaitingHarness(api: api, clock: clock)
        defer { harness.stopAll() }

        let opened = harness.mount(attemptId: "att-0", initialPhase: .failed(abortReason: AutoRetryTestKit.busy))
        await clock.advance(by: 20, step: 0.5)
        XCTAssertEqual(api.startCount, 0, "Opening an attempt that already failed does not start a chain by itself")
        XCTAssertEqual(opened.phase, .failed(abortReason: AutoRetryTestKit.busy))

        opened.retry()
        let firstStart = await AutoRetryTestKit.waitForStarts(api, count: 1, clock: clock)
        XCTAssertTrue(firstStart)
        _ = await clock.waitUntil { harness.restartedIds == ["att-1"] }
        XCTAssertEqual(harness.current.attemptId, "att-1")
        XCTAssertTrue(AutoRetryTestKit.showsWaiting(harness.current.phase), "Handed-off chain keeps the new attempt on the waiting screen")

        await clock.advance(by: 60, step: 0.25)

        XCTAssertEqual(api.startCount, 4)
        XCTAssertEqual(harness.restartedIds, ["att-1", "att-2", "att-3", "att-4"])
        XCTAssertEqual(harness.controllers.count, 5, "Each new attempt id mounted a fresh waiting controller")
        XCTAssertEqual(harness.current.attemptId, "att-4")
        XCTAssertEqual(harness.current.phase, .failed(abortReason: AutoRetryTestKit.busy))
    }
}
