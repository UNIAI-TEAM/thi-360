import Foundation
import HTTPTypes
import SwiftUI
import UIKit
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

    func testReasonLengthUsesUTF16CodeUnitsForNonBMPCharacters() async throws {
        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        )
        let repo = ResultRepository(apiClient: sessionStore.apiClient)
        let items = [AppealSelectableEssayItem(itemId: "item-1", displayNo: 41, earnedPoints: 6, pointsMax: 10)]
        let vm = AppealSheetViewModel(attemptId: attemptId, repository: repo, preloadedItems: items)
        vm.toggleItem("item-1")

        // 999 ASCII + 1 non-BMP emoji = 1000 Swift grapheme clusters, but 1001 UTF-16 code units (Java String.length()).
        vm.updateReason(String(repeating: "a", count: 999) + "😀")
        XCTAssertEqual(vm.trimmedReasonLength, 1001)
        XCTAssertFalse(vm.canSubmitNow)
        let overLimit = await vm.submit()
        XCTAssertFalse(overLimit)
        XCTAssertEqual(vm.validationErrorKey, "result.appeal.validation.reasonTooLong")
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/attempts/\(attemptId)/appeals"), 0)

        let (window, _, sink, _) = ResultViewTestHelper.host(
            AppealSheet(viewModel: vm, locale: .vi, onDismiss: {}, onSubmitted: {}),
            size: CGSize(width: 390, height: 844)
        )
        defer { window.isHidden = true }
        XCTAssertEqual(sink.nodes["appeal.reason.counter"]?.label, "1001/1000 ký tự")

        vm.updateReason(String(repeating: "a", count: 998) + "😀")
        XCTAssertEqual(vm.trimmedReasonLength, 1000)
        XCTAssertTrue(vm.canSubmitNow)
        XCTAssertNil(vm.validationErrorKey)

        vm.updateReason(String(repeating: "😀", count: 10))
        XCTAssertEqual(vm.trimmedReasonLength, 20)
        XCTAssertTrue(vm.canSubmitNow)
    }

    func testSheetDisablesInteractiveDismissWhileSubmitting() async throws {
        let gate = SubmissionGate()
        let (sessionStore, _, _, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.register(method: .post, path: "/api/v1/me/attempts/\(self.attemptId)/appeals") { _ in
                await gate.arriveAndWait()
                return ContractFakeTransport.jsonResponse(
                    statusCode: 500,
                    data: Data(#"{"code":"INTERNAL_ERROR","message":"boom","fieldErrors":[],"traceId":"t1"}"#.utf8)
                )
            }
        }

        let repo = ResultRepository(apiClient: sessionStore.apiClient)
        let items = [AppealSelectableEssayItem(itemId: "item-1", displayNo: 41, earnedPoints: 6, pointsMax: 10)]
        let vm = AppealSheetViewModel(
            attemptId: attemptId,
            repository: repo,
            idempotencyKey: "idem-lock-1",
            preloadedItems: items
        )
        vm.toggleItem("item-1")
        vm.updateReason("Đề nghị chấm lại tiêu chí lập luận vì bài viết đủ dẫn chứng.")

        let sink = ResultInspectionSink()
        let hostView = Color.clear
            .sheet(isPresented: .constant(true)) {
                AppealSheet(viewModel: vm, locale: .vi, onDismiss: {}, onSubmitted: {})
                    .environment(\.brandPalette, .defaultLight)
                    .environment(\.statusPalette, .light)
                    .environment(\.resultInspector, sink)
            }
        let (window, controller) = HostedViewInspector.host(
            hostView,
            size: CGSize(width: 390, height: 844),
            settleSeconds: 0.25
        )
        defer {
            controller.dismiss(animated: false)
            window.isHidden = true
        }

        let presented = try XCTUnwrap(controller.presentedViewController, "AppealSheet must be presented modally")
        XCTAssertFalse(presented.isModalInPresentation, "Sheet should allow interactive dismiss when idle")
        XCTAssertEqual(sink.nodes["appeal.sheet"]?.value, "dismissEnabled")

        let submitTask = Task { await vm.submit() }
        await gate.waitUntilArrived()
        HostedViewInspector.settle(window: window, seconds: 0.12)

        XCTAssertTrue(vm.isSubmitting)
        XCTAssertTrue(presented.isModalInPresentation, "Sheet must disable swipe-to-dismiss while submitting")
        XCTAssertEqual(sink.nodes["appeal.sheet"]?.value, "dismissDisabled")
        XCTAssertEqual(sink.nodes["appeal.submit.button"]?.isEnabled, false)

        await gate.release()
        let submitted = await submitTask.value
        XCTAssertFalse(submitted)
        HostedViewInspector.settle(window: window, seconds: 0.12)

        XCTAssertFalse(vm.isSubmitting)
        XCTAssertFalse(presented.isModalInPresentation, "Sheet must re-enable interactive dismiss after request finishes")
        XCTAssertEqual(sink.nodes["appeal.sheet"]?.value, "dismissEnabled")
        XCTAssertEqual(vm.submitErrorKey, "result.appeal.error.generic")
        XCTAssertEqual(vm.idempotencyKey, "idem-lock-1")
        XCTAssertNotNil(sink.nodes["appeal.error.banner"])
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
        let reasonInvalidData = Data(#"{"code":"APPEAL_REASON_INVALID","message":"reason","fieldErrors":[],"traceId":"t2"}"#.utf8)

        let (sessionStore, _, _, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.enqueue(method: .post, path: "/api/v1/me/attempts/\(self.attemptId)/appeals", handlers: [
                { _ in ContractFakeTransport.jsonResponse(statusCode: 422, data: closedData) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 409, data: openData) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 409, data: limitData) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 422, data: reasonInvalidData) }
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
        XCTAssertEqual(
            ResultStrings.text(vm.submitErrorKey!, locale: .en),
            "The appeal window for this attempt has closed."
        )

        _ = await vm.submit()
        XCTAssertEqual(vm.submitErrorKey, "result.appeal.error.alreadyOpen")
        XCTAssertEqual(
            ResultStrings.text(vm.submitErrorKey!, locale: .vi),
            "Lượt thi đang có một yêu cầu chấm lại hoặc phúc khảo chưa kết thúc."
        )
        XCTAssertEqual(
            ResultStrings.text(vm.submitErrorKey!, locale: .en),
            "An appeal or regrade request is already in progress for this attempt."
        )

        _ = await vm.submit()
        XCTAssertEqual(vm.submitErrorKey, "result.appeal.error.limitReached")
        XCTAssertEqual(
            ResultStrings.text(vm.submitErrorKey!, locale: .vi),
            "Lượt thi này đã dùng hết 3 lần phúc khảo."
        )
        XCTAssertEqual(
            ResultStrings.text(vm.submitErrorKey!, locale: .en),
            "This attempt has reached the maximum of 3 appeals."
        )

        _ = await vm.submit()
        XCTAssertEqual(vm.submitErrorKey, "result.appeal.error.reasonInvalid")
        XCTAssertEqual(
            ResultStrings.text(vm.submitErrorKey!, locale: .vi),
            "Lý do phúc khảo phải từ 20 đến 1.000 ký tự."
        )
        XCTAssertEqual(
            ResultStrings.text(vm.submitErrorKey!, locale: .en),
            "Appeal reason must be between 20 and 1,000 characters."
        )
    }
}

private actor SubmissionGate {
    private var arrivedContinuation: CheckedContinuation<Void, Never>?
    private var releaseContinuation: CheckedContinuation<Void, Never>?
    private var hasArrived = false
    private var isReleased = false

    func arriveAndWait() async {
        hasArrived = true
        arrivedContinuation?.resume()
        arrivedContinuation = nil
        if isReleased { return }
        await withCheckedContinuation { continuation in
            releaseContinuation = continuation
        }
    }

    func waitUntilArrived() async {
        if hasArrived { return }
        await withCheckedContinuation { continuation in
            arrivedContinuation = continuation
        }
    }

    func release() {
        isReleased = true
        releaseContinuation?.resume()
        releaseContinuation = nil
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
