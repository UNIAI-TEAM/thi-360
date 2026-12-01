import Foundation
import XCTest

final class PendingOrderUITests: XCTestCase {
    private var server: ContractFixtureHTTPServer?

    override func setUpWithError() throws {
        continueAfterFailure = false
        let mockServer = try ContractFixtureHTTPServer()
        try mockServer.registerStandardAuthFixtures()
        try mockServer.registerFixture(method: "GET", path: "/api/v1/me/exams", relativePath: "api/my-exams-list-200.json")
        try mockServer.registerFixture(method: "GET", path: "/api/v1/me/orders", relativePath: "api/orders-list-200.json")
        try mockServer.start()
        self.server = mockServer
    }

    override func tearDownWithError() throws {
        server?.stop()
        server = nil
    }

    func testPendingOrderRowShowsStateAndCancelWithoutHoldLineOrPayment() throws {
        let app = try launch(route: "orders", locale: "vi")

        let cancelButton = app.buttons["orders.row.DH261126000001.cancelButton"].firstMatch
        XCTAssertTrue(cancelButton.waitForExistence(timeout: 12), "Pending order must offer cancel")
        XCTAssertEqual(cancelButton.label, "Hủy đơn")
        XCTAssertTrue(
            elements(containing: "Chờ thanh toán", in: app).firstMatch.waitForExistence(timeout: 5),
            "Pending order must show its state"
        )

        // The row texts sit inside a Button, so the hold line can surface in the button's combined label.
        XCTAssertFalse(elements(containing: "Giữ giá tới", in: app).firstMatch.exists, "Orders must not show the hold line")
        XCTAssertFalse(app.buttons["orders.row.DH261126000001.payButton"].exists)
        let paymentButtonLabels = app.buttons.allElementsBoundByIndex
            .map { $0.label }
            .filter { label in
                label.replacingOccurrences(of: "Chờ thanh toán", with: "")
                    .localizedCaseInsensitiveContains("thanh toán")
            }
        XCTAssertEqual(paymentButtonLabels, [], "Orders must not offer any payment button")
    }

    func testPendingOrderDetailHasNoHoldLineInVietnamese() throws {
        try verifyDetailHasNoHoldLine(locale: "vi", createdAtLabel: "Tạo lúc", holdLabel: "Giữ giá tới")
    }

    func testPendingOrderDetailHasNoHoldLineInEnglish() throws {
        try verifyDetailHasNoHoldLine(locale: "en", createdAtLabel: "Created at", holdLabel: "Price held until")
    }

    func testFulfilledOrderDetailHasNoHoldLine() throws {
        try verifyDetailHasNoHoldLine(variant: "fulfilled", state: "FULFILLED")
    }

    func testPaidOrderDetailHasNoHoldLine() throws {
        try verifyDetailHasNoHoldLine(variant: "paid", state: "PAID")
    }

    func testCancelledOrderDetailHasNoHoldLine() throws {
        try verifyDetailHasNoHoldLine(variant: "cancelled", state: "CANCELLED")
    }

    func testExpiredOrderDetailHasNoHoldLine() throws {
        try verifyDetailHasNoHoldLine(variant: "expired", state: "EXPIRED")
    }

    func testRefundedOrderDetailHasNoHoldLine() throws {
        try verifyDetailHasNoHoldLine(variant: "refunded", state: "REFUNDED")
    }

    func testReplacedOrderDetailHasNoHoldLine() throws {
        try verifyDetailHasNoHoldLine(variant: "replaced", state: "REPLACED")
    }

    private func verifyDetailHasNoHoldLine(
        variant: String = "pending-payment",
        state: String = "PENDING_PAYMENT",
        locale: String = "vi",
        createdAtLabel: String = "Tạo lúc",
        holdLabel: String = "Giữ giá tới"
    ) throws {
        let detailFixture = "api/orders-detail-200-\(variant).json"
        let order = try XCTUnwrap(
            JSONSerialization.jsonObject(with: ContractFixtureHTTPServer.loadFixture(detailFixture)) as? [String: Any]
        )
        XCTAssertEqual(order["state"] as? String, state)
        XCTAssertNotNil(order["expiresAt"] as? String, "The fixture must carry expiresAt")
        try XCTUnwrap(server).registerFixture(
            method: "GET",
            path: "/api/v1/me/orders/DH261126000001",
            relativePath: detailFixture
        )

        let app = try launch(route: "order/DH261126000001", locale: locale)

        XCTAssertTrue(
            elements(containing: createdAtLabel, in: app).firstMatch.waitForExistence(timeout: 12),
            "\(state) order detail must keep '\(createdAtLabel)'"
        )
        XCTAssertFalse(
            elements(containing: holdLabel, in: app).firstMatch.exists,
            "\(state) order detail must not show '\(holdLabel)'"
        )
    }

    private func launch(route: String, locale: String) throws -> XCUIApplication {
        let server = try XCTUnwrap(server)
        let app = XCUIApplication()
        app.launchArguments = [
            "-uitest-defaults-suite", "vn.unicom.thi360.uitest.orders.pending.\(UUID().uuidString)",
            "-uitest-reset-preferences",
            "-uitest-authenticated",
            "-uitest-locale", locale,
            "-uitest-destination", "account",
            "-uitest-route", route,
            "-uitest-api-base-url", "http://127.0.0.1:\(server.port)"
        ]
        app.launch()
        return app
    }

    private func elements(containing text: String, in app: XCUIApplication) -> XCUIElementQuery {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text))
    }
}
