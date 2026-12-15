import CryptoKit
import Foundation
import XCTest
@testable import Thi360

final class UnknownEnumContractTests: XCTestCase {
    private enum SampleOpenEnum: String, OpenEnum {
        case `ACTIVE`, `PAUSED`, UNKNOWN_DEFAULT
    }

    func testOpenEnumDecodesKnownAndUnknownAndRefusesToEncodeUnknown() throws {
        let decoder = JSONDecoder()
        let encoder = JSONEncoder()

        let known = try decoder.decode(SampleOpenEnum.self, from: Data(#""ACTIVE""#.utf8))
        XCTAssertEqual(known, .ACTIVE)
        XCTAssertFalse(known.isUnknown)
        let encodedKnown = try encoder.encode(known)
        XCTAssertEqual(String(data: encodedKnown, encoding: .utf8), #""ACTIVE""#)

        let unknown = try decoder.decode(SampleOpenEnum.self, from: Data(#""BRAND_NEW_SERVER_STATE""#.utf8))
        XCTAssertEqual(unknown, .UNKNOWN_DEFAULT)
        XCTAssertTrue(unknown.isUnknown)
        XCTAssertThrowsError(try encoder.encode(unknown)) { error in
            guard case EncodingError.invalidValue = error else {
                return XCTFail("Expected EncodingError.invalidValue, got \(error)")
            }
        }
    }

    func testGeneratedWireEnumsMatchCommittedContractHashAndCount() throws {
        let contractURL = ContractFixtureLoader.contractsMobileURL
            .appendingPathComponent("openapi-mobile.json")
        let contractData = try Data(contentsOf: contractURL)

        let digest = SHA256.hash(data: contractData)
        let actualSHA256 = digest.map { String(format: "%02x", $0) }.joined()
        XCTAssertEqual(
            WireEnum.sourceContractSHA256,
            actualSHA256,
            "WireEnums.swift is stale compared to contracts/mobile/openapi-mobile.json; re-run xcodegen generate"
        )

        let discoveredCount = try Self.countResponseEnumsInContract(contractData)
        XCTAssertGreaterThan(discoveredCount, 0)
        XCTAssertEqual(
            WireEnum.generatedEnumCount,
            discoveredCount,
            "Generated WireEnum count must equal response enum count in contracts/mobile/openapi-mobile.json"
        )
    }

    func testRepresentativeWireEnumsDecodeUnknownAndRejectReEncoding() throws {
        let decoder = JSONDecoder()
        let encoder = JSONEncoder()
        let unknownToken = Data(#""__UNKNOWN_CONTRACT_VALUE__""#.utf8)

        let heartbeatState = try decoder.decode(WireEnum.HeartbeatResponseState.self, from: unknownToken)
        XCTAssertEqual(heartbeatState, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(heartbeatState))

        let orderState = try decoder.decode(WireEnum.OrderSummaryState.self, from: unknownToken)
        XCTAssertEqual(orderState, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(orderState))

        let attemptState = try decoder.decode(WireEnum.AttemptStateResponseState.self, from: unknownToken)
        XCTAssertEqual(attemptState, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(attemptState))

        let sourceKind = try decoder.decode(WireEnum.SourceRefKind.self, from: unknownToken)
        XCTAssertEqual(sourceKind, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(sourceKind))
    }

    static func countResponseEnumsInContract(_ data: Data) throws -> Int {
        let root = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        let components = try XCTUnwrap(root["components"] as? [String: Any])
        let schemas = try XCTUnwrap(components["schemas"] as? [String: Any])
        let paths = try XCTUnwrap(root["paths"] as? [String: [String: Any]])
        let methods: Set<String> = ["get", "head", "post", "put", "patch", "delete", "options", "trace"]

        var responseSchemaNames = Set<String>()
        func collectRefs(_ node: Any) {
            if let array = node as? [Any] {
                for item in array { collectRefs(item) }
            } else if let dict = node as? [String: Any] {
                for (key, value) in dict {
                    if key == "$ref", let ref = value as? String, let target = ref.split(separator: "/").last.map(String.init) {
                        if let schema = schemas[target], responseSchemaNames.insert(target).inserted {
                            collectRefs(schema)
                        }
                    } else if key == "mapping", let map = value as? [String: Any] {
                        for refVal in map.values {
                            if let ref = refVal as? String, let target = ref.split(separator: "/").last.map(String.init) {
                                if let schema = schemas[target], responseSchemaNames.insert(target).inserted {
                                    collectRefs(schema)
                                }
                            }
                        }
                    } else {
                        collectRefs(value)
                    }
                }
            }
        }

        func countEnums(_ node: Any) -> Int {
            if let array = node as? [Any] {
                return array.reduce(0) { $0 + countEnums($1) }
            }
            guard let dict = node as? [String: Any] else { return 0 }
            if dict["enum"] is [Any] { return 1 }
            return dict.values.reduce(0) { $0 + countEnums($1) }
        }

        var inlineCount = 0
        for pathItem in paths.values {
            for (method, opRaw) in pathItem where methods.contains(method.lowercased()) {
                guard let op = opRaw as? [String: Any], let responses = op["responses"] else { continue }
                collectRefs(responses)
                inlineCount += countEnums(responses)
            }
        }

        var schemaEnumCount = 0
        for name in responseSchemaNames {
            if let schema = schemas[name] {
                schemaEnumCount += countEnums(schema)
            }
        }
        return schemaEnumCount + inlineCount
    }
}
