import Foundation
import XCTest
@testable import Thi360

@MainActor
final class FinishPartDialogTests: XCTestCase {
    func testFinishPartVisibilitySummaryDoubleTapRefusedAndUnconfirmedReconcile() async throws {
        let harness = try PlayerTestHarness(
            initialStateVariant: "in-progress-per-part",
            mutateInitialState: { json in
                if var parts = json["parts"] as? [[String: Any]], parts.count >= 2,
                   let p0Items = parts[0]["items"] as? [[String: Any]], let first = p0Items.first
                {
                    var cloned = first
                    cloned["itemId"] = "item-part1-first"
                    cloned["questionType"] = "SINGLE_CHOICE"
                    cloned["answer"] = NSNull()
                    cloned["answerSeq"] = 0
                    parts[1]["items"] = [cloned]
                    json["parts"] = parts
                }
            }
        )
        defer { harness.dispose() }
        await harness.settle()

        let part0Id = harness.server.partId(at: 0)
        let part1Id = harness.server.partId(at: 1)

        let openDialogUI = PlayerUI.make(
            state: harness.engine.state,
            layout: .compact,
            local: PlayerLocalUI(dialog: .finishPart),
            bodies: harness.bodyStore.bodies(for: harness.attemptId)
        )
        XCTAssertEqual(openDialogUI.topAction, .finishPart(part0Id))
        let summary = try XCTUnwrap(openDialogUI.finishPartSummary)
        XCTAssertEqual(summary.partId, part0Id)
        XCTAssertEqual(summary.totalCount, harness.server.leafItemIds(inPartIndex: 0).count)

        let (win, vc) = PlayerViewTestHost.host(
            FinishPartDialog(
                summary: summary,
                commandState: .idle,
                locale: .vi,
                onConfirm: {},
                onReconcile: {},
                onDismiss: {}
            )
        )
        defer { win.isHidden = true }
        XCTAssertEqual(
            PlayerViewTestHost.findNode(id: "player.finishPart.title", in: vc.view, window: win)?.label,
            PlayerStrings.text("attempt.dialogs.finishPart.title", locale: .vi)
        )
        XCTAssertNotNil(PlayerViewTestHost.findNode(id: "player.finishPart.warning", in: vc.view, window: win))
        XCTAssertNotNil(PlayerViewTestHost.findNode(id: "player.finishPart.missingSummary", in: vc.view, window: win))
        XCTAssertNotNil(PlayerViewTestHost.findNode(id: "player.finishPart.nextNote", in: vc.view, window: win))

        harness.server.enqueue(
            .finishPart,
            try .fixture(operationId: Operations.finishPart.id, status: 409, variant: "part-closed")
        )
        harness.engine.finishPart(partId: part0Id)
        await harness.settle()
        let refusedUI = PlayerUI.make(
            state: harness.engine.state,
            layout: .compact,
            local: PlayerLocalUI(dialog: .finishPart)
        )
        XCTAssertEqual(refusedUI.activeDialog, .none, "Refused finishPart must close the dialog")

        harness.server.enqueue(.finishPart, .networkError(.timedOut))
        harness.engine.finishPart(partId: part0Id)
        await harness.settle()
        XCTAssertEqual(harness.engine.state.command, .unconfirmed(.finishPart))

        let unconfUI = PlayerUI.make(state: harness.engine.state, layout: .compact, local: PlayerLocalUI(dialog: .finishPart))
        XCTAssertEqual(unconfUI.activeDialog, .finishPart)
        let (unWin, unVC) = PlayerViewTestHost.host(
            FinishPartDialog(
                summary: try XCTUnwrap(unconfUI.finishPartSummary),
                commandState: harness.engine.state.command,
                locale: .vi,
                onConfirm: {},
                onReconcile: {},
                onDismiss: {}
            )
        )
        defer { unWin.isHidden = true }
        XCTAssertEqual(
            PlayerViewTestHost.findNode(id: "player.finishPart.unconfirmedTitle", in: unVC.view, window: unWin)?.label,
            PlayerStrings.text("attempt.dialogs.finishPart.unconfirmedTitle", locale: .vi)
        )
        XCTAssertNotNil(PlayerViewTestHost.findNode(id: "player.finishPart.reconcileButton", in: unVC.view, window: unWin))

        harness.engine.reconcile()
        await harness.settle()
        XCTAssertEqual(harness.engine.state.command, .idle)

        let gate = AttemptTestGate()
        harness.server.setGate(gate, for: .finishPart)
        let callsBefore = harness.server.callCount(for: .finishPart)
        harness.engine.finishPart(partId: part0Id)
        harness.engine.finishPart(partId: part0Id)

        let (sendWin, sendVC) = PlayerViewTestHost.host(
            FinishPartDialog(
                summary: summary,
                commandState: harness.engine.state.command,
                locale: .vi,
                onConfirm: {},
                onReconcile: {},
                onDismiss: {}
            )
        )
        defer { sendWin.isHidden = true }
        XCTAssertEqual(
            PlayerViewTestHost.findNode(id: "player.finishPart.confirmButton", in: sendVC.view, window: sendWin)?.isEnabled,
            false
        )
        XCTAssertEqual(
            PlayerViewTestHost.findNode(id: "player.finishPart.cancelButton", in: sendVC.view, window: sendWin)?.isEnabled,
            false
        )

        await gate.waitUntilEntered()
        harness.server.setGate(nil, for: .finishPart)
        await gate.releaseAll()
        await harness.settle()

        XCTAssertEqual(harness.server.callCount(for: .finishPart), callsBefore + 1, "Double-tap must send only 1 finishPart request")
        XCTAssertEqual(harness.engine.state.position?.partId, part1Id)
        XCTAssertEqual(harness.engine.state.position?.itemId, harness.server.firstLeafItemId(inPartIndex: 1))
    }

