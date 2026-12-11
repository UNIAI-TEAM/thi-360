import Foundation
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
}
