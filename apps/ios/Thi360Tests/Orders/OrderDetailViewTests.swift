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

    func testMultiLineAllAiOrderRendersAggregatedFieldsBenefitsAndItems() async throws {
        let code = "DH261212000001"
        let harness = try PaymentTestFactory.makeHarness { transport in
            try transport.registerFixture(
                method: .get,
                path: "/api/v1/me/orders/\(code)",
                statusCode: 200,
                relativeFixturePath: "api/orders-detail-200-multi-line.json"
            )
        }
        defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

        let vm = OrderDetailViewModel(orderCode: code, gateway: harness.gateway)
        await vm.load(isRefresh: false)
        let order = try XCTUnwrap(vm.loadedOrder)

        XCTAssertEqual(order.productName, "Đề A +2")
        XCTAssertEqual(order.listPriceVnd, 440_000)
        XCTAssertEqual(order.promotionDiscountVnd, 40_000)
        XCTAssertEqual(order.voucherDiscountVnd, 40_000)
        XCTAssertEqual(order.amountDueVnd, 360_000)
        XCTAssertEqual(order.attemptsGranted, 11)
        XCTAssertEqual(order.lines?.count, 3)
        XCTAssertEqual(order.items.count, 3)
        XCTAssertEqual(
            OrderBenefits.parse(from: order.benefits.additionalProperties),
            OrderBenefits(aiExplanation: true, strengthWeakness: true, note: nil)
        )

        let view = OrderDetailView(
            viewModel: vm,
            locale: .vi,
            supportContact: .empty,
            onGoMyExams: {},
            onOpenOrder: { _ in },
            onBackToOrders: {},
            onSwitchAccount: {}
        )
        let (window, _) = QuestionViewTestHelper.host(view, size: CGSize(width: 390, height: 2400), sizeClass: .compact)
        defer { window.isHidden = true }

        let sink = try XCTUnwrap(QuestionViewTestHelper.sink(for: window))
        XCTAssertNotNil(sink.nodes["orderDetail.field.product"])
        XCTAssertNotNil(sink.nodes["orderDetail.field.amountDue"])
        XCTAssertNotNil(sink.nodes["orderDetail.benefits.ai"])
        XCTAssertNil(sink.nodes["orderDetail.benefits.note"])

        let tree = OrderDetailTreeInspector.inspect(view)
        XCTAssertEqual(tree.rowValue(identifier: "orderDetail.field.product"), "Đề A +2 · EXAM-A-01")
        XCTAssertEqual(tree.rowValue(label: "Giá gốc"), "440.000 đ")
        XCTAssertEqual(tree.rowValue(label: "Khuyến mãi tự động"), "-40.000 đ")
        XCTAssertEqual(tree.rowValue(label: "Mã giảm giá"), "CART40K · -40.000 đ")
        XCTAssertEqual(tree.rowValue(identifier: "orderDetail.field.amountDue"), "360.000 đ")
        XCTAssertEqual(tree.rowValue(label: "Số lượt được cấp"), "11 lượt")
        XCTAssertEqual(tree.rowValue(identifier: "orderDetail.benefits.ai"), "Có")
        XCTAssertEqual(tree.rowValue(identifier: "orderDetail.benefits.strengths"), "Có")
        XCTAssertTrue(tree.tokens.contains("Bài thi trong đơn (3)"), "Expected items title in \(tree.tokens)")
        XCTAssertTrue(tree.tokens.contains("Đề A (EXAM-A-01)"))
        XCTAssertTrue(tree.tokens.contains("Đề B (EXAM-B-02)"))
        XCTAssertTrue(tree.tokens.contains("Đề C (EXAM-C-03)"))
        XCTAssertFalse(tree.tokens.contains("Quyền lợi khác nhau theo sản phẩm, xem chi tiết trên web"))
    }

    func testMultiLineMixedBenefitsOrderRendersOverallNoNoteAndPerItemBenefits() async throws {
        let code = "DH261212000002"
        let harness = try PaymentTestFactory.makeHarness { transport in
            try transport.registerFixture(
                method: .get,
                path: "/api/v1/me/orders/\(code)",
                statusCode: 200,
                relativeFixturePath: "api/orders-detail-200-multi-line-mixed.json"
            )
        }
        defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

        let vm = OrderDetailViewModel(orderCode: code, gateway: harness.gateway)
        await vm.load(isRefresh: false)
        let order = try XCTUnwrap(vm.loadedOrder)

        XCTAssertEqual(order.productName, "Đề A +2")
        XCTAssertEqual(order.listPriceVnd, 378_000)
        XCTAssertEqual(order.amountDueVnd, 378_000)
        XCTAssertEqual(order.attemptsGranted, 14)
        XCTAssertEqual(order.lines?.count, 3)
        XCTAssertEqual(order.items.count, 4)

        let expectedNote = "Quyền lợi khác nhau theo sản phẩm, xem chi tiết trên web"
        XCTAssertEqual(
            OrderBenefits.parse(from: order.benefits.additionalProperties),
            OrderBenefits(aiExplanation: false, strengthWeakness: false, note: expectedNote)
        )
        let examAItems = order.items.filter { $0.examCode == "EXAM-A-01" }
        XCTAssertEqual(examAItems.count, 2)
        XCTAssertEqual(examAItems[0].examName, "Đề A")
        XCTAssertEqual(examAItems[0].attemptsGranted, 6)
        XCTAssertEqual(
            OrderBenefits.parse(from: examAItems[0].benefits.additionalProperties),
            OrderBenefits(aiExplanation: true, strengthWeakness: true, note: nil)
        )
        XCTAssertEqual(examAItems[1].examName, "Đề A")
        XCTAssertEqual(examAItems[1].attemptsGranted, 2)
        XCTAssertEqual(
            OrderBenefits.parse(from: examAItems[1].benefits.additionalProperties),
            OrderBenefits(aiExplanation: false, strengthWeakness: false, note: nil)
        )

        let view = OrderDetailView(
            viewModel: vm,
            locale: .vi,
            supportContact: .empty,
            onGoMyExams: {},
            onOpenOrder: { _ in },
            onBackToOrders: {},
            onSwitchAccount: {}
        )
        let (window, _) = QuestionViewTestHelper.host(view, size: CGSize(width: 390, height: 2800), sizeClass: .compact)
        defer { window.isHidden = true }

        let sink = try XCTUnwrap(QuestionViewTestHelper.sink(for: window))
        XCTAssertEqual(sink.nodes["orderDetail.benefits.note"]?.label, expectedNote)

        let tree = OrderDetailTreeInspector.inspect(view)
        XCTAssertEqual(tree.rowValue(identifier: "orderDetail.field.product"), "Đề A +2 · EXAM-A-01")
        XCTAssertEqual(tree.rowValue(label: "Giá gốc"), "378.000 đ")
        XCTAssertEqual(tree.rowValue(identifier: "orderDetail.field.amountDue"), "378.000 đ")
        XCTAssertEqual(tree.rowValue(label: "Số lượt được cấp"), "14 lượt")
        XCTAssertEqual(tree.rowValue(identifier: "orderDetail.benefits.ai"), "Không")
        XCTAssertEqual(tree.rowValue(identifier: "orderDetail.benefits.strengths"), "Không")
        XCTAssertTrue(tree.tokens.contains(expectedNote))
        XCTAssertTrue(tree.tokens.contains("Bài thi trong đơn (4)"))

        let examAAiRows = tree.rows.filter { $0.identifier == "orderDetail.item.EXAM-A-01.benefits.ai" }
        XCTAssertEqual(examAAiRows.map(\.value), ["Có", "Không"])
        let examAStrengthRows = tree.rows.filter { $0.identifier == "orderDetail.item.EXAM-A-01.benefits.strengths" }
        XCTAssertEqual(examAStrengthRows.map(\.value), ["Có", "Không"])

        let examATitleIndices = tree.tokens.indices.filter { tree.tokens[$0] == "Đề A (EXAM-A-01)" }
        XCTAssertEqual(examATitleIndices.count, 2, "Expected 2 rendered Đề A items in \(tree.tokens)")
        guard examATitleIndices.count == 2 else { return }

        let firstIdx = examATitleIndices[0]
        let secondIdx = examATitleIndices[1]
        let thirdIdx = try XCTUnwrap(tree.tokens.firstIndex(of: "Đề Văn B (EXAM-V-02)"))
        let firstItemSlice = Array(tree.tokens[firstIdx..<secondIdx])
        let secondItemSlice = Array(tree.tokens[secondIdx..<thirdIdx])

        XCTAssertTrue(firstItemSlice.contains("6 lượt · v1"), "First Đề A slice: \(firstItemSlice)")
        XCTAssertTrue(firstItemSlice.contains("Có"), "First Đề A must show AI benefit Yes: \(firstItemSlice)")
        XCTAssertFalse(firstItemSlice.contains("Không"), "First Đề A has both benefits Yes: \(firstItemSlice)")

        XCTAssertTrue(secondItemSlice.contains("2 lượt · v1"), "Second Đề A slice: \(secondItemSlice)")
        XCTAssertTrue(secondItemSlice.contains("Không"), "Second Đề A must show AI benefit No: \(secondItemSlice)")
        XCTAssertFalse(secondItemSlice.contains("Có"), "Second Đề A has no AI benefit: \(secondItemSlice)")
    }

    func testLegacySingleLineOrderFixturesRemainBackwardCompatible() async throws {
        let cases: [(String, Components.Schemas.OrderDetail.statePayload)] = [
            ("api/orders-detail-200-fulfilled.json", .FULFILLED),
            ("api/orders-detail-200-pending-payment.json", .PENDING_PAYMENT),
            ("api/orders-detail-200-free-voucher.json", .FULFILLED),
            ("api/orders-detail-200-paid.json", .PAID)
        ]
        for (fixture, expectedState) in cases {
            let harness = try PaymentTestFactory.makeHarness { transport in
                try transport.registerFixture(
                    method: .get,
                    path: "/api/v1/me/orders/DH261126000001",
                    statusCode: 200,
                    relativeFixturePath: fixture
                )
            }
            defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

            let vm = OrderDetailViewModel(orderCode: "DH261126000001", gateway: harness.gateway)
            await vm.load(isRefresh: false)
            let order = try XCTUnwrap(vm.loadedOrder, fixture)
            XCTAssertEqual(order.state, expectedState, fixture)
            XCTAssertEqual(order.productName, "Exam DEMO", fixture)
            XCTAssertEqual(order.attemptsGranted, 3, fixture)
            XCTAssertEqual(order.items.count, 1, fixture)
            XCTAssertEqual(order.lines?.count, 1, fixture)
            XCTAssertTrue(OrderBenefits.parse(from: order.benefits.additionalProperties).aiExplanation, fixture)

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
            XCTAssertGreaterThan(controller.view.bounds.width, 0, fixture)

            let tree = OrderDetailTreeInspector.inspect(view)
            XCTAssertEqual(tree.rowValue(identifier: "orderDetail.field.product"), "Exam DEMO · EXAM-DEMO-04", fixture)
            XCTAssertEqual(tree.rowValue(label: "Số lượt được cấp"), "3 lượt", fixture)
            XCTAssertEqual(tree.rowValue(identifier: "orderDetail.benefits.ai"), "Có", fixture)
            XCTAssertFalse(tree.tokens.contains(where: { $0.hasPrefix("Bài thi trong đơn") }), fixture)
        }
    }
}

