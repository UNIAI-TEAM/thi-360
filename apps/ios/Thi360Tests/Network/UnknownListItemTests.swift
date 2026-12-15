import Foundation
import XCTest
@testable import Thi360

final class UnknownListItemTests: XCTestCase {
    func testUnknownDataStringsMatchSpecCopyInVietnameseAndEnglish() {
        XCTAssertEqual(UnknownDataStrings.updateToView(locale: .vi), "Cập nhật app để xem")
        XCTAssertEqual(UnknownDataStrings.updateToView(locale: .en), "Update the app to view")

        XCTAssertEqual(
            UnknownDataStrings.notificationBody(locale: .vi),
            "Bạn có thông báo mới. Cập nhật app để xem."
        )
        XCTAssertEqual(
            UnknownDataStrings.notificationBody(locale: .en),
            "You have a new notification. Update the app to view it."
        )

        XCTAssertEqual(
            UnknownDataStrings.questionMessage(locale: .vi),
            "Bạn cần cập nhật app để xem câu này. Bạn cũng có thể làm câu này trên web nhé."
        )
        XCTAssertEqual(
            UnknownDataStrings.questionMessage(locale: .en),
            "Update the app to see this question. You can also answer it on the web."
        )

        XCTAssertEqual(UnknownDataStrings.attemptStateReload(locale: .vi), "Tải lại")
        XCTAssertEqual(UnknownDataStrings.attemptStateReload(locale: .en), "Reload")
    }
}
