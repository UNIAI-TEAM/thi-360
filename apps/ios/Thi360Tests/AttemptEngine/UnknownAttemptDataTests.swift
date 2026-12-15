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

        let loaded = await clock.waitUntil {
            engine.state.attempt?.state == .UNKNOWN_DEFAULT
        }
        XCTAssertTrue(loaded, "Engine must load attempt with UNKNOWN_DEFAULT state")
        try await Task.sleep(for: .milliseconds(100))

        XCTAssertNil(engine.state.closed, "Unknown attempt state must NOT mark attempt as closed")
        XCTAssertEqual(engine.state.session, .readOnly(.unsupportedAttemptState))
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

        let loaded = await clock.waitUntil {
            engine.state.attempt != nil
        }
        XCTAssertTrue(loaded)
        try await Task.sleep(for: .milliseconds(150))

        XCTAssertNil(engine.state.closed)
        XCTAssertEqual(server.callCount(for: .saveAnswers), 0, "Must not send saveAnswers for part in unknown state")

        let ui = PlayerUI.make(state: engine.state, layout: .compact, local: PlayerLocalUI())
        XCTAssertTrue(ui.isActivePartUnsupported, "Single part in unknown state must set isActivePartUnsupported")

        for locale in [AppLocale.vi, .en] {
            let (win, vc) = PlayerViewTestHost.host(
                PlayerView(
                    attemptId: server.attemptId,
                    engineState: engine.state,
                    localUI: PlayerLocalUI(),
                    bodies: [:],
                    locale: locale,
                    idiomOverride: .phone
                ),
                size: CGSize(width: 390, height: 844),
                locale: locale
            )
            defer { win.isHidden = true }
            let node = try XCTUnwrap(PlayerViewTestHost.findNode(id: "player.content.unsupportedPart", in: vc.view, window: win))
            XCTAssertTrue(node.label.contains(UnknownDataStrings.updateToView(locale: locale)))
        }

        let persistedDrafts = await draftStore.loadDrafts(attemptId: server.attemptId, knownItemIds: [itemId])
        XCTAssertNotNil(persistedDrafts[itemId], "Local draft in unknown-state part must be preserved")
        XCTAssertEqual(persistedDrafts[itemId]?.seq, 9)
    }

    func testUnknownSaveResultStatusDoesNotLoopSaveAnswersAndPreservesDraft() async throws {
        let clock = TestEngineClock()
        let (_, store, dir) = try AttemptEngineTestHarness.makeStore()
        defer { try? FileManager.default.removeItem(at: dir) }
        let (connectivity, _) = AttemptEngineTestHarness.makeConnectivity()

        let server = try FakeAttemptServer(initialStateVariant: "in-progress-per-part", clock: clock)
        let itemId = try XCTUnwrap(server.leafItemIds().first)

        let engine = AttemptEngine(
            attemptId: server.attemptId,
            accountId: "account-A",
            api: server.makeAttemptAPI(),
            store: store,
            clock: clock,
            connectivity: connectivity
        )
        defer { engine.dispose() }

        let claimed = await clock.waitUntil { engine.state.activeSessionId != nil }
        XCTAssertTrue(claimed)

        server.enqueue(
            .saveAnswers,
            try .json(
                statusCode: 200,
                object: [
                    "serverNow": FakeAttemptServer.isoString(server.currentServerNow),
                    "results": [
                        [
                            "itemId": itemId,
                            "seq": 1,
                            "status": "FUTURE_SAVE_STATUS",
                            "reason": NSNull()
                        ]
                    ]
                ]
            )
        )

        engine.answer(itemId: itemId, value: .singleChoice(optionId: "a"))
        let savedOnce = await clock.waitUntil {
            server.callCount(for: .saveAnswers) == 1
        }
        XCTAssertTrue(savedOnce)
        await engine.waitForIdleForTesting()
        await clock.advance(by: .seconds(15))
        await clock.settle(yields: 10)

        XCTAssertEqual(
            server.callCount(for: .saveAnswers),
            1,
            "UNKNOWN_DEFAULT save status must not trigger an infinite saveAnswers retry loop"
        )
        XCTAssertNotEqual(
            engine.state.save,
            .saving,
            "Save status must not stay stuck in .saving after an UNKNOWN_DEFAULT save result"
        )
        let draftStore = DraftStore(store: store)
        let preserved = await draftStore.loadDrafts(attemptId: server.attemptId, knownItemIds: [itemId])
        XCTAssertEqual(preserved[itemId]?.answer, .singleChoice(optionId: "a"))

        // Returning to foreground / reconnect flushes the unacked draft without needing a re-edit.
        engine.setForeground(false)
        let retriedOnFlush = await clock.waitUntil {
            server.callCount(for: .saveAnswers) == 2 && engine.state.answers[itemId]?.sync == .saved
        }
        XCTAssertTrue(
            retriedOnFlush,
            "Unacked draft from UNKNOWN_DEFAULT must be retried on subsequent flushNow without re-editing the item"
        )
        XCTAssertEqual(engine.state.save, .saved)
        engine.setForeground(true)

        // Subsequent user edit still flushes normally when server returns SAVED.
        engine.answer(itemId: itemId, value: .singleChoice(optionId: "b"))
        let savedSecond = await clock.waitUntil {
            server.callCount(for: .saveAnswers) >= 3 && engine.state.answers[itemId]?.sync == .saved
        }
        XCTAssertTrue(savedSecond)
    }

    func testRefreshFromUnknownAttemptStateToInProgressRecoversEditingAndFlushesDraftAndFlag() async throws {
        let clock = TestEngineClock()
        let baseNow = FlexibleISO8601DateTranscoder.parse("2026-11-20T10:00:00Z")!
        let (_, store, dir) = try AttemptEngineTestHarness.makeStore()
        defer { try? FileManager.default.removeItem(at: dir) }
        let (connectivity, _) = AttemptEngineTestHarness.makeConnectivity()

        let server = try FakeAttemptServer(
            initialStateVariant: "in-progress-shared",
            initialServerNow: baseNow,
            clock: clock
        )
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

        let loadedUnknown = await clock.waitUntil {
            engine.state.session == .readOnly(.unsupportedAttemptState)
        }
        XCTAssertTrue(loadedUnknown)
        let unknownUI = PlayerUI.make(
            state: engine.state,
            layout: .compact,
            local: PlayerLocalUI()
        )
        XCTAssertEqual(unknownUI.surface, .unsupportedAttemptState)

        server.mutateState { json in
            json["state"] = "IN_PROGRESS"
        }

        engine.refresh()
        let recovered = await clock.waitUntil {
            if case .editing = engine.state.session {
                return server.callCount(for: .saveAnswers) >= 1 && engine.state.answers[itemId]?.sync == .saved
            }
            return false
        }
        XCTAssertTrue(
            recovered,
            "Refreshing after attempt returns to IN_PROGRESS must reclaim editing session and flush preserved draft"
        )
        if case .editing = engine.state.session {
            // Expected editing session recovered.
        } else {
            XCTFail("Expected .editing session after refresh to IN_PROGRESS, got \(engine.state.session)")
        }
        let recoveredUI = PlayerUI.make(
            state: engine.state,
            layout: .compact,
            local: PlayerLocalUI()
        )
        XCTAssertEqual(recoveredUI.surface, .active)

        let saveCalls = server.calls(for: .saveAnswers)
        XCTAssertGreaterThanOrEqual(saveCalls.count, 1)
        let sentFlag = saveCalls.contains { call in
            guard let json = call.decodedJSON(),
                  let flags = json["flags"] as? [[String: Any]]
            else { return false }
            return flags.contains { ($0["itemId"] as? String) == itemId && ($0["flagged"] as? Bool) == true }
        }
        XCTAssertTrue(sentFlag, "Preserved dirtyFlag must be flushed after recovering to IN_PROGRESS")

        await clock.advance(by: .seconds(30))
        let heartbeatResumed = await clock.waitUntil {
            server.callCount(for: .heartbeat) >= 1
        }
        XCTAssertTrue(heartbeatResumed, "Heartbeat loop must resume after recovering to IN_PROGRESS")
    }

    func testUnknownHeartbeatStateStopsHeartbeatWithoutClosingOrDeletingDraft() async throws {
        let clock = TestEngineClock()
        let baseNow = FlexibleISO8601DateTranscoder.parse("2026-11-20T10:00:00Z")!
        let (_, store, dir) = try AttemptEngineTestHarness.makeStore()
        defer { try? FileManager.default.removeItem(at: dir) }
        let (connectivity, _) = AttemptEngineTestHarness.makeConnectivity()

        let server = try FakeAttemptServer(
            initialStateVariant: "in-progress-shared",
            initialServerNow: baseNow,
            clock: clock
        )
        let itemId = try XCTUnwrap(server.leafItemIds().first)
        let partId = server.partId(at: 0)

        let engine = AttemptEngine(
            attemptId: server.attemptId,
            accountId: "account-A",
            api: server.makeAttemptAPI(),
            store: store,
            clock: clock,
            connectivity: connectivity
        )
        defer { engine.dispose() }

        let claimed = await clock.waitUntil { engine.state.activeSessionId != nil }
        XCTAssertTrue(claimed)

        let draftStore = DraftStore(store: store)
        try await draftStore.saveDraft(
            ItemDraftRecord(
                itemId: itemId,
                partId: partId,
                seq: 3,
                answer: .singleChoice(optionId: "a"),
                flagged: false,
                dirtyAnswer: true,
                dirtyFlag: false
            ),
            attemptId: server.attemptId
        )

        server.enqueue(
            .heartbeat,
            try .fixture(operationId: Operations.heartbeat.id, status: 200, variant: "") { obj in
                obj["serverNow"] = FakeAttemptServer.isoString(baseNow.addingTimeInterval(35))
                obj["state"] = "FUTURE_HEARTBEAT_STATE"
            }
        )
        server.mutateState { json in
            json["state"] = "FUTURE_ATTEMPT_STATE"
        }

        await clock.advance(by: .seconds(30))
        let heartbeatFired = await clock.waitUntil {
            server.callCount(for: .heartbeat) == 1
        }
        XCTAssertTrue(heartbeatFired)
        await clock.advance(by: .seconds(90))
        await clock.settle(yields: 10)

        XCTAssertEqual(server.callCount(for: .heartbeat), 1, "Unknown heartbeat state must stop heartbeat loop")
        XCTAssertNil(engine.state.closed, "Unknown heartbeat state must NOT close attempt")
        let drafts = await draftStore.loadDrafts(attemptId: server.attemptId, knownItemIds: [itemId])
        XCTAssertNotNil(drafts[itemId], "Unknown heartbeat state must preserve local draft")
    }

    func testUnknownStateDuringReconcileAfterSubmitPreservesDraftAndDoesNotClose() async throws {
        let clock = TestEngineClock()
        let (_, store, dir) = try AttemptEngineTestHarness.makeStore()
        defer { try? FileManager.default.removeItem(at: dir) }
        let (connectivity, _) = AttemptEngineTestHarness.makeConnectivity()

        let server = try FakeAttemptServer(initialStateVariant: "in-progress-shared", clock: clock)
        let itemId = try XCTUnwrap(server.leafItemIds().first)

        let engine = AttemptEngine(
            attemptId: server.attemptId,
            accountId: "account-A",
            api: server.makeAttemptAPI(),
            store: store,
            clock: clock,
            connectivity: connectivity
        )
        defer { engine.dispose() }

        let claimed = await clock.waitUntil { engine.state.activeSessionId != nil }
        XCTAssertTrue(claimed)

        engine.answer(itemId: itemId, value: .shortAnswer(text: "draft-before-submit"))
        await clock.settle(yields: 8)

        // Submit fails with network timeout, then reconcile's GET /state sees an unknown attempt state.
        server.enqueue(.submit, .networkError(.timedOut))
        server.mutateState { json in
            json["state"] = "FUTURE_ATTEMPT_STATE"
        }

        engine.submit()
        let unconfirmed = await clock.waitUntil {
            engine.state.command == .unconfirmed(.submit)
        }
        XCTAssertTrue(unconfirmed)
        await engine.waitForIdleForTesting()

        engine.reconcile()
        let reconciled = await clock.waitUntil {
            engine.state.attempt?.state == .UNKNOWN_DEFAULT && engine.state.command == .idle
        }
        XCTAssertTrue(reconciled)
        await clock.settle(yields: 10)

        XCTAssertNil(engine.state.closed, "Reconcile seeing UNKNOWN_DEFAULT must NOT mark attempt closed")
        XCTAssertEqual(engine.state.session, .readOnly(.unsupportedAttemptState))
        let draftStore = DraftStore(store: store)
        let preserved = await draftStore.loadDrafts(attemptId: server.attemptId, knownItemIds: [itemId])
        XCTAssertEqual(preserved[itemId]?.answer, .shortAnswer(text: "draft-before-submit"))
    }

    func testUnsupportedQuestionItemIsExcludedFromWritesWhileSiblingQuestionSavesNormally() async throws {
        let clock = TestEngineClock()
        let (_, store, dir) = try AttemptEngineTestHarness.makeStore()
        defer { try? FileManager.default.removeItem(at: dir) }
        let (connectivity, _) = AttemptEngineTestHarness.makeConnectivity()

        let server = try FakeAttemptServer(initialStateVariant: "in-progress-per-part", clock: clock)
        let items = server.leafItemIds(inPartIndex: 0)
        XCTAssertGreaterThanOrEqual(items.count, 2)
        let unsupportedId = items[0]
        let siblingId = items[1]

        server.mutateState { json in
            guard var parts = json["parts"] as? [[String: Any]],
                  var partItems = parts[0]["items"] as? [[String: Any]]
            else { return }
            for idx in partItems.indices where partItems[idx]["itemId"] as? String == unsupportedId {
                partItems[idx]["questionType"] = "FUTURE_QUESTION_TYPE"
                partItems[idx]["body"] = ["type": "FUTURE_BODY_TYPE", "customField": 42]
                partItems[idx]["answer"] = ["type": "FUTURE_ANSWER_TYPE", "blob": "abc"]
            }
            parts[0]["items"] = partItems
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

        let claimed = await clock.waitUntil { engine.state.activeSessionId != nil }
        XCTAssertTrue(claimed)

        let loadedItem = try XCTUnwrap(
            engine.state.attempt?.parts?.first?.items?.first(where: { $0.itemId == unsupportedId })
        )
        let mappedQuestion = QuestionItemMapper.map(
            item: loadedItem,
            body: nil,
            studentAnswer: engine.state.answers[unsupportedId]?.value
        )
        if case let .unsupported(id, _, _, _, _) = mappedQuestion {
            XCTAssertEqual(id, unsupportedId)
        } else {
            XCTFail("Expected unsupported QuestionItem for future questionType, got \(mappedQuestion)")
        }
        XCTAssertEqual(engine.state.answers[unsupportedId]?.value?.isUnsupported, true)
        XCTAssertThrowsError(try JSONEncoder().encode(AnswerValue.unsupported(rawType: "FUTURE_ANSWER_TYPE")))

        // Attempting to write an unsupported answer is ignored; sibling question saves normally.
        engine.answer(itemId: unsupportedId, value: .unsupported(rawType: "FUTURE_ANSWER_TYPE"))
        engine.answer(itemId: siblingId, value: .singleChoice(optionId: "a"))

        let siblingSaved = await clock.waitUntil {
            engine.state.answers[siblingId]?.sync == .saved && server.callCount(for: .saveAnswers) >= 1
        }
        XCTAssertTrue(siblingSaved)

        for call in server.calls(for: .saveAnswers) {
            let body = try XCTUnwrap(call.decodedJSON())
            let entries = body["answers"] as? [[String: Any]] ?? []
            XCTAssertFalse(
                entries.contains(where: { ($0["itemId"] as? String) == unsupportedId }),
                "Unsupported item must never be included in saveAnswers"
            )
        }
    }

    func testReloadReceivingDelayedInProgressAfterSubmitPreservesClosedReason() async throws {
        let clock = TestEngineClock()
        let (_, store, dir) = try AttemptEngineTestHarness.makeStore()
        defer { try? FileManager.default.removeItem(at: dir) }
        let (connectivity, _) = AttemptEngineTestHarness.makeConnectivity()

        let server = try FakeAttemptServer(initialStateVariant: "in-progress-shared", clock: clock)
        let engine = AttemptEngine(
            attemptId: server.attemptId,
            accountId: "account-A",
            api: server.makeAttemptAPI(),
            store: store,
            clock: clock,
            connectivity: connectivity
        )
        defer { engine.dispose() }

        let claimed = await clock.waitUntil { engine.state.activeSessionId != nil }
        XCTAssertTrue(claimed)

        var staleInProgress = try AttemptFixtureCatalog.loadJSONObject(
            operationId: Operations.getState.id,
            status: 200,
            variant: "in-progress-shared"
        )
        staleInProgress["attemptId"] = server.attemptId
        staleInProgress["serverNow"] = FakeAttemptServer.isoString(server.currentServerNow)
        server.enqueue(.getState, try .json(statusCode: 200, object: staleInProgress))

        engine.submit()
        let reloaded = await clock.waitUntil {
            server.callCount(for: .submit) == 1
                && server.callCount(for: .getState) >= 2
                && engine.state.command == .idle
        }
        XCTAssertTrue(reloaded)
        await engine.waitForIdleForTesting()

        XCTAssertEqual(engine.state.session, .readOnly(.closed(.submitted)))
        XCTAssertEqual(
            engine.state.closed,
            .submitted,
            "Delayed IN_PROGRESS reload after submit must not wipe state.closed"
        )
    }

    func testNoOpFlagCallAfterUnknownSaveResultDoesNotLeaveSaveStatusStuckInSaving() async throws {
        let clock = TestEngineClock()
        let (_, store, dir) = try AttemptEngineTestHarness.makeStore()
        defer { try? FileManager.default.removeItem(at: dir) }
        let (connectivity, _) = AttemptEngineTestHarness.makeConnectivity()

        let server = try FakeAttemptServer(initialStateVariant: "in-progress-per-part", clock: clock)
        let items = server.leafItemIds(inPartIndex: 0)
        XCTAssertGreaterThanOrEqual(items.count, 2)
        let itemA = items[0]
        let itemB = items[1]

        let engine = AttemptEngine(
            attemptId: server.attemptId,
            accountId: "account-A",
            api: server.makeAttemptAPI(),
            store: store,
            clock: clock,
            connectivity: connectivity
        )
        defer { engine.dispose() }

        let claimed = await clock.waitUntil { engine.state.activeSessionId != nil }
        XCTAssertTrue(claimed)

        server.enqueue(
            .saveAnswers,
            try .json(
                statusCode: 200,
                object: [
                    "serverNow": FakeAttemptServer.isoString(server.currentServerNow),
                    "results": [
                        [
                            "itemId": itemA,
                            "seq": 1,
                            "status": "FUTURE_SAVE_STATUS",
                            "reason": NSNull()
                        ]
                    ]
                ]
            )
        )

        engine.answer(itemId: itemA, value: .singleChoice(optionId: "a"))
        let savedOnce = await clock.waitUntil { server.callCount(for: .saveAnswers) == 1 }
        XCTAssertTrue(savedOnce)
        await engine.waitForIdleForTesting()
        XCTAssertEqual(engine.state.save, .unsaved(.serverError))

        // No-op flag call matching serverFlagged == false (dirtyFlag == false) must not clear unackedSeqs.
        engine.flag(itemId: itemB, flagged: false)
        await clock.settle(yields: 10)

        XCTAssertEqual(
            engine.state.save,
            .unsaved(.serverError),
            "No-op flag call must not clear unackedSeqs and leave save status stuck in .saving"
        )
        XCTAssertEqual(server.callCount(for: .saveAnswers), 1)
    }
}
