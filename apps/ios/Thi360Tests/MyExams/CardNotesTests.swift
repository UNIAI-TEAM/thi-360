import Foundation
import XCTest
@testable import Thi360

final class CardNotesTests: XCTestCase {
    func testClassExhaustedWithAndWithoutHistory() throws {
        let withHistoryJSON = try MyExamsTestFixtures.cloneMyExamCardJSON(templateState: "EXHAUSTED") { item in
            item["code"] = "CLS-HIST"
            item["entitlementSource"] = "CLASS"
            item["actions"] = ["HISTORY"]
            item["resultAttemptId"] = NSNull()
        }
        let withoutHistoryJSON = try MyExamsTestFixtures.cloneMyExamCardJSON(templateState: "EXHAUSTED") { item in
            item["code"] = "CLS-NONE"
            item["entitlementSource"] = "CLASS"
            item["actions"] = []
            item["resultAttemptId"] = NSNull()
        }
        let cards = try MyExamsTestFixtures.decodeMyExamCards(
            from: try MyExamsTestFixtures.makeMyExamsPayload(items: [withHistoryJSON, withoutHistoryJSON])
        )

        let notesWithHistory = CardNotes.of(cards[0])
        XCTAssertEqual(notesWithHistory.middleNotes, [.classExhaustedWithHistory])
        XCTAssertEqual(
            MyExamsStrings.text(notesWithHistory.middleNotes[0].localizationKey, locale: .vi),
            "Đã hết lượt được giao cho bài thi này. Kết quả và lịch sử vẫn xem được."
        )
        XCTAssertEqual(CardButtons.of(cards[0]).orderedActions, [.history])

        let notesWithoutHistory = CardNotes.of(cards[1])
        XCTAssertEqual(notesWithoutHistory.middleNotes, [.classExhausted])
    }

    func testUnavailableCanStartHasNoNoteAndExhaustedNotesIgnoreSaleState() throws {
        let unavailableCanStartJSON = try MyExamsTestFixtures.cloneMyExamCardJSON(templateState: "CAN_START") { item in
            item["entitlementId"] = "ent-unavail"
            item["code"] = "UNAVAIL-1"
            item["saleState"] = "UNAVAILABLE"
            item["entitlementSource"] = "PURCHASE"
            item["actions"] = ["START"]
        }
        let onSaleExhaustedJSON = try MyExamsTestFixtures.cloneMyExamCardJSON(templateState: "EXHAUSTED") { item in
            item["code"] = "SALE-EXH"
            item["saleState"] = "ON_SALE"
            item["entitlementSource"] = "PURCHASE"
            item["resultAttemptId"] = "att-res-1"
            item["actions"] = ["VIEW_RESULT", "HISTORY"]
        }
        let discontinuedExhaustedJSON = try MyExamsTestFixtures.cloneMyExamCardJSON(templateState: "EXHAUSTED") { item in
            item["code"] = "DISC-EXH"
            item["saleState"] = "DISCONTINUED"
            item["entitlementSource"] = "PURCHASE"
            item["resultAttemptId"] = "att-res-2"
            item["actions"] = ["VIEW_RESULT", "HISTORY"]
        }
        let exhaustedNoHistoryJSON = try MyExamsTestFixtures.cloneMyExamCardJSON(templateState: "EXHAUSTED") { item in
            item["code"] = "SALE-NONE"
            item["saleState"] = "ON_SALE"
            item["entitlementSource"] = "PURCHASE"
            item["resultAttemptId"] = NSNull()
            item["actions"] = []
        }
        let cards = try MyExamsTestFixtures.decodeMyExamCards(
            from: try MyExamsTestFixtures.makeMyExamsPayload(
                items: [unavailableCanStartJSON, onSaleExhaustedJSON, discontinuedExhaustedJSON, exhaustedNoHistoryJSON]
            )
        )

        XCTAssertEqual(CardNotes.of(cards[0]).middleNotes, [])
        XCTAssertEqual(CardButtons.of(cards[0]).startEntitlementId, "ent-unavail")

        for card in [cards[1], cards[2]] {
            let notes = CardNotes.of(card)
            XCTAssertEqual(notes.middleNotes, [.exhaustedWithHistory], card.code)
            XCTAssertEqual(
                MyExamsStrings.text(notes.middleNotes[0].localizationKey, locale: .vi),
                "Đã hết lượt của bài thi này. Kết quả và lịch sử vẫn xem được."
            )
            XCTAssertEqual(
                MyExamsStrings.text(notes.middleNotes[0].localizationKey, locale: .en),
                "All attempts for this exam have been used. Results and history are still available."
            )
        }

        let noHistory = CardNotes.of(cards[3])
        XCTAssertEqual(noHistory.middleNotes, [.exhausted])
        XCTAssertEqual(
            MyExamsStrings.text(noHistory.middleNotes[0].localizationKey, locale: .vi),
            "Đã hết lượt của bài thi này."
        )
        XCTAssertEqual(
            MyExamsStrings.text(noHistory.middleNotes[0].localizationKey, locale: .en),
            "All attempts for this exam have been used."
        )
    }

    func testInProgressLastAttemptAndPendingTopUpNote() throws {
        let json = try MyExamsTestFixtures.cloneMyExamCardJSON(templateState: "IN_PROGRESS") { item in
            item["code"] = "LAST-PEND"
            item["attemptsLeft"] = 0
            item["activeAttemptId"] = "att-last"
            item["saleState"] = "ON_SALE"
            item["hasPendingFulfillment"] = true
            item["pendingOrderCode"] = "DH002"
            item["entitlementSource"] = "PURCHASE"
            item["actions"] = ["CONTINUE", "BUY_MORE"]
        }
        let card = try XCTUnwrap(try MyExamsTestFixtures.decodeMyExamCards(from: try MyExamsTestFixtures.makeMyExamsPayload(items: [json])).first)
        let notes = CardNotes.of(card)
        let buttons = CardButtons.of(card)

        XCTAssertEqual(notes.middleNotes, [.lastAttempt])
        XCTAssertEqual(
            MyExamsStrings.text(notes.middleNotes[0].localizationKey, locale: .vi),
            "Bạn đang làm lượt cuối cùng của bài này."
        )
        XCTAssertEqual(notes.pendingTopUpOrderCode, "DH002")
        XCTAssertEqual(buttons.orderedActions, [.continue(attemptId: "att-last")])
    }

    func testMergedBothExhaustedUsesGeneralExhaustedNote() throws {
        let json = try MyExamsTestFixtures.cloneMyExamCardJSON(templateState: "EXHAUSTED") { item in
            item["code"] = "BOTH-EXH"
            item["entitlementSource"] = "BOTH"
            item["className"] = "12A1"
            item["actions"] = ["HISTORY", "REBUY"]
            item["resultAttemptId"] = NSNull()
        }
        let card = try XCTUnwrap(try MyExamsTestFixtures.decodeMyExamCards(from: try MyExamsTestFixtures.makeMyExamsPayload(items: [json])).first)
        XCTAssertEqual(CardNotes.of(card).middleNotes, [.exhaustedWithHistory])
    }
}
