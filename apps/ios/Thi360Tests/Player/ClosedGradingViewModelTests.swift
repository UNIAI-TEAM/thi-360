import Foundation
import XCTest
@testable import Thi360

@MainActor
final class ClosedGradingViewModelTests: XCTestCase {
    private actor FetchQueue {
        private var responses: [AttemptResult]
        private(set) var callCount: Int = 0

        init(_ responses: [AttemptResult]) {
            self.responses = responses
        }

        func next() -> AttemptResult {
            callCount += 1
            if responses.count > 1 {
                return responses.removeFirst()
            }
            return responses[0]
        }

        func replace(with nextResponses: [AttemptResult]) {
            self.responses = nextResponses
        }
    }

    private func makeResult(
        state: String,
        displayScore: Double? = nil,
        scaleMax: Double? = nil
    ) throws -> AttemptResult {
        try ResultTestFixtures.decodeResult(variant: "grading") { json in
            json["state"] = state
            json["regrading"] = false
            if let displayScore {
                json["displayScore"] = displayScore
                json["rawScore"] = displayScore
            } else {
                json["displayScore"] = NSNull()
                json["rawScore"] = NSNull()
            }
            if let scaleMax {
                json["scaleMax"] = scaleMax
                json["rawMaxScore"] = scaleMax
            }
        }
    }

    func testPollsEvery3SecondsAndStopsWhenScored() async throws {
        let clock = FakePollClock()
        let grading = try makeResult(state: "GRADING")
        let scored = try makeResult(state: "SCORED", displayScore: 8.5, scaleMax: 10.0)
        let queue = FetchQueue([grading, scored])

        let vm = ClosedGradingViewModel(
            pollerFactory: { GradingPoller(clock: clock, interval: .seconds(3), window: .seconds(120)) }
        )

        await vm.syncNow(
            attemptId: "att-1",
            isClosed: true,
            attemptState: .GRADING,
            isSceneActive: true,
            fetchResult: { _ in await queue.next() }
        )
        await clock.waitForWaiter()

        var calls = await queue.callCount
        XCTAssertEqual(calls, 0, "Should wait 3s before first poll")
        XCTAssertNil(vm.state.result)
        XCTAssertFalse(vm.state.isTimedOut)

        await clock.advance(by: .seconds(3))
        await clock.waitForWaiter()
        calls = await queue.callCount
        XCTAssertEqual(calls, 1)
        XCTAssertEqual(vm.state.result?.state, .grading)

        await clock.advance(by: .seconds(3))
        await clock.settle()
        calls = await queue.callCount
        XCTAssertEqual(calls, 2)
        XCTAssertEqual(vm.state.result?.state, .scored)
        XCTAssertEqual(vm.state.result?.displayScore, 8.5)
        XCTAssertFalse(vm.state.isTimedOut)

        await clock.advance(by: .seconds(30))
        calls = await queue.callCount
        XCTAssertEqual(calls, 2, "Must stop polling after transitioning to SCORED")
    }

    func testStopsOnPendingReviewGradingErrorAndAlreadyScored() async throws {
        for terminal in ["PENDING_REVIEW", "GRADING_ERROR"] {
            let clock = FakePollClock()
            let terminalResult = try makeResult(state: terminal)
            let queue = FetchQueue([terminalResult])
            let vm = ClosedGradingViewModel(
                pollerFactory: { GradingPoller(clock: clock, interval: .seconds(3), window: .seconds(120)) }
            )

            await vm.syncNow(
                attemptId: "att-\(terminal)",
                isClosed: true,
                attemptState: .GRADING,
                isSceneActive: true,
                fetchResult: { _ in await queue.next() }
            )
            await clock.waitForWaiter()

            await clock.advance(by: .seconds(3))
            await clock.settle()
            let callsAfterTransition = await queue.callCount
            XCTAssertEqual(callsAfterTransition, 1)
            XCTAssertEqual(vm.state.result?.state.rawValue, terminal)

            await clock.advance(by: .seconds(30))
            let callsAfterWait = await queue.callCount
            XCTAssertEqual(callsAfterWait, 1, "Must stop polling once state is \(terminal)")
        }

        let alreadyScoredClock = FakePollClock()
        let scored = try makeResult(state: "SCORED", displayScore: 9.0, scaleMax: 10.0)
        let queue = FetchQueue([scored])
        let vm = ClosedGradingViewModel(
            pollerFactory: { GradingPoller(clock: alreadyScoredClock, interval: .seconds(3), window: .seconds(120)) }
        )

        await vm.syncNow(
            attemptId: "att-already-scored",
            isClosed: true,
            attemptState: .SCORED,
            isSceneActive: true,
            fetchResult: { _ in await queue.next() }
        )
        await alreadyScoredClock.advance(by: .seconds(15))
        let calls = await queue.callCount
        XCTAssertEqual(calls, 0, "Should not poll when closed screen opens already SCORED")
    }

