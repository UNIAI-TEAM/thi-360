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

    func testMiddlewareBlocksUnknownEnumOutboundWithoutBlockingUserTextOrBinaryBodies() async throws {
        let middleware = AppBuildHeaderMiddleware(
            allowedOrigins: [apiOrigin],
            buildInfo: buildInfo,
            apiErrorCodes: ApiErrorCodes()
        )

        let badQuery = HTTPRequest(method: .get, scheme: nil, authority: nil, path: "/api/v1/me/support/sources?kind=UNKNOWN_DEFAULT")
        do {
            _ = try await middleware.intercept(badQuery, body: nil, baseURL: apiOrigin, operationID: "sources") { _, _, _ in
                XCTFail("Request with unknown enum query value must be blocked")
                return (HTTPResponse(status: .ok), nil)
            }
            XCTFail("Expected OutboundUnknownWireValueError")
        } catch let error as OutboundUnknownWireValueError {
            XCTAssertEqual(error, .unknownQueryEnum(name: "kind", value: "UNKNOWN_DEFAULT"))
        }

        var jsonHeaders = HTTPFields()
        jsonHeaders[.contentType] = "application/json"
        let badBodyReq = HTTPRequest(method: .post, scheme: nil, authority: nil, path: "/api/v1/me/support/tickets", headerFields: jsonHeaders)
        let badBody = HTTPBody(Data(#"{"category":"UNKNOWN_DEFAULT","description":"help"}"#.utf8))
        do {
            _ = try await middleware.intercept(badBodyReq, body: badBody, baseURL: apiOrigin, operationID: "createTicket") { _, _, _ in
                XCTFail("Request with unknown enum JSON field must be blocked")
                return (HTTPResponse(status: .ok), nil)
            }
            XCTFail("Expected OutboundUnknownWireValueError")
        } catch let error as OutboundUnknownWireValueError {
            XCTAssertEqual(error, .unknownBodyEnum(field: "category", value: "UNKNOWN_DEFAULT"))
        }

        // User-typed free text containing the sentinel string must pass through cleanly.
        let freeTextQuery = HTTPRequest(method: .get, scheme: nil, authority: nil, path: "/api/v1/me/history?q=UNKNOWN_DEFAULT")
        var forwardedFreeText = false
        _ = try await middleware.intercept(freeTextQuery, body: nil, baseURL: apiOrigin, operationID: "history") { _, _, _ in
            forwardedFreeText = true
            return (HTTPResponse(status: .ok), nil)
        }
        XCTAssertTrue(forwardedFreeText)

        let freeTextBodyReq = HTTPRequest(method: .post, scheme: nil, authority: nil, path: "/api/v1/me/support/tickets", headerFields: jsonHeaders)
        let freeTextBody = HTTPBody(Data(#"{"category":"OTHER","description":"Student typed UNKNOWN_DEFAULT and unknown_default_open_api"}"#.utf8))
        var forwardedFreeTextBody = false
        _ = try await middleware.intercept(freeTextBodyReq, body: freeTextBody, baseURL: apiOrigin, operationID: "createTicket") { _, _, _ in
            forwardedFreeTextBody = true
            return (HTTPResponse(status: .ok), nil)
        }
        XCTAssertTrue(forwardedFreeTextBody)

        // Binary uploads must not be buffered or rejected.
        var binaryHeaders = HTTPFields()
        binaryHeaders[.contentType] = "image/png"
        let binaryReq = HTTPRequest(method: .put, scheme: nil, authority: nil, path: "/api/v1/me/support/uploads/k/f", headerFields: binaryHeaders)
        let binaryBody = HTTPBody(Data([0x89, 0x50, 0x4E, 0x47]))
        var forwardedBinary = false
        _ = try await middleware.intercept(binaryReq, body: binaryBody, baseURL: apiOrigin, operationID: "upload") { _, _, _ in
            forwardedBinary = true
            return (HTTPResponse(status: .ok), nil)
        }
        XCTAssertTrue(forwardedBinary)
    }

    func testImageLoaderAttachesThreeHeadersForApiOriginAndOmitsForForeignOrigin() async throws {
        final class CapturingImageFetcher: ImageDataFetching, @unchecked Sendable {
            private let lock = NSLock()
            var requests: [URLRequest] = []
            func fetch(_ request: URLRequest) async throws -> (Data, Int) {
                lock.lock()
                requests.append(request)
                lock.unlock()
                return (Data(), 404)
            }
        }

        let fetcher = CapturingImageFetcher()
        let tokenStore = InMemoryTokenStore(
            initialTokens: SessionTokens(
                accessToken: "v5-test-access-token",
                refreshToken: "v5-test-refresh-token",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "student.v5",
                accountId: "acc-v5"
            )
        )
        let loader = ImageLoader(
            apiBaseURL: apiOrigin,
            tokenStore: tokenStore,
            fetcher: fetcher,
            buildInfo: buildInfo,
            apiErrorCodes: ApiErrorCodes()
        )

        _ = try? await loader.loadImage(from: URL(string: "https://api.thi360.test/api/v1/public/exams/1/cover")!, authenticated: false)
        _ = try? await loader.loadImage(from: URL(string: "https://cdn.other.example/api/v1/public/cover.png")!, authenticated: false)

        XCTAssertEqual(fetcher.requests.count, 2)
        XCTAssertEqual(fetcher.requests[0].value(forHTTPHeaderField: Thi360RequestHeaders.platformHeaderName), "IOS")
        XCTAssertEqual(fetcher.requests[0].value(forHTTPHeaderField: Thi360RequestHeaders.appBuildHeaderName), "202612141332")
        XCTAssertEqual(fetcher.requests[0].value(forHTTPHeaderField: Thi360RequestHeaders.appVersionHeaderName), "1.0.2")

        XCTAssertNil(fetcher.requests[1].value(forHTTPHeaderField: Thi360RequestHeaders.platformHeaderName))
        XCTAssertNil(fetcher.requests[1].value(forHTTPHeaderField: Thi360RequestHeaders.appBuildHeaderName))
        XCTAssertNil(fetcher.requests[1].value(forHTTPHeaderField: Thi360RequestHeaders.appVersionHeaderName))
    }

    func testAttemptAssetSourceAndMobileAPIClientAttachThreeHeaders() async throws {
        let transport = ContractFakeTransport()
        final class RequestCapture: @unchecked Sendable {
            private let lock = NSLock()
            private var value: RecordedHTTPRequest?
            func set(_ req: RecordedHTTPRequest) {
                lock.lock()
                value = req
                lock.unlock()
            }
            func get() -> RecordedHTTPRequest? {
                lock.lock()
                defer { lock.unlock() }
                return value
            }
        }

        let capturedMobile = RequestCapture()
        transport.register(method: .get, path: "/api/v1/me/events") { req in
            capturedMobile.set(req)
            return (HTTPResponse(status: .unauthorized), HTTPBody(Data(#"{"code":"UNAUTHORIZED"}"#.utf8)))
        }
        let tokenStore = InMemoryTokenStore(
            initialTokens: SessionTokens(
                accessToken: "v5-test-access-token",
                refreshToken: "v5-test-refresh-token",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "student.v5",
                accountId: "acc-v5"
            )
        )
        let apiClient = MobileAPIClient(
            serverURL: apiOrigin,
            tokenStore: tokenStore,
            transport: transport,
            apiErrorCodes: ApiErrorCodes(),
            buildInfo: buildInfo,
            localeProvider: { .vi }
        )
        _ = try? await apiClient.makeRealtimeClient(account: "acc-v5").streamMyEvents()
        XCTAssertEqual(capturedMobile.get()?.header(Thi360RequestHeaders.platformField), "IOS")
        XCTAssertEqual(capturedMobile.get()?.header(Thi360RequestHeaders.appBuildField), "202612141332")
        XCTAssertEqual(capturedMobile.get()?.header(Thi360RequestHeaders.appVersionField), "1.0.2")

        let capturedAsset = RequestCapture()
        transport.register(method: .get, path: "/api/v1/me/attempts/att-1/assets/asset-1") { req in
            capturedAsset.set(req)
            return (HTTPResponse(status: .notFound), HTTPBody(Data(#"{"code":"ASSET_NOT_FOUND"}"#.utf8)))
        }
        let assetSource = AttemptAssetSource(
            attemptId: "att-1",
            serverURL: apiOrigin,
            tokenStore: tokenStore,
            refresher: apiClient.refresher,
            transport: transport,
            buildInfo: buildInfo,
            apiErrorCodes: ApiErrorCodes()
        )
        _ = try? await assetSource.load(.attempt(assetId: "asset-1"))
        XCTAssertEqual(capturedAsset.get()?.header(Thi360RequestHeaders.platformField), "IOS")
        XCTAssertEqual(capturedAsset.get()?.header(Thi360RequestHeaders.appBuildField), "202612141332")
        XCTAssertEqual(capturedAsset.get()?.header(Thi360RequestHeaders.appVersionField), "1.0.2")
    }

    func testOutboundEnumGuardListsCoverAllRequestEnumParamsAndBodyFieldsInMobileOpenApi() throws {
        let contractURL = ContractFixtureLoader.contractsMobileURL
            .appendingPathComponent("openapi-mobile.json")
        let data = try Data(contentsOf: contractURL)
        let root = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        let components = try XCTUnwrap(root["components"] as? [String: Any])
        let schemas = try XCTUnwrap(components["schemas"] as? [String: [String: Any]])
        let paths = try XCTUnwrap(root["paths"] as? [String: [String: Any]])
        let methods: Set<String> = ["get", "head", "post", "put", "patch", "delete", "options", "trace"]

        var queryEnums = Set<String>()
        var bodyEnums = Set<String>()

        func scanBodySchema(_ raw: [String: Any], visited: inout Set<String>) {
            var node = raw
            if let ref = node["$ref"] as? String,
               let name = ref.split(separator: "/").last.map(String.init),
               let target = schemas[name]
            {
                guard visited.insert(name).inserted else { return }
                node = target
            }
            if let props = node["properties"] as? [String: [String: Any]] {
                for (name, prop) in props {
                    if prop["enum"] is [Any] {
                        bodyEnums.insert(name)
                    } else {
                        scanBodySchema(prop, visited: &visited)
                    }
                }
            }
            if let items = node["items"] as? [String: Any] {
                scanBodySchema(items, visited: &visited)
            }
            for composite in ["allOf", "anyOf", "oneOf"] {
                if let members = node[composite] as? [[String: Any]] {
                    for member in members { scanBodySchema(member, visited: &visited) }
                }
            }
        }

        for pathItem in paths.values {
            for (method, opRaw) in pathItem where methods.contains(method.lowercased()) {
                guard let op = opRaw as? [String: Any] else { continue }
                for param in (op["parameters"] as? [[String: Any]] ?? []) {
                    if (param["in"] as? String) == "query",
                       let name = param["name"] as? String,
                       let schema = param["schema"] as? [String: Any],
                       schema["enum"] is [Any]
                    {
                        queryEnums.insert(name)
                    }
                }
                if let reqBody = op["requestBody"] as? [String: Any],
                   let content = reqBody["content"] as? [String: [String: Any]],
                   let json = content["application/json"],
                   let schema = json["schema"] as? [String: Any]
                {
                    var visited = Set<String>()
                    scanBodySchema(schema, visited: &visited)
                }
            }
        }

        XCTAssertTrue(
            queryEnums.isSubset(of: Thi360RequestHeaders.enumQueryParamNames),
            "Missing query enum params in guard: \(queryEnums.subtracting(Thi360RequestHeaders.enumQueryParamNames))"
        )
        XCTAssertTrue(
            bodyEnums.isSubset(of: Thi360RequestHeaders.enumBodyFieldNames),
            "Missing body enum fields in guard: \(bodyEnums.subtracting(Thi360RequestHeaders.enumBodyFieldNames))"
        )
    }
}