private protocol OrderDetailInspectableContainer {
    @MainActor func inspectableChildren() -> [Any]
}

extension RefreshableContainer: OrderDetailInspectableContainer {
    @MainActor func inspectableChildren() -> [Any] { [content()] }
}

extension PaymentCard: OrderDetailInspectableContainer {
    @MainActor func inspectableChildren() -> [Any] { [content()] }
}

extension PaymentBanner: OrderDetailInspectableContainer {
    @MainActor func inspectableChildren() -> [Any] { [actions()] }
}

extension ModifiedContent: OrderDetailInspectableContainer {
    @MainActor func inspectableChildren() -> [Any] { [content] }
}

extension TupleView: OrderDetailInspectableContainer {
    @MainActor func inspectableChildren() -> [Any] {
        Mirror(reflecting: value).children.map(\.value)
    }
}

extension ForEach: OrderDetailInspectableContainer where Content: View {
    @MainActor func inspectableChildren() -> [Any] {
        data.map { content($0) }
    }
}

private struct InspectedKeyValueRow: Equatable {
    let identifier: String?
    let label: String
    let value: String
}

private struct OrderDetailTreeSnapshot {
    var tokens: [String] = []
    var rows: [InspectedKeyValueRow] = []

    func rowValue(identifier: String) -> String? {
        rows.first(where: { $0.identifier == identifier })?.value
    }

