import Foundation
import XCTest
@testable import Thi360

final class RealtimeHubTests: XCTestCase {
    private let sessionA = RealtimeSessionContext(accountId: "acc-A", principal: "principal-A", epoch: 1)
    private let sessionA2 = RealtimeSessionContext(accountId: "acc-A", principal: "principal-A", epoch: 2)

    func testLifecycleReadySilenceBackoffAndBackgroundDeferredReconnect() async {
        let clock = FakeRealtimeClock()
        let driver = MockSseHubDriver()
        let stream1 = driver.enqueueOpen()
        let stream2 = driver.enqueueOpen()
        driver.enqueue { _ in .rejected(statusCode: 503, code: nil) }
        driver.enqueue { _ in .rejected(statusCode: 503, code: nil) }
        driver.enqueue { _ in .rejected(statusCode: 503, code: nil) }
        driver.enqueue { _ in .rejected(statusCode: 503, code: nil) }
        let stream7 = driver.enqueueOpen()

        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: clock, initiallyForeground: true)
        await hub.setSession(sessionA)
        await clock.settle()
        XCTAssertEqual(driver.openCalls.count, 0, "Must not open stream with zero subscribers")

        let received = LockedBox<[SyncReason]>([])
        let subTask = Task {
            let stream = await hub.subscribe(topic: .attempt, key: "att-1")
            for await reasons in stream {
                received.append(contentsOf: reasons)
            }
        }
        defer { subTask.cancel() }

        let opened1 = await waitUntilCondition { driver.openCalls.count == 1 }
        XCTAssertTrue(opened1)
        let healthBeforeReady = await hub.health()
        XCTAssertEqual(healthBeforeReady, .connecting)

        stream1.send(SseFrame(event: "ready"))
        let becameHealthy = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(becameHealthy)
        let gotReady = await waitUntilCondition { received.snapshot().contains(.ready) }
        XCTAssertTrue(gotReady)

        // Silence 60s marks channel unhealthy and triggers 5s -> 10s -> 30s -> 60s backoff without emitting GETs.
        await clock.waitForWaiter(duration: .seconds(60))
        await clock.advance(by: .seconds(60))
        let becameSilent = await waitUntilCondition { await hub.health() == .unhealthy(.silent) }
        XCTAssertTrue(becameSilent)
        XCTAssertTrue(stream1.isClosed)

        let countBeforeReconnects = received.snapshot().count
        await clock.waitForWaiter(duration: .seconds(5))
        await clock.advance(by: .seconds(5))
        let opened2 = await waitUntilCondition { driver.openCalls.count == 2 }
        XCTAssertTrue(opened2, "First reconnect fires at 5s")
        XCTAssertEqual(received.snapshot().count, countBeforeReconnects, "Reconnect must not trigger GETs")

        // Ready timeout (10s without ready) -> unhealthy(.readyTimeout), next reconnect at 10s.
        await clock.waitForWaiter(duration: .seconds(10))
        await clock.advance(by: .seconds(10))
        let readyTimedOut = await waitUntilCondition { await hub.health() == .unhealthy(.readyTimeout) }
        XCTAssertTrue(readyTimedOut)
        XCTAssertTrue(stream2.isClosed)

        await clock.waitForWaiter(duration: .seconds(10))
        await clock.advance(by: .seconds(10))
        let opened3 = await waitUntilCondition { driver.openCalls.count == 3 }
        XCTAssertTrue(opened3, "Second reconnect fires at 10s")

        await clock.waitForWaiter(duration: .seconds(30))
        await clock.advance(by: .seconds(30))
        let opened4 = await waitUntilCondition { driver.openCalls.count == 4 }
        XCTAssertTrue(opened4, "Third reconnect fires at 30s")

        await clock.waitForWaiter(duration: .seconds(60))
        await clock.advance(by: .seconds(60))
        let opened5 = await waitUntilCondition { driver.openCalls.count == 5 }
        XCTAssertTrue(opened5, "Fourth reconnect fires at 60s")

