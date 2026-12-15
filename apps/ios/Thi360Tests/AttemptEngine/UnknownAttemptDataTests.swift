import Foundation
import XCTest
@testable import Thi360

final class UnknownAttemptDataTests: XCTestCase {
    func testAttemptWireEnumsDecodeUnknownWithoutThrowingAndRejectEncoding() throws {
        let decoder = JSONDecoder()
        let encoder = JSONEncoder()
        let unknown = Data(#""FUTURE_ATTEMPT_VALUE""#.utf8)

        let attemptState = try decoder.decode(WireEnum.AttemptStateResponseState.self, from: unknown)
        XCTAssertEqual(attemptState, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(attemptState))

        let partState = try decoder.decode(WireEnum.AttemptPartStateViewState.self, from: unknown)
        XCTAssertEqual(partState, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(partState))

        let questionType = try decoder.decode(WireEnum.AttemptItemViewQuestionType.self, from: unknown)
        XCTAssertEqual(questionType, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(questionType))

        let heartbeatState = try decoder.decode(WireEnum.HeartbeatResponseState.self, from: unknown)
        XCTAssertEqual(heartbeatState, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(heartbeatState))

        let finalStatus = try decoder.decode(WireEnum.FinalAnswerResultStatus.self, from: unknown)
        XCTAssertEqual(finalStatus, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(finalStatus))
    }
}
