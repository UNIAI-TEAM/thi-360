import Foundation
import HTTPTypes
import OpenAPIRuntime
import XCTest
@testable import Thi360

final class SupportChannelTests: XCTestCase {
    func testAppBuildHeaderMiddlewareAttachesIOSPlatform() async throws {
        let middleware = AppBuildHeaderMiddleware(
            allowedOrigins: [URL(string: "https://example.invalid")!],
            buildInfo: AppBuildInfo(build: 100, version: "1.0.2")
        )
        let request = HTTPRequest(method: .get, scheme: "https", authority: "example.invalid", path: "/api/v1/me/support/intake-state")
        let (response, _) = try await middleware.intercept(
            request,
            body: nil,
            baseURL: URL(string: "https://example.invalid")!,
            operationID: Operations.getMySupportIntakeState.id
        ) { forwarded, _, _ in
            return (HTTPResponse(status: .ok, headerFields: forwarded.headerFields), nil)
        }
        XCTAssertEqual(response.status.code, 200)
        XCTAssertEqual(response.headerFields[Thi360RequestHeaders.platformField], "IOS")
    }

    func testRedirectPolicyUsesOneSessionThatNeverCachesOrKeepsCookies() {
        XCTAssertTrue(NativeRedirectPolicy.session === NativeRedirectPolicy.session)
        let config = NativeRedirectPolicy.session.configuration
        XCTAssertNil(config.urlCache)
        XCTAssertNil(config.httpCookieStorage)
        XCTAssertFalse(config.httpShouldSetCookies)
        XCTAssertTrue(NativeRedirectPolicy.session.delegate is NativeRedirectPolicy)
    }

    func testOfflineInboxReadIsRecognisedThroughTheClientErrorWrapper() {
        let wrapped = ClientError(operationID: "listMySupportTickets", operationInput: "", causeDescription: "Transport threw an error.",
                                  underlyingError: URLError(.notConnectedToInternet))
        XCTAssertTrue(MobileApiError.classify(wrapped).isOfflineOrConnectivity)
        XCTAssertFalse(MobileApiError.classify(SupportFailure.service).isOfflineOrConnectivity)
    }

    func testSupportTimesUseTheVietnamFormat() {
        XCTAssertEqual(SupportInbox.time(Date(timeIntervalSince1970: 1_796_698_800)), "10:00, 08/12/2026")
    }

    func testSourceDisplayLabelUsesServerLabelAndFallsBackToCategoryWithoutId() throws {
        let id = try XCTUnwrap(UUID(uuidString: "3F2A9C1B-0000-4000-8000-000000000001"))
        let labeled = SupportSource(kind: .order, id: id, label: "  Đơn DH261214A1 · Đề HSA  ")
        XCTAssertEqual(labeled.displayLabel(.vi), "Đơn DH261214A1 · Đề HSA")
        XCTAssertFalse(labeled.displayLabel(.vi).contains("3f2a9c1b"))

        let unlabeled = SupportSource(kind: .order, id: id)
        let fallback = unlabeled.displayLabel(.en)
        XCTAssertEqual(fallback, SupportStrings.text("support.ORDER", .en))
        XCTAssertFalse(fallback.contains("3f2a9c1b"))
        XCTAssertFalse(fallback.contains(id.uuidString.lowercased()))
        XCTAssertEqual(SupportSource(kind: .order, id: id, label: "   ").displayLabel(.en), fallback)

        let decoded = try JSONDecoder().decode(
            [SupportSource].self,
            from: Data("""
            [{"kind":"ORDER","id":"\(id.uuidString)","label":"Đơn DH261214A1"},{"kind":"RESULT","id":"\(id.uuidString)"}]
            """.utf8)
        )
        XCTAssertEqual(decoded.count, 2)
        XCTAssertEqual(decoded[0].label, "Đơn DH261214A1")
        XCTAssertNil(decoded[1].label)

        let resolved = SupportEditor.resolvedSourceChoices(choices: [decoded[0]], selected: unlabeled, category: .order)
        XCTAssertEqual(resolved.count, 1)
        XCTAssertEqual(resolved[0].displayLabel(.vi), "Đơn DH261214A1")
    }

    func testEvidenceTypeSizeAndCount() throws {
        let header = Data([137,80,78,71,13,10,26,10])
        var full = header
        full.append(Data(count: SupportMedia.maxBytes - full.count))
        XCTAssertEqual(try SupportMedia.inspect(bytes: full, extension: "PNG"), .png)
        full.append(0)
        XCTAssertThrowsError(try SupportMedia.inspect(bytes: full, extension: "png"))
        XCTAssertThrowsError(try SupportMedia.inspect(bytes: header, extension: "pdf"))
        XCTAssertThrowsError(try SupportMedia.inspect(bytes: Data(), extension: "jpg"))
        XCTAssertEqual(try SupportMedia.inspect(bytes: Data("%PDF-1.7".utf8), extension: "pdf"), .pdf)
        XCTAssertEqual(try SupportMedia.inspect(bytes: Data([255,216,255]), extension: "jpeg"), .jpeg)
        var msg = SupportIntent(category: .other, text: "Fixture", source: nil, relatedTicketID: nil)
        msg.attachments = (0..<3).map { .init(id: String($0), suffix: "png", fileID: UUID(), state: "READY") }
        XCTAssertNoThrow(try msg.validate())
        msg.attachments.append(.init(id: "four", suffix: "pdf", fileID: UUID(), state: "READY"))
        XCTAssertThrowsError(try msg.validate())
        msg.attachments.removeAll()
        XCTAssertNoThrow(try msg.validate())
        msg.attachments = [.init(id: "pending", suffix: "png", fileID: UUID(), state: "PENDING")]
        XCTAssertThrowsError(try msg.validate()) { XCTAssertEqual($0 as? SupportFailure, .filesNotReady) }
        msg.attachments = [.init(id: "unknown", suffix: "png", fileID: nil, state: "UNKNOWN")]
        XCTAssertThrowsError(try msg.validate()) { XCTAssertEqual($0 as? SupportFailure, .filesNotReady) }
    }

