import Foundation
import XCTest
@testable import Thi360

final class GradingPollerTests: XCTestCase {
    func testPollsEvery3SecondsAndStopsWhenServerTransitions() async {
        let clock = FakePollClock()
        let poller = GradingPoller(clock: clock, interval: .seconds(3), window: .seconds(120))
        let counter = PollCounter()

        await poller.startIfNeeded(
            isSceneActive: true,
            onPoll: {
                let count = await counter.increment()
                return count < 3
            },
            onTimeout: {
                await counter.markTimeout()
            }
        )
        await clock.settle()

        var calls = await counter.pollCount
        XCTAssertEqual(calls, 0, "Should wait 3s before first scheduled poll")

        await clock.advance(by: .seconds(3))
        calls = await counter.pollCount
        XCTAssertEqual(calls, 1)

        await clock.advance(by: .seconds(3))
        calls = await counter.pollCount
        XCTAssertEqual(calls, 2)

        await clock.advance(by: .seconds(3))
        calls = await counter.pollCount
        XCTAssertEqual(calls, 3)

        await clock.advance(by: .seconds(30))
        calls = await counter.pollCount
        XCTAssertEqual(calls, 3, "Must stop polling after server transitions out of GRADING")
        let phase = await poller.phase
        XCTAssertEqual(phase, .idle)
    }

    func testBackgroundPausesPollingAndForegroundBefore120sPollsImmediatelyUntilOriginalDeadline() async {
        let clock = FakePollClock()
        let poller = GradingPoller(clock: clock, interval: .seconds(3), window: .seconds(120))
        let counter = PollCounter()

        await poller.startIfNeeded(
            isSceneActive: true,
            onPoll: {
                _ = await counter.increment()
                return true
            },
            onTimeout: {
                await counter.markTimeout()
            }
        )
        await clock.waitForWaiter()

        await clock.advance(by: .seconds(3))
        var calls = await counter.pollCount
        XCTAssertEqual(calls, 1)

        await poller.setSceneActive(false)
        let pausedPhase = await poller.phase
        if case .paused = pausedPhase {
        } else {
            XCTFail("Expected paused phase, got \(pausedPhase)")
        }

        await clock.advance(by: .seconds(111))
        calls = await counter.pollCount
        XCTAssertEqual(calls, 1, "Zero polls allowed while app is in background")

        await poller.setSceneActive(true)
        await clock.waitForWaiter()
        calls = await counter.pollCount
        XCTAssertEqual(calls, 2, "Returning to foreground before 120s must poll immediately")

        await clock.advance(by: .seconds(3))
        await clock.waitForWaiter()
        calls = await counter.pollCount
        XCTAssertEqual(calls, 3, "Must resume 3s interval until original 120s deadline (t=117s)")

        await clock.advance(by: .seconds(3))
        await clock.settle()
        calls = await counter.pollCount
        XCTAssertEqual(calls, 3, "Must time out at original 120s deadline (t=120s) without extra poll")
        let timedOut = await counter.didTimeout
        XCTAssertTrue(timedOut)
        let finalPhase = await poller.phase
        XCTAssertEqual(finalPhase, .timedOut)
    }

    func testStopCancelsPollingImmediately() async {
        let clock = FakePollClock()
        let poller = GradingPoller(clock: clock, interval: .seconds(3), window: .seconds(120))
        let counter = PollCounter()

        await poller.startIfNeeded(
            isSceneActive: true,
            onPoll: {
                _ = await counter.increment()
                return true
            },
            onTimeout: {
                await counter.markTimeout()
            }
        )
        await clock.settle()

        await poller.stop()
        await clock.advance(by: .seconds(30))
        let calls = await counter.pollCount
        XCTAssertEqual(calls, 0)
        let phase = await poller.phase
        XCTAssertEqual(phase, .idle)
    }

