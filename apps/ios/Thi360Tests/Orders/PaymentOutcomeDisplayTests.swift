import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class PaymentOutcomeDisplayTests: XCTestCase {
    func testMultiAttemptAndDuplicatePaymentRenderedFaithfully() async throws {
        let multiAttemptData = try PaymentFixtureHelper.mutatingFixture("orders-detail-200-duplicate-payment.json") { obj in
            if var payments = obj["payments"] as? [[String: Any]], payments.count >= 2 {
                payments[0]["state"] = "CREATED"
                payments[0]["duplicate"] = false
                obj["payments"] = payments
            }
        }
        do {
            let harness = try PaymentTestFactory.makeHarness { transport in
                transport.registerJSON(method: .get, path: "/api/v1/me/orders/DH261126000001", statusCode: 200, data: multiAttemptData)
            }
            defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

            let vm = OrderDetailViewModel(
                orderCode: "DH261126000001",
                gateway: harness.gateway
            )
            await vm.load(isRefresh: false)
            XCTAssertEqual(vm.loadedOrder?.state, .FULFILLED)
            XCTAssertEqual(vm.loadedOrder?.payments.count, 2)
        }

        do {
            let harness = try PaymentTestFactory.makeHarness { transport in
                try transport.registerFixture(
                    method: .get,
                    path: "/api/v1/me/orders/DH261126000001",
                    statusCode: 200,
                    relativeFixturePath: "api/orders-detail-200-duplicate-payment.json"
                )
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
            let sortedPayments = (vm.loadedOrder?.payments ?? []).sorted { $0.attemptSeq < $1.attemptSeq }
            XCTAssertEqual(sortedPayments.count, 2)
            XCTAssertEqual(sortedPayments[0].duplicate, false)
            XCTAssertEqual(sortedPayments[1].duplicate, true)
            XCTAssertEqual(PaymentStrings.text("orders.detail.payments.duplicate", locale: .vi), "Thu trùng")
        }
    }

    func testClosedOrderReclaimedToFulfilledUpdatesDetailOnReload() async throws {
        let harness = try PaymentTestFactory.makeHarness { transport in
            transport.enqueue(method: .get, path: "/api/v1/me/orders/DH261126000001", handlers: [
                { _ in
                    let data = try ContractFixtureLoader.loadApiFixture("orders-detail-200-expired.json")
                    return ContractFakeTransport.jsonResponse(statusCode: 200, data: data)
                },
                { _ in
                    let data = try ContractFixtureLoader.loadApiFixture("orders-detail-200-fulfilled.json")
                    return ContractFakeTransport.jsonResponse(statusCode: 200, data: data)
                }
            ])
        }
        defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

        let detailVM = OrderDetailViewModel(
            orderCode: "DH261126000001",
            gateway: harness.gateway
        )
        await detailVM.load(isRefresh: false)
        XCTAssertEqual(detailVM.loadedOrder?.state, .EXPIRED)
        await detailVM.reload()
        XCTAssertEqual(detailVM.loadedOrder?.state, .FULFILLED)
    }

    func testLegacyOrderWithPracticeRendersOutcomeAndTwoBenefitsWithoutError() async throws {
        let legacyData = try PaymentFixtureHelper.mutatingFixture("orders-detail-200-fulfilled.json") { obj in
            obj["benefits"] = [
                "aiExplanation": true,
                "strengthWeakness": false,
                "practice": true,
                "note": "Ghi chú đơn cũ"
            ]
        }
        let harness = try PaymentTestFactory.makeHarness { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/orders/DH261126000001", statusCode: 200, data: legacyData)
        }
        defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

        let detailVM = OrderDetailViewModel(
            orderCode: "DH261126000001",
            gateway: harness.gateway
        )
        await detailVM.load(isRefresh: false)
        let order = try XCTUnwrap(detailVM.loadedOrder)
        XCTAssertEqual(order.state, .FULFILLED)
        XCTAssertEqual(
            OrderBenefits.parse(from: order.benefits.additionalProperties),
            OrderBenefits(aiExplanation: true, strengthWeakness: false, note: "Ghi chú đơn cũ")
        )

        let view = OrderDetailView(
            viewModel: detailVM,
            locale: .vi,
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
        XCTAssertEqual(sink.nodes["orderDetail.benefits.ai"]?.label, "Giải thích bằng AI")
        XCTAssertEqual(sink.nodes["orderDetail.benefits.strengths"]?.label, "Đánh giá điểm mạnh, điểm yếu")
        XCTAssertEqual(sink.nodes["orderDetail.benefits.note"]?.label, "Ghi chú đơn cũ")
        XCTAssertFalse(allText.contains("Ôn luyện bổ sung"))
        XCTAssertFalse(allText.contains("Xem kết quả"))
    }
}
