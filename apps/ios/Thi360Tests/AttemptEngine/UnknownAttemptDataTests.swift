import Foundation
import XCTest
@testable import Thi360

final class UnknownAttemptDataTests: XCTestCase {
    func testUnknownAttemptStateCopyMatchesSpec() {
        XCTAssertEqual(UnknownDataStrings.attemptStateReload(locale: .vi), "Tải lại")
        XCTAssertEqual(UnknownDataStrings.attemptStateReload(locale: .en), "Reload")
    }
}
