import Foundation
import HTTPTypes
import OpenAPIRuntime
import XCTest
@testable import Thi360

@MainActor
final class WaitingRetryTests: XCTestCase {
    func testPrepareRetryUsesFreshIdempotencyKeyMovesStartContextAndHandlesStaleReload() async throws {
        let perPartData = try PrepareTestFixtures.loadIndexedData(
            operationId: Operations.prepare.id,
            status: 200,
            variant: "per-part"
        )
        let abortedStart = try PrepareTestFixtures.makeStartData(
            status: 200,
            variant: "aborted",
            attemptId: "att-old-1"
        )
        let restartedStarting = try PrepareTestFixtures.makeStartData(
            status: 202,
            variant: "starting",
            attemptId: "att-new-2"
        )
        let startStep = LockedStep()
        let clock = VirtualPrepareClock()

        let stack = try PrepareTestStackFactory.makeStack { transport in
            transport.registerJSON(
                method: .get,
                path: "/api/v1/me/entitlements/ent-retry/prepare",
                data: perPartData
            )
            transport.register(method: .post, path: "/api/v1/me/attempts") { _ in
                let step = startStep.next()
                var headers = HTTPFields()
                headers[.contentType] = "application/json"
                if step == 1 {
                    return (HTTPResponse(status: .ok, headerFields: headers), HTTPBody(abortedStart))
                }
                return (HTTPResponse(status: .accepted, headerFields: headers), HTTPBody(restartedStarting))
            }
        }
        defer { PrepareTestStackFactory.cleanup(stack) }

        let vm = PrepareViewModel(
            entitlementId: "ent-retry",
            api: stack.api,
            startContextStore: stack.startContextStore,
            clock: clock,
            localeProvider: { .vi }
        )
        defer { vm.clear() }

        await vm.loadIfNeeded()
        await vm.startAttemptAndWait()

        XCTAssertEqual(vm.state.waiting, .failed(abortReason: "GENERATION_FAILED"))
        XCTAssertEqual(vm.state.waitingAttemptId, "att-old-1")
        let savedOld = await stack.startContextStore.read(attemptId: "att-old-1")
        XCTAssertNotNil(savedOld)

        await vm.retryFromWaitingAndWait()

        XCTAssertEqual(vm.state.waitingAttemptId, "att-new-2")
        if case .polling = vm.state.waiting {} else {
            XCTFail("Expected polling phase after retry returned 202 STARTING, got \(String(describing: vm.state.waiting))")
        }

        let startRequests = stack.transport.requests(method: .post, path: "/api/v1/me/attempts")
        XCTAssertEqual(startRequests.count, 2)
        let key1 = startRequests[0].headers[HTTPField.Name("Idempotency-Key")!]
        let key2 = startRequests[1].headers[HTTPField.Name("Idempotency-Key")!]
        XCTAssertNotNil(key1)
        XCTAssertNotNil(key2)
        XCTAssertNotEqual(key1, key2, "Retry after ABORTED must use a new Idempotency-Key per B1.13")

        let oldCtxAfterMove = await stack.startContextStore.read(attemptId: "att-old-1")
        let newCtxAfterMove = await stack.startContextStore.read(attemptId: "att-new-2")
        XCTAssertNil(oldCtxAfterMove, "Old attempt StartContext must be deleted after move")
        XCTAssertEqual(newCtxAfterMove?.entitlementId, "00000000-0000-7000-8000-000000000001")

        let staleData = try PrepareTestFixtures.loadIndexedData(
            operationId: Operations.start.id,
            status: 409,
            variant: "preparation-stale"
        )
        var openStartingJSON = try PrepareTestFixtures.loadJSONObject(
            operationId: Operations.prepare.id,
            status: 200,
            variant: "per-part"
        )
        openStartingJSON["openAttempt"] = [
            "attemptId": "att-stale-1",
            "state": "STARTING"
        ]
        let openStartingData = try PrepareTestFixtures.encodeJSON(openStartingJSON)
        let abortedPoll = try PrepareTestFixtures.makeAttemptStateData(
            variant: "aborted",
            attemptId: "att-stale-1"
        )
        let stack2 = try PrepareTestStackFactory.makeStack { transport in
            transport.registerJSON(
                method: .get,
                path: "/api/v1/me/entitlements/ent-stale/prepare",
                data: openStartingData
            )
            transport.registerJSON(
                method: .get,
                path: "/api/v1/me/attempts/att-stale-1",
                data: abortedPoll
            )
            transport.registerJSON(
                method: .post,
                path: "/api/v1/me/attempts",
                statusCode: 409,
                data: staleData
            )
        }
        defer { PrepareTestStackFactory.cleanup(stack2) }

        let clock2 = VirtualPrepareClock()
        let vm2 = PrepareViewModel(
            entitlementId: "ent-stale",
            api: stack2.api,
            startContextStore: stack2.startContextStore,
            clock: clock2
        )
        defer { vm2.clear() }

        await vm2.loadIfNeeded()
        await clock2.advance(by: 1.0)
        XCTAssertEqual(vm2.state.waiting, .failed(abortReason: "STALE_STARTING"))

        openStartingJSON["openAttempt"] = NSNull()
        let reloadedData = try PrepareTestFixtures.encodeJSON(openStartingJSON)
        stack2.transport.registerJSON(
            method: .get,
            path: "/api/v1/me/entitlements/ent-stale/prepare",
            data: reloadedData
        )

        await vm2.retryFromWaitingAndWait()
        XCTAssertNil(vm2.state.waiting, "PREPARATION_STALE retry must return to Prepare screen")
        XCTAssertEqual(vm2.state.gate, .open)
    }

