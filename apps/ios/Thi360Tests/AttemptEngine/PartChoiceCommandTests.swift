import Foundation
import os
import XCTest
@testable import Thi360

@MainActor
final class PartChoiceCommandTests: XCTestCase {
    func testChoosePartIdempotencyRefusalsPollingAndRetryGeneration() async throws {
        let clock = TestEngineClock()
        let baseNow = FlexibleISO8601DateTranscoder.parse("2026-11-20T10:00:00Z")!
        let (_, store, dir) = try AttemptEngineTestHarness.makeStore()
        defer { try? FileManager.default.removeItem(at: dir) }
        let (connectivity, _) = AttemptEngineTestHarness.makeConnectivity()

        let server = try FakeAttemptServer(
            initialStateVariant: "awaiting-choice",
            initialServerNow: baseNow,
            clock: clock,
            mutateInitialState: { json in
                if var parts = json["parts"] as? [[String: Any]] {
                    for idx in parts.indices where parts[idx]["state"] as? String == "AWAITING_CHOICE" {
                        parts[idx]["choiceDeadlineAt"] = FakeAttemptServer.isoString(baseNow.addingTimeInterval(600))
                    }
                    json["parts"] = parts
                }
            }
        )

        let keyCounter = OSAllocatedUnfairLock(initialState: 0)
        let engine = AttemptEngine(
            attemptId: server.attemptId,
            accountId: "account-A",
            api: server.makeAttemptAPI(),
            store: store,
            clock: clock,
            connectivity: connectivity,
            idempotencyKeyGenerator: {
                let next = keyCounter.withLock { value in
                    value += 1
                    return value
                }
                return "idem-key-\(next)"
            }
        )
        defer { engine.dispose() }

        let asyncAssertResult1 = await clock.waitUntil { engine.state.activeSessionId != nil }
        XCTAssertTrue(asyncAssertResult1)
        let choicePartId = try XCTUnwrap(engine.state.attempt?.parts?.first { $0.state == .AWAITING_CHOICE }?.partId)

        server.enqueue(.confirmPartChoice, .networkError(.timedOut))
        engine.choosePart(partId: choicePartId, optionCode: "SCI", subjectCodes: ["LY", "HOA", "SINH"])
        let asyncAssertResult2 = await clock.waitUntil {
            server.callCount(for: .confirmPartChoice) == 1
                && engine.state.command == .refused(code: "NETWORK_ERROR")
        }
        XCTAssertTrue(asyncAssertResult2)
        await engine.waitForIdleForTesting()

        server.enqueue(.confirmPartChoice, .networkError(.timedOut))
        engine.choosePart(partId: choicePartId, optionCode: "SCI", subjectCodes: ["LY", "HOA", "SINH"])
        let asyncAssertResult3 = await clock.waitUntil {
            server.callCount(for: .confirmPartChoice) == 2
                && engine.state.command == .refused(code: "NETWORK_ERROR")
        }
        XCTAssertTrue(asyncAssertResult3)
        await engine.waitForIdleForTesting()

        let callsChoice = server.calls(for: .confirmPartChoice)
        XCTAssertEqual(callsChoice[0].idempotencyKeyHeader, callsChoice[1].idempotencyKeyHeader, "Same choice retry must keep Idempotency-Key")
        XCTAssertEqual(callsChoice[0].decodedJSON()?["optionCode"] as? String, "SCI")
        XCTAssertEqual(callsChoice[0].decodedJSON()?["subjectCodes"] as? [String], ["LY", "HOA", "SINH"])

        engine.choosePart(partId: choicePartId, optionCode: "ENG", subjectCodes: nil)
        let asyncAssertResult4 = await clock.waitUntil {
            server.callCount(for: .confirmPartChoice) == 3
                && engine.state.command == .idle
                && engine.state.attempt?.parts?.first(where: { $0.partId == choicePartId })?.state == .GENERATING
                && clock.recordedSleepCount(for: .milliseconds(1500)) >= 1
        }
        XCTAssertTrue(asyncAssertResult4)
        await engine.waitForIdleForTesting()
        XCTAssertNotEqual(
            server.calls(for: .confirmPartChoice)[2].idempotencyKeyHeader,
            callsChoice[0].idempotencyKeyHeader,
            "Changed choice must rotate Idempotency-Key"
        )

        let getsBeforeGenPoll = server.callCount(for: .getState)
        let genSleepsBefore = clock.recordedSleepCount(for: .milliseconds(1500))
        await clock.advance(by: .milliseconds(1499))
        XCTAssertEqual(server.callCount(for: .getState), getsBeforeGenPoll)
        await clock.advance(by: .milliseconds(1))
        let asyncAssertResult5 = await clock.waitUntil {
            server.callCount(for: .getState) == getsBeforeGenPoll + 1
                && clock.recordedSleepCount(for: .milliseconds(1500)) >= genSleepsBefore + 1
        }
        XCTAssertTrue(asyncAssertResult5)
        await clock.advance(by: .milliseconds(1500))
        let asyncAssertResult6 = await clock.waitUntil {
            server.callCount(for: .getState) == getsBeforeGenPoll + 2
                && clock.recordedSleepCount(for: .milliseconds(1500)) >= genSleepsBefore + 2
        }
        XCTAssertTrue(asyncAssertResult6)

        server.mutateState { json in
            if var parts = json["parts"] as? [[String: Any]] {
                for idx in parts.indices where parts[idx]["partId"] as? String == choicePartId {
                    parts[idx]["state"] = "GENERATION_FAILED"
                }
                json["parts"] = parts
            }
        }
        await clock.advance(by: .milliseconds(1500))
        let asyncAssertResult7 = await clock.waitUntil {
            engine.state.attempt?.parts?.first(where: { $0.partId == choicePartId })?.state == .GENERATION_FAILED
        }
        XCTAssertTrue(asyncAssertResult7)

        let getsWhileFailed = server.callCount(for: .getState)
        await clock.advance(by: .seconds(15))
        XCTAssertEqual(server.callCount(for: .getState), getsWhileFailed, "GENERATION_FAILED must never auto-poll")

        server.enqueue(.retryPartGeneration, try .serverError(statusCode: 503))
        engine.retryGeneration(partId: choicePartId)
        let asyncAssertResult8 = await clock.waitUntil {
            server.callCount(for: .retryPartGeneration) == 1
                && engine.state.command == .refused(code: "SERVICE_UNAVAILABLE")
        }
        XCTAssertTrue(asyncAssertResult8)
        await engine.waitForIdleForTesting()
        let keyRetry1 = server.calls(for: .retryPartGeneration)[0].idempotencyKeyHeader

        engine.retryGeneration(partId: choicePartId)
        let asyncAssertResult9 = await clock.waitUntil {
            server.callCount(for: .retryPartGeneration) == 2 && engine.state.command == .idle
        }
        XCTAssertTrue(asyncAssertResult9)
        await engine.waitForIdleForTesting()
        let keyRetry2 = server.calls(for: .retryPartGeneration)[1].idempotencyKeyHeader
        XCTAssertEqual(keyRetry1, keyRetry2, "Retry after 5xx must reuse Idempotency-Key")

        server.enqueue(
            .retryPartGeneration,
            try .fixture(operationId: Operations.retryPartGeneration.id, status: 409, variant: "part-generating")
        )
        let reloadsBeforePartGen = server.callCount(for: .getState)
        engine.retryGeneration(partId: choicePartId)
        let asyncAssertResult10 = await clock.waitUntil {
            server.callCount(for: .retryPartGeneration) == 3
                && engine.state.command == .refused(code: "PART_GENERATING")
                && server.callCount(for: .getState) > reloadsBeforePartGen
        }
        XCTAssertTrue(asyncAssertResult10)
        await engine.waitForIdleForTesting()
        XCTAssertNotEqual(server.calls(for: .retryPartGeneration)[2].idempotencyKeyHeader, keyRetry2)

        let timeoutClock = TestEngineClock()
        let (_, store2, dir2) = try AttemptEngineTestHarness.makeStore()
        defer { try? FileManager.default.removeItem(at: dir2) }
        let timeoutServer = try FakeAttemptServer(
            initialStateVariant: "awaiting-choice",
            initialServerNow: baseNow,
            clock: timeoutClock,
            mutateInitialState: { json in
                if var parts = json["parts"] as? [[String: Any]] {
                    for idx in parts.indices where parts[idx]["state"] as? String == "AWAITING_CHOICE" {
                        parts[idx]["choiceDeadlineAt"] = FakeAttemptServer.isoString(baseNow.addingTimeInterval(5))
                    }
                    json["parts"] = parts
                }
            }
        )
        let timeoutEngine = AttemptEngine(
            attemptId: timeoutServer.attemptId,
            accountId: "account-A",
            api: timeoutServer.makeAttemptAPI(),
            store: store2,
            clock: timeoutClock,
            connectivity: connectivity
        )
        defer { timeoutEngine.dispose() }
        let asyncAssertResult11 = await timeoutClock.waitUntil { timeoutEngine.state.activeSessionId != nil }
        XCTAssertTrue(asyncAssertResult11)

        let pId = try XCTUnwrap(timeoutEngine.state.attempt?.parts?.first { $0.state == .AWAITING_CHOICE }?.partId)
        timeoutServer.enqueue(
            .confirmPartChoice,
            try .fixture(operationId: Operations.confirmPartChoice.id, status: 409, variant: "choice-locked")
        )
        let reloadsBeforeLocked = timeoutServer.callCount(for: .getState)
        timeoutEngine.choosePart(partId: pId, optionCode: "ENG")
        let asyncAssertResult12 = await timeoutClock.waitUntil {
            timeoutEngine.state.command == .refused(code: "CHOICE_LOCKED")
                && timeoutServer.callCount(for: .getState) > reloadsBeforeLocked
        }
        XCTAssertTrue(asyncAssertResult12)
        await timeoutEngine.waitForIdleForTesting()

        let getsBeforeTimeout = timeoutServer.callCount(for: .getState)
        await timeoutClock.advance(by: .seconds(5))
        let pollScheduled = await timeoutClock.waitUntil {
            timeoutClock.recordedSleepCount(for: .milliseconds(500)) >= 1
        }
        XCTAssertTrue(pollScheduled)
        XCTAssertEqual(timeoutServer.callCount(for: .getState), getsBeforeTimeout)

        await timeoutClock.advance(by: .milliseconds(500))
        let asyncAssertResult13 = await timeoutClock.waitUntil {
            timeoutServer.callCount(for: .getState) == getsBeforeTimeout + 1
                && timeoutClock.recordedSleepCount(for: .seconds(2)) >= 1
        }
        XCTAssertTrue(asyncAssertResult13)

        await timeoutClock.advance(by: .milliseconds(1999))
        XCTAssertEqual(timeoutServer.callCount(for: .getState), getsBeforeTimeout + 1)
        await timeoutClock.advance(by: .milliseconds(1))
        let asyncAssertResult14 = await timeoutClock.waitUntil {
            timeoutServer.callCount(for: .getState) == getsBeforeTimeout + 2
                && timeoutClock.recordedSleepCount(for: .seconds(2)) >= 2
        }
        XCTAssertTrue(asyncAssertResult14)

        try timeoutServer.setState(variant: "closed-choice-timeout")
        await timeoutClock.advance(by: .seconds(2))
        let asyncAssertResult15 = await timeoutClock.waitUntil { timeoutEngine.state.closed == .choiceTimeout }
        XCTAssertTrue(asyncAssertResult15)
        let getsAfterClose = timeoutServer.callCount(for: .getState)
        await timeoutClock.advance(by: .seconds(10))
        XCTAssertEqual(timeoutServer.callCount(for: .getState), getsAfterClose)
    }