    func testTimeoutAndReload() async {
        let clock = FakePollClock()
        let poller = GradingPoller(clock: clock, interval: .seconds(3), window: .seconds(120))
        let counter = PollCounter()

        await poller.startIfNeeded(
            isSceneActive: true,
            onPoll: {
                _ = await counter.increment()
                return true
            },
            onTimeout: {
                await counter.markTimeout()
            }
        )
        await clock.waitForWaiter()

        for step in 0..<40 {
            await clock.advance(by: .seconds(3))
            if step < 39 {
                await clock.waitForWaiter()
            }
        }
        await clock.settle()

        let timedOut = await counter.didTimeout
        XCTAssertTrue(timedOut)
        let phaseAfterTimeout = await poller.phase
        XCTAssertEqual(phaseAfterTimeout, .timedOut)

        let callsAtTimeout = await counter.pollCount
        XCTAssertEqual(callsAtTimeout, 39)

        await clock.advance(by: .seconds(15))
        let callsAfterExtraWait = await counter.pollCount
        XCTAssertEqual(callsAfterExtraWait, 39, "Must not poll after timing out")

        await counter.resetTimeout()
        await poller.restartWindowAfterReload(
            isSceneActive: true,
            onPoll: {
                _ = await counter.increment()
                return true
            },
            onTimeout: {
                await counter.markTimeout()
            }
        )
        await clock.waitForWaiter()

        await clock.advance(by: .seconds(3))
        await clock.waitForWaiter()
        let callsAfterReload = await counter.pollCount
        XCTAssertEqual(callsAfterReload, 40, "Reload must open a fresh 120s window and resume 3s polling")

        for step in 0..<39 {
            await clock.advance(by: .seconds(3))
            if step < 38 {
                await clock.waitForWaiter()
            }
        }
        await clock.settle()
        let timedOutAgain = await counter.didTimeout
        XCTAssertTrue(timedOutAgain, "Second 120s window must also time out cleanly")
    }

    func testPendingReviewTransitionsToScoredWithin60sAndStops() async {
        let clock = FakePollClock()
        let poller = GradingPoller(clock: clock)
        let counter = PollCounter()

        await poller.startOrUpdate(
            schedule: .pendingReviewSlow,
            isSceneActive: true,
            onPoll: {
                let count = await counter.increment()
                return count < 1 ? .pendingReviewSlow : nil
            },
            onTimeout: {
                await counter.markTimeout()
            }
        )
        await clock.waitForWaiter()
        let initialCalls = await counter.pollCount
        XCTAssertEqual(initialCalls, 0)

        await clock.advance(by: .seconds(60))
        let after60s = await counter.pollCount
        XCTAssertEqual(after60s, 1, "Must poll within 60s when PENDING_REVIEW")

        await clock.advance(by: .seconds(300))
        let afterStop = await counter.pollCount
        XCTAssertEqual(afterStop, 1, "Must stop polling after transitioning to SCORED")
        let phase = await poller.phase
        XCTAssertEqual(phase, .idle)
        let timedOut = await counter.didTimeout
        XCTAssertFalse(timedOut)
    }

    func testPendingReviewBackground10MinutesZeroPollsAndForegroundPollsImmediately() async {
        let clock = FakePollClock()
        let poller = GradingPoller(clock: clock)
        let counter = PollCounter()

        await poller.startOrUpdate(
            schedule: .pendingReviewSlow,
            isSceneActive: true,
            onPoll: {
                _ = await counter.increment()
                return .pendingReviewSlow
            },
            onTimeout: {
                await counter.markTimeout()
            }
        )
        await clock.waitForWaiter()

        await poller.setSceneActive(false)
        await clock.advance(by: .seconds(600))
        let callsInBackground = await counter.pollCount
        XCTAssertEqual(callsInBackground, 0, "10 minutes in background must perform 0 polls")

        await poller.setSceneActive(true)
        await clock.waitForWaiter()
        let callsOnForeground = await counter.pollCount
        XCTAssertEqual(callsOnForeground, 1, "Returning to foreground must poll immediately once")

        await clock.advance(by: .seconds(60))
        await clock.waitForWaiter()
        let callsAfterResume = await counter.pollCount
        XCTAssertEqual(callsAfterResume, 2, "Must resume 60s interval after foreground return")
        let timedOut = await counter.didTimeout
        XCTAssertFalse(timedOut)

        await poller.stop()
    }

