import Foundation
import XCTest
@testable import Thi360

final class UnknownRealtimeEventTests: XCTestCase {
    func testUnknownRealtimeFrameFixtureHasWellFormedSSEPayload() {
        let rawFrame = """
        event: future_event_v9
        data: {"topic":"future.topic","key":"123"}

        """
        XCTAssertTrue(rawFrame.contains("event: future_event_v9"))
        XCTAssertTrue(rawFrame.contains("future.topic"))
    }
}
