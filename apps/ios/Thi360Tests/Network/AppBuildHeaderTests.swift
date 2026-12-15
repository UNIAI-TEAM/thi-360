import Foundation
import HTTPTypes
import OpenAPIRuntime
import XCTest
@testable import Thi360

final class AppBuildHeaderTests: XCTestCase {
    private let apiOrigin = URL(string: "https://api.thi360.test")!
    private let webOrigin = URL(string: "https://web.thi360.test")!
    private let buildInfo = AppBuildInfo(build: 202_612_141_332, version: "1.0.2")

    func testAppBuildInfoHandles64BitBuildAndSanitizesBlankVersion() {
        XCTAssertEqual(buildInfo.build, 202_612_141_332)
        XCTAssertEqual(buildInfo.buildHeaderValue, "202612141332")
        XCTAssertEqual(buildInfo.version, "1.0.2")

        let sanitized = AppBuildInfo(build: -5, version: "   ")
        XCTAssertEqual(sanitized.build, 0)
        XCTAssertEqual(sanitized.buildHeaderValue, "0")
        XCTAssertEqual(sanitized.version, "0.0.0")
    }

    func testApplyToURLRequestAttachesThreeHeadersForAllowedApiOrigin() {
        var request = URLRequest(url: URL(string: "https://api.thi360.test/api/v1/me")!)
        Thi360RequestHeaders.apply(
            to: &request,
            allowedOrigins: [apiOrigin],
            requireApiPath: true,
            buildInfo: buildInfo
        )

        XCTAssertEqual(request.value(forHTTPHeaderField: Thi360RequestHeaders.platformHeaderName), "IOS")
        XCTAssertEqual(request.value(forHTTPHeaderField: Thi360RequestHeaders.appBuildHeaderName), "202612141332")
        XCTAssertEqual(request.value(forHTTPHeaderField: Thi360RequestHeaders.appVersionHeaderName), "1.0.2")
    }

    func testApplyToURLRequestOmitsAndStripsHeadersForForeignHostOrNonApiPath() {
        var foreign = URLRequest(url: URL(string: "https://cdn.other.example/api/v1/me")!)
        foreign.setValue("IOS", forHTTPHeaderField: Thi360RequestHeaders.platformHeaderName)
        foreign.setValue("99", forHTTPHeaderField: Thi360RequestHeaders.appBuildHeaderName)
        foreign.setValue("1.0.0", forHTTPHeaderField: Thi360RequestHeaders.appVersionHeaderName)

        Thi360RequestHeaders.apply(
            to: &foreign,
            allowedOrigins: [apiOrigin],
            requireApiPath: true,
            buildInfo: buildInfo
        )

        XCTAssertNil(foreign.value(forHTTPHeaderField: Thi360RequestHeaders.platformHeaderName))
        XCTAssertNil(foreign.value(forHTTPHeaderField: Thi360RequestHeaders.appBuildHeaderName))
        XCTAssertNil(foreign.value(forHTTPHeaderField: Thi360RequestHeaders.appVersionHeaderName))

        var nonApiPath = URLRequest(url: URL(string: "https://api.thi360.test/public/health")!)
        Thi360RequestHeaders.apply(
            to: &nonApiPath,
            allowedOrigins: [apiOrigin],
            requireApiPath: true,
            buildInfo: buildInfo
        )
        XCTAssertNil(nonApiPath.value(forHTTPHeaderField: Thi360RequestHeaders.platformHeaderName))

        var appearanceRequest = URLRequest(url: URL(string: "https://web.thi360.test/mobile/appearance-tokens.json")!)
        Thi360RequestHeaders.apply(
            to: &appearanceRequest,
            allowedOrigins: [webOrigin],
            requireApiPath: false,
            buildInfo: buildInfo
        )
        XCTAssertEqual(appearanceRequest.value(forHTTPHeaderField: Thi360RequestHeaders.platformHeaderName), "IOS")
        XCTAssertEqual(appearanceRequest.value(forHTTPHeaderField: Thi360RequestHeaders.appBuildHeaderName), "202612141332")
        XCTAssertEqual(appearanceRequest.value(forHTTPHeaderField: Thi360RequestHeaders.appVersionHeaderName), "1.0.2")
    }

