import Foundation
import OpenAPIRuntime
import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class AiFeedbackLinkTests: XCTestCase {
    private actor StubSupportStorage: SupportDraftStorage {
        var rows: [SupportTarget: Data] = [:]
        func load(_ target: SupportTarget) throws -> SupportDraft? {
            try rows[target].map { try JSONDecoder().decode(SupportDraft.self, from: $0) }
        }
        func save(_ draft: SupportDraft) throws {
            rows[draft.target] = try JSONEncoder().encode(draft)
        }
        func erase(_ target: SupportTarget) {
            rows[target] = nil
        }
    }

    func testFeedbackLinkOpensSupportComposeWithAiCategoryAndOutputId() throws {
        let outputId = "f4dba1ba-850f-48e6-9a04-0565dd1e6c6f"
        let expectedUUID = try XCTUnwrap(UUID(uuidString: outputId))
        let router = AppRouter(initialDestination: .history)

        let (window, _, sink, _) = ResultViewTestHelper.host(
            AiFeedbackLink(outputId: outputId, locale: .vi)
                .environment(\.appRouter, router),
            size: CGSize(width: 390, height: 120)
        )
        defer { window.isHidden = true }

        let linkId = "ai.feedbackLink.\(outputId)"
        XCTAssertEqual(sink.nodes[linkId]?.label, "Báo nội dung AI chưa đúng")
        XCTAssertTrue(sink.performAction(for: linkId))

        XCTAssertEqual(
            router.path(for: .history).last,
            .support(.compose(SupportSource(kind: .ai, id: expectedUUID), nil))
        )
    }

    func testSupportEditorPreservesPrefilledAiSourceEvenWhenSuggestionsEmpty() throws {
        let outputUUID = try XCTUnwrap(UUID(uuidString: "f4dba1ba-850f-48e6-9a04-0565dd1e6c6f"))
        let prefilled = SupportSource(kind: .ai, id: outputUUID)

        XCTAssertFalse(
            SupportEditor.shouldFallbackFromAi(found: [], selected: prefilled, editable: true),
            "SupportEditor must keep AI category when opened from an AI output link"
        )
        XCTAssertTrue(
            SupportEditor.shouldFallbackFromAi(found: [], selected: nil, editable: true),
            "Manual AI selection without any viewed sources still falls back"
        )
        XCTAssertEqual(
            SupportEditor.resolvedSourceChoices(choices: [], selected: prefilled, category: .ai),
            [prefilled]
        )
        let other = SupportSource(kind: .ai, id: UUID())
        XCTAssertEqual(
            SupportEditor.resolvedSourceChoices(choices: [other], selected: prefilled, category: .ai),
            [prefilled, other]
        )
    }

    func testSubmittingAiFeedbackSendsAiCategoryAndExactOutputSourceId() async throws {
        let outputUUID = try XCTUnwrap(UUID(uuidString: "f4dba1ba-850f-48e6-9a04-0565dd1e6c6f"))
        let source = SupportSource(kind: .ai, id: outputUUID)
        let ticketUUID = UUID()
        let transport = ContractFakeTransport()

        transport.registerJSON(
            method: .get,
            path: "/api/v1/me/support/intake-state",
            statusCode: 200,
            data: Data(#"{"intakeAllowed":true}"#.utf8)
        )
        transport.register(method: .post, path: "/api/v1/me/support/tickets") { request in
            let bodyData = try XCTUnwrap(request.bodyData)
            let json = try XCTUnwrap(JSONSerialization.jsonObject(with: bodyData) as? [String: Any])
            let requestKey = try XCTUnwrap(json["requestKey"] as? String)
            let ack = #"{"requestKey":"\#(requestKey)","result":"RECORDED","ticketId":"\#(ticketUUID.uuidString.lowercased())"}"#
            return ContractFakeTransport.jsonResponse(statusCode: 200, data: Data(ack.utf8))
        }

        let client = Client(
            serverURL: URL(string: "https://api.thi360.test")!,
            configuration: Configuration(dateTranscoder: FlexibleISO8601DateTranscoder()),
            transport: transport
        )
        let gateway = SupportGateway(client: client)
        let outbox = SupportOutbox(owner: "student-1", storage: StubSupportStorage(), service: gateway)
        let target = SupportTarget.newTicket(source: source, related: nil)
        let intent = SupportIntent(
            category: .ai,
            text: "Giải thích sai bước quy nạp.",
            source: source,
            relatedTicketID: nil
        )

        _ = try await outbox.edit(target, intent: intent)
        let sent = try await outbox.send(target, online: true)

        XCTAssertEqual(sent.phase, .recorded)
        XCTAssertEqual(sent.confirmation?.ticketID, ticketUUID)

        let postRequests = transport.requests(method: .post, path: "/api/v1/me/support/tickets")
        XCTAssertEqual(postRequests.count, 1)
        let payloadData = try XCTUnwrap(postRequests.first?.bodyData)
        let body = try XCTUnwrap(JSONSerialization.jsonObject(with: payloadData) as? [String: Any])
        XCTAssertEqual(body["category"] as? String, "AI")
        let postedSource = try XCTUnwrap(body["source"] as? [String: Any])
        XCTAssertEqual(postedSource["kind"] as? String, "AI")
        XCTAssertEqual((postedSource["id"] as? String)?.lowercased(), outputUUID.uuidString.lowercased())
    }
}
