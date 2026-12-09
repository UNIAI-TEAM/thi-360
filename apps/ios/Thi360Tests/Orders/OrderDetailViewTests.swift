import OpenAPIRuntime
import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class OrderDetailViewTests: XCTestCase {
    func testSnapshotPaymentsHistoryAndFallbackFormatters() async throws {
        XCTAssertEqual(OrderHistoryMapper.actorLabel("LEARNER", locale: .vi), "Học viên")
        XCTAssertEqual(OrderHistoryMapper.actorLabel("VNPAY_IPN", locale: .vi), "Cổng thanh toán VNPAY")
        XCTAssertEqual(OrderHistoryMapper.actorLabel("MYSTERY_BOT", locale: .vi), "Hệ thống")

        XCTAssertEqual(
            OrderHistoryMapper.reasonLabel("REPLACED_BY:DH261126000099", locale: .vi),
            "Đã thay thế bằng đơn DH261126000099"
        )
        XCTAssertEqual(
            OrderHistoryMapper.reasonLabel("UNKNOWN_FUTURE_REASON", locale: .vi),
            "Cập nhật trạng thái đơn hàng"
        )
        XCTAssertEqual(
            OrderHistoryMapper.transitionLabel(fromState: nil, toState: "PENDING_PAYMENT", locale: .vi),
            "Tạo đơn"
        )
        XCTAssertEqual(
            OrderHistoryMapper.transitionLabel(fromState: "PENDING_PAYMENT", toState: "PAID", locale: .vi),
            "Chờ thanh toán → Đang kiểm tra"
        )

        XCTAssertEqual(PaymentFormatters.formatBankAndCard(bankCode: "NCB", cardType: "ATM"), "NCB · ATM")
        XCTAssertEqual(PaymentFormatters.formatBankAndCard(bankCode: nil, cardType: nil), "—")
        XCTAssertEqual(PaymentFormatters.formatAttemptSequence(1), "01")
        XCTAssertEqual(PaymentFormatters.formatAttemptSequence(12), "12")

        XCTAssertEqual(
            PaymentFormatters.formatPaymentMethodBadge(paymentMethod: .VNPAY, voucherDiscountVnd: 0, locale: .vi),
            "VNPAY"
        )
        XCTAssertEqual(
            PaymentFormatters.formatPaymentMethodBadge(paymentMethod: .FREE, voucherDiscountVnd: 0, locale: .vi),
            "Miễn phí"
        )
        XCTAssertEqual(
            PaymentFormatters.formatPaymentMethodBadge(paymentMethod: .FREE, voucherDiscountVnd: 200_000, locale: .vi),
            "Miễn phí nhờ voucher"
        )

        XCTAssertEqual(
            OrderDetailView.formatJoinedPair("minhanh.tran", "Trần Minh Anh"),
            "minhanh.tran · Trần Minh Anh"
        )
        XCTAssertEqual(OrderDetailView.formatJoinedPair("minhanh.tran", ""), "minhanh.tran")
        XCTAssertEqual(OrderDetailView.formatJoinedPair("  ", "Trần Minh Anh"), "Trần Minh Anh")
        XCTAssertNil(OrderDetailView.formatJoinedPair(" ", nil))
        XCTAssertEqual(
            OrderDetailView.formatBundleItemTitle(examName: "Đề Toán", examCode: "EXAM-MATH-01"),
            "Đề Toán (EXAM-MATH-01)"
        )
        XCTAssertEqual(
            OrderDetailView.formatBundleItemTitle(examName: "Đề Toán", examCode: "  "),
            "Đề Toán"
        )

        let nullVersionData = try PaymentFixtureHelper.mutatingFixture("orders-detail-200-free-voucher.json") { obj in
            obj["examVersionNo"] = NSNull()
            obj["bundleVersionNo"] = NSNull()
            obj["productType"] = "BUNDLE"
            obj["items"] = [
                [
                    "id": "00000000-0000-7000-8000-000000000021",
                    "position": 1,
                    "examId": "00000000-0000-7000-8000-000000000031",
                    "examCode": "EXAM-DEMO-02",
                    "examName": "Đề thi Toán HSA",
                    "examVersionNo": 1,
                    "attemptsGranted": 2,
                    "optionCodes": [],
                    "benefits": ["aiExplanation": true, "strengthWeakness": true]
                ]
            ]
        }
        let harness = try PaymentTestFactory.makeHarness { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/orders/DH261126000001", statusCode: 200, data: nullVersionData)
        }
        defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

        let vm = OrderDetailViewModel(
            orderCode: "DH261126000001",
            gateway: harness.gateway
        )
        await vm.load(isRefresh: false)

        let view = OrderDetailView(
            viewModel: vm,
            locale: .vi,
            supportContact: .empty,
            onGoMyExams: {},
            onOpenOrder: { _ in },
            onBackToOrders: {},
            onSwitchAccount: {}
        )
        let (window, controller) = RecoveryViewTestHelper.host(view, size: CGSize(width: 390, height: 1800), sizeClass: .compact)
        defer { window.isHidden = true }

        XCTAssertGreaterThan(controller.view.bounds.width, 0)
        XCTAssertEqual(
            OrderDetailView.formatJoinedPair(vm.loadedOrder?.buyerUsername, vm.loadedOrder?.buyerFullName),
            "\(vm.loadedOrder?.buyerUsername ?? "") · \(vm.loadedOrder?.buyerFullName ?? "")"
        )
        XCTAssertEqual(
            OrderDetailView.formatJoinedPair(vm.loadedOrder?.productName, vm.loadedOrder?.productCode),
            "\(vm.loadedOrder?.productName ?? "") · \(vm.loadedOrder?.productCode ?? "")"
        )
        XCTAssertEqual(vm.loadedOrder?.items.first?.examCode, "EXAM-DEMO-02")
        XCTAssertNil(vm.loadedOrder?.examVersionNo)
        XCTAssertNil(vm.loadedOrder?.bundleVersionNo)
        XCTAssertEqual(vm.loadedOrder?.payments.count, 0)
        XCTAssertEqual(PaymentStrings.text("orders.detail.payments.empty", locale: .vi), "Đơn miễn phí, không phát sinh giao dịch VNPAY.")
    }

    func testLegacyOrderWithPracticeShowsTwoBenefitsAndIgnoresUnknownKeys() async throws {
        let container = try MobileAPIClient.makeJSONDecoder().decode(
            OpenAPIObjectContainer.self,
            from: Data(#"{"aiExplanation":true,"strengthWeakness":false,"practice":true,"unknownLegacyKey":"ignored","note":"  Áp dụng cho mỗi lượt  "}"#.utf8)
        )
        XCTAssertEqual(
            OrderBenefits.parse(from: container),
            OrderBenefits(aiExplanation: true, strengthWeakness: false, note: "Áp dụng cho mỗi lượt")
        )

        let legacyOrderData = try PaymentFixtureHelper.mutatingFixture("orders-detail-200-fulfilled.json") { obj in
            obj["benefits"] = [
                "aiExplanation": true,
                "strengthWeakness": true,
                "practice": true,
                "unknownLegacyKey": 42,
                "note": "Áp dụng cho mỗi lượt làm bài trong thời hạn đã mua."
            ]
        }
        let harness = try PaymentTestFactory.makeHarness { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/orders/DH261126000001", statusCode: 200, data: legacyOrderData)
        }
        defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

        let vm = OrderDetailViewModel(
            orderCode: "DH261126000001",
            gateway: harness.gateway
        )
        await vm.load(isRefresh: false)
        let loadedOrder = try XCTUnwrap(vm.loadedOrder)
        XCTAssertEqual(
            OrderBenefits.parse(from: loadedOrder.benefits.additionalProperties),
            OrderBenefits(
                aiExplanation: true,
                strengthWeakness: true,
                note: "Áp dụng cho mỗi lượt làm bài trong thời hạn đã mua."
            )
        )

        for locale in [AppLocale.vi, AppLocale.en] {
            let view = OrderDetailView(
                viewModel: vm,
                locale: locale,
                supportContact: .empty,
                onGoMyExams: {},
                onOpenOrder: { _ in },
                onBackToOrders: {},
                onSwitchAccount: {}
            )
            let (window, _) = QuestionViewTestHelper.host(view, size: CGSize(width: 390, height: 1800), sizeClass: .compact)
            defer { window.isHidden = true }

            let sink = try XCTUnwrap(QuestionViewTestHelper.sink(for: window))
            let benefitKeys = Set(sink.nodes.keys.filter { $0.hasPrefix("orderDetail.benefits.") })
            XCTAssertEqual(
                benefitKeys,
                ["orderDetail.benefits.ai", "orderDetail.benefits.strengths", "orderDetail.benefits.note"]
            )
            let allText = QuestionViewTestHelper.allAccessibilityStrings(in: window).joined(separator: "\n")
            if locale == .vi {
                XCTAssertEqual(sink.nodes["orderDetail.benefits.ai"]?.label, "Giải thích bằng AI")
                XCTAssertEqual(sink.nodes["orderDetail.benefits.strengths"]?.label, "Đánh giá điểm mạnh, điểm yếu")
                XCTAssertFalse(allText.contains("Ôn luyện bổ sung"))
                XCTAssertFalse(allText.contains("Xem kết quả"))
            } else {
                XCTAssertEqual(sink.nodes["orderDetail.benefits.ai"]?.label, "AI explanations")
                XCTAssertEqual(sink.nodes["orderDetail.benefits.strengths"]?.label, "Strengths and weaknesses")
                XCTAssertFalse(allText.contains("Extra practice"))
                XCTAssertFalse(allText.contains("Result view"))
            }
            XCTAssertEqual(
                sink.nodes["orderDetail.benefits.note"]?.label,
                "Áp dụng cho mỗi lượt làm bài trong thời hạn đã mua."
            )
        }
    }

    func testNotFound404AndStaleRefreshError() async throws {
        do {
            let harness = try PaymentTestFactory.makeHarness { transport in
                try transport.registerFixture(
                    method: .get,
                    path: "/api/v1/me/orders/MISSING",
                    statusCode: 404,
                    relativeFixturePath: "api/orders-detail-404-order-not-found.json"
                )
            }
            defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

            let vm = OrderDetailViewModel(
                orderCode: "MISSING",
                gateway: harness.gateway
            )
            await vm.load(isRefresh: false)
            XCTAssertTrue(vm.isNotFound)
        }

        do {
            let harness = try PaymentTestFactory.makeHarness { transport in
                try transport.registerFixture(
                    method: .get,
                    path: "/api/v1/me/orders/DH261126000001",
                    statusCode: 200,
                    relativeFixturePath: "api/orders-detail-200-paid.json"
                )
            }
            defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

            let vm = OrderDetailViewModel(
                orderCode: "DH261126000001",
                gateway: harness.gateway
            )
            await vm.load(isRefresh: false)
            XCTAssertEqual(vm.loadedOrder?.state, .PAID)

            harness.transport.registerNetworkError(method: .get, path: "/api/v1/me/orders/DH261126000001")
            await vm.reload()

            if case let .loaded(order, stale) = vm.state {
                XCTAssertEqual(order.code, "DH261126000001")
                XCTAssertTrue(stale)
            } else {
                XCTFail("Expected stale loaded state")
            }
        }
    }
}
