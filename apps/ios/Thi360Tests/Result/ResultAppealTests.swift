import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class ResultAppealTests: XCTestCase {
    private func hostResult(_ result: AttemptResult, locale: AppLocale = .vi) throws -> (UIWindow, ResultInspectionSink) {
        let (sessionStore, _, _, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        )
        let vm = ResultViewModel(
            attemptId: result.attemptId,
            repository: ResultRepository(apiClient: sessionStore.apiClient)
        )
        vm.setStateForTesting(loadState: .loaded(value: result, stale: false))
        let (window, _, sink, _) = ResultViewTestHelper.host(
            ResultView(
                viewModel: vm,
                locale: locale,
                onOpenReview: { _ in },
                onContinueAttempt: { _ in },
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 1800)
        )
        return (window, sink)
    }

    func testAppealButtonAndDeadlineShownFromContractFixture() throws {
        let result = try ResultTestFixtures.decodeResult(variant: "appeal")
        let (window, sink) = try hostResult(result, locale: .vi)
        defer { window.isHidden = true }

        XCTAssertEqual(sink.nodes["result.appeal.openButton"]?.label, "Phúc khảo")
        XCTAssertEqual(sink.nodes["result.appeal.remaining"]?.label, "Còn 3 lần")
        XCTAssertTrue(sink.nodes["result.appeal.windowEndsAt"]?.label.contains("Có thể phúc khảo đến") == true)
    }

    func testAllFourAppealStatesViAndEn() throws {
        let submitted = try ResultTestFixtures.decodeResult(variant: "appeal") { root in
            root["appeal"] = [
                "canSubmit": false,
                "remaining": 2,
                "openCase": ["state": "SUBMITTED"]
            ]
        }
        let (w1, s1) = try hostResult(submitted, locale: .vi)
        XCTAssertEqual(s1.nodes["result.appeal.status.submitted"]?.label, "Đang xét phúc khảo")
        XCTAssertEqual(s1.nodes["result.appeal.remaining"]?.label, "Còn 2 lần")
        XCTAssertNil(s1.nodes["result.appeal.openButton"])
        w1.isHidden = true

        let approved = try ResultTestFixtures.decodeResult(variant: "regrading") { root in
            root["appeal"] = [
                "canSubmit": false,
                "remaining": 2,
                "openCase": ["state": "APPROVED"]
            ]
        }
        let (w2, s2) = try hostResult(approved, locale: .vi)
        XCTAssertEqual(s2.nodes["result.appeal.status.approved"]?.label, "Đang chấm lại")
        XCTAssertNil(s2.nodes["result.appeal.openButton"])
        w2.isHidden = true

        let resolved = try ResultTestFixtures.decodeResult(variant: "appeal") { root in
            root["appeal"] = [
                "canSubmit": true,
                "windowEndsAt": "2026-12-05T10:00:00Z",
                "remaining": 2,
                "last": ["state": "RESOLVED", "before": 6, "after": 4]
            ]
        }
        let (w3, s3) = try hostResult(resolved, locale: .vi)
        XCTAssertEqual(s3.nodes["result.appeal.status.resolved"]?.label, "Đã có kết quả phúc khảo: 6 → 4")
        XCTAssertNotNil(s3.nodes["result.appeal.openButton"])
        w3.isHidden = true

        let rejected = try ResultTestFixtures.decodeResult(variant: "appeal") { root in
            root["appeal"] = [
                "canSubmit": true,
                "windowEndsAt": "2026-12-05T10:00:00Z",
                "remaining": 1,
                "last": ["state": "REJECTED", "rejectReason": "Điểm chấm đúng hướng dẫn"]
            ]
        }
        let (w4, s4) = try hostResult(rejected, locale: .vi)
        XCTAssertEqual(s4.nodes["result.appeal.status.rejected"]?.label, "Không chấp nhận: Điểm chấm đúng hướng dẫn")
        w4.isHidden = true

        let (w4En, s4En) = try hostResult(rejected, locale: .en)
        XCTAssertEqual(s4En.nodes["result.appeal.status.rejected"]?.label, "Not approved: Điểm chấm đúng hướng dẫn")
        XCTAssertEqual(s4En.nodes["result.appeal.openButton"]?.label, "Request appeal")
        w4En.isHidden = true
    }
}