    func testPendingReviewAiPollsEvery5sAndFallsBackTo60sAfter120sWithoutTimeout() async {
        let clock = FakePollClock()
        let poller = GradingPoller(clock: clock)
        let counter = PollCounter()

        await poller.startOrUpdate(
            schedule: .pendingReviewAi,
            isSceneActive: true,
            onPoll: {
                _ = await counter.increment()
                return .pendingReviewAi
            },
            onTimeout: {
                await counter.markTimeout()
            }
        )
        await clock.waitForWaiter()

        await clock.advance(by: .seconds(5))
        await clock.waitForWaiter()
        let callsAt5s = await counter.pollCount
        XCTAssertEqual(callsAt5s, 1)

        await clock.advance(by: .seconds(5))
        await clock.waitForWaiter()
        let callsAt10s = await counter.pollCount
        XCTAssertEqual(callsAt10s, 2, "AI draft published at 8s must be fetched by 10s (within 5s)")

        for _ in 0..<22 {
            await clock.advance(by: .seconds(5))
            await clock.waitForWaiter()
        }
        let modeAfter120s = await poller.activeMode
        XCTAssertEqual(modeAfter120s, .pendingReviewSlow, "After 120s, AI fast polling must fall back to 60s slow polling")
        let timedOut = await counter.didTimeout
        XCTAssertFalse(timedOut, "AI fast window expiry must not trigger grading timeout")

        let callsBeforeSlowStep = await counter.pollCount
        await clock.advance(by: .seconds(30))
        let callsMidSlowStep = await counter.pollCount
        XCTAssertEqual(callsMidSlowStep, callsBeforeSlowStep)

        await clock.advance(by: .seconds(30))
        await clock.waitForWaiter()
        let callsAfterSlowStep = await counter.pollCount
        XCTAssertEqual(callsAfterSlowStep, callsBeforeSlowStep + 1)

        await clock.advance(by: .seconds(30))
        let callsAfterSecondHalf = await counter.pollCount
        XCTAssertEqual(
            callsAfterSecondHalf,
            callsBeforeSlowStep + 1,
            "Receiving pendingReviewAi again during 60s polling must NEVER reset the 5s/2m fast window"
        )
        let modeStillSlow = await poller.activeMode
        XCTAssertEqual(modeStillSlow, .pendingReviewSlow)

        await clock.advance(by: .seconds(30))
        await clock.waitForWaiter()
        let callsAtNextMinute = await counter.pollCount
        XCTAssertEqual(callsAtNextMinute, callsBeforeSlowStep + 2)

        await poller.stop()
    }

    func testPendingReviewAiBackgroundPast120sReturnsToForegroundInSlow60sMode() async {
        let clock = FakePollClock()
        let poller = GradingPoller(clock: clock)
        let counter = PollCounter()

        await poller.startOrUpdate(
            schedule: .pendingReviewAi,
            isSceneActive: true,
            onPoll: {
                _ = await counter.increment()
                return .pendingReviewAi
            },
            onTimeout: {
                await counter.markTimeout()
            }
        )
        await clock.waitForWaiter()

        for _ in 0..<6 {
            await clock.advance(by: .seconds(5))
            await clock.waitForWaiter()
        }
        let callsAt30s = await counter.pollCount
        XCTAssertEqual(callsAt30s, 6)

        await poller.setSceneActive(false)
        await clock.advance(by: .seconds(150))
        let callsAfterBackground = await counter.pollCount
        XCTAssertEqual(callsAfterBackground, 6, "Must perform 0 polls while backgrounded past 120s AI window")

        await poller.setSceneActive(true)
        await clock.waitForWaiter()
        let callsOnForeground = await counter.pollCount
        XCTAssertEqual(callsOnForeground, 7, "Returning to foreground after 120s AI window must poll immediately once")
        let modeOnForeground = await poller.activeMode
        XCTAssertEqual(modeOnForeground, .pendingReviewSlow, "Returning past 120s AI window must switch to 60s slow mode")
        let timedOut = await counter.didTimeout
        XCTAssertFalse(timedOut)

        await clock.advance(by: .seconds(30))
        let callsMidSlow = await counter.pollCount
        XCTAssertEqual(callsMidSlow, 7, "Must not revert to 5s fast polling after receiving pendingReviewAi")

        await clock.advance(by: .seconds(30))
        await clock.waitForWaiter()
        let callsAfter60s = await counter.pollCount
        XCTAssertEqual(callsAfter60s, 8, "Must continue polling every 60s")
        let modeStillSlow = await poller.activeMode
        XCTAssertEqual(modeStillSlow, .pendingReviewSlow)

        await poller.stop()
    }

