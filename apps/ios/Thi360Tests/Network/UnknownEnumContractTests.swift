import CryptoKit
import Foundation
import XCTest
@testable import Thi360

final class UnknownEnumContractTests: XCTestCase {
    private static let unknownEnumToken = "__UNKNOWN_CONTRACT_VALUE__"

    private enum SampleOpenEnum: String, OpenEnum {
        case `ACTIVE`, `PAUSED`, UNKNOWN_DEFAULT
    }

    private struct EnumSlot: Equatable {
        let schemaName: String
        let path: [PathSegment]

        var displayPath: String {
            let suffix = path.map(\.description).joined(separator: ".")
            return suffix.isEmpty ? schemaName : "\(schemaName).\(suffix)"
        }
    }

    private enum PathSegment: Equatable {
        case property(String)
        case arrayItem

        var description: String {
            switch self {
            case let .property(name): name
            case .arrayItem: "[]"
            }
        }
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

    func testEveryResponseEnumInContractDecodesUnknownValueThroughGeneratedResponseType() throws {
        let contractURL = ContractFixtureLoader.contractsMobileURL
            .appendingPathComponent("openapi-mobile.json")
        let contractData = try Data(contentsOf: contractURL)
        let root = try XCTUnwrap(JSONSerialization.jsonObject(with: contractData) as? [String: Any])
        let components = try XCTUnwrap(root["components"] as? [String: Any])
        let schemas = try XCTUnwrap(components["schemas"] as? [String: [String: Any]])

        let slots = try Self.discoverResponseEnumSlots(root: root, schemas: schemas)
        XCTAssertGreaterThanOrEqual(slots.count, 84)

        let decoders = Self.generatedSchemaDecoders()
        let missingSchemas = Set(slots.map(\.schemaName)).subtracting(decoders.keys).sorted()
        XCTAssertTrue(
            missingSchemas.isEmpty,
            "Missing generated schema decoder(s) in UnknownEnumContractTests: \(missingSchemas.joined(separator: ", "))"
        )

        var failures: [String] = []
        for slot in slots {
            guard let decodeFn = decoders[slot.schemaName] else { continue }
            guard let schema = schemas[slot.schemaName] else {
                failures.append("\(slot.displayPath): missing schema")
                continue
            }
            let synthesized = Self.synthesizeValue(
                for: schema,
                schemas: schemas,
                targetPath: slot.path,
                depth: 0
            )
            let jsonData = try JSONSerialization.data(withJSONObject: synthesized)
            do {
                try decodeFn(jsonData)
            } catch {
                failures.append("\(slot.displayPath): \(error)")
            }
        }

        XCTAssertTrue(
            failures.isEmpty,
            "Failed to decode \(failures.count)/\(slots.count) response enum slot(s) with unknown value:\n"
                + failures.prefix(15).joined(separator: "\n")
        )
    }