    func testFinishPartSummaryHidesZeroMissingShowsPartialAndShowsAllAnsweredWhenComplete() {
        let missingAndPartial = FinishPartSummaryUI(
            partId: "p1",
            partName: "Phần 1",
            answeredCount: 2,
            partialCount: 1,
            missingCount: 2,
            totalCount: 5,
            nextPartNeedsChoice: false,
            hasNextPart: true
        )
        let (w1, vc1) = PlayerViewTestHost.host(
            FinishPartDialog(
                summary: missingAndPartial,
                commandState: .idle,
                locale: .vi,
                onConfirm: {},
                onReconcile: {},
                onDismiss: {}
            )
        )
        defer { w1.isHidden = true }
        XCTAssertEqual(
            PlayerViewTestHost.findNode(id: "player.finishPart.missingSummary", in: vc1.view, window: w1)?.label,
            "Còn 2/5 câu chưa trả lời"
        )
        XCTAssertEqual(
            PlayerViewTestHost.findNode(id: "player.finishPart.partialSummary", in: vc1.view, window: w1)?.label,
            "Có 1 câu đang làm dở"
        )
        XCTAssertNil(PlayerViewTestHost.findNode(id: "player.finishPart.allAnsweredSummary", in: vc1.view, window: w1))

        let onlyPartial = FinishPartSummaryUI(
            partId: "p1",
            partName: "Phần 1",
            answeredCount: 3,
            partialCount: 2,
            missingCount: 0,
            totalCount: 5,
            nextPartNeedsChoice: false,
            hasNextPart: true
        )
        let (w2, vc2) = PlayerViewTestHost.host(
            FinishPartDialog(
                summary: onlyPartial,
                commandState: .idle,
                locale: .vi,
                onConfirm: {},
                onReconcile: {},
                onDismiss: {}
            )
        )
        defer { w2.isHidden = true }
        XCTAssertNil(PlayerViewTestHost.findNode(id: "player.finishPart.missingSummary", in: vc2.view, window: w2))
        XCTAssertEqual(
            PlayerViewTestHost.findNode(id: "player.finishPart.partialSummary", in: vc2.view, window: w2)?.label,
            "Có 2 câu đang làm dở"
        )
        XCTAssertNil(PlayerViewTestHost.findNode(id: "player.finishPart.allAnsweredSummary", in: vc2.view, window: w2))

        let allAnswered = FinishPartSummaryUI(
            partId: "p1",
            partName: "Phần 1",
            answeredCount: 5,
            partialCount: 0,
            missingCount: 0,
            totalCount: 5,
            nextPartNeedsChoice: false,
            hasNextPart: true
        )
        let (w3, vc3) = PlayerViewTestHost.host(
            FinishPartDialog(
                summary: allAnswered,
                commandState: .idle,
                locale: .vi,
                onConfirm: {},
                onReconcile: {},
                onDismiss: {}
            )
        )
        defer { w3.isHidden = true }
        XCTAssertNil(PlayerViewTestHost.findNode(id: "player.finishPart.missingSummary", in: vc3.view, window: w3))
        XCTAssertNil(PlayerViewTestHost.findNode(id: "player.finishPart.partialSummary", in: vc3.view, window: w3))
        XCTAssertEqual(
            PlayerViewTestHost.findNode(id: "player.finishPart.allAnsweredSummary", in: vc3.view, window: w3)?.label,
            "Đã trả lời đủ 5/5 câu"
        )
    }
}
