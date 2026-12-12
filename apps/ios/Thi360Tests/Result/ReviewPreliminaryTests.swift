import Foundation
import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class ReviewPreliminaryTests: XCTestCase {
    private func makeViewModel(model: ReviewModel) throws -> ReviewViewModel {
        let (sessionStore, _, _, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        )
        let repo = ResultRepository(apiClient: sessionStore.apiClient)
        let vm = ReviewViewModel(
            attemptId: model.attemptId,
            repository: repo,
            assetSource: ResultViewTestHelper.makeOfflineAssetSource(attemptId: model.attemptId)
        )
        vm.setModelForTesting(model)
        return vm
    }

    func testPendingEssayAndQuestionSetChildWithPreliminaryAppearWithoutSolution() throws {
        let payload = try ResultTestFixtures.decodeReviewPayload(variant: "pending-review") { root in
            root["parts"] = [[
                "partId": "p1",
                "partCode": "P1",
                "partName": "Tự luận",
                "ord": 0,
                "state": "CLOSED",
                "pendingReview": true
            ]]
            root["items"] = [
                [
                    "itemId": "essay-standalone",
                    "partId": "p1",
                    "partCode": "P1",
                    "ord": 1,
                    "displayNo": 1,
                    "questionType": "ESSAY",
                    "content": "<p>Đề tự luận độc lập</p>",
                    "studentAnswer": ["type": "ESSAY", "html": "<p>Bài làm độc lập</p>", "wordCount": 4],
                    "pointsMax": 0.125,
                    "outcome": "PENDING_REVIEW",
                    "solution": "<p>KHÔNG ĐƯỢC HIỆN HƯỚNG DẪN CHẤM</p>",
                    "preliminary": [
                        "itemId": "essay-standalone",
                        "number": 1,
                        "points": 0.125,
                        "max": 0.125,
                        "criteria": [
                            ["id": "c1", "name": "Nội dung", "points": 0.0417, "max": 0.0417, "reason": "Đủ ý"],
                            ["id": "c2", "name": "Trình bày", "points": 0.0833, "max": 0.0833, "reason": "Rõ ràng"]
                        ],
                        "summary": "Nhận xét sơ bộ câu độc lập."
                    ]
                ],
                [
                    "itemId": "set-parent",
                    "partId": "p1",
                    "partCode": "P1",
                    "ord": 2,
                    "questionType": "QUESTION_SET",
                    "content": "<p>Chùm tự luận</p>",
                    "body": ["passage": "<p>Ngữ liệu chung</p>"],
                    "outcome": "PENDING_REVIEW",
                    "pointsMax": 10.0,
                    "solution": "<p>KHÔNG ĐƯỢC HIỆN LỜI GIẢI CHÙM</p>"
                ],
                [
                    "itemId": "essay-child",
                    "parentItemId": "set-parent",
                    "partId": "p1",
                    "partCode": "P1",
                    "ord": 3,
                    "displayNo": 2,
                    "questionType": "ESSAY",
                    "content": "<p>Câu con tự luận</p>",
                    "studentAnswer": ["type": "ESSAY", "html": "<p>Bài làm câu con</p>", "wordCount": 4],
                    "pointsMax": 10.0,
                    "outcome": "PENDING_REVIEW",
                    "solution": "<p>KHÔNG ĐƯỢC HIỆN BÀI MẪU</p>",
                    "preliminary": [
                        "itemId": "essay-child",
                        "number": 2,
                        "points": 7.0,
                        "max": 10.0,
                        "criteria": [
                            ["id": "c1", "name": "Lập luận", "points": 7.0, "max": 10.0, "reason": "Lập luận tốt"]
                        ],
                        "summary": "Nhận xét sơ bộ câu con."
                    ]
                ],
                [
                    "itemId": "essay-no-prelim",
                    "partId": "p1",
                    "partCode": "P1",
                    "ord": 4,
                    "displayNo": 3,
                    "questionType": "ESSAY",
                    "content": "<p>Câu tự luận không có sơ bộ</p>",
                    "pointsMax": 10.0,
                    "outcome": "PENDING_REVIEW"
                ]
            ]
        }

        let model = ReviewMapper.map(payload)
        XCTAssertEqual(model.groups.map(\.id), ["essay-standalone", "set-parent"])
        XCTAssertNil(model.groups[0].mode.reviewData?.visibleSolutionHtml)
        XCTAssertNil(model.groups[1].mode.reviewData?.visibleSolutionHtml)
        XCTAssertNil(model.groups[1].mode.reviewData?.childReview(for: "essay-child").visibleSolutionHtml)
        XCTAssertEqual(model.groups[0].essayPreliminary.count, 1)
        XCTAssertEqual(model.groups[1].essayPreliminary.count, 1)

        let vm = try makeViewModel(model: model)
        let (window, _, sink, _) = ResultViewTestHelper.host(
            ReviewView(
                viewModel: vm,
                locale: .vi,
                onBackToResult: {},
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 2200)
        )
        defer { window.isHidden = true }

        XCTAssertEqual(sink.nodes["review.essayPreliminary.essay-standalone.aiBadge"]?.label, "AI chấm sơ bộ")
        XCTAssertEqual(sink.nodes["review.essayPreliminary.essay-standalone.disclaimer"]?.label, "Điểm chính thức sẽ có sau khi giáo viên chấm")
        XCTAssertEqual(sink.nodes["review.essayPreliminary.essay-standalone.score"]?.label, "0,125 / 0,125 điểm")
        XCTAssertTrue(sink.nodes["review.essayPreliminary.essay-standalone.criterion.1"]?.label.contains("0,0417 / 0,0417") == true)
        XCTAssertTrue(sink.nodes["review.essayPreliminary.essay-standalone.criterion.2"]?.label.contains("0,0833 / 0,0833") == true)
        XCTAssertTrue(sink.nodes["review.essayPreliminary.essay-standalone.summary"]?.label.contains("Nhận xét sơ bộ câu độc lập.") == true)

        XCTAssertEqual(sink.nodes["review.essayPreliminary.essay-child.aiBadge"]?.label, "AI chấm sơ bộ")
        XCTAssertEqual(sink.nodes["review.essayPreliminary.essay-child.score"]?.label, "7 / 10 điểm")
        XCTAssertTrue(sink.nodes["review.essayPreliminary.essay-child.criterion.1"]?.label.contains("Lập luận tốt") == true)

        let allStrings = sink.allRecordedStrings.joined(separator: "\n")
        XCTAssertFalse(allStrings.contains("KHÔNG ĐƯỢC HIỆN"))
    }
}