        // Background cancels sleeping reconnect timer immediately without resetting backoff step.
        await clock.waitForWaiter(duration: .seconds(60))
        await hub.setForeground(false)
        let waitersCleared = await waitUntilCondition { clock.activeWaiterCount == 0 }
        XCTAssertTrue(waitersCleared, "Entering background must cancel pending reconnectTask immediately")
        await clock.advance(by: .seconds(600))
        XCTAssertEqual(driver.openCalls.count, 5, "No reconnect allowed while in background")

        // Returning to foreground retries immediately and resets backoff on ready.
        await hub.setForeground(true)
        let opened6 = await waitUntilCondition { driver.openCalls.count == 6 }
        XCTAssertTrue(opened6)
        await clock.waitForWaiter(duration: .seconds(60))
        await clock.advance(by: .seconds(60))
        let opened7 = await waitUntilCondition { driver.openCalls.count == 7 }
        XCTAssertTrue(opened7)
        stream7.send(SseFrame(event: "ready"))
        let healthyAgain = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(healthyAgain)
        XCTAssertEqual(effectiveInterval(.seconds(3), .healthy(lastFrameAt: .zero)), .seconds(60))
        XCTAssertEqual(effectiveInterval(.seconds(90), .healthy(lastFrameAt: .zero)), .seconds(90))
        XCTAssertEqual(effectiveInterval(.seconds(3), .unhealthy(.error)), .seconds(3))