    func testGeneratedWireEnumsMatchCommittedContractHashCountAndRejectEncodingUnknown() throws {
        let contractURL = ContractFixtureLoader.contractsMobileURL
            .appendingPathComponent("openapi-mobile.json")
        let contractData = try Data(contentsOf: contractURL)
        let root = try XCTUnwrap(JSONSerialization.jsonObject(with: contractData) as? [String: Any])
        let components = try XCTUnwrap(root["components"] as? [String: Any])
        let schemas = try XCTUnwrap(components["schemas"] as? [String: [String: Any]])

        let digest = SHA256.hash(data: contractData)
        let actualSHA256 = digest.map { String(format: "%02x", $0) }.joined()
        XCTAssertEqual(
            WireEnum.sourceContractSHA256,
            actualSHA256,
            "WireEnums.swift is stale compared to contracts/mobile/openapi-mobile.json; re-run xcodegen generate"
        )

        let slots = try Self.discoverResponseEnumSlots(root: root, schemas: schemas)
        XCTAssertEqual(WireEnum.generatedEnumCount, slots.count)

        let decoder = JSONDecoder()
        let encoder = JSONEncoder()
        let unknown = Data(#""__UNKNOWN_CONTRACT_VALUE__""#.utf8)
        let heartbeat = try decoder.decode(WireEnum.HeartbeatResponseState.self, from: unknown)
        XCTAssertEqual(heartbeat, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(heartbeat))

        let sourceKind = try decoder.decode(WireEnum.SourceRefKind.self, from: unknown)
        XCTAssertEqual(sourceKind, .UNKNOWN_DEFAULT)
        XCTAssertThrowsError(try encoder.encode(sourceKind))
    }

    private static func generatedSchemaDecoders() -> [String: (Data) throws -> Void] {
        let decoder = MobileAPIClient.makeJSONDecoder()
        func make<T: Decodable>(_ type: T.Type) -> (Data) throws -> Void {
            { data in _ = try decoder.decode(type, from: data) }
        }
        return [
            "AccountDeletionBlockedResponse": make(Components.Schemas.AccountDeletionBlockedResponse.self),
            "AccountDeletionCheckResponse": make(Components.Schemas.AccountDeletionCheckResponse.self),
            "AiBlockStateFailed": make(Components.Schemas.AiBlockStateFailed.self),
            "AiBlockStateOutdated": make(Components.Schemas.AiBlockStateOutdated.self),
            "AnnouncementNotificationLink": make(Components.Schemas.AnnouncementNotificationLink.self),
            "AttemptAudioPlayResponse": make(Components.Schemas.AttemptAudioPlayResponse.self),
            "AttemptAudioPlayView": make(Components.Schemas.AttemptAudioPlayView.self),
            "AttemptEvaluationDifficultyStat": make(Components.Schemas.AttemptEvaluationDifficultyStat.self),
            "AttemptEvaluationLevel": make(Components.Schemas.AttemptEvaluationLevel.self),
            "AttemptEvaluationQuestionTypeStat": make(Components.Schemas.AttemptEvaluationQuestionTypeStat.self),
            "AttemptHistoryItem": make(Components.Schemas.AttemptHistoryItem.self),
            "AttemptItemView": make(Components.Schemas.AttemptItemView.self),
            "AttemptPartStateView": make(Components.Schemas.AttemptPartStateView.self),
            "AttemptPrepareResponse": make(Components.Schemas.AttemptPrepareResponse.self),
            "AttemptResultResponse": make(Components.Schemas.AttemptResultResponse.self),
            "AttemptReviewItem": make(Components.Schemas.AttemptReviewItem.self),
            "AttemptReviewResponse": make(Components.Schemas.AttemptReviewResponse.self),
            "AttemptStateResponse": make(Components.Schemas.AttemptStateResponse.self),
            "BundleAccessExamItem": make(Components.Schemas.BundleAccessExamItem.self),
            "CommentaryBlockState": make(Components.Schemas.CommentaryBlockState.self),
            "ExamAccessItem": make(Components.Schemas.ExamAccessItem.self),
            "FinalAnswerResult": make(Components.Schemas.FinalAnswerResult.self),
            "FinishPartResponse": make(Components.Schemas.FinishPartResponse.self),
            "GrantSourceView": make(Components.Schemas.GrantSourceView.self),
            "HeartbeatResponse": make(Components.Schemas.HeartbeatResponse.self),
            "MeResponse": make(Components.Schemas.MeResponse.self),
            "MessageReceipt": make(Components.Schemas.MessageReceipt.self),
            "MyExamCard": make(Components.Schemas.MyExamCard.self),
            "OpenAttemptView": make(Components.Schemas.OpenAttemptView.self),
            "OrderDetail": make(Components.Schemas.OrderDetail.self),
            "OrderLineView": make(Components.Schemas.OrderLineView.self),
            "OrderPaymentView": make(Components.Schemas.OrderPaymentView.self),
            "OrderSummary": make(Components.Schemas.OrderSummary.self),
            "PartChoiceResponse": make(Components.Schemas.PartChoiceResponse.self),
            "PartSummaryView": make(Components.Schemas.PartSummaryView.self),
            "PracticeAnalysisDifficultyStat": make(Components.Schemas.PracticeAnalysisDifficultyStat.self),
            "PracticeAnalysisLevelView": make(Components.Schemas.PracticeAnalysisLevelView.self),
            "PracticeAnalysisMissingSubject": make(Components.Schemas.PracticeAnalysisMissingSubject.self),
            "PracticeAnalysisPracticePlan": make(Components.Schemas.PracticeAnalysisPracticePlan.self),
            "PracticeAnalysisQuestionTypeStat": make(Components.Schemas.PracticeAnalysisQuestionTypeStat.self),
            "PracticeAnalysisStability": make(Components.Schemas.PracticeAnalysisStability.self),
            "PracticeAnalysisSuggestion": make(Components.Schemas.PracticeAnalysisSuggestion.self),
            "PracticeAnalysisSuggestions": make(Components.Schemas.PracticeAnalysisSuggestions.self),
            "PracticeAnalysisTrend": make(Components.Schemas.PracticeAnalysisTrend.self),
            "PreparePartView": make(Components.Schemas.PreparePartView.self),
            "PublicMessage": make(Components.Schemas.PublicMessage.self),
            "ReviewClozeBlankResult": make(Components.Schemas.ReviewClozeBlankResult.self),
            "ScoringPresentation": make(Components.Schemas.ScoringPresentation.self),
            "SourceRef": make(Components.Schemas.SourceRef.self),
            "StartAttemptResponse": make(Components.Schemas.StartAttemptResponse.self),
            "SubmitAttemptResponse": make(Components.Schemas.SubmitAttemptResponse.self),
            "SupportUploadStatus": make(Components.Schemas.SupportUploadStatus.self),
            "TicketReceipt": make(Components.Schemas.TicketReceipt.self),
            "TicketView": make(Components.Schemas.TicketView.self)
        ]
    }

    private static func discoverResponseEnumSlots(
        root: [String: Any],
        schemas: [String: [String: Any]]
    ) throws -> [EnumSlot] {
        let paths = try XCTUnwrap(root["paths"] as? [String: [String: Any]])
        let methods: Set<String> = ["get", "head", "post", "put", "patch", "delete", "options", "trace"]

        var responseSchemaNames = Set<String>()
        func collectRefs(_ node: Any) {
            if let array = node as? [Any] {
                for item in array { collectRefs(item) }
            } else if let dict = node as? [String: Any] {
                for (key, value) in dict {
                    if key == "$ref", let ref = value as? String,
                       let target = ref.split(separator: "/").last.map(String.init)
                    {
                        if let schema = schemas[target], responseSchemaNames.insert(target).inserted {
                            collectRefs(schema)
                        }
                    } else if key == "mapping", let map = value as? [String: Any] {
                        for refVal in map.values {
                            if let ref = refVal as? String,
                               let target = ref.split(separator: "/").last.map(String.init),
                               let schema = schemas[target],
                               responseSchemaNames.insert(target).inserted
                            {
                                collectRefs(schema)
                            }
                        }
                    } else {
                        collectRefs(value)
                    }
                }
            }
        }

        for pathItem in paths.values {
            for (method, opRaw) in pathItem where methods.contains(method.lowercased()) {
                guard let op = opRaw as? [String: Any], let responses = op["responses"] else { continue }
                collectRefs(responses)
            }
        }

        var slots: [EnumSlot] = []
        func collectSlots(schemaName: String, node: [String: Any], prefix: [PathSegment]) {
            if node["enum"] is [Any] {
                slots.append(EnumSlot(schemaName: schemaName, path: prefix))
                return
            }
            if let properties = node["properties"] as? [String: [String: Any]] {
                for key in properties.keys.sorted() {
                    if let prop = properties[key] {
                        collectSlots(schemaName: schemaName, node: prop, prefix: prefix + [.property(key)])
                    }
                }
            }
            if let items = node["items"] as? [String: Any] {
                collectSlots(schemaName: schemaName, node: items, prefix: prefix + [.arrayItem])
            }
            for composite in ["allOf", "anyOf", "oneOf"] {
                if let members = node[composite] as? [[String: Any]] {
                    for member in members {
                        collectSlots(schemaName: schemaName, node: member, prefix: prefix)
                    }
                }
            }
        }

        for name in responseSchemaNames.sorted() {
            if let schema = schemas[name] {
                collectSlots(schemaName: name, node: schema, prefix: [])
            }
        }
        return slots
    }

    private static func synthesizeValue(
        for rawSchema: [String: Any],
        schemas: [String: [String: Any]],
        targetPath: [PathSegment]?,
        depth: Int
    ) -> Any {
        if let targetPath, targetPath.isEmpty {
            return unknownEnumToken
        }
        if depth > 8 {
            return [String: Any]()
        }

        var schema = rawSchema
        if let ref = schema["$ref"] as? String,
           let target = ref.split(separator: "/").last.map(String.init),
           let resolved = schemas[target]
        {
            schema = resolved
        }

        if let allOf = schema["allOf"] as? [[String: Any]] {
            var merged: [String: Any] = [:]
            for member in allOf {
                if let obj = synthesizeValue(
                    for: member,
                    schemas: schemas,
                    targetPath: targetPath,
                    depth: depth + 1
                ) as? [String: Any] {
                    for (k, v) in obj {
                        merged[k] = v
                    }
                }
            }
            return merged
        }

        if let oneOf = schema["oneOf"] as? [[String: Any]], let first = oneOf.first {
            return synthesizeValue(for: first, schemas: schemas, targetPath: targetPath, depth: depth + 1)
        }
        if let anyOf = schema["anyOf"] as? [[String: Any]],
           let nonNull = anyOf.first(where: { ($0["type"] as? String) != "null" })
        {
            return synthesizeValue(for: nonNull, schemas: schemas, targetPath: targetPath, depth: depth + 1)
        }

        if let enumValues = schema["enum"] as? [Any] {
            if let firstString = enumValues.compactMap({ $0 as? String }).first {
                return firstString
            }
            return "VALUE"
        }

        let resolvedType: String
        if let single = schema["type"] as? String {
            resolvedType = single
        } else if let types = schema["type"] as? [String],
                  let nonNull = types.first(where: { $0 != "null" })
        {
            resolvedType = nonNull
        } else if schema["properties"] != nil {
            resolvedType = "object"
        } else if schema["items"] != nil {
            resolvedType = "array"
        } else {
            resolvedType = "string"
        }

        switch resolvedType {
        case "object":
            let properties = schema["properties"] as? [String: [String: Any]] ?? [:]
            let required = Set(schema["required"] as? [String] ?? [])
            var result: [String: Any] = [:]
            let targetProp: String? = {
                guard let first = targetPath?.first, case let .property(name) = first else { return nil }
                return name
            }()
            for (name, propSchema) in properties {
                if name == targetProp {
                    result[name] = synthesizeValue(
                        for: propSchema,
                        schemas: schemas,
                        targetPath: Array(targetPath!.dropFirst()),
                        depth: depth + 1
                    )
                } else if required.contains(name) {
                    result[name] = synthesizeValue(
                        for: propSchema,
                        schemas: schemas,
                        targetPath: nil,
                        depth: depth + 1
                    )
                }
            }
            return result

        case "array":
            guard let itemSchema = schema["items"] as? [String: Any] else {
                return []
            }
            if let first = targetPath?.first, case .arrayItem = first {
                let item = synthesizeValue(
                    for: itemSchema,
                    schemas: schemas,
                    targetPath: Array(targetPath!.dropFirst()),
                    depth: depth + 1
                )
                return [item]
            }
            return []

        case "integer":
            return 1
        case "number":
            return 1.0
        case "boolean":
            return false
        default:
            switch schema["format"] as? String {
            case "date-time":
                return "2026-12-15T10:00:00Z"
            case "date":
                return "2026-12-15"
            case "uuid":
                return "00000000-0000-0000-0000-000000000001"
            case "uri":
                return "https://example.com"
            default:
                return "sample"
            }
        }
    }
}