    func rowValue(label: String) -> String? {
        rows.first(where: { $0.label == label })?.value
    }
}

@MainActor
private enum OrderDetailTreeInspector {
    static func inspect(_ view: OrderDetailView) -> OrderDetailTreeSnapshot {
        var snapshot = OrderDetailTreeSnapshot()
        walk(view.body, into: &snapshot, depth: 0)
        return snapshot
    }

    private static func walk(_ value: Any, into snapshot: inout OrderDetailTreeSnapshot, depth: Int) {
        guard depth < 120 else { return }

        if let row = value as? PaymentKeyValueRow {
            snapshot.rows.append(
                InspectedKeyValueRow(identifier: row.identifier, label: row.label, value: row.value)
            )
            snapshot.tokens.append(row.label)
            snapshot.tokens.append(row.value)
            return
        }
        if let chip = value as? PaymentStatusChip {
            snapshot.tokens.append(chip.text)
            return
        }
        if let button = value as? PaymentPrimaryButton {
            snapshot.tokens.append(button.title)
            return
        }
        if let button = value as? PaymentSecondaryButton {
            snapshot.tokens.append(button.title)
            return
        }
        if let button = value as? PaymentDestructiveButton {
            snapshot.tokens.append(button.title)
            return
        }
        if let text = value as? Text {
            snapshot.tokens.append(contentsOf: extractTextStrings(from: text, depth: 0))
            return
        }
        if let container = value as? OrderDetailInspectableContainer {
            for child in container.inspectableChildren() {
                walk(child, into: &snapshot, depth: depth + 1)
            }
            return
        }
        if value is String || value is Int || value is Int64 || value is Double || value is CGFloat
            || value is Bool || value is Color || value is Font
        {
            return
        }

        let mirror = Mirror(reflecting: value)
        if mirror.displayStyle == .class {
            return
        }
        for child in mirror.children {
            if child.label == "modifier" || child.label == "root" {
                continue
            }
            walk(child.value, into: &snapshot, depth: depth + 1)
        }
    }

    private static func extractTextStrings(from value: Any, depth: Int) -> [String] {
        guard depth < 8 else { return [] }
        if let string = value as? String {
            return string.isEmpty ? [] : [string]
        }
        let mirror = Mirror(reflecting: value)
        var out: [String] = []
        for child in mirror.children {
            if depth == 0, child.label == "modifiers" {
                continue
            }
            out.append(contentsOf: extractTextStrings(from: child.value, depth: depth + 1))
        }
        return out
    }
}