    func testTicketAndReceiptDecodeOptionalShortCodeWithoutFallingBackToUUID() throws {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        let id = UUID()
        let withCodeJSON = """
        {"ticketId":"\(id.uuidString)","code":"HT261210WZX5C8","category":"ORDER","state":"NEW","receivedAt":"2026-12-10T01:00:00Z"}
        """
        let ticketWithCode = try decoder.decode(SupportTicket.self, from: Data(withCodeJSON.utf8))
        XCTAssertEqual(ticketWithCode.displayCode, "HT261210WZX5C8")

        let withoutCodeJSON = """
        {"ticketId":"\(id.uuidString)","category":"OTHER","state":"RESOLVED","receivedAt":"2026-12-10T01:00:00Z"}
        """
        let ticketWithoutCode = try decoder.decode(SupportTicket.self, from: Data(withoutCodeJSON.utf8))
        XCTAssertNil(ticketWithoutCode.displayCode)

        let receiptJSON = """
        {"requestKey":"req-1","result":"RECORDED","ticketId":"\(id.uuidString)","receivedAt":"2026-12-10T01:00:00Z","code":"  HT261210A1B2C3  "}
        """
        let receipt = try decoder.decode(SupportReceipt.self, from: Data(receiptJSON.utf8))
        XCTAssertEqual(receipt.displayCode, "HT261210A1B2C3")

        let missingReceiptJSON = """
        {"requestKey":"absent","result":"NOT_RECORDED","ticketId":null,"receivedAt":null}
        """
        let missingReceipt = try decoder.decode(SupportReceipt.self, from: Data(missingReceiptJSON.utf8))
        XCTAssertNil(missingReceipt.displayCode)
        XCTAssertNil(SupportFormatting.normalizedTicketCode("   "))
    }

    func testAttachmentStatusTonesFileErrorClassificationAndLocalizationKeys() {
        XCTAssertEqual(SupportFormatting.attachmentTone(for: "READY"), .success)
        XCTAssertEqual(SupportFormatting.attachmentTone(for: "PENDING"), .info)
        XCTAssertEqual(SupportFormatting.attachmentTone(for: "UNKNOWN"), .neutral)
        XCTAssertEqual(SupportFormatting.attachmentTone(for: "REJECTED"), .danger)
        XCTAssertEqual(SupportFormatting.attachmentTone(for: "QUARANTINED"), .danger)
        XCTAssertEqual(SupportFormatting.attachmentTone(for: "REVOKED"), .danger)
        XCTAssertEqual(SupportFormatting.attachmentStateKey(for: "UNKNOWN"), "support.UNKNOWN")

        XCTAssertEqual(SupportFormatting.ticketStateTone(for: "NEW"), .neutral)
        XCTAssertEqual(SupportFormatting.ticketStateTone(for: "IN_PROGRESS"), .info)
        XCTAssertEqual(SupportFormatting.ticketStateTone(for: "RESOLVED"), .success)

        XCTAssertEqual(SupportFormatting.fileErrorKey(for: SupportFailure.invalidFile), "support.invalidFile")
        XCTAssertEqual(SupportFormatting.fileErrorKey(for: SupportFailure.invalidIntent), "support.invalidFile")
        XCTAssertEqual(SupportFormatting.fileErrorKey(for: SupportFailure.channelClosed), "support.closed")
        XCTAssertEqual(SupportFormatting.fileErrorKey(for: SupportFailure.uploadFailed), "support.uploadFailed")
        XCTAssertEqual(SupportFormatting.fileErrorKey(for: SupportFailure.service), "support.uploadFailed")
        XCTAssertEqual(SupportFormatting.fileErrorKey(for: URLError(.notConnectedToInternet)), "support.uploadFailed")

        let namedPdf = SupportAttachment(id: "1", suffix: "pdf", fileID: nil, state: "UNKNOWN", name: "receipt.pdf")
        XCTAssertEqual(namedPdf.displayName, "receipt.pdf")
        XCTAssertTrue(namedPdf.isPDF)
        let fallbackImage = SupportAttachment(id: "2", suffix: "png", fileID: nil, state: "READY")
        XCTAssertEqual(fallbackImage.displayName, "PNG")
        XCTAssertFalse(fallbackImage.isPDF)

        let requiredKeys = [
            "support.UNKNOWN",
            "support.files",
            "support.filesFull",
            "support.fileHint",
            "support.uploadFailed",
            "support.notReady",
            "support.busy",
            "support.discard",
            "support.discardTitle",
            "support.discardDescription",
            "support.discardConfirm",
            "support.keep",
            "support.copyCode",
            "support.copiedCode",
        ]
        for key in requiredKeys {
            XCTAssertNotEqual(SupportStrings.text(key, .vi), key, "Missing vi localization for \(key)")
            XCTAssertNotEqual(SupportStrings.text(key, .en), key, "Missing en localization for \(key)")
        }
    }
}
