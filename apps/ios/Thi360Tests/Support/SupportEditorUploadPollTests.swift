import Foundation
import XCTest
@testable import Thi360

@MainActor
final class SupportEditorUploadPollTests: XCTestCase {
    private func pendingFile(_ id: String = "f-1") -> SupportAttachment {
        SupportAttachment(id: id, suffix: "png", fileID: UUID(), state: "PENDING", name: "photo.png")
    }

    func testHealthyChannelKeepsOriginalScheduleAndNoExtraGetWithoutSignal() async {
        let driver = MockSseHubDriver()
        let stream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))

        let preSub = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { preSub.cancel() }
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        stream.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        let clock = FakeRealtimeClock()
        let poller = SupportUploadPoller(
            messageKey: "msg-1",
            delaysSeconds: SupportFormatting.pendingPollDelaysSeconds,
            clock: clock,
            realtimeHub: hub
        )

        var checkCount = 0
        let runTask = Task {
            await poller.run(
                initialPending: [pendingFile()],
                checkStatus: { file in
                    checkCount += 1
                    // Return nil (404) on check 2 to verify 404 keeps the file queued for later ticks.
                    if checkCount == 2 {
                        return nil
                    }
                    return file
                },
                onUpdate: { _ in }
            )
        }

        // Expect exact [1.5, 3, 5, 8] schedule with zero extra GETs when no signal arrives.
        let delays: [Duration] = [.milliseconds(1500), .seconds(3), .seconds(5), .seconds(8)]
        for (idx, delay) in delays.enumerated() {
            await clock.waitForWaiter()
            await clock.advance(by: delay)
            let expected = idx + 1
            let reached = await waitUntilCondition { await MainActor.run { checkCount == expected } }
            XCTAssertTrue(reached, "Scheduled check \(expected) must fire at delay \(delay)")
        }

        await runTask.value
        XCTAssertEqual(checkCount, 4, "Without signal, must stop after 4 scheduled checks with zero extra GETs")
        XCTAssertEqual(clock.recordedSleepDurations, delays)
    }

    func testSignalDuringFinalInFlightGetRunsExactlyOneMakeupGet() async {
        let driver = MockSseHubDriver()
        let stream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))

        let preSub = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { preSub.cancel() }
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        stream.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        let clock = FakeRealtimeClock()
        let lastGetGate = TestAsyncGate()
        let poller = SupportUploadPoller(
            messageKey: "msg-final",
            delaysSeconds: SupportFormatting.pendingPollDelaysSeconds,
            clock: clock,
            realtimeHub: hub
        )

        var checkCount = 0
        var lastState = "PENDING"
        let runTask = Task {
            await poller.run(
                initialPending: [pendingFile()],
                checkStatus: { file in
                    checkCount += 1
                    if checkCount == 4 {
                        await lastGetGate.enterAndWait()
                        return file
                    }
                    if checkCount == 5 {
                        var ready = file
                        ready.state = "READY"
                        return ready
                    }
                    return file
                },
                onUpdate: { updated in
                    lastState = updated.state
                }
            )
        }

        for delay in [Duration.milliseconds(1500), .seconds(3), .seconds(5)] {
            await clock.waitForWaiter()
            await clock.advance(by: delay)
        }
        await clock.waitForWaiter()
        await clock.advance(by: .seconds(8))
        await lastGetGate.waitUntilEntered()
        XCTAssertEqual(checkCount, 4)

        // Signal arrives while the final (4th) GET is in flight -> exactly ONE makeup GET after it returns PENDING.
        stream.send(SseFrame(event: "support.upload", key: "msg-final"))
        stream.send(SseFrame(event: "support.upload", key: "msg-final"))
        await clock.settle()

        await lastGetGate.release()
        await runTask.value

        XCTAssertEqual(checkCount, 5, "Signal during final in-flight GET returning PENDING must run exactly one makeup GET")
        XCTAssertEqual(lastState, "READY")
    }

    func testChannelFallbackDoesNotAddExtraGetOnFiniteSchedule() async {
        let driver = MockSseHubDriver()
        let stream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))

        let preSub = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { preSub.cancel() }
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        stream.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        let clock = FakeRealtimeClock()
        let poller = SupportUploadPoller(
            messageKey: "msg-fb",
            delaysSeconds: SupportFormatting.pendingPollDelaysSeconds,
            clock: clock,
            realtimeHub: hub
        )

        var checkCount = 0
        let runTask = Task {
            await poller.run(
                initialPending: [pendingFile()],
                checkStatus: { file in
                    checkCount += 1
                    return file
                },
                onUpdate: { _ in }
            )
        }

        await clock.waitForWaiter()
        // Drop channel from healthy to unhealthy while waiting for first 1.5s sleep -> NO extra GET!
        stream.finish()
        let becameUnhealthy = await waitUntilCondition { await !hub.health().isHealthy }
        XCTAssertTrue(becameUnhealthy)
        await clock.settle()
        XCTAssertEqual(checkCount, 0, "#23 must not add an immediate GET on channel fallback")

        for delay in [Duration.milliseconds(1500), .seconds(3), .seconds(5), .seconds(8)] {
            await clock.waitForWaiter()
            await clock.advance(by: delay)
        }
        await runTask.value
        XCTAssertEqual(checkCount, 4)
    }

    func testCancellationStopsImmediatelyAndCoalescesSignalsDuringSignalTriggeredGet() async {
        // Part A: Cancelling the parent task exits immediately without advancing clock and unsubscribes from hub.
        do {
            let driver = MockSseHubDriver()
            let stream = driver.enqueueOpen()
            let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
            await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))

            let preSub = Task {
                let s = await hub.subscribe(topic: .learnerBell, key: nil)
                for await _ in s {}
            }
            defer { preSub.cancel() }
            _ = await waitUntilCondition { driver.openCalls.count == 1 }
            stream.send(SseFrame(event: "ready"))
            _ = await waitUntilCondition { await hub.health().isHealthy }

            let clock = FakeRealtimeClock()
            let poller = SupportUploadPoller(
                messageKey: "msg-cancel",
                delaysSeconds: SupportFormatting.pendingPollDelaysSeconds,
                clock: clock,
                realtimeHub: hub
            )

            let finished = LockedBox<Bool>(false)
            let runTask = Task {
                await poller.run(
                    initialPending: [pendingFile()],
                    checkStatus: { file in file },
                    onUpdate: { _ in }
                )
                finished.set(true)
            }
            defer {
                runTask.cancel()
                Task {
                    await clock.advance(by: .seconds(30))
                }
            }

            await clock.waitForWaiter()
            let subAttached = await waitUntilCondition { await hub.subscriberCount() == 2 }
            XCTAssertTrue(subAttached)

            runTask.cancel()
            let exitedPromptly = await waitUntilCondition(timeoutSeconds: 0.4) { finished.snapshot() }
            XCTAssertTrue(exitedPromptly, "Cancelling SupportUploadPoller.run must exit immediately without waiting for remaining sleep delays")
            XCTAssertEqual(clock.activeWaiterCount, 0, "Cancelled poller must immediately cancel pending clock sleep")
            let unsubscribed = await waitUntilCondition(timeoutSeconds: 0.4) { await hub.subscriberCount() == 1 }
            XCTAssertTrue(unsubscribed, "Cancelled poller must immediately release its RealtimeHub subscriber")
        }

        // Part B: Three support.upload signals arriving during a signal-triggered in-flight GET coalesce into strictly 1 makeup GET (total 2, not 4).
        do {
            let driver = MockSseHubDriver()
            let stream = driver.enqueueOpen()
            let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
            await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))

            let preSub = Task {
                let s = await hub.subscribe(topic: .learnerBell, key: nil)
                for await _ in s {}
            }
            defer { preSub.cancel() }
            _ = await waitUntilCondition { driver.openCalls.count == 1 }
            stream.send(SseFrame(event: "ready"))
            _ = await waitUntilCondition { await hub.health().isHealthy }

            let clock = FakeRealtimeClock()
            let firstGetGate = TestAsyncGate()
            let poller = SupportUploadPoller(
                messageKey: "msg-coalesce",
                delaysSeconds: SupportFormatting.pendingPollDelaysSeconds,
                clock: clock,
                realtimeHub: hub
            )

            let checkCount = LockedBox<Int>(0)
            let runTask = Task {
                await poller.run(
                    initialPending: [pendingFile()],
                    checkStatus: { file in
                        let current = checkCount.modify { value in
                            value += 1
                            return value
                        }
                        if current == 1 {
                            await firstGetGate.enterAndWait()
                        }
                        return file
                    },
                    onUpdate: { _ in }
                )
            }
            defer {
                runTask.cancel()
                Task {
                    await firstGetGate.release()
                    await clock.advance(by: .seconds(30))
                }
            }

            await clock.waitForWaiter()
            let subAttached = await waitUntilCondition { await hub.subscriberCount() == 2 }
            XCTAssertTrue(subAttached)

            let sentinelCount = LockedBox<Int>(0)
            let sentinelSub = Task {
                let s = await hub.subscribe(topic: .supportUpload, key: "msg-coalesce")
                for await _ in s {
                    sentinelCount.modify { $0 += 1 }
                }
            }
            defer { sentinelSub.cancel() }
            _ = await waitUntilCondition { await hub.subscriberCount() == 3 }

            // Signal #1 opens GET #1; signals #2, #3, #4 arrive while GET #1 is in flight.
            stream.send(SseFrame(event: "support.upload", key: "msg-coalesce"))
            await firstGetGate.waitUntilEntered()
            XCTAssertEqual(checkCount.snapshot(), 1)

            stream.send(SseFrame(event: "support.upload", key: "msg-coalesce"))
            stream.send(SseFrame(event: "support.upload", key: "msg-coalesce"))
            stream.send(SseFrame(event: "support.upload", key: "msg-coalesce"))
            let allDelivered = await waitUntilCondition { sentinelCount.snapshot() == 4 }
            XCTAssertTrue(allDelivered)
            await clock.settle(turns: 30)

            await firstGetGate.release()
            let ranMakeup = await waitUntilCondition { checkCount.snapshot() >= 2 }
            XCTAssertTrue(ranMakeup)
            await clock.settle()
            XCTAssertEqual(checkCount.snapshot(), 2, "3 signals arriving during a signal-triggered in-flight GET must coalesce into strictly 1 makeup GET (total 2)")
        }
    }
}