    func testRealtimeAttemptKeyIsolatesAttemptsAAndBAndDisposeStopsReloads() async throws {
        let driver = MockSseHubDriver()
        let sseStream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
        await hub.setSession(RealtimeSessionContext(accountId: "account-A", principal: "p1", epoch: 1))
        let preSub = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { preSub.cancel() }
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        sseStream.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        let clock = TestEngineClock()
        let serverA = try FakeAttemptServer(initialStateVariant: "generating", clock: clock)
        let (_, store, dir) = try AttemptEngineTestHarness.makeStore()
        defer { try? FileManager.default.removeItem(at: dir) }
        let (connectivity, _) = AttemptEngineTestHarness.makeConnectivity()

        let engineA = AttemptEngine(
            attemptId: serverA.attemptId,
            accountId: "account-A",
            api: serverA.makeAttemptAPI(),
            store: store,
            clock: clock,
            connectivity: connectivity,
            realtimeHub: hub
        )
        defer { engineA.dispose() }

        let claimed = await clock.waitUntil {
            if case .editing = engineA.state.session { return true }
            return false
        }
        XCTAssertTrue(claimed)
        let getsBefore = serverA.callCount(for: .getState)

        // Frame for attempt B (same owner, different key) must NOT reload attempt A.
        sseStream.send(SseFrame(event: "attempt", key: "other-attempt-B"))
        await clock.settle()
        XCTAssertEqual(serverA.callCount(for: .getState), getsBefore, "Frame for attempt B must not trigger GET on attempt A")

        // Transition serverA state and send frame for attempt A -> engineA reloads and UI state updates!
        try serverA.setState(variant: "in-progress-shared")
        sseStream.send(SseFrame(event: "attempt", key: serverA.attemptId))
        let updated = await waitUntilCondition {
            await MainActor.run {
                serverA.callCount(for: .getState) == getsBefore + 1
                    && engineA.state.attempt?.parts?.contains(where: { $0.state == .GENERATING }) == false
            }
        }
        XCTAssertTrue(updated, "Matching attempt A frame must trigger GET on AttemptEngine A and update state")

        // Leaving screen (dispose) unsubscribes -> subsequent frames for A must NOT reload!
        let getsAfterUpdate = serverA.callCount(for: .getState)
        engineA.dispose()
        sseStream.send(SseFrame(event: "attempt", key: serverA.attemptId))
        await clock.settle()
        XCTAssertEqual(serverA.callCount(for: .getState), getsAfterUpdate, "Disposed engine must not reload on subsequent frames")
    }
}
