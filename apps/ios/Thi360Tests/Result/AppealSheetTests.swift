import Foundation
import HTTPTypes
import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class AppealSheetTests: XCTestCase {
    private let attemptId = "01a269f4-8ed3-7428-acc3-04f1edcdad2e"

    func testLocalValidationAndMandatoryNoticesViAndEn() async throws {
        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        )
        let repo = ResultRepository(apiClient: sessionStore.apiClient)
        let items = [
            AppealSelectableEssayItem(itemId: "item-1", displayNo: 41, earnedPoints: 6, pointsMax: 10)
        ]
        let vm = AppealSheetViewModel(
            attemptId: attemptId,
            repository: repo,
            idempotencyKey: "idem-fixed-1",
            preloadedItems: items
        )

        let (window, _, sink, _) = ResultViewTestHelper.host(
            AppealSheet(viewModel: vm, locale: .vi, onDismiss: {}, onSubmitted: {}),
            size: CGSize(width: 390, height: 844)
        )
        defer { window.isHidden = true }

        XCTAssertEqual(
            sink.nodes["appeal.notice.scoreMayChange"]?.label,
            "Điểm sau phúc khảo có thể tăng hoặc giảm"
        )
        XCTAssertEqual(
            sink.nodes["appeal.notice.anonymousGrading"]?.label,
            "Bài được chấm ẩn danh, đừng ghi họ tên hay email vào lý do"
        )

        let noItemSubmit = await vm.submit()
        XCTAssertFalse(noItemSubmit)
        XCTAssertEqual(vm.validationErrorKey, "result.appeal.validation.selectItem")
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/attempts/\(attemptId)/appeals"), 0)

        vm.toggleItem("item-1")
        vm.updateReason("Quá ngắn")
        let shortSubmit = await vm.submit()
        XCTAssertFalse(shortSubmit)
        XCTAssertEqual(vm.validationErrorKey, "result.appeal.validation.reasonTooShort")
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/attempts/\(attemptId)/appeals"), 0)

        let (windowEn, _, sinkEn, _) = ResultViewTestHelper.host(
            AppealSheet(viewModel: vm, locale: .en, onDismiss: {}, onSubmitted: {}),
            size: CGSize(width: 390, height: 844)
        )
        defer { windowEn.isHidden = true }
        XCTAssertEqual(
            sinkEn.nodes["appeal.notice.scoreMayChange"]?.label,
            "Score after appeal may increase or decrease"
        )
        XCTAssertEqual(
            sinkEn.nodes["appeal.notice.anonymousGrading"]?.label,
            "Grading is anonymous; do not include your name or email in the reason"
        )
    }

    func testRetryReusesSameIdempotencyKeyAndReopenGeneratesNewKey() async throws {
        let successData = try ContractFixtureLoader.loadApiFixture("attempts-appeals-200.json")
        let recordedKeys = KeyRecorder()

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.enqueue(method: .post, path: "/api/v1/me/attempts/\(self.attemptId)/appeals", handlers: [
                { request in
                    recordedKeys.append(request.header(.init("Idempotency-Key")!))
                    return ContractFakeTransport.jsonResponse(statusCode: 500, data: Data(#"{"code":"INTERNAL_ERROR","message":"boom","fieldErrors":[],"traceId":"t1"}"#.utf8))
                },
                { request in
                    recordedKeys.append(request.header(.init("Idempotency-Key")!))
                    return ContractFakeTransport.jsonResponse(statusCode: 200, data: successData)
                },
                { request in
                    recordedKeys.append(request.header(.init("Idempotency-Key")!))
                    return ContractFakeTransport.jsonResponse(statusCode: 200, data: successData)
                }
            ])
        }

        let repo = ResultRepository(apiClient: sessionStore.apiClient)
        let items = [AppealSelectableEssayItem(itemId: "item-1", displayNo: 41, earnedPoints: 6, pointsMax: 10)]

        let sheet1 = AppealSheetViewModel(attemptId: attemptId, repository: repo, preloadedItems: items)
        sheet1.toggleItem("item-1")
        sheet1.updateReason("Đề nghị chấm lại tiêu chí lập luận vì đã có đủ dẫn chứng.")

        let firstTry = await sheet1.submit()
        XCTAssertFalse(firstTry)
        XCTAssertEqual(sheet1.submitErrorKey, "result.appeal.error.generic")

        let secondTry = await sheet1.submit()
        XCTAssertTrue(secondTry)
        XCTAssertEqual(sheet1.submittedResult?.state, .submitted)

        let sheet2 = AppealSheetViewModel(attemptId: attemptId, repository: repo, preloadedItems: items)
        sheet2.toggleItem("item-1")
        sheet2.updateReason("Đề nghị chấm lại tiêu chí trình bày trong bài làm tự luận.")
        let thirdTry = await sheet2.submit()
        XCTAssertTrue(thirdTry)

        let keys = recordedKeys.snapshot()
        XCTAssertEqual(keys.count, 3)
        XCTAssertEqual(keys[0], keys[1], "Retry within the same open sheet must reuse the exact same Idempotency-Key")
        XCTAssertNotEqual(keys[0], keys[2], "Opening a new sheet must generate a fresh Idempotency-Key")
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/attempts/\(attemptId)/appeals"), 3)
    }

    func testFriendlyErrorMessagesForContractErrorCodes() async throws {
        let closedData = try ContractFixtureLoader.loadApiFixture("attempts-appeals-422-appeal-window-closed.json")
        let openData = try ContractFixtureLoader.loadApiFixture("attempts-appeals-409-regrade-already-open.json")
        let limitData = Data(#"{"code":"APPEAL_LIMIT_REACHED","message":"limit","fieldErrors":[],"traceId":"t1"}"#.utf8)

        let (sessionStore, _, _, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.enqueue(method: .post, path: "/api/v1/me/attempts/\(self.attemptId)/appeals", handlers: [
                { _ in ContractFakeTransport.jsonResponse(statusCode: 422, data: closedData) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 409, data: openData) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 409, data: limitData) }
            ])
        }

        let repo = ResultRepository(apiClient: sessionStore.apiClient)
        let items = [AppealSelectableEssayItem(itemId: "item-1", displayNo: 41, earnedPoints: 6, pointsMax: 10)]
        let vm = AppealSheetViewModel(attemptId: attemptId, repository: repo, preloadedItems: items)
        vm.toggleItem("item-1")
        vm.updateReason("Lý do phúc khảo đủ dài hơn hai mươi ký tự để gửi lên máy chủ.")

        _ = await vm.submit()
        XCTAssertEqual(vm.submitErrorKey, "result.appeal.error.windowClosed")
        XCTAssertEqual(
            ResultStrings.text(vm.submitErrorKey!, locale: .vi),
            "Đã quá thời hạn gửi phúc khảo cho lượt thi này."
        )

        _ = await vm.submit()
        XCTAssertEqual(vm.submitErrorKey, "result.appeal.error.alreadyOpen")

        _ = await vm.submit()
        XCTAssertEqual(vm.submitErrorKey, "result.appeal.error.limitReached")
    }
}

private final class KeyRecorder: @unchecked Sendable {
    private let lock = NSLock()
    private var values: [String?] = []

    func append(_ value: String?) {
        lock.withLock { values.append(value) }
    }

    func snapshot() -> [String?] {
        lock.withLock { values }
    }
}