    func testSanitizeRedirectStripsHeadersAndAuthorizationAcrossOrigins() {
        var crossOrigin = URLRequest(url: URL(string: "https://storage.external.example/object.png")!)
        crossOrigin.setValue("IOS", forHTTPHeaderField: Thi360RequestHeaders.platformHeaderName)
        crossOrigin.setValue("202612141332", forHTTPHeaderField: Thi360RequestHeaders.appBuildHeaderName)
        crossOrigin.setValue("1.0.2", forHTTPHeaderField: Thi360RequestHeaders.appVersionHeaderName)
        crossOrigin.setValue("Bearer secret-token", forHTTPHeaderField: "Authorization")

        let sanitized = Thi360RequestHeaders.sanitizeRedirectRequest(
            crossOrigin,
            allowedOrigins: [apiOrigin],
            requireApiPath: true
        )
        XCTAssertNil(sanitized.value(forHTTPHeaderField: Thi360RequestHeaders.platformHeaderName))
        XCTAssertNil(sanitized.value(forHTTPHeaderField: Thi360RequestHeaders.appBuildHeaderName))
        XCTAssertNil(sanitized.value(forHTTPHeaderField: Thi360RequestHeaders.appVersionHeaderName))
        XCTAssertNil(sanitized.value(forHTTPHeaderField: "Authorization"))

        var sameOrigin = URLRequest(url: URL(string: "https://api.thi360.test/api/v1/me/avatar/123")!)
        sameOrigin.setValue("IOS", forHTTPHeaderField: Thi360RequestHeaders.platformHeaderName)
        sameOrigin.setValue("202612141332", forHTTPHeaderField: Thi360RequestHeaders.appBuildHeaderName)
        sameOrigin.setValue("1.0.2", forHTTPHeaderField: Thi360RequestHeaders.appVersionHeaderName)
        sameOrigin.setValue("Bearer secret-token", forHTTPHeaderField: "Authorization")

        let kept = Thi360RequestHeaders.sanitizeRedirectRequest(
            sameOrigin,
            allowedOrigins: [apiOrigin],
            requireApiPath: true
        )
        XCTAssertEqual(kept.value(forHTTPHeaderField: Thi360RequestHeaders.platformHeaderName), "IOS")
        XCTAssertEqual(kept.value(forHTTPHeaderField: Thi360RequestHeaders.appBuildHeaderName), "202612141332")
        XCTAssertEqual(kept.value(forHTTPHeaderField: Thi360RequestHeaders.appVersionHeaderName), "1.0.2")
        XCTAssertEqual(kept.value(forHTTPHeaderField: "Authorization"), "Bearer secret-token")
    }

    func testMiddlewareAttachesThreeHeadersAndOmitsForeignAuthority() async throws {
        let middleware = AppBuildHeaderMiddleware(
            allowedOrigins: [apiOrigin],
            buildInfo: buildInfo,
            apiErrorCodes: ApiErrorCodes()
        )

        var capturedAllowed: HTTPRequest?
        let okRequest = HTTPRequest(method: .get, scheme: nil, authority: nil, path: "/api/v1/me")
        let (response, body) = try await middleware.intercept(
            okRequest,
            body: nil,
            baseURL: apiOrigin,
            operationID: "me"
        ) { req, _, _ in
            capturedAllowed = req
            return (HTTPResponse(status: .ok), HTTPBody(Data(#"{"ok":true}"#.utf8)))
        }

        XCTAssertEqual(response.status.code, 200)
        XCTAssertNotNil(body)
        XCTAssertEqual(capturedAllowed?.headerFields[Thi360RequestHeaders.platformField], "IOS")
        XCTAssertEqual(capturedAllowed?.headerFields[Thi360RequestHeaders.appBuildField], "202612141332")
        XCTAssertEqual(capturedAllowed?.headerFields[Thi360RequestHeaders.appVersionField], "1.0.2")

        var capturedForeign: HTTPRequest?
        let foreignRequest = HTTPRequest(
            method: .get,
            scheme: "https",
            authority: "other.example.com",
            path: "/api/v1/me"
        )
        _ = try await middleware.intercept(
            foreignRequest,
            body: nil,
            baseURL: apiOrigin,
            operationID: "external"
        ) { req, _, _ in
            capturedForeign = req
            return (HTTPResponse(status: .ok), nil)
        }
        XCTAssertNil(capturedForeign?.headerFields[Thi360RequestHeaders.platformField])
        XCTAssertNil(capturedForeign?.headerFields[Thi360RequestHeaders.appBuildField])
        XCTAssertNil(capturedForeign?.headerFields[Thi360RequestHeaders.appVersionField])
    }
}
