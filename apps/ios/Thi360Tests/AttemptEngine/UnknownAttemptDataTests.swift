import Foundation
import XCTest
@testable import Thi360

@MainActor
final class UnknownAttemptDataTests: XCTestCase {
    func testAttemptWireEnumsDecodeUnknownWithoutThrowingAndRejectEncoding() throws {
        let decoder = JSONDecoder()
        let encoder = JSONEncoder()
        let unknown = Data(#""FUTURE_ATTEMPT_VALUE""#.utf8)

        let attemptState = try decoder.decode(WireEnum.AttemptStateResponseState.self, from: unknown)
        XCTAssertEqual(attemptState, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(attemptState))

        let partState = try decoder.decode(WireEnum.AttemptPartStateViewState.self, from: unknown)
        XCTAssertEqual(partState, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(partState))

        let questionType = try decoder.decode(WireEnum.AttemptItemViewQuestionType.self, from: unknown)
        XCTAssertEqual(questionType, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(questionType))

        let heartbeatState = try decoder.decode(WireEnum.HeartbeatResponseState.self, from: unknown)
        XCTAssertEqual(heartbeatState, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(heartbeatState))

        let finalStatus = try decoder.decode(WireEnum.FinalAnswerResultStatus.self, from: unknown)
        XCTAssertEqual(finalStatus, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(finalStatus))
    }

    func testUnknownAttemptStatePreservesLocalDraftAndDoesNotCloseAttempt() async throws {
        let clock = TestEngineClock()
        let (_, store, dir) = try AttemptEngineTestHarness.makeStore()
        defer { try? FileManager.default.removeItem(at: dir) }
        let (connectivity, _) = AttemptEngineTestHarness.makeConnectivity()

        let server = try FakeAttemptServer(initialStateVariant: "in-progress-shared", clock: clock)
        let itemId = try XCTUnwrap(server.leafItemIds().first)
        let partId = server.partId(at: 0)

        let draftStore = DraftStore(store: store)
        try await draftStore.saveDraft(
            ItemDraftRecord(
                itemId: itemId,
                partId: partId,
                seq: 7,
                answer: .singleChoice(optionId: "b"),
                flagged: true,
                dirtyAnswer: true,
                dirtyFlag: true
            ),
            attemptId: server.attemptId
        )

        server.mutateState { json in
            json["state"] = "FUTURE_ATTEMPT_STATE"
        }

        let engine = AttemptEngine(
            attemptId: server.attemptId,
            accountId: "account-A",
            api: server.makeAttemptAPI(),
            store: store,
            clock: clock,
            connectivity: connectivity
        )
        defer { engine.dispose() }

        let loaded = await AttemptEngineTestHarness.waitUntil(timeoutSeconds: 3) {
            engine.state.attempt?.state == .UNKNOWN_DEFAULT
        }
        XCTAssertTrue(loaded, "Engine must load attempt with UNKNOWN_DEFAULT state")
        try await Task.sleep(for: .milliseconds(100))

        XCTAssertNil(engine.state.closed, "Unknown attempt state must NOT mark attempt as closed")
        XCTAssertEqual(server.callCount(for: .saveAnswers), 0, "Unknown attempt state must NOT send saveAnswers")
        XCTAssertEqual(server.callCount(for: .submit), 0, "Unknown attempt state must NOT submit attempt")
        XCTAssertEqual(server.callCount(for: .finishPart), 0, "Unknown attempt state must NOT finish part")

        let persistedDrafts = await draftStore.loadDrafts(attemptId: server.attemptId, knownItemIds: [itemId])
        XCTAssertNotNil(persistedDrafts[itemId], "Local draft must be preserved when attempt state is unknown")
        XCTAssertEqual(persistedDrafts[itemId]?.answer, .singleChoice(optionId: "b"))
        XCTAssertEqual(persistedDrafts[itemId]?.seq, 7)
    }

    func testUnknownPartStateInOpenAttemptPreservesLocalDraftAndSendsNoWritesForThatPart() async throws {
        let clock = TestEngineClock()
        let (_, store, dir) = try AttemptEngineTestHarness.makeStore()
        defer { try? FileManager.default.removeItem(at: dir) }
        let (connectivity, _) = AttemptEngineTestHarness.makeConnectivity()

        let server = try FakeAttemptServer(initialStateVariant: "in-progress-shared", clock: clock)
        let itemId = try XCTUnwrap(server.leafItemIds().first)
        let partId = server.partId(at: 0)

        let draftStore = DraftStore(store: store)
        try await draftStore.saveDraft(
            ItemDraftRecord(
                itemId: itemId,
                partId: partId,
                seq: 9,
                answer: .singleChoice(optionId: "c"),
                flagged: false,
                dirtyAnswer: true,
                dirtyFlag: false
            ),
            attemptId: server.attemptId
        )

        server.mutateState { json in
            guard var parts = json["parts"] as? [[String: Any]], !parts.isEmpty else { return }
            parts[0]["state"] = "FUTURE_PART_STATE"
            json["parts"] = parts
        }

        let engine = AttemptEngine(
            attemptId: server.attemptId,
            accountId: "account-A",
            api: server.makeAttemptAPI(),
            store: store,
            clock: clock,
            connectivity: connectivity
        )
        defer { engine.dispose() }

        let loaded = await AttemptEngineTestHarness.waitUntil(timeoutSeconds: 3) {
            engine.state.attempt != nil
        }
        XCTAssertTrue(loaded)
        try await Task.sleep(for: .milliseconds(150))

        XCTAssertNil(engine.state.closed)
        XCTAssertEqual(server.callCount(for: .saveAnswers), 0, "Must not send saveAnswers for part in unknown state")

        let persistedDrafts = await draftStore.loadDrafts(attemptId: server.attemptId, knownItemIds: [itemId])
        XCTAssertNotNil(persistedDrafts[itemId], "Local draft in unknown-state part must be preserved")
        XCTAssertEqual(persistedDrafts[itemId]?.seq, 9)
    }
}