        subTask.cancel()
        let closedOnLastUnsub = await waitUntilCondition { stream7.isClosed }
        XCTAssertTrue(closedOnLastUnsub, "Stream must close when last subscriber leaves")
    }

    func testEvictedRequiresBackgroundThenActiveCycleAfterEvent() async {
        let clock = FakeRealtimeClock()
        let driver = MockSseHubDriver()
        let stream1 = driver.enqueueOpen()
        let stream2 = driver.enqueueOpen()

        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: clock, initiallyForeground: true)
        await hub.setSession(sessionA)

        let subTask = Task {
            let stream = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in stream {}
        }
        defer { subTask.cancel() }

        let opened1 = await waitUntilCondition { driver.openCalls.count == 1 }
        XCTAssertTrue(opened1)
        stream1.send(SseFrame(event: "ready"))
        let healthy1 = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(healthy1)

        stream1.send(SseFrame(event: "evicted"))
        let evicted = await waitUntilCondition { await hub.health() == .unhealthy(.evicted) }
        XCTAssertTrue(evicted)
        XCTAssertTrue(stream1.isClosed)

        await clock.advance(by: .seconds(300))
        XCTAssertEqual(driver.openCalls.count, 1, "Evicted must not auto-reconnect on timer")

        await hub.setForeground(true)
        await clock.advance(by: .seconds(60))
        XCTAssertEqual(driver.openCalls.count, 1, "Already-active foreground without background cycle must not reconnect after evicted")

        await hub.setForeground(false)
        await clock.settle()
        await hub.setForeground(true)
        let opened2 = await waitUntilCondition { driver.openCalls.count == 2 }
        XCTAssertTrue(opened2, "Background -> active cycle after evicted must reopen stream")
        stream2.send(SseFrame(event: "ready"))
        let healthy2 = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(healthy2)
    }

    func testForbidden403BlocksUntilSessionEpochChanges() async {
        let clock = FakeRealtimeClock()
        let driver = MockSseHubDriver()
        driver.enqueue { _ in .rejected(statusCode: 403, code: "FORBIDDEN") }
        let stream2 = driver.enqueueOpen()

        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: clock, initiallyForeground: true)
        await hub.setSession(sessionA)

        let subTask = Task {
            let stream = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in stream {}
        }
        defer { subTask.cancel() }

        let forbidden = await waitUntilCondition { await hub.health() == .unhealthy(.forbidden) }
        XCTAssertTrue(forbidden)

        await clock.advance(by: .seconds(300))
        await hub.setForeground(false)
        await hub.setForeground(true)
        await hub.setSession(sessionA)
        await clock.advance(by: .seconds(60))
        XCTAssertEqual(driver.openCalls.count, 1, "403 must block reconnects while session epoch is unchanged")

        await hub.setSession(sessionA2)
        let reopened = await waitUntilCondition { driver.openCalls.count == 2 }
        XCTAssertTrue(reopened, "New session epoch must clear 403 block and open stream")
        stream2.send(SseFrame(event: "ready"))
        let healthy = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(healthy)
    }

    func testTopicKeyFilteringResyncAndStoppedSubscriberNeverRestarts() async {
        let clock = FakeRealtimeClock()
        let driver = MockSseHubDriver()
        let stream1 = driver.enqueueOpen()

        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: clock, initiallyForeground: true)
        await hub.setSession(sessionA)

        let subA = LockedBox<[SyncReason]>([])
        let subB = LockedBox<[SyncReason]>([])

        let taskA = Task {
            let stream = await hub.subscribe(topic: .attempt, key: "att-A")
            for await reasons in stream {
                subA.append(contentsOf: reasons)
            }
        }
        let taskB = Task {
            let stream = await hub.subscribe(topic: .attempt, key: "att-B")
            for await reasons in stream {
                subB.append(contentsOf: reasons)
            }
        }
        defer {
            taskA.cancel()
            taskB.cancel()
        }

        let opened = await waitUntilCondition { driver.openCalls.count == 1 }
        XCTAssertTrue(opened)
        stream1.send(SseFrame(event: "ready"))
        let gotReady = await waitUntilCondition { subA.snapshot().count == 1 && subB.snapshot().count == 1 }
        XCTAssertTrue(gotReady)

        // Frame for key B must not trigger key A.
        stream1.send(SseFrame(event: "attempt", key: "att-B"))
        let gotB = await waitUntilCondition { subB.snapshot().count == 2 }
        XCTAssertTrue(gotB)
        await clock.settle()
        XCTAssertEqual(subA.snapshot().count, 1, "Wrong key frame must not trigger subscriber A")

        // resync triggers all active subscribers once.
        stream1.send(SseFrame(event: "resync"))
        let gotResync = await waitUntilCondition {
            subA.snapshot().last == .resync && subB.snapshot().last == .resync
        }
        XCTAssertTrue(gotResync)

        // Unsubscribing B prevents further frames from reaching B.
        taskB.cancel()
        await clock.settle()
        let bCountAfterStop = subB.snapshot().count
        stream1.send(SseFrame(event: "attempt", key: "att-B"))
        stream1.send(SseFrame(event: "attempt", key: "att-A"))
        let gotA = await waitUntilCondition { subA.snapshot().count == 3 }
        XCTAssertTrue(gotA)
        XCTAssertEqual(subB.snapshot().count, bCountAfterStop, "Stopped subscriber must not receive frames")
    }

    func testBackgroundDuringConnectingPreventsStreamAndLogoutStopsBackoff() async {
        let clock = FakeRealtimeClock()
        let driver = MockSseHubDriver()
        let openGate = TestAsyncGate()
        let lateStream = MockSseStreamController()

        driver.enqueue { session in
            await openGate.enterAndWait()
            return .open(principal: session.principal, frames: lateStream.stream, close: { lateStream.markClosed() })
        }

        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: clock, initiallyForeground: true)
        await hub.setSession(sessionA)

        let subTask = Task {
            let stream = await hub.subscribe(topic: .attempt, key: "att-1")
            for await _ in stream {}
        }
        defer { subTask.cancel() }

        await openGate.waitUntilEntered()
        await hub.setForeground(false)
        await openGate.release()

        let closed = await waitUntilCondition { lateStream.isClosed }
        XCTAssertTrue(closed, "Stream completing after backgrounding must be closed immediately")
        let healthAfterBg = await hub.health()
        XCTAssertEqual(healthAfterBg, .idle)

        // Logout clears session and prevents backoff from ever reconnecting.
        await hub.setSession(nil)
        await hub.setForeground(true)
        await clock.advance(by: .seconds(600))
        XCTAssertEqual(driver.openCalls.count, 1, "Signed-out hub must never open stream after backoff")
    }

    @MainActor
    func testSyncGateCoalescesMultipleInFlightReasonsIntoSingleFollowUp() async {
        let gate = TestAsyncGate()
        var runCount = 0
        var batches: [[SyncReason]] = []

        let syncGate = RealtimeSyncGate { _, reasons in
            runCount += 1
            batches.append(reasons)
            if runCount == 1 {
                await gate.enterAndWait()
            }
        }

        syncGate.request(.signal)
        await gate.waitUntilEntered()

        syncGate.request(.signal)
        syncGate.request(.push)
        syncGate.request(.resync)
        syncGate.request(.signal)

        await gate.release()
        let finished = await waitUntilCondition { await MainActor.run { runCount == 2 } }
        XCTAssertTrue(finished)
        XCTAssertEqual(runCount, 2, "Multiple reasons during in-flight GET must produce exactly one follow-up GET")
        XCTAssertEqual(batches[0], [.signal])
        XCTAssertEqual(batches[1], [.signal, .push, .resync])
    }

    @MainActor
    func testSyncGateResetDuringInFlightLoadDoesNotCorruptNewLoop() async {
        let gate1 = TestAsyncGate()
        let gate2 = TestAsyncGate()
        let gate3 = TestAsyncGate()

        var startedCount = 0
        var postResetActive = 0
        var postResetMaxConcurrent = 0

        let syncGate = RealtimeSyncGate { _, _ in
            startedCount += 1
            let callIndex = startedCount
            if callIndex >= 2 {
                postResetActive += 1
                postResetMaxConcurrent = max(postResetMaxConcurrent, postResetActive)
            }
            defer {
                if callIndex >= 2 {
                    postResetActive -= 1
                }
            }

            switch callIndex {
            case 1:
                // Simulate a load that finishes cleanly after cancellation (like executeUnreadRefresh swallowing errors).
                await gate1.enterAndWait()
            case 2:
                await gate2.enterAndWait()
            default:
                await gate3.enterAndWait()
            }
        }

        syncGate.request(.signal)
        await gate1.waitUntilEntered()
        XCTAssertEqual(startedCount, 1)

        // Reset while load #1 is in flight, then start load #2.
        syncGate.reset()
        syncGate.request(.signal)
        await gate2.waitUntilEntered()
        XCTAssertEqual(startedCount, 2)

        // When load #1 exits after reset, it must NOT overwrite isRunning of load #2.
        await gate1.release()
        for _ in 0..<15 { await Task.yield() }

        syncGate.request(.push)
        for _ in 0..<15 { await Task.yield() }
        XCTAssertEqual(startedCount, 2, "Stale drainLoop exit after reset must not allow a concurrent load #3 while load #2 is running")
        XCTAssertEqual(postResetMaxConcurrent, 1)

        await gate2.release()
        await gate3.waitUntilEntered()
        XCTAssertEqual(startedCount, 3)
        XCTAssertEqual(postResetMaxConcurrent, 1)
        await gate3.release()
    }

    func testOpenStreamHangingPastReadyTimeoutMarksUnhealthyAndConsecutive401BacksOff() async {
        // Part A: openStream hanging before response headers times out at 10s into .unhealthy(.readyTimeout).
        do {
            let clock = FakeRealtimeClock()
            let driver = MockSseHubDriver()
            let openCancelled = LockedBox<Bool>(false)
            driver.enqueue { _ in
                do {
                    try await Task.sleep(for: .seconds(120))
                } catch is CancellationError {
                    openCancelled.set(true)
                    throw CancellationError()
                }
                return .rejected(statusCode: 503, code: nil)
            }

            let hub = RealtimeHub(openStream: driver.makeOpener(), clock: clock, initiallyForeground: true)
            await hub.setSession(sessionA)
            let subTask = Task {
                let s = await hub.subscribe(topic: .attempt, key: "att-hang")
                for await _ in s {}
            }
            defer { subTask.cancel() }

            let opened = await waitUntilCondition { driver.openCalls.count == 1 }
            XCTAssertTrue(opened)
            await clock.waitForWaiter(duration: .seconds(10))
            await clock.advance(by: .seconds(10))

            let timedOut = await waitUntilCondition { await hub.health() == .unhealthy(.readyTimeout) }
            XCTAssertTrue(timedOut, "Hanging openStream past 10s must enter .unhealthy(.readyTimeout)")
            let cancelled = await waitUntilCondition { openCancelled.snapshot() }
            XCTAssertTrue(cancelled, "Ready timeout must cancel the hung openStream task")
        }

        // Part B: Consecutive 401 rejections back off 5s -> 10s instead of looping every 5s.
        do {
            let clock = FakeRealtimeClock()
            let driver = MockSseHubDriver()
            driver.enqueue { _ in .rejected(statusCode: 401, code: "UNAUTHENTICATED") }
            driver.enqueue { _ in .rejected(statusCode: 401, code: "UNAUTHENTICATED") }
            let stream3 = driver.enqueueOpen()

            let hub = RealtimeHub(openStream: driver.makeOpener(), clock: clock, initiallyForeground: true)
            await hub.setSession(sessionA)
            let subTask = Task {
                let s = await hub.subscribe(topic: .learnerBell, key: nil)
                for await _ in s {}
            }
            defer { subTask.cancel() }

            let first401 = await waitUntilCondition {
                let h = await hub.health()
                return driver.openCalls.count == 1
                    && h == .unhealthy(.closed)
                    && clock.recordedSleepDurations.last == .seconds(5)
                    && clock.hasActiveWaiter(duration: .seconds(5))
                    && clock.activeWaiterCount == 1
            }
            XCTAssertTrue(first401)
            await clock.advance(by: .seconds(5))

            let second401 = await waitUntilCondition {
                let h = await hub.health()
                return driver.openCalls.count == 2
                    && h == .unhealthy(.closed)
                    && clock.recordedSleepDurations.last == .seconds(10)
                    && clock.hasActiveWaiter(duration: .seconds(10))
                    && clock.activeWaiterCount == 1
            }
            XCTAssertTrue(second401, "First 401 reconnect fires at 5s and schedules 10s backoff")
            await clock.advance(by: .seconds(5))
            await clock.settle()
            XCTAssertEqual(driver.openCalls.count, 2, "Second 401 must back off to 10s, not retry at 5s")

            await clock.advance(by: .seconds(5))
            let thirdOpen = await waitUntilCondition { driver.openCalls.count == 3 }
            XCTAssertTrue(thirdOpen, "Second 401 reconnect fires at 10s")
            stream3.send(SseFrame(event: "ready"))
            let healthy = await waitUntilCondition { await hub.health().isHealthy }
            XCTAssertTrue(healthy)
        }
    }

    func testSubscriptionLifecycleEarlyCancelMidLoopCancelAndHubDeinit() async {
        // (a) Creating a stream then dropping it or cancelling before for-await must unregister subscriber cleanly.
        do {
            let driver = MockSseHubDriver()
            let stream1 = driver.enqueueOpen()
            let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock(), initiallyForeground: true)
            await hub.setSession(sessionA)

            do {
                let droppedStream = await hub.subscribe(topic: .learnerBell, key: nil)
                _ = droppedStream
            }
            let zeroedDrop = await waitUntilCondition { await hub.subscriberCount() == 0 }
            XCTAssertTrue(zeroedDrop, "Dropping stream before for-await must unregister subscriber")

            let holdGate = TestAsyncGate()
            let cancelledBeforeLoop = Task {
                let stream = await hub.subscribe(topic: .learnerBell, key: nil)
                await holdGate.enterAndWait()
                for await _ in stream {}
            }
            await holdGate.waitUntilEntered()
            let countWhileHeld = await hub.subscriberCount()
            XCTAssertEqual(countWhileHeld, 1)
            cancelledBeforeLoop.cancel()
            await holdGate.release()
            _ = await cancelledBeforeLoop.value

            let zeroedCancel = await waitUntilCondition { await hub.subscriberCount() == 0 }
            XCTAssertTrue(zeroedCancel, "Cancelling task before entering for-await must unregister subscriber")
            let closed = await waitUntilCondition { driver.openCalls.isEmpty || stream1.isClosed }
            XCTAssertTrue(closed)
            let health = await hub.health()
            XCTAssertEqual(health, .idle)
        }

        // (b) Cancelling mid-loop preserves previously yielded signals and unregisters subscriber cleanly.
        do {
            let driver = MockSseHubDriver()
            let stream1 = driver.enqueueOpen()
            let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock(), initiallyForeground: true)
            await hub.setSession(sessionA)

            let received = LockedBox<[SyncReason]>([])
            let subTask = Task {
                let stream = await hub.subscribe(topic: .attempt, key: "att-mid")
                for await reasons in stream {
                    received.append(contentsOf: reasons)
                }
            }
            let opened = await waitUntilCondition { driver.openCalls.count == 1 }
            XCTAssertTrue(opened)
            stream1.send(SseFrame(event: "ready"))
            stream1.send(SseFrame(event: "attempt", key: "att-mid"))
            let gotBoth = await waitUntilCondition {
                let snap = received.snapshot()
                return snap.contains(.ready) && snap.contains(.signal)
            }
            XCTAssertTrue(gotBoth, "Signals yielded before mid-loop cancel must not be lost")

            subTask.cancel()
            _ = await subTask.value
            let zeroed = await waitUntilCondition { await hub.subscriberCount() == 0 }
            XCTAssertTrue(zeroed, "Cancelling mid-loop must unregister subscriber")
            let closed = await waitUntilCondition { stream1.isClosed }
            XCTAssertTrue(closed, "Last subscriber leaving must close active stream")
        }

        // (c) Releasing hub while subscribe and healthStream listeners are suspended in for-await must finish both and close SSE.
        do {
            let driver = MockSseHubDriver()
            let stream1 = driver.enqueueOpen()
            var hub: RealtimeHub? = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock(), initiallyForeground: true)
            await hub?.setSession(sessionA)

            let subStream = await hub!.subscribe(topic: .learnerBell, key: nil)
            let healthStream = await hub!.healthStream()

            let opened = await waitUntilCondition { driver.openCalls.count == 1 }
            XCTAssertTrue(opened)
            stream1.send(SseFrame(event: "ready"))
            let becameHealthy: Bool
            do {
                let currentHub = hub
                becameHealthy = await waitUntilCondition { await currentHub?.health().isHealthy == true }
            }
            XCTAssertTrue(becameHealthy)

            let subFinished = LockedBox<Bool>(false)
            let healthFinished = LockedBox<Bool>(false)
            let subTask = Task {
                for await _ in subStream {}
                subFinished.set(true)
            }
            let healthTask = Task {
                for await _ in healthStream {}
                healthFinished.set(true)
            }
            defer {
                subTask.cancel()
                healthTask.cancel()
            }

            for _ in 0..<15 { await Task.yield() }

            hub = nil

            let subExited = await waitUntilCondition(timeoutSeconds: 1.0) { subFinished.snapshot() }
            XCTAssertTrue(subExited, "Deallocating RealtimeHub must finish active subscribe streams so listeners do not hang")
            let healthExited = await waitUntilCondition(timeoutSeconds: 1.0) { healthFinished.snapshot() }
            XCTAssertTrue(healthExited, "Deallocating RealtimeHub must finish active healthStream listeners so they do not hang")
            let closed = await waitUntilCondition(timeoutSeconds: 1.0) { stream1.isClosed }
            XCTAssertTrue(closed, "Deallocating RealtimeHub must invoke activeClose on open SSE connection")
        }
    }
}
