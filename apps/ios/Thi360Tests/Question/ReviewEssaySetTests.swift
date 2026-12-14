import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class ReviewEssaySetTests: XCTestCase {
    func testPendingEssayShowsNoteNoPointsYetManualTagAndCollapsible1200CharBody() throws {
        let longText = String(repeating: "Hình tượng người lính trong thơ ca kháng chiến mang vẻ đẹp giản dị mà kiên cường. ", count: 16)
        XCTAssertGreaterThan(longText.count, 1200)
        XCTAssertTrue(EssayReviewMetrics.shouldCollapse(html: "<p>\(longText)</p>"))

        let item = QuestionItem.essay(id: "essay-pending", displayNo: 27, points: 25, stem: "<p>Phân tích</p>", wordLimit: 200)
        let answer = AnswerValues.essay(html: "<p>\(longText)</p>")
        let pendingReview = ItemReview(
            outcome: .pendingReview,
            earned: nil,
            max: 25,
            essay: EssayReviewDetail(state: .pending, wordCount: answer.essayWordCount)
        )

        let (window, _) = QuestionViewTestHelper.host(
            ScrollView {
                QuestionView(
                    item: item,
                    answer: answer,
                    mode: .review(pendingReview),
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
        XCTAssertTrue(text.contains("Chấm tay"))
        XCTAssertTrue(text.contains("Chờ chấm"))
        XCTAssertTrue(text.contains("Chưa có điểm · tối đa 25 điểm"))
        XCTAssertTrue(text.contains("Câu này do người chấm chấm sau khi bạn nộp bài. Điểm tổng của lượt hiện khi người chấm chấm xong."))
        XCTAssertTrue(text.contains("Xem toàn bộ bài viết"))
        XCTAssertNil(QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.essay-pending.criteriaTable", in: window))

        let toggleBtn = try XCTUnwrap(
            QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.essay-pending.essayToggle", in: window)
        )
        XCTAssertEqual(toggleBtn.accessibilityLabel, "Xem toàn bộ bài viết")
        XCTAssertTrue(QuestionViewTestHelper.triggerAction(identifier: "question.essay-pending.essayToggle", in: window))
        let expandedToggle = try XCTUnwrap(
            QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.essay-pending.essayToggle", in: window)
        )
        XCTAssertEqual(expandedToggle.accessibilityLabel, "Thu gọn bài viết")
    }

    func testGradedEssayCriteriaTableShownOnlyWhenNonEmptyAndRegradingBannerShown() throws {
        let sample = try QuestionTestFixtures.sample(key: "essay")
        let (withCriteriaWindow, _) = QuestionViewTestHelper.host(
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
        defer { withCriteriaWindow.isHidden = true }

        XCTAssertNotNil(
            QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.demo-essay.criteriaTable", in: withCriteriaWindow)
        )
        let gradedText = QuestionViewTestHelper.allAccessibilityStrings(in: withCriteriaWindow).joined(separator: "\n")
        XCTAssertTrue(gradedText.contains("Điểm theo tiêu chí"))
        XCTAssertTrue(gradedText.contains("Nêu đúng luận điểm"))
        XCTAssertTrue(gradedText.contains("Bài viết mạch lạc"))

        let regradingReview = ItemReview(
            outcome: .pendingReview,
            earned: nil,
            max: 25,
            essay: EssayReviewDetail(state: .regrading, wordCount: 86, criteria: [], comment: nil)
        )
        let (emptyCriteriaWindow, _) = QuestionViewTestHelper.host(
            ScrollView {
                QuestionView(
                    item: sample.item,
                    answer: sample.submittedAnswer,
                    mode: .review(regradingReview),
                    onAnswer: { _, _ in },
                    locale: .vi,
                    fixedWidth: 358
                )
                .padding(16)
            },
            size: CGSize(width: 390, height: 844)
        )
        defer { emptyCriteriaWindow.isHidden = true }

        XCTAssertNil(
            QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.demo-essay.criteriaTable", in: emptyCriteriaWindow),
            "Criteria table must be omitted when criteria is empty"
        )
        let regradingText = QuestionViewTestHelper.allAccessibilityStrings(in: emptyCriteriaWindow).joined(separator: "\n")
        XCTAssertTrue(regradingText.contains("Đang chấm lại"))
    }

    func testQuestionSetReviewMissingChildOmitsOutcomeChip() throws {
        let setSample = try QuestionTestFixtures.sample(key: "set")
        let partialSetReview = ItemReview(
            outcome: .partial,
            earned: 1,
            max: 2,
            children: [
                "demo-set-a": ItemReview(outcome: .correct, earned: 1, max: 1)
            ]
        )

        let inheritedB = partialSetReview.childReview(for: "demo-set-b")
        XCTAssertNil(inheritedB.outcome, "Missing child result must omit outcome chip")
        XCTAssertNil(inheritedB.visibleSolutionHtml)

        let (window, _) = QuestionViewTestHelper.host(
            ScrollView {
                QuestionView(
                    item: setSample.item,
                    answers: setSample.submittedAnswers,
                    mode: .review(partialSetReview),
                    onAnswer: { _, _ in },
                    locale: .vi,
                    fixedWidth: 358
                )
                .padding(16)
            },
            size: CGSize(width: 390, height: 1000),
            sizeClass: .compact
        )
        defer { window.isHidden = true }

        XCTAssertNotNil(QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.demo-set-a.outcomeChip", in: window))
        XCTAssertNil(
            QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.demo-set-b.outcomeChip", in: window),
            "Missing child demo-set-b must not show an outcome chip"
        )
    }

    func testBlankEssayReviewShowsOnlyNotAnsweredAndUnderLimitReviewShowsWordsNeeded() throws {
        let item = QuestionItem.essay(
            id: "essay-edge",
            displayNo: 28,
            points: 10,
            stem: "<p>Viết đoạn văn tối thiểu 200 chữ.</p>",
            wordLimit: 200
        )
        let blankReviewWithExtraDetail = ItemReview(
            outcome: .blank,
            earned: 0,
            max: 10,
            essay: EssayReviewDetail(
                state: .graded,
                wordCount: 0,
                criteria: [EssayCriterionResult(description: "Nội dung", earned: 0, max: 10)],
                comment: "Không nên hiện trên bài bỏ trống"
            )
        )

        let (blankWindow, _) = QuestionViewTestHelper.host(
            ScrollView {
                QuestionView(
                    item: item,
                    answer: nil,
                    mode: .review(blankReviewWithExtraDetail),
                    onAnswer: { _, _ in },
                    locale: .vi,
                    fixedWidth: 358
                )
                .padding(16)
            },
            size: CGSize(width: 390, height: 640)
        )
        defer { blankWindow.isHidden = true }

        XCTAssertNotNil(QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.essay-edge.manualTag", in: blankWindow))
        let blankEl = try XCTUnwrap(
            QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.essay-edge.essayBlank", in: blankWindow)
        )
        XCTAssertEqual(blankEl.accessibilityLabel, "Chưa trả lời")
        XCTAssertNil(QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.essay-edge.yourEssayLabel", in: blankWindow))
        XCTAssertNil(QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.essay-edge.pendingReviewNote", in: blankWindow))
        XCTAssertNil(QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.essay-edge.criteriaTable", in: blankWindow))
        XCTAssertNil(QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.essay-edge.graderComment", in: blankWindow))
        XCTAssertNil(QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.essay-edge.reviewWordsNeeded", in: blankWindow))

        let shortAnswer = AnswerValues.essay(html: "<p>Bài viết ngắn chỉ năm chữ.</p>")
        let underLimitReview = ItemReview(
            outcome: .partial,
            earned: 3,
            max: 10,
            essay: EssayReviewDetail(state: .graded, wordCount: shortAnswer.essayWordCount)
        )
        let (shortWindow, _) = QuestionViewTestHelper.host(
            ScrollView {
                QuestionView(
                    item: item,
                    answer: shortAnswer,
                    mode: .review(underLimitReview),
                    onAnswer: { _, _ in },
                    locale: .vi,
                    fixedWidth: 358
                )
                .padding(16)
            },
            size: CGSize(width: 390, height: 640)
        )
        defer { shortWindow.isHidden = true }

        let expectedMissing = 200 - (shortAnswer.essayWordCount ?? 0)
        let warnEl = try XCTUnwrap(
            QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.essay-edge.reviewWordsNeeded", in: shortWindow)
        )
        XCTAssertEqual(warnEl.accessibilityLabel, "Còn \(expectedMissing) chữ nữa để đạt yêu cầu.")
    }

    func testItemReviewMapperUsesCriterionMaxAndDisplaysFourDecimalPrecisionWithoutTruncation() throws {
        let data = try ContractFixtureLoader.loadApiFixture("attempts-review-200-essay-rubric-unit.json")
        let entries = try ItemReviewMapper.map(reviewData: data, includeEssayCriteria: true)
        let essayEntry = try XCTUnwrap(entries.first(where: { $0.item.questionType == .essay }))
        let criteria = try XCTUnwrap(essayEntry.review.essay?.criteria)

        XCTAssertEqual(criteria.count, 2)
        XCTAssertEqual(criteria[0].earned ?? -1, 0.0417, accuracy: 0.00001)
        XCTAssertEqual(criteria[0].max ?? -1, 0.0417, accuracy: 0.00001)
        XCTAssertEqual(criteria[1].earned ?? -1, 0.0833, accuracy: 0.00001)
        XCTAssertEqual(criteria[1].max ?? -1, 0.0833, accuracy: 0.00001)

        let (window, _) = QuestionViewTestHelper.host(
            ScrollView {
                QuestionView(
                    item: essayEntry.item,
                    answer: essayEntry.studentAnswer,
                    mode: .review(essayEntry.review),
                    onAnswer: { _, _ in },
                    locale: .vi,
                    fixedWidth: 358
                )
                .padding(16)
            },
            size: CGSize(width: 390, height: 844)
        )
        defer { window.isHidden = true }

        let rendered = QuestionViewTestHelper.allAccessibilityStrings(in: window).joined(separator: "\n")
        XCTAssertTrue(rendered.contains("Tiêu chí 1"), "Must use fallback label when name is absent; got:\n\(rendered)")
        XCTAssertTrue(rendered.contains("Tiêu chí 2"), "Must use fallback label when name is absent; got:\n\(rendered)")
        XCTAssertFalse(rendered.contains("c1:"), "Must not render raw criterion id; got:\n\(rendered)")
        XCTAssertFalse(rendered.contains("c2:"), "Must not render raw criterion id; got:\n\(rendered)")
        XCTAssertTrue(rendered.contains("0,0417 / 0,0417 điểm"), "Must display full 4 decimals without truncation; got:\n\(rendered)")
        XCTAssertTrue(rendered.contains("0,0833 / 0,0833 điểm"), "Must display full 4 decimals without truncation; got:\n\(rendered)")

        let partialCriterionItem = QuestionItem.essay(id: "essay-scaled", displayNo: 1, points: 10, stem: "<p>Đề</p>", wordLimit: nil)
        let partialReview = ItemReview(
            outcome: .partial,
            earned: 6.5,
            max: 10,
            essay: EssayReviewDetail(
                state: .graded,
                wordCount: 100,
                criteria: [
                    EssayCriterionResult(description: "Nội dung", earned: 2.5, max: 2.5),
                    EssayCriterionResult(description: "Lập luận", earned: 4.0, max: 7.5)
                ],
                comment: nil
            )
        )
        let (scaledWin, _) = QuestionViewTestHelper.host(
            ScrollView {
                QuestionView(
                    item: partialCriterionItem,
                    answer: AnswerValues.essay(html: "<p>Bài làm</p>"),
                    mode: .review(partialReview),
                    onAnswer: { _, _ in },
                    locale: .vi,
                    fixedWidth: 358
                )
                .padding(16)
            },
            size: CGSize(width: 390, height: 844)
        )
        defer { scaledWin.isHidden = true }

        let scaledRendered = QuestionViewTestHelper.allAccessibilityStrings(in: scaledWin).joined(separator: "\n")
        XCTAssertTrue(scaledRendered.contains("2,5 / 2,5 điểm"))
        XCTAssertTrue(scaledRendered.contains("4 / 7,5 điểm"))
    }

    func testItemReviewMapperUsesCriterionNameAndNeverFallsBackToId() throws {
        let json = """
        {
          "itemId": "essay-name-1",
          "questionType": "ESSAY",
          "outcome": "PARTIAL",
          "earnedPoints": 3.5,
          "pointsMax": 5.0,
          "essayFeedback": {
            "points": 3.5,
            "criteria": [
              {"id": "r1", "name": "Luận điểm chính", "points": 2.0, "max": 2.5},
              {"id": "r2", "name": null, "points": 1.5, "max": 2.5}
            ]
          }
        }
        """
        let item = try MobileAPIClient.makeJSONDecoder().decode(
            Components.Schemas.AttemptReviewItem.self,
            from: Data(json.utf8)
        )
        let mapped = ItemReviewMapper.mapLeafReview(item: item, studentAnswer: nil, includeEssayCriteria: true)
        let criteria = try XCTUnwrap(mapped.essay?.criteria)
        XCTAssertEqual(criteria.count, 2)
        XCTAssertEqual(criteria[0].description, "Luận điểm chính")
        XCTAssertEqual(criteria[1].description, "")
    }
}
