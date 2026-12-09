import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class ReviewShortClozeTests: XCTestCase {
    func testShortAnswerReviewShowsAcceptedAnswersAndOmitsWhenKeyAndSolutionAbsent() throws {
        let sample = try QuestionTestFixtures.sample(key: "short")
        let (shownWindow, _) = QuestionViewTestHelper.host(
            ScrollView {
                QuestionView(
                    item: sample.item,
                    answer: sample.submittedAnswer,
                    mode: .review(sample.review),
                    onAnswer: { _, _ in },
                    locale: .vi,
                    fixedWidth: 358
                )
                .padding(16)
            },
            size: CGSize(width: 390, height: 700)
        )
        defer { shownWindow.isHidden = true }

        let shownText = QuestionViewTestHelper.allAccessibilityStrings(in: shownWindow).joined(separator: "\n")
        XCTAssertTrue(shownText.contains("Đúng"))
        XCTAssertTrue(shownText.contains("Đáp án:"))
        XCTAssertTrue(shownText.contains("56 · 56 phút"))

        let noKeyShortItem = QuestionItem.shortAnswer(
            id: "demo-short-nokey",
            displayNo: 21,
            points: 1,
            stem: "<p>Trả lời ngắn không có khoá</p>",
            answerFormat: nil,
            inputHint: nil,
            answers: []
        )
        let noSolutionReview = ItemReview(
            outcome: .correct,
            earned: 1,
            max: 1,
            solutionHtml: nil
        )
        let (hiddenWindow, _) = QuestionViewTestHelper.host(
            ScrollView {
                QuestionView(
                    item: noKeyShortItem,
                    answer: sample.submittedAnswer,
                    mode: .review(noSolutionReview),
                    onAnswer: { _, _ in },
                    locale: .vi,
                    fixedWidth: 358
                )
                .padding(16)
            },
            size: CGSize(width: 390, height: 700)
        )
        defer { hiddenWindow.isHidden = true }

        let hiddenText = QuestionViewTestHelper.allAccessibilityStrings(in: hiddenWindow).joined(separator: "\n")
        XCTAssertFalse(hiddenText.contains("Đáp án:"), "Empty accepted answers must omit Đáp án:")
        XCTAssertFalse(hiddenText.contains("56 phút"), "Empty accepted answers must not fabricate key")
        XCTAssertFalse(hiddenText.contains("Lời giải"), "Nil solutionHtml must omit solution")
    }

    func testClozeReviewDisplaysSlotsAndTableAndOmitsAcceptedWhenBlanksHaveNoKey() throws {
        let sample = try QuestionTestFixtures.sample(key: "cloze")
        let (window, _) = QuestionViewTestHelper.host(
            ScrollView {
                QuestionView(
                    item: sample.item,
                    answer: sample.submittedAnswer,
                    mode: .review(sample.review),
                    onAnswer: { _, _ in },
                    locale: .vi,
                    fixedWidth: 358
                )
                .padding(16)
            },
            size: CGSize(width: 390, height: 844)
        )
        defer { window.isHidden = true }

        let text = QuestionViewTestHelper.allAccessibilityStrings(in: window).joined(separator: "\n")
        XCTAssertTrue(text.contains("Đáp án được chấp nhận"))
        XCTAssertTrue(text.contains("100"))
        XCTAssertNotNil(QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.demo-cloze.cloze.b1", in: window))
        XCTAssertNotNil(QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.demo-cloze.cloze.b2", in: window))

        let noKeyClozeItem = QuestionItem.cloze(
            id: "demo-cloze-nokey",
            displayNo: 22,
            points: 2,
            stem: "<p>Điền khuyết không có khoá</p>",
            passage: "<p>Ô [[b1]] và [[b2]]</p>",
            blanks: [ClozeBlank(id: "b1"), ClozeBlank(id: "b2")]
        )
        let noKeyReview = ItemReview(
            outcome: .partial,
            earned: 1,
            max: 2,
            detail: sample.review.detail
        )
        let (hiddenWindow, _) = QuestionViewTestHelper.host(
            ScrollView {
                QuestionView(
                    item: noKeyClozeItem,
                    answer: sample.submittedAnswer,
                    mode: .review(noKeyReview),
                    onAnswer: { _, _ in },
                    locale: .vi,
                    fixedWidth: 358
                )
                .padding(16)
            },
            size: CGSize(width: 390, height: 844)
        )
        defer { hiddenWindow.isHidden = true }

        let hiddenText = QuestionViewTestHelper.allAccessibilityStrings(in: hiddenWindow).joined(separator: "\n")
        XCTAssertFalse(hiddenText.contains("Đáp án được chấp nhận"), "Empty blank answers must omit accepted answers column/rows")
    }
}
