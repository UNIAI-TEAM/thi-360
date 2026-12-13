import Foundation
import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class ResultPreliminaryTests: XCTestCase {
    private func makeViewModel(result: AttemptResult) throws -> ResultViewModel {
        let (sessionStore, _, _, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        )
        let vm = ResultViewModel(
            attemptId: result.attemptId,
            repository: ResultRepository(apiClient: sessionStore.apiClient)
        )
        vm.setStateForTesting(loadState: .loaded(value: result, stale: false))
        return vm
    }

    func testScenario13TwoPreliminaryEssaysAndTotalScoreViAndEn() throws {
        let result = try ResultTestFixtures.decodeResult(variant: "pending-review") { root in
            root["scaleMax"] = 50
            root["rawMaxScore"] = 50
            root["regrading"] = false
            root["essayAiPending"] = false
            root["preliminary"] = [
                "items": [
                    [
                        "itemId": "essay-1",
                        "number": 41,
                        "points": 7,
                        "max": 10,
                        "criteria": [
                            ["id": "c1", "name": "Nội dung", "points": 4, "max": 5, "reason": "Đúng ý chính"],
                            ["id": "c2", "name": "Diễn đạt", "points": 3, "max": 5, "reason": "Mạch lạc"]
                        ],
                        "summary": "Bài viết rõ ràng."
                    ],
                    [
                        "itemId": "essay-2",
                        "number": 42,
                        "points": 6,
                        "max": 10,
                        "criteria": [
                            ["id": "c1", "name": "Lập luận", "points": 6, "max": 10, "reason": "Khá thuyết phục"]
                        ],
                        "summary": "Cần thêm dẫn chứng."
                    ]
                ],
                "total": [
                    "rawScore": 43,
                    "displayScore": 43,
                    "scaleMax": 50
                ]
            ]
        }

        let vm = try makeViewModel(result: result)
        let (winVi, _, sinkVi, _) = ResultViewTestHelper.host(
            ResultView(
                viewModel: vm,
                locale: .vi,
                onOpenReview: { _ in },
                onContinueAttempt: { _ in },
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 2200)
        )
        defer { winVi.isHidden = true }

        XCTAssertEqual(sinkVi.nodes["result.preliminary.aiBadge"]?.label, "AI chấm sơ bộ")
        XCTAssertEqual(sinkVi.nodes["result.preliminary.totalValue"]?.label, "Tổng sơ bộ: 43/50")
        XCTAssertEqual(sinkVi.nodes["result.preliminary.section.subtitle"]?.label, "Điểm chính thức sẽ có sau khi giáo viên chấm")
        XCTAssertNil(sinkVi.nodes["result.preliminary.officialPendingNote"], "Disclaimer must not repeat in total box when item section shows it")
        XCTAssertNil(sinkVi.nodes["result.preliminary.item.essay-1.disclaimer"], "Disclaimer must not repeat inside each item card on Result screen")
        XCTAssertEqual(sinkVi.nodes["result.preliminary.item.essay-1.score"]?.label, "7 / 10 điểm")
        XCTAssertEqual(sinkVi.nodes["result.preliminary.item.essay-2.score"]?.label, "6 / 10 điểm")
        XCTAssertTrue(sinkVi.nodes["result.preliminary.item.essay-1.criterion.1"]?.label.contains("Đúng ý chính") == true)
        XCTAssertTrue(sinkVi.nodes["result.preliminary.item.essay-1.criterion.1"]?.label.contains("4 / 5") == true)
        XCTAssertTrue(sinkVi.nodes["result.preliminary.item.essay-1.summary"]?.label.contains("Bài viết rõ ràng.") == true)

        let (winEn, _, sinkEn, _) = ResultViewTestHelper.host(
            ResultView(
                viewModel: vm,
                locale: .en,
                onOpenReview: { _ in },
                onContinueAttempt: { _ in },
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 2200)
        )
        defer { winEn.isHidden = true }

        XCTAssertEqual(sinkEn.nodes["result.preliminary.aiBadge"]?.label, "AI preliminary score")
        XCTAssertEqual(sinkEn.nodes["result.preliminary.totalValue"]?.label, "Preliminary total: 43/50")
    }

    func testScenario14MissingOnePreliminaryHidesTotalAndKeepsPendingAndAvailableItem() throws {
        let result = try ResultTestFixtures.decodeResult(variant: "pending-review") { root in
            root["regrading"] = false
            root["preliminary"] = [
                "items": [
                    [
                        "itemId": "essay-1",
                        "number": 41,
                        "points": 7,
                        "max": 10,
                        "criteria": [],
                        "summary": "Nhận xét câu 1"
                    ]
                ]
            ]
        }

        let vm = try makeViewModel(result: result)
        let (window, _, sink, _) = ResultViewTestHelper.host(
            ResultView(
                viewModel: vm,
                locale: .vi,
                onOpenReview: { _ in },
                onContinueAttempt: { _ in },
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 1800)
        )
        defer { window.isHidden = true }

        XCTAssertEqual(sink.nodes["result.total.pendingTitle"]?.label, "Chờ chấm")
        XCTAssertNil(sink.nodes["result.preliminary.totalCard"])
        XCTAssertEqual(sink.nodes["result.preliminary.item.essay-1.score"]?.label, "7 / 10 điểm")
        XCTAssertNil(sink.nodes["result.preliminary.item.essay-2.score"])
    }

    func testScenario15PartialFinalizationUpdatesPreliminaryTotalAndScoredHidesPreliminary() throws {
        let partialResult = try ResultTestFixtures.decodeResult(variant: "pending-review") { root in
            root["scaleMax"] = 50
            root["rawMaxScore"] = 50
            root["preliminary"] = [
                "items": [
                    [
                        "itemId": "essay-2",
                        "number": 42,
                        "points": 6,
                        "max": 10,
                        "criteria": [],
                        "summary": "Nhận xét câu 2"
                    ]
                ],
                "total": [
                    "rawScore": 44,
                    "displayScore": 44,
                    "scaleMax": 50
                ]
            ]
        }

        let vm = try makeViewModel(result: partialResult)
        let (winPartial, _, sinkPartial, _) = ResultViewTestHelper.host(
            ResultView(
                viewModel: vm,
                locale: .vi,
                onOpenReview: { _ in },
                onContinueAttempt: { _ in },
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 1800)
        )
        XCTAssertEqual(sinkPartial.nodes["result.preliminary.totalValue"]?.label, "Tổng sơ bộ: 44/50")
        XCTAssertNil(sinkPartial.nodes["result.preliminary.item.essay-1.score"])
        XCTAssertEqual(sinkPartial.nodes["result.preliminary.item.essay-2.score"]?.label, "6 / 10 điểm")
        winPartial.isHidden = true

        let scoredResult = try ResultTestFixtures.decodeResult(variant: "scored")
        vm.setStateForTesting(loadState: .loaded(value: scoredResult, stale: false))
        let (winScored, _, sinkScored, _) = ResultViewTestHelper.host(
            ResultView(
                viewModel: vm,
                locale: .vi,
                onOpenReview: { _ in },
                onContinueAttempt: { _ in },
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 1600)
        )
        defer { winScored.isHidden = true }

        XCTAssertNil(sinkScored.nodes["result.preliminary.totalCard"])
        XCTAssertFalse(sinkScored.allRecordedStrings.joined(separator: " ").localizedCaseInsensitiveContains("sơ bộ"))
    }

    func testScenario16LinearUsesServerDisplayScoreAndScaleMaxDirectly() throws {
        let linearResult = try ResultTestFixtures.decodeResult(variant: "pending-review") { root in
            root["scaleMax"] = 150
            root["rawMaxScore"] = 50
            root["preliminary"] = [
                "items": [],
                "total": [
                    "rawScore": 43,
                    "displayScore": 129,
                    "scaleMax": 150
                ]
            ]
        }

        let vm = try makeViewModel(result: linearResult)
        let (window, _, sink, _) = ResultViewTestHelper.host(
            ResultView(
                viewModel: vm,
                locale: .vi,
                onOpenReview: { _ in },
                onContinueAttempt: { _ in },
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 1600)
        )
        defer { window.isHidden = true }

        XCTAssertEqual(sink.nodes["result.preliminary.totalValue"]?.label, "Tổng sơ bộ: 129/150")
        XCTAssertEqual(sink.nodes["result.preliminary.officialPendingNote"]?.label, "Điểm chính thức sẽ có sau khi giáo viên chấm")
    }

    func testScenario17RegradingHidesPreliminaryAndShowsOfficialScoreWithRegradingLabel() throws {
        let regradingResult = try ResultTestFixtures.decodeResult(variant: "regrading") { root in
            root["preliminary"] = [
                "items": [
                    ["itemId": "essay-1", "number": 1, "points": 7, "max": 10, "criteria": []]
                ],
                "total": ["rawScore": 43, "displayScore": 43, "scaleMax": 50]
            ]
        }

        let vm = try makeViewModel(result: regradingResult)
        let (window, _, sink, _) = ResultViewTestHelper.host(
            ResultView(
                viewModel: vm,
                locale: .vi,
                onOpenReview: { _ in },
                onContinueAttempt: { _ in },
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 1600)
        )
        defer { window.isHidden = true }

        XCTAssertNotNil(sink.nodes["result.total.scoreValue"])
        XCTAssertEqual(sink.nodes["result.total.regradingChip"]?.label, "Đang chấm lại")
        XCTAssertNil(sink.nodes["result.preliminary.totalCard"])
        XCTAssertNil(sink.nodes["result.preliminary.item.essay-1.score"])
    }

    func testScenario89FourDecimalPrecisionFromPreliminaryFixture() throws {
        let result = try ResultTestFixtures.decodeResult(variant: "preliminary")
        let vm = try makeViewModel(result: result)

        let (window, _, sink, _) = ResultViewTestHelper.host(
            ResultView(
                viewModel: vm,
                locale: .vi,
                onOpenReview: { _ in },
                onContinueAttempt: { _ in },
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 2200)
        )
        defer { window.isHidden = true }

        let firstItemId = try XCTUnwrap(result.preliminary?.items.first?.itemId)
        XCTAssertEqual(sink.nodes["result.preliminary.totalValue"]?.label, "Tổng sơ bộ: 1,125/22,875")
        XCTAssertEqual(sink.nodes["result.preliminary.item.\(firstItemId).score"]?.label, "0,125 / 0,125 điểm")
        XCTAssertTrue(sink.nodes["result.preliminary.item.\(firstItemId).criterion.1"]?.label.contains("0,0417 / 0,0417") == true)
        XCTAssertTrue(sink.nodes["result.preliminary.item.\(firstItemId).criterion.2"]?.label.contains("0,0833 / 0,0833") == true)
    }
}
