import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class FreeOneScreenPlayerTests: XCTestCase {
    func testFreeMultiPartMergesAllPartsHidesTabsAndListsAllQuestionsInGrid() async throws {
        let harness = try PlayerTestHarness(
            initialStateVariant: "in-progress-per-part",
            mutateInitialState: { json in
                json["navigationMode"] = "FREE"
                json["timing"] = "SHARED"
                json["deadlineAt"] = FakeAttemptServer.isoString(
                    FlexibleISO8601DateTranscoder.parse("2026-11-20T11:00:00Z")!
                )
                if var parts = json["parts"] as? [[String: Any]], parts.count >= 3 {
                    let templateItem = (parts[0]["items"] as? [[String: Any]])?.first ?? [:]
                    for partIdx in 0..<3 {
                        parts[partIdx]["state"] = "OPEN"
                        parts[partIdx]["partName"] = "Phần \(partIdx + 1)"
                        parts[partIdx]["displaySegments"] = [
                            [
                                "code": "SEG_SHARED",
                                "name": "Đoạn \(partIdx + 1)",
                                "fromPosition": 1,
                                "toPosition": 2
                            ]
                        ]
                        var items: [[String: Any]] = []
                        for localIdx in 0..<2 {
                            var copy = templateItem
                            let displayNo = partIdx * 2 + localIdx + 1
                            copy["itemId"] = "free-p\(partIdx + 1)-q\(displayNo)"
                            copy["displayNo"] = displayNo
                            copy["parentItemId"] = NSNull()
                            copy["questionType"] = "SHORT_ANSWER"
                            copy["questionBody"] = ["type": "SHORT_ANSWER"]
                            copy["answer"] = NSNull()
                            copy["answerSeq"] = 0
                            items.append(copy)
                        }
                        parts[partIdx]["items"] = items
                        parts[partIdx]["questionCount"] = items.count
                    }
                    json["parts"] = parts
                }
            }
        )
        defer { harness.dispose() }
        await harness.settle()

        let bodies = harness.bodyStore.bodies(for: harness.attemptId)
        let ui = PlayerUI.make(
            state: harness.engine.state,
            layout: .compact,
            local: PlayerLocalUI(),
            bodies: bodies
        )

        XCTAssertTrue(ui.isFreeMultiPart)
        XCTAssertFalse(ui.showPartTabs)
        XCTAssertTrue(ui.partTabs.isEmpty)
        XCTAssertTrue(ui.timer.visible && ui.timer.isShared)
        XCTAssertEqual(ui.topAction, .submit)
        XCTAssertTrue(ui.topActionEnabled)

        // All 6 questions across all 3 parts appear in the unified grid with unique group keys.
        XCTAssertEqual(ui.allGridCells.count, 6)
        XCTAssertEqual(ui.totalInActivePart, 6)
        let unitGroupKeys = ui.unitGroups.map(\.key)
        XCTAssertEqual(unitGroupKeys.count, Set(unitGroupKeys).count, "All multi-part unit group keys must be unique")
        let gridGroupKeys = ui.gridGroups.map(\.key)
        XCTAssertEqual(gridGroupKeys.count, Set(gridGroupKeys).count, "All multi-part grid group keys must be unique")

        // Each unit carries its owning partId.
        let allUnits = ui.unitGroups.flatMap(\.units)
        XCTAssertEqual(allUnits.count, 6)
        let part0Id = harness.server.partId(at: 0)
        let part2Id = harness.server.partId(at: 2)
        XCTAssertEqual(allUnits.first?.partId, part0Id)
        XCTAssertEqual(allUnits.last?.partId, part2Id)

        // Answering questions in Part 1 and Part 3 persists across parts and updates submit counts across all parts.
        harness.engine.answer(itemId: "free-p1-q1", value: .shortAnswer(text: "10"))
        harness.engine.answer(itemId: "free-p3-q6", value: .shortAnswer(text: "60"))
        await harness.settle(advance: .milliseconds(700))

        let submitUI = PlayerUI.make(
            state: harness.engine.state,
            layout: .compact,
            local: PlayerLocalUI(dialog: .submit),
            bodies: bodies
        )
        XCTAssertEqual(submitUI.answeredInActivePart, 2)
        XCTAssertEqual(submitUI.totalInActivePart, 6)
        XCTAssertEqual(submitUI.submitSummary?.answeredCount, 2)
        XCTAssertEqual(submitUI.submitSummary?.blankCount, 4)
        XCTAssertEqual(submitUI.submitSummary?.totalCount, 6)
        XCTAssertEqual(submitUI.submitSummary?.partBreakdown.count, 3)

        // TopBar must not render PartTabs in FREE mode.
        let (topWin, topVC) = PlayerViewTestHost.host(
            PlayerTopBar(ui: ui, locale: .vi, onBack: {}, onToggleCollapse: {}, onAction: {})
        )
        defer { topWin.isHidden = true }
        XCTAssertNil(PlayerViewTestHost.findNode(id: "player.partTabs", in: topVC.view, window: topWin))
    }

    func testFreeMultiPartRendersInlineChoiceAndGeneratingPanelsWhileKeepingSharedTimerAndOpenPartsEditable() async throws {
        let harness = try PlayerTestHarness(
            initialStateVariant: "in-progress-per-part",
            mutateInitialState: { json in
                json["navigationMode"] = "FREE"
                json["timing"] = "SHARED"
                json["deadlineAt"] = FakeAttemptServer.isoString(
                    FlexibleISO8601DateTranscoder.parse("2026-11-20T11:00:00Z")!
                )
                if var parts = json["parts"] as? [[String: Any]], parts.count >= 3 {
                    parts[0]["state"] = "OPEN"
                    parts[1]["state"] = "AWAITING_CHOICE"
                    parts[1]["choiceDeadlineAt"] = FakeAttemptServer.isoString(
                        FlexibleISO8601DateTranscoder.parse("2026-11-20T10:15:00Z")!
                    )
                    parts[1]["items"] = []
                    parts[2]["state"] = "GENERATING"
                    parts[2]["items"] = []
                    json["parts"] = parts
                }
            }
        )
        defer { harness.dispose() }
        await harness.settle()

        let ui = PlayerUI.make(
            state: harness.engine.state,
            layout: .compact,
            local: PlayerLocalUI(),
            bodies: harness.bodyStore.bodies(for: harness.attemptId)
        )

        let part0Id = harness.server.partId(at: 0)
        let part1Id = harness.server.partId(at: 1)
        let part2Id = harness.server.partId(at: 2)

        XCTAssertTrue(ui.isFreeMultiPart)
        XCTAssertNil(ui.choicePanel, "Multi-part FREE must render choice panel inline, not full-screen")
        XCTAssertNil(ui.generationPanel, "Multi-part FREE must render generation panel inline, not full-screen")
        XCTAssertNotNil(ui.inlineChoicePanels[part1Id])
        XCTAssertNotNil(ui.inlineGenerationPanels[part2Id])
        XCTAssertTrue(ui.timer.visible && ui.timer.isShared, "SHARED timer must remain visible")
        XCTAssertEqual(ui.topAction, .submit)
        XCTAssertTrue(ui.editablePartIds.contains(part0Id))
        XCTAssertFalse(ui.editablePartIds.contains(part1Id))

        let choiceGroup = ui.unitGroups.first(where: { $0.partId == part1Id })
        XCTAssertEqual(choiceGroup?.inlinePanelKind, .choice)
        let genGroup = ui.unitGroups.first(where: { $0.partId == part2Id })
        XCTAssertEqual(genGroup?.inlinePanelKind, .generation)
    }

    func testFree150QuestionsAcrossThreePartsHasUniqueKeysAndCorrectTotalCount() throws {
        let (attempt, bodies) = try PlayerTestFixtures.decodeAttemptState(variant: "in-progress-per-part") { json in
            json["navigationMode"] = "FREE"
            json["timing"] = "SHARED"
            if var parts = json["parts"] as? [[String: Any]], parts.count >= 3 {
                let templateItem = (parts[0]["items"] as? [[String: Any]])?.first ?? [:]
                for partIdx in 0..<3 {
                    parts[partIdx]["state"] = "OPEN"
                    parts[partIdx]["partName"] = "Phần \(partIdx + 1)"
                    parts[partIdx]["displaySegments"] = []
                    var items: [[String: Any]] = []
                    for localIdx in 0..<50 {
                        var copy = templateItem
                        let displayNo = partIdx * 50 + localIdx + 1
                        copy["itemId"] = "free-150-p\(partIdx + 1)-q\(displayNo)"
                        copy["displayNo"] = displayNo
                        copy["parentItemId"] = NSNull()
                        copy["questionType"] = "SHORT_ANSWER"
                        copy["questionBody"] = ["type": "SHORT_ANSWER"]
                        items.append(copy)
                    }
                    parts[partIdx]["items"] = items
                    parts[partIdx]["questionCount"] = 50
                }
                json["parts"] = parts
            }
        }

        let parts = PartSelection.sortedParts(from: attempt)
        let groups = UnitGrouping.buildMultiPartGroups(parts: parts, bodies: bodies) { part, ord in
            part.partName ?? "#\(ord)"
        }
        XCTAssertEqual(groups.count, 3)
        let totalUnits = groups.flatMap(\.units).count
        XCTAssertEqual(totalUnits, 150)
        let allKeys = groups.flatMap(\.units).map(\.key)
        XCTAssertEqual(allKeys.count, Set(allKeys).count)
    }

    func testFreeMultiPartAudioKeepsPlayingWhenLazyRowDisappearsAndStopsOnLeaveOrBackground() async throws {
        let assetId = "00000000-0000-7000-8000-000000000008"
        let part1Id = "00000000-0000-7000-8000-00000000a101"
        let part2Id = "00000000-0000-7000-8000-00000000a102"
        let part1ItemId = "00000000-0000-7000-8000-00000000a201"
        let part2ItemId = "00000000-0000-7000-8000-00000000a202"

        let stack = try AttachmentsTestStack.make(initialStateVariant: "in-progress-shared") { json in
            json["navigationMode"] = "FREE"
            json["timing"] = "SHARED"
            json["audioPlays"] = []
            json["parts"] = [
                [
                    "partId": part1Id,
                    "ord": 1,
                    "partName": "Phần 1: Nghe",
                    "state": "OPEN",
                    "questionCount": 1,
                    "items": [
                        [
                            "itemId": part1ItemId,
                            "displayNo": 1,
                            "content": "<p>Câu nghe phần 1</p>",
                            "questionType": "SHORT_ANSWER",
                            "questionBody": ["type": "SHORT_ANSWER"],
                            "attachments": [
                                [
                                    "assetId": assetId,
                                    "fileName": "listening-part-1.wav",
                                    "mime": "audio/wav",
                                    "url": "/api/v1/me/attempts/att/assets/\(assetId)"
                                ]
                            ]
                        ]
                    ]
                ],
                [
                    "partId": part2Id,
                    "ord": 2,
                    "partName": "Phần 2: Đọc",
                    "state": "OPEN",
                    "questionCount": 1,
                    "items": [
                        [
                            "itemId": part2ItemId,
                            "displayNo": 2,
                            "content": "<p>Câu đọc phần 2</p>",
                            "questionType": "SHORT_ANSWER",
                            "questionBody": ["type": "SHORT_ANSWER"]
                        ]
                    ]
                ]
            ]
        }
        defer { stack.cleanup() }
        try stack.router.configureAsset(assetId: assetId, maxPlays: 2, durationMs: 35_000)

        let ready = await stack.clock.waitUntil { stack.engine.state.activeSessionId != nil }
        XCTAssertTrue(ready)

        let fakePlayback = FakeAudioPlaybackEngine(durationMs: 35_000, clock: stack.clock)
        let assetSource = AttemptAssetSource(
            attemptId: stack.server.attemptId,
            mobileAPIClient: stack.apiClient,
            tokenStore: stack.tokenStore,
            localeProvider: { .vi }
        )
        let liveHost = LivePlayerAttachmentHost(
            attemptId: stack.server.attemptId,
            engine: stack.engine,
            gateway: stack.makeGateway(),
            assetSource: assetSource,
            playbackEngineFactory: { fakePlayback }
        )
        defer { liveHost.close() }

        let part1Item = try XCTUnwrap(stack.engine.state.attempt?.parts?.first?.items?.first)
        let attContext = PlayerAttachmentContext(
            attemptId: stack.server.attemptId,
            partId: part1Id,
            item: part1Item,
            canInteract: true,
            isLocked: false,
            locale: .vi
        )

        // Mount Part 1 audio row via LivePlayerAttachmentHost and start playback.
        let (rowWin, _) = PlayerViewTestHost.host(
            liveHost.attachmentsView(for: attContext),
            settleSeconds: 0.1
        )
        let controller = try XCTUnwrap(liveHost.activeControllers.first)
        controller.onPrimaryAction()
        for _ in 0..<60 {
            if fakePlayback.isPlaying { break }
            try? await Task.sleep(for: .milliseconds(20))
        }
        XCTAssertTrue(fakePlayback.isPlaying, "Audio should start playing in Part 1")

        // Simulate Part 1's lazy row leaving the viewport while moving to Part 2 on the same FREE screen.
        rowWin.rootViewController = nil
        rowWin.isHidden = true
        RunLoop.main.run(until: Date().addingTimeInterval(0.08))
        stack.engine.position(partId: part2Id, itemId: part2ItemId)

        let (playerWin, _) = PlayerViewTestHost.host(
            PlayerView(
                attemptId: stack.server.attemptId,
                engineState: stack.engine.state,
                localUI: PlayerLocalUI(),
                locale: .vi
            ),
            attachmentHost: liveHost,
            settleSeconds: 0.1
        )
        XCTAssertTrue(
            fakePlayback.isPlaying,
            "Scrolling Part 1 audio row off-screen and selecting Part 2 on FREE screen must NOT stop playback"
        )
        if case .playing = controller.uiState.playbackState {
        } else {
            XCTFail("Expected controller to remain .playing, got \(controller.uiState.playbackState)")
        }

        // Actually leaving the PlayerView triggers onDisappear -> liveHost.onLeaveScreen() -> stops playback.
        playerWin.rootViewController = nil
        playerWin.isHidden = true
        RunLoop.main.run(until: Date().addingTimeInterval(0.1))
        XCTAssertFalse(fakePlayback.isPlaying, "Leaving PlayerView must stop audio playback")
        if case let .paused(_, _, reason) = controller.uiState.playbackState {
            XCTAssertEqual(reason, .leftScreen)
        } else {
            XCTFail("Expected .paused(.leftScreen) after leaving screen, got \(controller.uiState.playbackState)")
        }

        // Resume and verify app backgrounding pauses audio with .background.
        controller.onPrimaryAction()
        for _ in 0..<60 {
            if fakePlayback.isPlaying { break }
            try? await Task.sleep(for: .milliseconds(20))
        }
        XCTAssertTrue(fakePlayback.isPlaying)

        liveHost.onAppBackgrounded()
        XCTAssertFalse(fakePlayback.isPlaying, "Backgrounding app must stop audio playback")
        if case let .paused(_, _, reason) = controller.uiState.playbackState {
            XCTAssertEqual(reason, .background)
        } else {
            XCTFail("Expected .paused(.background) on app background, got \(controller.uiState.playbackState)")
        }

        // Resume and verify SEQUENTIAL part switch still stops Part 1 audio.
        controller.onPrimaryAction()
        for _ in 0..<60 {
            if fakePlayback.isPlaying { break }
            try? await Task.sleep(for: .milliseconds(20))
        }
        XCTAssertTrue(fakePlayback.isPlaying)
        liveHost.onActivePartChanged(part2Id)
        XCTAssertFalse(fakePlayback.isPlaying, "Switching active part in SEQUENTIAL mode must stop previous part audio")
    }

    func testSequentialNextPartRestoreTargetsTopRowSoPreviousPartScrollIsNotKept() async throws {
        let harness = try PlayerTestHarness(initialStateVariant: "in-progress-per-part")
        defer { harness.dispose() }
        await harness.settle()
        XCTAssertEqual(harness.engine.state.position?.partId, harness.server.partId(at: 0))

        // Part 1 closes; the reloaded snapshot opens Part 2 on the same PlayerContent (scope key changes).
        harness.server.mutateState { json in
            if var parts = json["parts"] as? [[String: Any]], parts.count >= 2 {
                let templateItem = (parts[0]["items"] as? [[String: Any]])?.first ?? [:]
                parts[0]["state"] = "CLOSED"
                parts[1]["state"] = "OPEN"
                parts[1]["items"] = (1...8).map { no -> [String: Any] in
                    var copy = templateItem
                    copy["itemId"] = "seq-p2-q\(no)"
                    copy["displayNo"] = no
                    copy["parentItemId"] = NSNull()
                    copy["questionType"] = "SHORT_ANSWER"
                    copy["questionBody"] = ["type": "SHORT_ANSWER"]
                    copy["answer"] = NSNull()
                    copy["answerSeq"] = 0
                    return copy
                }
                parts[1]["questionCount"] = 8
                json["parts"] = parts
            }
        }
        harness.engine.refresh()
        await harness.settle()
        let part2Id = harness.server.partId(at: 1)
        XCTAssertEqual(harness.engine.state.position, Position(partId: part2Id, itemId: "seq-p2-q1"))

        let ui = PlayerUI.make(
            state: harness.engine.state,
            layout: .compact,
            local: PlayerLocalUI(),
            bodies: harness.bodyStore.bodies(for: harness.attemptId)
        )
        XCTAssertFalse(ui.isFreeMultiPart)
        let rows = PlayerContent.buildContentRows(from: ui.unitGroups)
        XCTAssertFalse(rows.isEmpty)
        // A nil target would leave the scroll offset from Part 1 in place.
        let target = PlayerContent.resolveRestoreTarget(
            rows: rows,
            position: ui.savedPosition,
            fallbackItemId: ui.currentItemId,
            firstGridItemId: ui.allGridCells.first?.itemId
        )
        XCTAssertEqual(target, PlayerRestoreTarget(rowId: rows[0].id, leafItemId: nil))
    }

    func testInlinePanelPositionTrackingRestoreAndTransitionChoiceToGeneratingToOpen() async throws {
        let part1Id = "00000000-0000-7000-8000-00000000b101"
        let part2Id = "00000000-0000-7000-8000-00000000b102"
        let part3Id = "00000000-0000-7000-8000-00000000b103"
        let part4Id = "00000000-0000-7000-8000-00000000b104"
        let p1ItemId = "00000000-0000-7000-8000-00000000b201"
        let p3ItemId = "00000000-0000-7000-8000-00000000b203"
        let p2OpenItemId = "00000000-0000-7000-8000-00000000b202"

        let harness = try PlayerTestHarness(
            initialStateVariant: "in-progress-per-part",
            mutateInitialState: { json in
                json["navigationMode"] = "FREE"
                json["timing"] = "SHARED"
                json["deadlineAt"] = FakeAttemptServer.isoString(
                    FlexibleISO8601DateTranscoder.parse("2026-11-20T11:00:00Z")!
                )
                json["lastPosition"] = ["partId": part2Id, "itemId": NSNull()]
                json["parts"] = [
                    [
                        "partId": part1Id,
                        "ord": 1,
                        "partName": "Phần 1",
                        "state": "OPEN",
                        "questionCount": 1,
                        "items": [
                            [
                                "itemId": p1ItemId,
                                "displayNo": 1,
                                "content": "<p>Câu 1</p>",
                                "questionType": "SHORT_ANSWER",
                                "questionBody": ["type": "SHORT_ANSWER"]
                            ]
                        ]
                    ],
                    [
                        "partId": part2Id,
                        "ord": 2,
                        "partName": "Phần 2: Tự chọn",
                        "state": "AWAITING_CHOICE",
                        "choiceDeadlineAt": FakeAttemptServer.isoString(
                            FlexibleISO8601DateTranscoder.parse("2026-11-20T10:15:00Z")!
                        ),
                        "items": []
                    ],
                    [
                        "partId": part3Id,
                        "ord": 3,
                        "partName": "Phần 3",
                        "state": "OPEN",
                        "questionCount": 1,
                        "items": [
                            [
                                "itemId": p3ItemId,
                                "displayNo": 2,
                                "content": "<p>Câu 2</p>",
                                "questionType": "SHORT_ANSWER",
                                "questionBody": ["type": "SHORT_ANSWER"]
                            ]
                        ]
                    ],
                    [
                        "partId": part4Id,
                        "ord": 4,
                        "partName": "Phần 4: Đang sinh",
                        "state": "GENERATING",
                        "items": []
                    ]
                ]
            }
        )
        defer { harness.dispose() }
        await harness.settle()

        // Initial position restores Part 2 inline choice panel with nil itemId.
        XCTAssertEqual(harness.engine.state.position, Position(partId: part2Id, itemId: nil))

        let ui = PlayerUI.make(
            state: harness.engine.state,
            layout: .compact,
            local: PlayerLocalUI(),
            bodies: harness.bodyStore.bodies(for: harness.attemptId)
        )
        XCTAssertEqual(ui.savedPosition, Position(partId: part2Id, itemId: nil))

        let rows = PlayerContent.buildContentRows(from: ui.unitGroups)
        let middleTarget = PlayerContent.resolveRestoreTarget(
            rows: rows,
            position: Position(partId: part2Id, itemId: nil),
            fallbackItemId: ui.currentItemId,
            firstGridItemId: ui.allGridCells.first?.itemId
        )
        XCTAssertEqual(middleTarget, PlayerRestoreTarget(rowId: "header::part::\(part2Id)", leafItemId: nil))

        let endTarget = PlayerContent.resolveRestoreTarget(
            rows: rows,
            position: Position(partId: part4Id, itemId: nil),
            fallbackItemId: ui.currentItemId,
            firstGridItemId: ui.allGridCells.first?.itemId
        )
        XCTAssertEqual(endTarget, PlayerRestoreTarget(rowId: "header::part::\(part4Id)", leafItemId: nil))

        // Viewport tracking picks visible Part 2 panel and ignores off-screen Part 3 item below viewport.
        let pickedMiddle = PlayerContent.pickTopVisiblePosition(
            from: [
                VisibleContentAnchor(partId: part1Id, itemId: p1ItemId, minY: -500, maxY: -100),
                VisibleContentAnchor(partId: part2Id, itemId: nil, minY: 60, maxY: 460),
                VisibleContentAnchor(partId: part3Id, itemId: p3ItemId, minY: 920, maxY: 1200)
            ],
            viewportHeight: 800
        )
        XCTAssertEqual(pickedMiddle, Position(partId: part2Id, itemId: nil))

        let pickedEnd = PlayerContent.pickTopVisiblePosition(
            from: [
                VisibleContentAnchor(partId: part3Id, itemId: p3ItemId, minY: -360, maxY: 20),
                VisibleContentAnchor(partId: part4Id, itemId: nil, minY: 40, maxY: 320)
            ],
            viewportHeight: 800
        )
        XCTAssertEqual(pickedEnd, Position(partId: part4Id, itemId: nil))

        // Transition Part 2: AWAITING_CHOICE -> GENERATING keeps stable panel row ID and (part2Id, nil) position.
        harness.server.mutateState { json in
            if var parts = json["parts"] as? [[String: Any]] {
                parts[1]["state"] = "GENERATING"
                json["parts"] = parts
            }
        }
        harness.engine.refresh()
        await harness.settle()
        XCTAssertEqual(harness.engine.state.position, Position(partId: part2Id, itemId: nil))

        let genUI = PlayerUI.make(
            state: harness.engine.state,
            layout: .compact,
            local: PlayerLocalUI(),
            bodies: harness.bodyStore.bodies(for: harness.attemptId)
        )
        let genRows = PlayerContent.buildContentRows(from: genUI.unitGroups)
        XCTAssertTrue(rows.contains(where: { $0.id == "panel::\(part2Id)" }))
        XCTAssertTrue(genRows.contains(where: { $0.id == "panel::\(part2Id)" }))

        // Transition Part 2: GENERATING -> OPEN upgrades position to Part 2's first leaf and keeps header ID stable.
        harness.server.mutateState { json in
            if var parts = json["parts"] as? [[String: Any]] {
                parts[1]["state"] = "OPEN"
                parts[1]["displaySegments"] = [
                    ["code": "SEG2", "name": "Mục 2", "fromPosition": 1, "toPosition": 1]
                ]
                parts[1]["items"] = [
                    [
                        "itemId": p2OpenItemId,
                        "displayNo": 2,
                        "content": "<p>Câu mới phần 2</p>",
                        "questionType": "SHORT_ANSWER",
                        "questionBody": ["type": "SHORT_ANSWER"]
                    ]
                ]
                parts[1]["questionCount"] = 1
                json["parts"] = parts
            }
        }
        harness.engine.refresh()
        await harness.settle()
        XCTAssertEqual(harness.engine.state.position, Position(partId: part2Id, itemId: p2OpenItemId))

        let openUI = PlayerUI.make(
            state: harness.engine.state,
            layout: .compact,
            local: PlayerLocalUI(),
            bodies: harness.bodyStore.bodies(for: harness.attemptId)
        )
        let openRows = PlayerContent.buildContentRows(from: openUI.unitGroups)
        XCTAssertTrue(openRows.contains(where: { $0.id == "header::part::\(part2Id)" }))
        let openTarget = PlayerContent.resolveRestoreTarget(
            rows: openRows,
            position: openUI.savedPosition,
            fallbackItemId: openUI.currentItemId,
            firstGridItemId: openUI.allGridCells.first?.itemId
        )
        XCTAssertEqual(openTarget, PlayerRestoreTarget(rowId: p2OpenItemId, leafItemId: nil))
    }

    func testMultipleAwaitingChoicePanelsWithoutAttemptDeadlineBothTickAndExpire() async throws {
        let baseNow = FlexibleISO8601DateTranscoder.parse("2026-11-20T10:00:00Z")!
        let prepareResp = try PlayerTestFixtures.decodePrepare(variant: "per-part")
        let meta = PlayerTestFixtures.makeMetadata(from: prepareResp)
        let choice = try XCTUnwrap(meta.choices.first)
        let firstOpt = try XCTUnwrap(choice.options?.first)
        let optCode = try XCTUnwrap(firstOpt.code)
        let requiredSubjects = max(0, Int(firstOpt.chooseSubjects ?? 0))
        let validSubjects = Array((firstOpt.subjects ?? []).compactMap(\.code).prefix(requiredSubjects))

        let part1Id = "00000000-0000-7000-8000-00000000c301"
        let part2Id = "00000000-0000-7000-8000-00000000c302"

        let harness = try PlayerTestHarness(
            initialStateVariant: "in-progress-shared",
            initialServerNow: baseNow,
            mutateInitialState: { json in
                json["navigationMode"] = "FREE"
                json["timing"] = "SHARED"
                json["deadlineAt"] = NSNull()
                json["parts"] = [
                    [
                        "partId": part1Id,
                        "ord": 1,
                        "partCode": choice.partCode ?? "P1",
                        "partName": "Phần 1: Tự chọn A",
                        "state": "AWAITING_CHOICE",
                        "choiceDeadlineAt": FakeAttemptServer.isoString(baseNow.addingTimeInterval(120)),
                        "items": []
                    ],
                    [
                        "partId": part2Id,
                        "ord": 2,
                        "partCode": choice.partCode ?? "P1",
                        "partName": "Phần 2: Tự chọn B",
                        "state": "AWAITING_CHOICE",
                        "choiceDeadlineAt": FakeAttemptServer.isoString(baseNow.addingTimeInterval(180)),
                        "items": []
                    ]
                ]
            }
        )
        defer { harness.dispose() }
        await harness.settle(advance: .zero)

        let local = PlayerLocalUI(
            choiceDrafts: [
                part1Id: PartChoiceDraft(optionCode: optCode, subjectCodes: validSubjects),
                part2Id: PartChoiceDraft(optionCode: optCode, subjectCodes: validSubjects)
            ]
        )

        func panels() throws -> (ChoicePanelUI, ChoicePanelUI) {
            let ui = PlayerUI.make(
                state: harness.engine.state,
                layout: .compact,
                local: local,
                partChoiceLoad: .loaded(value: meta, stale: false)
            )
            let p1 = try XCTUnwrap(ui.inlineChoicePanels[part1Id])
            let p2 = try XCTUnwrap(ui.inlineChoicePanels[part2Id])
            return (p1, p2)
        }

        let (init1, init2) = try panels()
        XCTAssertEqual(ServerClock.timeInterval(from: init1.remaining), 120, accuracy: 1.5)
        XCTAssertEqual(ServerClock.timeInterval(from: init2.remaining), 180, accuracy: 1.5)
        XCTAssertTrue(init1.canConfirm)
        XCTAssertTrue(init2.canConfirm)

        // Advance 60s: BOTH panels must tick down by 60s.
        await harness.clock.advance(by: .seconds(60))
        await harness.engine.waitForIdleForTesting()
        let (t60_1, t60_2) = try panels()
        XCTAssertEqual(ServerClock.timeInterval(from: t60_1.remaining), 60, accuracy: 2.0)
        XCTAssertEqual(ServerClock.timeInterval(from: t60_2.remaining), 120, accuracy: 2.0)
        XCTAssertFalse(t60_1.isExpired)
        XCTAssertFalse(t60_2.isExpired)
        XCTAssertTrue(t60_1.canConfirm)
        XCTAssertTrue(t60_2.canConfirm)

        // Advance another 65s (125s total): Panel 1 expires and locks confirm; Panel 2 keeps ticking (~55s).
        await harness.clock.advance(by: .seconds(65))
        await harness.engine.waitForIdleForTesting()
        let (t125_1, t125_2) = try panels()
        XCTAssertTrue(t125_1.isExpired)
        XCTAssertFalse(t125_1.canConfirm)
        XCTAssertEqual(ServerClock.timeInterval(from: t125_2.remaining), 55, accuracy: 2.0)
        XCTAssertFalse(t125_2.isExpired)
        XCTAssertTrue(t125_2.canConfirm)

        // Advance another 60s (185s total): Panel 2 also expires and locks confirm.
        await harness.clock.advance(by: .seconds(60))
        await harness.engine.waitForIdleForTesting()
        let (t185_1, t185_2) = try panels()
        XCTAssertTrue(t185_1.isExpired)
        XCTAssertFalse(t185_1.canConfirm)
        XCTAssertTrue(t185_2.isExpired)
        XCTAssertFalse(t185_2.canConfirm)
    }

    func testMultipleChoicePanelsPreserveIndependentDraftsAcrossEncodingAndCompletion() async throws {
        let prepareResp = try PlayerTestFixtures.decodePrepare(variant: "per-part") { json in
            if var after = json["afterStartChoices"] as? [[String: Any]], !after.isEmpty,
               var opts = after[0]["options"] as? [[String: Any]], !opts.isEmpty
            {
                opts[0]["chooseSubjects"] = 2
                after[0]["options"] = opts
                json["afterStartChoices"] = after
            }
        }
        let meta = PlayerTestFixtures.makeMetadata(from: prepareResp)
        let choice = try XCTUnwrap(meta.choices.first)
        let firstOpt = try XCTUnwrap(choice.options?.first)
        let optCode = try XCTUnwrap(firstOpt.code)
        let subjCodes = (firstOpt.subjects ?? []).compactMap(\.code)
        XCTAssertGreaterThanOrEqual(subjCodes.count, 3)

        let partA = "00000000-0000-7000-8000-00000000d201"
        let partB = "00000000-0000-7000-8000-00000000d202"

        let harness = try PlayerTestHarness(
            initialStateVariant: "in-progress-shared",
            mutateInitialState: { json in
                json["navigationMode"] = "FREE"
                json["timing"] = "SHARED"
                json["parts"] = [
                    [
                        "partId": partA,
                        "ord": 1,
                        "partCode": choice.partCode ?? "P1",
                        "partName": "Phần A",
                        "state": "AWAITING_CHOICE",
                        "choiceDeadlineAt": FakeAttemptServer.isoString(
                            FlexibleISO8601DateTranscoder.parse("2026-11-20T10:15:00Z")!
                        ),
                        "items": []
                    ],
                    [
                        "partId": partB,
                        "ord": 2,
                        "partCode": choice.partCode ?? "P1",
                        "partName": "Phần B",
                        "state": "AWAITING_CHOICE",
                        "choiceDeadlineAt": FakeAttemptServer.isoString(
                            FlexibleISO8601DateTranscoder.parse("2026-11-20T10:15:00Z")!
                        ),
                        "items": []
                    ]
                ]
            }
        )
        defer { harness.dispose() }
        await harness.settle(advance: .zero)

        var local = PlayerLocalUI()
        local.selectChoiceOption(partId: partA, optionCode: optCode)
        local.toggleChoiceSubject(partId: partA, subjectCode: subjCodes[0], maxSelect: 2)
        local.selectChoiceOption(partId: partB, optionCode: optCode)
        local.toggleChoiceSubject(partId: partB, subjectCode: subjCodes[1], maxSelect: 2)
        local.toggleChoiceSubject(partId: partB, subjectCode: subjCodes[2], maxSelect: 2)

        // Round-trip SceneStorage JSON encoding/decoding preserves both independent drafts.
        let restored = PlayerLocalUI.decoded(from: local.encodedJSONString())
        let ui = PlayerUI.make(
            state: harness.engine.state,
            layout: .compact,
            local: restored,
            partChoiceLoad: .loaded(value: meta, stale: false)
        )
        XCTAssertEqual(ui.inlineChoicePanels[partA]?.selectedOptionCode, optCode)
        XCTAssertEqual(ui.inlineChoicePanels[partA]?.selectedSubjectCodes, [subjCodes[0]])
        XCTAssertEqual(ui.inlineChoicePanels[partA]?.canConfirm, false)
        XCTAssertEqual(ui.inlineChoicePanels[partB]?.selectedOptionCode, optCode)
        XCTAssertEqual(ui.inlineChoicePanels[partB]?.selectedSubjectCodes, [subjCodes[1], subjCodes[2]])
        XCTAssertEqual(ui.inlineChoicePanels[partB]?.canConfirm, true)

        // Pruning when Part A leaves AWAITING_CHOICE removes Part A's draft while keeping Part B's draft.
        var pruned = restored
        XCTAssertTrue(pruned.retainChoiceDrafts(for: [partB]))
        XCTAssertEqual(pruned.choiceDraft(for: partA), PartChoiceDraft())
        XCTAssertEqual(pruned.choiceDraft(for: partB), PartChoiceDraft(optionCode: optCode, subjectCodes: [subjCodes[1], subjCodes[2]]))

        // Legacy single-draft SceneStorage payload still migrates cleanly.
        let legacyJSON = #"{"headerCollapsed":true,"gridFilter":"all","gridOpen":false,"dialog":"none","choiceDraftPartId":"\#(partA)","choiceDraft":{"optionCode":"\#(optCode)","subjectCodes":["\#(subjCodes[0])"]}}"#
        let migrated = PlayerLocalUI.decoded(from: legacyJSON)
        XCTAssertEqual(migrated.choiceDraft(for: partA), PartChoiceDraft(optionCode: optCode, subjectCodes: [subjCodes[0]]))
    }
}
