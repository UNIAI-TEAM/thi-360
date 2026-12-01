import XCTest
@testable import Thi360

final class OrderActionErrorMapperTests: XCTestCase {
    func testCancelErrorMappingTable() {
        XCTAssertEqual(OrderActionErrorMapper.map(statusCode: 429, apiCode: nil), .rateLimited)
        XCTAssertEqual(OrderActionErrorMapper.map(statusCode: 400, apiCode: "RATE_LIMITED"), .rateLimited)
        XCTAssertEqual(OrderActionErrorMapper.map(statusCode: 404, apiCode: "ORDER_NOT_FOUND"), .orderNotFound)
        XCTAssertEqual(OrderActionErrorMapper.map(statusCode: 404, apiCode: nil), .orderNotFound)
        XCTAssertEqual(OrderActionErrorMapper.map(statusCode: 409, apiCode: "ORDER_NOT_PENDING"), .orderNotPending)
        XCTAssertEqual(OrderActionErrorMapper.map(statusCode: 409, apiCode: "ORDER_EXPIRED"), .generic)
        XCTAssertEqual(OrderActionErrorMapper.map(statusCode: 410, apiCode: "PRODUCT_DISCONTINUED"), .generic)
        XCTAssertEqual(OrderActionErrorMapper.map(statusCode: 422, apiCode: "PAYMENT_ATTEMPTS_EXCEEDED"), .generic)
        XCTAssertEqual(OrderActionErrorMapper.map(statusCode: 500, apiCode: "INTERNAL_ERROR"), .generic)
        XCTAssertEqual(OrderActionErrorMapper.map(statusCode: 503, apiCode: nil), .generic)
        XCTAssertEqual(OrderActionErrorMapper.map(.network(.notConnectedToInternet)), .generic)
    }

    func testOnlyCancelErrorKeysRemainAndGenericNoLongerMentionsNewOrder() {
        XCTAssertEqual(
            Set(OrderActionErrorKey.allCases.map(\.messageKey)),
            ["orders.errors.ORDER_NOT_FOUND", "orders.errors.ORDER_NOT_PENDING", "orders.errors.RATE_LIMITED", "orders.errors.generic"]
        )
        XCTAssertEqual(
            PaymentStrings.text("orders.errors.generic", locale: .vi),
            "Không thực hiện được thao tác. Vui lòng thử lại."
        )
        XCTAssertEqual(
            PaymentStrings.text("orders.errors.generic", locale: .en),
            "Unable to complete the action. Please try again."
        )
    }
}
