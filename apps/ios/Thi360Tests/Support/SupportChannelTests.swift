import Foundation
import HTTPTypes
import OpenAPIRuntime
import XCTest
@testable import Thi360

final class SupportChannelTests: XCTestCase {
    func testPlatformHeaderMiddlewareAttachesIOSPlatform() async throws {
        let middleware = PlatformHeaderMiddleware()
        let request = HTTPRequest(method: .get, scheme: "https", authority: "example.invalid", path: "/api/v1/me/support/intake-state")
        let (response, _) = try await middleware.intercept(
            request,
            body: nil,
            baseURL: URL(string: "https://example.invalid")!,
            operationID: Operations.getMySupportIntakeState.id
        ) { forwarded, _, _ in
            return (HTTPResponse(status: .ok, headerFields: forwarded.headerFields), nil)
        }
        XCTAssertEqual(response.status, .ok)
        XCTAssertEqual(response.headerFields[PlatformHeaderMiddleware.field], "IOS")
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

    func testSourceLabelShowsTheKindAndAShortReference() throws {
        let id = try XCTUnwrap(UUID(uuidString: "3F2A9C1B-0000-4000-8000-000000000001"))
        let label = SupportSource(kind: .order, id: id).label(.en)
        XCTAssertTrue(label.hasSuffix(" · 3f2a9c1b"))
        XCTAssertFalse(label.contains(id.uuidString.lowercased()))
        XCTAssertNotEqual(label, "support.ORDER · 3f2a9c1b")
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
        XCTAssertThrowsError(try msg.validate())
    }
}