    func testPlayerOriginRetryMissingContextGoesToMyExamsAndStalePreparationOpensPrepareAndStopsOldPoller() async throws {
        let staleData = try PrepareTestFixtures.loadIndexedData(
            operationId: Operations.start.id,
            status: 409,
            variant: "preparation-stale"
        )
        let noAttemptsLeftData = try PrepareTestFixtures.loadIndexedData(
            operationId: Operations.start.id,
            status: 409,
            variant: "no-attempts-left"
        )
        let restartedData = try PrepareTestFixtures.makeStartData(
            status: 202,
            variant: "starting",
            attemptId: "att-player-new"
        )

        let stack = try PrepareTestStackFactory.makeStack { transport in
            transport.registerJSON(
                method: .post,
                path: "/api/v1/me/attempts",
                statusCode: 409,
                data: staleData
            )
        }
        defer { PrepareTestStackFactory.cleanup(stack) }

        let retry = WaitingRetry(
            startCommand: StartCommand(api: stack.api),
            startContextStore: stack.startContextStore
        )

        let noContextOutcome = await retry.retry(attemptId: "att-missing", origin: .player)
        XCTAssertEqual(noContextOutcome, .goToMyExams, "Player origin without StartContext must go to my-exams")

        let ctx = StartContext(
            entitlementId: "ent-player-1",
            examTitle: "Đề thi mẫu",
            examKindLabel: "HSA"
        )
        try await stack.startContextStore.save(ctx, attemptId: "att-player-1")

        let staleOutcome = await retry.retry(attemptId: "att-player-1", origin: .player)
        XCTAssertEqual(staleOutcome, .openPrepare(entitlementId: "ent-player-1"))

        stack.transport.registerJSON(
            method: .post,
            path: "/api/v1/me/attempts",
            statusCode: 409,
            data: noAttemptsLeftData
        )
        let noAttemptsOutcome = await retry.retry(attemptId: "att-player-1", origin: .player)
        XCTAssertEqual(noAttemptsOutcome, .refused(.noAttemptsLeft))

        stack.transport.registerJSON(
            method: .post,
            path: "/api/v1/me/attempts",
            statusCode: 202,
            data: restartedData
        )
        let startingPoll = try PrepareTestFixtures.makeAttemptStateData(variant: "starting", attemptId: "att-player-1")
        stack.transport.registerJSON(
            method: .get,
            path: "/api/v1/me/attempts/att-player-1",
            data: startingPoll
        )

        let clock = VirtualPrepareClock()
        var restartedIds: [String] = []
        let controller = AttemptWaitingController(
            attemptId: "att-player-1",
            context: ctx,
            origin: .player,
            initialPhase: .polling(elapsed: 0),
            api: stack.api,
            startContextStore: stack.startContextStore,
            clock: clock,
            onReady: { _ in },
            onRestarted: { restartedIds.append($0) },
            onOpenPrepare: { _ in },
            onMyExams: {}
        )
        defer { controller.stop() }

        controller.startIfNeeded(isForeground: true)
        await clock.advance(by: 1.0)
        let pollsBeforeRestart = stack.transport.requests(method: .get, path: "/api/v1/me/attempts/att-player-1").count
        XCTAssertEqual(pollsBeforeRestart, 1)

        controller.retry()
        let restarted = await clock.waitUntil { !restartedIds.isEmpty }
        XCTAssertTrue(restarted)
        XCTAssertEqual(restartedIds, ["att-player-new"])

        await clock.advance(by: 10.0)
        let pollsAfterRestart = stack.transport.requests(method: .get, path: "/api/v1/me/attempts/att-player-1").count
        XCTAssertEqual(pollsAfterRestart, pollsBeforeRestart, "Old attempt poller MUST stop before calling onRestarted")

        let movedContext = await stack.startContextStore.read(attemptId: "att-player-new")
        let oldContext = await stack.startContextStore.read(attemptId: "att-player-1")
        XCTAssertEqual(movedContext, ctx)
        XCTAssertNil(oldContext)
    }

