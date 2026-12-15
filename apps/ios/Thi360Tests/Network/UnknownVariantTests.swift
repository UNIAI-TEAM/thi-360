import Foundation
import XCTest
@testable import Thi360

final class UnknownVariantTests: XCTestCase {
    func testContractDeclaresFourDiscriminatedSchemasExpectedByV5() throws {
        let contractURL = ContractFixtureLoader.contractsMobileURL
            .appendingPathComponent("openapi-mobile.json")
        let data = try Data(contentsOf: contractURL)
        let root = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        let components = try XCTUnwrap(root["components"] as? [String: Any])
        let schemas = try XCTUnwrap(components["schemas"] as? [String: [String: Any]])

        let expected: [(name: String, discriminator: String)] = [
            ("AiBlockStateDto", "kind"),
            ("StudentNotificationView", "kind"),
            ("AnswerValue", "type"),
            ("AttemptQuestionBody", "type")
        ]

        for entry in expected {
            let schema = try XCTUnwrap(schemas[entry.name], "Missing schema \(entry.name)")
            let discriminator = try XCTUnwrap(schema["discriminator"] as? [String: Any], "Missing discriminator on \(entry.name)")
            XCTAssertEqual(discriminator["propertyName"] as? String, entry.discriminator, entry.name)
        }
    }

    func testNotificationPageDecodesUnknownKindAlongsideKnownItems() throws {
        let json = """
        {
          "items": [
            {
              "id": "notif-known-1",
              "kind": "ANNOUNCEMENT",
              "title": "Thông báo lịch thi",
              "body": "Nội dung thông báo",
              "createdAt": "2026-12-15T09:00:00Z",
              "readAt": null
            },
            {
              "id": "notif-future-2",
              "kind": "FUTURE_NOTIFICATION_KIND",
              "createdAt": "2026-12-15T09:05:00Z",
              "readAt": null,
              "extraFutureField": { "nested": 42 }
            }
          ],
          "page": 0,
          "size": 20,
          "totalItems": 2,
          "totalPages": 1
        }
        """

        let page = try NotificationPage.decode(from: Data(json.utf8))
        XCTAssertEqual(page.items.count, 2)
        XCTAssertEqual(page.items[0].id, "notif-known-1")
        XCTAssertEqual(page.items[1].id, "notif-future-2")
        XCTAssertTrue(page.items[1].isUnread)
        XCTAssertEqual(
            NotificationFormat.body(for: page.items[1], locale: .vi),
            "Bạn có thông báo mới. Cập nhật app để xem."
        )
        XCTAssertEqual(
            NotificationFormat.body(for: page.items[1], locale: .en),
            "You have a new notification. Update the app to view it."
        )
    }

    func testAiBlockStateDecodesUnknownKindWithoutFailing() throws {
        let json = #"{"kind":"FutureAiBlockState","somePayload":{"v":1}}"#
        let state = try MobileAPIClient.makeJSONDecoder().decode(
            AiBlockState<AiExplanationContent>.self,
            from: Data(json.utf8)
        )
        XCTAssertEqual(state, .unknown(rawKind: "FutureAiBlockState"))
        XCTAssertNil(state.displayedOutput)
        XCTAssertFalse(state.isGenerating)

        let failedUnknown = try MobileAPIClient.makeJSONDecoder().decode(
            AiBlockState<AiExplanationContent>.self,
            from: Data(#"{"kind":"Failed","failure":"FUTURE_REASON"}"#.utf8)
        )
        XCTAssertEqual(failedUnknown, .failed(failure: .unknown, previous: nil))
    }

    func testAttemptQuestionBodyAndAnswerValueDecodeUnknownTypesWithoutFailing() throws {
        let bodyJson = #"{"type":"AUDIO_RECORDING","prompt":"Speak now"}"#
        let decodedBody = try MobileAPIClient.makeJSONDecoder().decode(
            AttemptQuestionBodyValue.self,
            from: Data(bodyJson.utf8)
        )
        XCTAssertThrowsError(try JSONEncoder().encode(decodedBody))

        let answerJson = #"{"type":"AUDIO_RECORDING","blobId":"blob-1"}"#
        let decodedAnswer = try MobileAPIClient.makeJSONDecoder().decode(
            AnswerValue.self,
            from: Data(answerJson.utf8)
        )
        XCTAssertThrowsError(try JSONEncoder().encode(decodedAnswer))
    }

    static func mutatingJSONObject(
        _ data: Data,
        mutate: (inout [String: Any]) -> Void
    ) throws -> Data {
        var object = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        mutate(&object)
        return try JSONSerialization.data(withJSONObject: object)
    }
}