    @MainActor
    func testResultViewModelSlowAiPastTwoMinutesStaysOn60sEvenWhenEssayAiPendingRemainsTrue() async throws {
        let attemptId = "00000000-0000-7000-8000-000000000042"
        var pendingRoot = try XCTUnwrap(
            JSONSerialization.jsonObject(
                with: try ResultTestFixtures.loadData(operationId: Operations.getResult.id, status: 200, variant: "pending-review")
            ) as? [String: Any]
        )
        pendingRoot["essayAiPending"] = true
        let pendingAiData = try JSONSerialization.data(withJSONObject: pendingRoot)
        let clock = FakePollClock()

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            try ResultTestFixtures.registerCatalogOptions(on: transport)
            transport.registerJSON(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result", statusCode: 200, data: pendingAiData)
        }

        let repo = ResultRepository(apiClient: sessionStore.apiClient)
        let poller = GradingPoller(clock: clock)
        let vm = ResultViewModel(attemptId: attemptId, repository: repo, poller: poller)
        await vm.loadResultNow(isSceneActive: true)
        await clock.waitForWaiter()

        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result"), 1)

        for _ in 0..<24 {
            await clock.advance(by: .seconds(5))
            await clock.waitForWaiter()
        }
        let modeAt120s = await poller.activeMode
        XCTAssertEqual(modeAt120s, .pendingReviewSlow)
        XCTAssertFalse(vm.isGradingTimedOut)

        let callsAt120s = transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result")
        await clock.advance(by: .seconds(30))
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result"), callsAt120s)

        await clock.advance(by: .seconds(30))
        await clock.waitForWaiter()
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result"), callsAt120s + 1)

        await clock.advance(by: .seconds(30))
        XCTAssertEqual(
            transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result"),
            callsAt120s + 1,
            "Receiving essayAiPending=true at t=180s must not reset back to 5s fast polling"
        )
        let modeAt210s = await poller.activeMode
        XCTAssertEqual(modeAt210s, .pendingReviewSlow)

        await clock.advance(by: .seconds(30))
        await clock.waitForWaiter()
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result"), callsAt120s + 2)

        vm.onDisappear()
    }

    @MainActor
    func testResultViewModelTransitionsPendingReviewToScoredInPlaceAndPollsOpenAppeal() async throws {
        let attemptId = "00000000-0000-7000-8000-000000000041"
        let pendingData = try ResultTestFixtures.loadData(operationId: Operations.getResult.id, status: 200, variant: "pending-review")
        let scoredData = try ResultTestFixtures.loadData(operationId: Operations.getResult.id, status: 200, variant: "scored")
        let clock = FakePollClock()

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            try ResultTestFixtures.registerCatalogOptions(on: transport)
            transport.enqueue(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result", handlers: [
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: pendingData) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: scoredData) }
            ])
        }

        let repo = ResultRepository(apiClient: sessionStore.apiClient)
        let poller = GradingPoller(clock: clock)
        let vm = ResultViewModel(attemptId: attemptId, repository: repo, poller: poller)
        await vm.loadResultNow(isSceneActive: true)
        await clock.waitForWaiter()

        XCTAssertEqual(vm.currentResult?.state, .pendingReview)
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result"), 1)

        await clock.advance(by: .seconds(60))
        XCTAssertEqual(vm.currentResult?.state, .scored)
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result"), 2)

        await clock.advance(by: .seconds(180))
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result"), 2, "Must stop once SCORED without open appeal")

        let scoredWithOpenAppeal = try ResultTestFixtures.decodeResult(variant: "appeal") { root in
            root["appeal"] = [
                "canSubmit": false,
                "remaining": 2,
                "openCase": ["state": "SUBMITTED"]
            ]
        }
        XCTAssertEqual(ResultPollSchedule.forResult(scoredWithOpenAppeal), .pendingReviewSlow)
        vm.onDisappear()
    }
}

private actor PollCounter {
    private(set) var pollCount: Int = 0
    private(set) var didTimeout: Bool = false

    func increment() -> Int {
        pollCount += 1
        return pollCount
    }

    func markTimeout() {
        didTimeout = true
    }

    func resetTimeout() {
        didTimeout = false
    }
}
