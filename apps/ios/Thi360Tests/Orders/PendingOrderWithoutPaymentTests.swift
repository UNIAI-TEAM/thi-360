import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class PendingOrderWithoutPaymentTests: XCTestCase {
    private func renderedNodes<V: View>(of view: V, height: CGFloat = 1400) -> [String: QuestionInspectedNode] {
        let inspector = QuestionInspectionSink()
        let (window, _) = HostedViewInspector.host(
            view
                .environment(\.brandPalette, .defaultLight)
                .environment(\.statusPalette, .light)
                .environment(\.questionInspector, inspector),
            size: CGSize(width: 390, height: height),
            settleSeconds: 0.12
        )
        let nodes = inspector.nodes
        window.isHidden = true
        return nodes
    }

    func testPendingOrderRowShowsOnlyCancelWithoutHoldLine() async throws {
        let harness = try PaymentTestFactory.makeHarness { transport in
            try transport.registerFixture(
                method: .get,
                path: "/api/v1/me/orders",
                statusCode: 200,
                relativeFixturePath: "api/orders-list-200.json"
            )
        }
        defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

        let vm = OrdersViewModel(gateway: harness.gateway, clock: harness.clock, usernameProvider: { "student.demo" })
        await vm.loadFirstPage(isRefresh: false)
        guard case let .loaded(items, _) = vm.state, let order = items.first else {
            return XCTFail("Expected loaded orders")
        }
        XCTAssertEqual(order.state, .PENDING_PAYMENT)

        let nodes = renderedNodes(
            of: OrdersView(
                viewModel: vm,
                locale: .vi,
                onOpenOrderDetail: { _ in },
                onGoMyExams: {},
                detailPane: { _ in EmptyView() }
            )
        )

        XCTAssertEqual(nodes["orders.row.\(order.code).state"]?.label, "Chờ thanh toán")
        XCTAssertEqual(nodes["orders.row.\(order.code).cancelButton"]?.label, "Hủy đơn")
        XCTAssertNil(nodes["orders.row.\(order.code).payButton"])
        XCTAssertFalse(nodes.values.contains { $0.label == "Tiếp tục thanh toán" })

        let ordersViewSource = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("Thi360/Features/Orders/UI/OrdersView.swift"),
            encoding: .utf8
        )
        XCTAssertFalse(ordersViewSource.contains("expiresAt"), "Order rows must not render the hold-until line")
    }

    func testPendingOrderDetailShowsOnlyCancel() async throws {
        let harness = try PaymentTestFactory.makeHarness { transport in
            try transport.registerFixture(
                method: .get,
                path: "/api/v1/me/orders/DH261126000001",
                statusCode: 200,
                relativeFixturePath: "api/orders-detail-200-pending-payment.json"
            )
        }
        defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

        let vm = OrderDetailViewModel(orderCode: "DH261126000001", gateway: harness.gateway, clock: harness.clock)
        await vm.load(isRefresh: false)
        XCTAssertEqual(vm.loadedOrder?.state, .PENDING_PAYMENT)

        let nodes = renderedNodes(
            of: OrderDetailView(
                viewModel: vm,
                locale: .vi,
                supportContact: .empty,
                onGoMyExams: {},
                onOpenOrder: { _ in },
                onBackToOrders: {},
                onSwitchAccount: {}
            ),
            height: 1800
        )

        XCTAssertEqual(nodes["orderDetail.cancelButton"]?.label, "Hủy đơn")
        XCTAssertNil(nodes["orderDetail.payButton"])
        XCTAssertFalse(nodes.values.contains { $0.label == "Tiếp tục thanh toán" })
    }

    func testEmptyOrdersHasNewDescriptionAndNoButton() async throws {
        let harness = try PaymentTestFactory.makeHarness { transport in
            try transport.registerFixture(
                method: .get,
                path: "/api/v1/me/orders",
                statusCode: 200,
                relativeFixturePath: "api/orders-list-200-empty.json"
            )
        }
        defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

        let vm = OrdersViewModel(gateway: harness.gateway, clock: harness.clock)
        await vm.loadFirstPage(isRefresh: false)
        XCTAssertEqual(vm.state, .empty)

        let nodes = renderedNodes(
            of: OrdersView(
                viewModel: vm,
                locale: .vi,
                onOpenOrderDetail: { _ in },
                onGoMyExams: {},
                detailPane: { _ in EmptyView() }
            )
        )

        XCTAssertEqual(nodes["orders.empty.title"]?.label, "Bạn chưa có đơn nào")
        XCTAssertEqual(nodes["orders.empty.description"]?.label, "Các đơn hàng của tài khoản sẽ hiện ở đây.")
        XCTAssertNil(nodes["orders.exploreExamsButton"])
        XCTAssertEqual(
            PaymentStrings.text("orders.emptyDescription", locale: .en),
            "Your account's orders will appear here."
        )
    }
}
