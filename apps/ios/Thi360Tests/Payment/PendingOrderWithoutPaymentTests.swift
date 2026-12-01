import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class PendingOrderWithoutPaymentTests: XCTestCase {
    private func identifiersAndStrings<V: View>(of view: V, height: CGFloat = 1400) -> (ids: [String], strings: [String]) {
        let (window, controller) = CatalogViewInspector.host(
            view
                .environment(\.brandPalette, .defaultLight)
                .environment(\.statusPalette, .light),
            size: CGSize(width: 390, height: height),
            settleSeconds: 0.12
        )
        defer { window.isHidden = true }
        let nodes = CatalogViewInspector.collectNodes(in: controller.view, window: window)
        return (nodes.map(\.identifier), CatalogViewInspector.allStrings(in: controller.view, window: window))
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

        let rendered = identifiersAndStrings(
            of: OrdersView(
                viewModel: vm,
                locale: .vi,
                onOpenOrderDetail: { _ in },
                onGoMyExams: {},
                detailPane: { _ in EmptyView() }
            )
        )

        XCTAssertTrue(rendered.ids.contains("orders.row.\(order.code).cancelButton"))
        XCTAssertFalse(rendered.ids.contains("orders.row.\(order.code).payButton"))
        XCTAssertTrue(rendered.strings.contains("Chờ thanh toán"))
        XCTAssertFalse(rendered.strings.contains { $0.hasPrefix("Giữ giá tới") })
        XCTAssertFalse(rendered.strings.contains("Tiếp tục thanh toán"))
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

        let rendered = identifiersAndStrings(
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

        XCTAssertTrue(rendered.ids.contains("orderDetail.cancelButton"))
        XCTAssertFalse(rendered.ids.contains("orderDetail.payButton"))
        XCTAssertFalse(rendered.strings.contains("Tiếp tục thanh toán"))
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

        let rendered = identifiersAndStrings(
            of: OrdersView(
                viewModel: vm,
                locale: .vi,
                onOpenOrderDetail: { _ in },
                onGoMyExams: {},
                detailPane: { _ in EmptyView() }
            )
        )

        XCTAssertTrue(rendered.strings.contains("Bạn chưa có đơn nào"))
        XCTAssertTrue(rendered.strings.contains("Các đơn hàng của tài khoản sẽ hiện ở đây."))
        XCTAssertFalse(rendered.ids.contains("orders.exploreExamsButton"))
        XCTAssertEqual(
            PaymentStrings.text("orders.emptyDescription", locale: .en),
            "Your account's orders will appear here."
        )
    }
}