    func testPrepareRetryPrefersTheFreshlyLoadedPreparationToken() async throws {
        let (_, fresh) = try PrepareTestFixtures.mutatePrepare(variant: "per-part") { $0["preparationToken"] = "fresh-proof" }
        let restarted = try PrepareTestFixtures.makeStartData(status: 202, variant: "starting", attemptId: "att-fresh-2")
        let stack = try PrepareTestStackFactory.makeStack { transport in
            transport.registerJSON(method: .post, path: "/api/v1/me/attempts", statusCode: 202, data: restarted)
        }
        defer { PrepareTestStackFactory.cleanup(stack) }
        let stale = StartContext(entitlementId: fresh.entitlementId, examTitle: "Đề thi mẫu", examKindLabel: "HSA",
                                 preparationToken: "stale-proof")
        try await stack.startContextStore.save(stale, attemptId: "att-fresh-1")
        let retry = WaitingRetry(startCommand: StartCommand(api: stack.api), startContextStore: stack.startContextStore)

        let outcome = await retry.retry(attemptId: "att-fresh-1", origin: .prepare, prepareResponse: fresh, inMemoryContext: stale)

        guard case let .restarted(newAttemptId, _, context) = outcome else { return XCTFail("Unexpected \(outcome)") }
        XCTAssertEqual(newAttemptId, "att-fresh-2")
        XCTAssertEqual(context?.preparationToken, "fresh-proof")
        let request = try XCTUnwrap(stack.transport.requests(method: .post, path: "/api/v1/me/attempts").first)
        let body = try XCTUnwrap(JSONSerialization.jsonObject(with: XCTUnwrap(request.bodyData)) as? [String: Any])
        XCTAssertEqual(body["preparationToken"] as? String, "fresh-proof")
        let moved = await stack.startContextStore.read(attemptId: "att-fresh-2")
        XCTAssertEqual(moved?.preparationToken, "fresh-proof")
    }
}

private final class LockedStep: @unchecked Sendable {
    private let lock = NSLock()
    private var step = 0

    func next() -> Int {
        lock.lock()
        defer { lock.unlock() }
        step += 1
        return step
    }
}
