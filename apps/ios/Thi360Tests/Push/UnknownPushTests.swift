import Foundation
import XCTest
@testable import Thi360

final class UnknownPushTests: XCTestCase {
    func testPendingNotificationTapPreservesIdAndIgnoresUnknownKeys() {
        let withId = PendingNotificationTap(userInfo: [
            "notificationId": "notif-future-1",
            "kind": "FUTURE_PUSH_TYPE",
            "extra": ["nested": true]
        ])
        XCTAssertEqual(withId?.notificationId, "notif-future-1")

        let withoutId = PendingNotificationTap(userInfo: [
            "kind": "FUTURE_PUSH_TYPE"
        ])
        XCTAssertNil(withoutId)
    }
}