    func testTimeoutAfterTwoMinutesAndReloadRecoversOrRestartsWindow() async throws {
        let clock = FakePollClock()
        let grading = try makeResult(state: "GRADING")
        let scored = try makeResult(state: "SCORED", displayScore: 9.25, scaleMax: 10.0)
        let queue = FetchQueue([grading])

        let vm = ClosedGradingViewModel(
            pollerFactory: { GradingPoller(clock: clock, interval: .seconds(3), window: .seconds(120)) }
        )

        await vm.syncNow(
            attemptId: "att-timeout",
            isClosed: true,
            attemptState: .GRADING,
            isSceneActive: true,
            fetchResult: { _ in await queue.next() }
        )
        await clock.waitForWaiter()

        for step in 0..<40 {
            await clock.advance(by: .seconds(3))
            if step < 39 {
                await clock.waitForWaiter()
            }
        }
        await clock.settle()

        XCTAssertTrue(vm.state.isTimedOut)
        let callsAtTimeout = await queue.callCount
        XCTAssertEqual(callsAtTimeout, 39)

        await clock.advance(by: .seconds(15))
        let callsAfterIdle = await queue.callCount
        XCTAssertEqual(callsAfterIdle, 39, "Must not poll after 2-minute timeout")

        // Reload while still GRADING opens a fresh window and resumes polling.
        await vm.reloadFromTimeoutNow()
        XCTAssertFalse(vm.state.isTimedOut)
        XCTAssertFalse(vm.state.isReloading)
        await clock.waitForWaiter()
        let callsAfterFirstReload = await queue.callCount
        XCTAssertEqual(callsAfterFirstReload, 40)

        // Next scheduled poll returns SCORED and stops polling.
        await queue.replace(with: [scored])
        await clock.advance(by: .seconds(3))
        await clock.settle()
        XCTAssertEqual(vm.state.result?.state, .scored)
        XCTAssertEqual(vm.state.result?.displayScore, 9.25)
        XCTAssertFalse(vm.state.isTimedOut)

        await clock.advance(by: .seconds(15))
        let finalCalls = await queue.callCount
        XCTAssertEqual(finalCalls, 41)
    }

    func testBackgroundPausesAndForegroundResumesOrTimesOut() async throws {
        let clock = FakePollClock()
        let grading = try makeResult(state: "GRADING")
        let queue = FetchQueue([grading])

        let vm = ClosedGradingViewModel(
            pollerFactory: { GradingPoller(clock: clock, interval: .seconds(3), window: .seconds(120)) }
        )

        await vm.syncNow(
            attemptId: "att-bg",
            isClosed: true,
            attemptState: .GRADING,
            isSceneActive: true,
            fetchResult: { _ in await queue.next() }
        )
        await clock.waitForWaiter()

        await clock.advance(by: .seconds(3))
        await clock.waitForWaiter()
        var calls = await queue.callCount
        XCTAssertEqual(calls, 1)

        // Pause in background: zero polls during 111s.
        await vm.handleSceneActiveChangedNow(false)
        await clock.advance(by: .seconds(111))
        calls = await queue.callCount
        XCTAssertEqual(calls, 1, "Zero polls allowed while app is in background")

        // Return to foreground before 120s deadline: immediate poll then resumes 3s schedule.
        await vm.handleSceneActiveChangedNow(true)
        await clock.waitForWaiter()
        calls = await queue.callCount
        XCTAssertEqual(calls, 2, "Returning to foreground within 120s must poll immediately")

        // Advance past remaining 6s to hit 120s deadline.
        await clock.advance(by: .seconds(3))
        await clock.waitForWaiter()
        await clock.advance(by: .seconds(3))
        await clock.settle()
        XCTAssertTrue(vm.state.isTimedOut)
    }

    func testMatchingAttemptSignalUpdatesClosedGradingImmediatelyAndWrongKeyIsIgnored() async throws {
        let driver = MockSseHubDriver()
        let sseStream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))

        let preSub = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { preSub.cancel() }
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        sseStream.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        let clock = FakePollClock()
        let grading = try makeResult(state: "GRADING")
        let scored = try makeResult(state: "SCORED", displayScore: 9.0, scaleMax: 10.0)
        let queue = FetchQueue([grading, scored])

        let vm = ClosedGradingViewModel(
            pollerFactory: { GradingPoller(clock: clock, interval: .seconds(3), window: .seconds(120)) },
            realtimeHub: hub
        )

        await vm.syncNow(
            attemptId: "att-closed-A",
            isClosed: true,
            attemptState: .GRADING,
            isSceneActive: true,
            fetchResult: { _ in await queue.next() }
        )
        // Initial cache-before-subscribe sync on already-healthy channel -> call 1 (GRADING).
        let gotFirst = await waitUntilCondition { await queue.callCount == 1 }
        XCTAssertTrue(gotFirst)
        await clock.waitForWaiter()

        // Wrong key ignored.
        sseStream.send(SseFrame(event: "attempt", key: "att-closed-B"))
        await clock.settle()
        let callsAfterWrongKey = await queue.callCount
        XCTAssertEqual(callsAfterWrongKey, 1)

        // Matching key updates to SCORED immediately.
        sseStream.send(SseFrame(event: "attempt", key: "att-closed-A"))
        let becameScored = await waitUntilCondition { await MainActor.run { vm.state.result?.state == .scored } }
        XCTAssertTrue(becameScored)
        XCTAssertEqual(vm.state.result?.displayScore, 9.0)
        let finalCalls = await queue.callCount
        XCTAssertEqual(finalCalls, 2)
        vm.stop()
    }
}
