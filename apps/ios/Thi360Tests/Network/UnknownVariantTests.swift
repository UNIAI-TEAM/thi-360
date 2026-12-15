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

    static func mutatingJSONObject(
        _ data: Data,
        mutate: (inout [String: Any]) -> Void
    ) throws -> Data {
        var object = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        mutate(&object)
        return try JSONSerialization.data(withJSONObject: object)
    }
}
