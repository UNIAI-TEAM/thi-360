import Foundation
import XCTest
@testable import Thi360

@MainActor
final class PartPollingTests: XCTestCase {
    func testGeneratingDilatesTo60SecondsWakesOnSignalAndRunsImmediateFallback() async {
        let clock = TestEngineClock()
        let driver = MockSseHubDriver()
        let stream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))

        var pollCount = 0
        let polling = PartPolling(clock: clock, attemptId: "att-A", realtimeHub: hub) {
            pollCount += 1
        }
        defer { polling.dispose() }

        polling.configure(.generating(partId: "part-1"))
        let opened = await waitUntilCondition { driver.openCalls.count == 1 }
        XCTAssertTrue(opened)
        stream.send(SseFrame(event: "ready"))
        let healthy = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(healthy)

        // Ready emits a sync once.
        let gotReadyPoll = await waitUntilCondition { await MainActor.run { pollCount == 1 } }
        XCTAssertTrue(gotReadyPoll)

        // Advance 10s (past 1.5s fallback cadence): healthy channel stays dilated to 60s.
        await clock.advance(by: .seconds(10))
        XCTAssertEqual(pollCount, 1, "Healthy channel must dilate generating poll from 1.5s to 60s")

        // Wrong attempt key ignored.
        stream.send(SseFrame(event: "attempt", key: "att-B"))
        await clock.settle()
        XCTAssertEqual(pollCount, 1, "Frame for another attempt must not poll att-A")

        // Matching attempt key wakes immediately.
        stream.send(SseFrame(event: "attempt", key: "att-A"))
        let gotSignalPoll = await waitUntilCondition { await MainActor.run { pollCount == 2 } }
        XCTAssertTrue(gotSignalPoll)

        // Channel drops -> immediate fallback GET since dilated, then resumes 1.5s cadence.
        stream.finish()
        let gotFallbackPoll = await waitUntilCondition { await MainActor.run { pollCount == 3 } }
        XCTAssertTrue(gotFallbackPoll, "Dropping from healthy dilated state must run immediate fallback GET")

        await clock.advance(by: .milliseconds(1500))
        let gotBaseCadencePoll = await waitUntilCondition { await MainActor.run { pollCount == 4 } }
        XCTAssertTrue(gotBaseCadencePoll, "Unhealthy channel must resume 1.5s generating cadence")

        // Stopping unsubscribes so subsequent frames never trigger polls.
        polling.stop()
        let countAfterStop = pollCount
        await clock.advance(by: .seconds(30))
        XCTAssertEqual(pollCount, countAfterStop)
    }

    func testChoiceExpiredKeepsInitialHalfSecondMilestoneAndDilatesOnlyRepeatInterval() async {
        let clock = TestEngineClock()
        let driver = MockSseHubDriver()
        let stream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))

        // Keep hub healthy before configuring choiceExpired.
        let preSub = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { preSub.cancel() }
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        stream.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        var pollCount = 0
        let polling = PartPolling(clock: clock, attemptId: "att-choice", realtimeHub: hub) {
            pollCount += 1
        }
        defer { polling.dispose() }

        polling.configure(.choiceExpired(partId: "part-choice"))
        let sleptHalfSecond = await clock.waitUntil { clock.recordedSleepCount(for: .milliseconds(500)) >= 1 }
        XCTAssertTrue(sleptHalfSecond, "Initial 0.5s choice-timeout milestone must stay undilated when healthy")
        XCTAssertEqual(pollCount, 0)

        await clock.advance(by: .milliseconds(500))
        let firstPollDone = await waitUntilCondition { await MainActor.run { pollCount == 1 } }
        XCTAssertTrue(firstPollDone, "First poll fires at 0.5s milestone")

        // Repeat interval is dilated to 60s when healthy (not 2s).
        await clock.advance(by: .seconds(10))
        XCTAssertEqual(pollCount, 1, "Repeat choice-timeout poll must dilate from 2s to 60s when healthy")

        await clock.advance(by: .seconds(50))
        let safetyNetPollDone = await waitUntilCondition { await MainActor.run { pollCount == 2 } }
        XCTAssertTrue(safetyNetPollDone, "Safety-net poll fires at 60s")
    }
}
