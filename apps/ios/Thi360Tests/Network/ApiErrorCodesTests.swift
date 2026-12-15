import Compression
import Foundation
import HTTPTypes
import OpenAPIRuntime
import XCTest
@testable import Thi360

final class ApiErrorCodesTests: XCTestCase {
    func testPublishesErrorCodesToMultipleSubscribersAndIgnoresBlank() async {
        let bus = ApiErrorCodes()
        let firstStream = bus.stream()
        let secondStream = bus.stream()

        let firstTask = Task<[String], Never> {
            var received: [String] = []
            for await code in firstStream {
                received.append(code)
                if received.count == 2 { break }
            }
            return received
        }
        let secondTask = Task<[String], Never> {
            var received: [String] = []
            for await code in secondStream {
                received.append(code)
                if received.count == 2 { break }
            }
            return received
        }

        await Task.yield()
        bus.publish("   ")
        bus.publish("APP_UPDATE_REQUIRED")
        bus.publish("  RATE_LIMITED  ")

        let firstResult = await firstTask.value
        let secondResult = await secondTask.value
        XCTAssertEqual(firstResult, ["APP_UPDATE_REQUIRED", "RATE_LIMITED"])
        XCTAssertEqual(secondResult, ["APP_UPDATE_REQUIRED", "RATE_LIMITED"])
    }

    func testPublishErrorBodyExtractsCodeFromPlainAndCompressedBodies() throws {
        let bus = ApiErrorCodes()
        let valid = Data(#"{"code":"APP_UPDATE_REQUIRED","message":"Update","fieldErrors":[],"traceId":"t1"}"#.utf8)
        XCTAssertEqual(bus.publishErrorBody(valid), "APP_UPDATE_REQUIRED")

        let gzipped = try Self.makeGzipData(valid)
        XCTAssertEqual(bus.publishErrorBody(gzipped, contentEncoding: "gzip"), "APP_UPDATE_REQUIRED")
        XCTAssertEqual(bus.publishErrorBody(gzipped, contentEncoding: nil), "APP_UPDATE_REQUIRED")

        let rawDeflate = try Self.makeRawDeflateData(valid)
        XCTAssertEqual(bus.publishErrorBody(rawDeflate, contentEncoding: "deflate"), "APP_UPDATE_REQUIRED")

        let missingCode = Data(#"{"message":"No code"}"#.utf8)
        XCTAssertNil(bus.publishErrorBody(missingCode))

        let blankCode = Data(#"{"code":"   "}"#.utf8)
        XCTAssertNil(bus.publishErrorBody(blankCode))

        let invalidJSON = Data("not json".utf8)
        XCTAssertNil(bus.publishErrorBody(invalidJSON))
        XCTAssertNil(bus.publishErrorBody(Data()))
    }

    func testMiddlewarePublishesErrorCodeWithoutConsumingPlainOrLargeErrorBody() async throws {
        let bus = ApiErrorCodes()
        let stream = bus.stream()
        let receivedTask = Task<String?, Never> {
            for await code in stream {
                return code
            }
            return nil
        }
        await Task.yield()

        let middleware = AppBuildHeaderMiddleware(
            allowedOrigins: [URL(string: "https://api.thi360.test")!],
            buildInfo: AppBuildInfo(build: 100, version: "1.0.2"),
            apiErrorCodes: bus
        )

        let payload = Data(#"{"code":"APP_UPDATE_REQUIRED","message":"Please update","fieldErrors":[],"traceId":"tr-1"}"#.utf8)
        let request = HTTPRequest(method: .get, scheme: nil, authority: nil, path: "/api/v1/me")
        let (response, responseBody) = try await middleware.intercept(
            request,
            body: nil,
            baseURL: URL(string: "https://api.thi360.test")!,
            operationID: "me"
        ) { _, _, _ in
            (HTTPResponse(status: HTTPResponse.Status(code: 410)), HTTPBody(payload))
        }

        XCTAssertEqual(response.status.code, 410)
        let unwrappedBody = try XCTUnwrap(responseBody)
        let downstreamBytes = try await Data(collecting: unwrappedBody, upTo: 65_536)
        XCTAssertEqual(downstreamBytes, payload)

        let emitted = await receivedTask.value
        XCTAssertEqual(emitted, "APP_UPDATE_REQUIRED")

        // Large error body (> 64 KiB) must still be replayed intact to downstream caller.
        let largePayload = Data(repeating: 0x41, count: 70_000)
        let (largeResp, largeBody) = try await middleware.intercept(
            request,
            body: nil,
            baseURL: URL(string: "https://api.thi360.test")!,
            operationID: "me"
        ) { _, _, _ in
            (HTTPResponse(status: .internalServerError), HTTPBody(largePayload))
        }
        XCTAssertEqual(largeResp.status.code, 500)
        let replayedLarge = try await Data(collecting: XCTUnwrap(largeBody), upTo: 100_000)
        XCTAssertEqual(replayedLarge.count, 70_000)
    }

    func testImageLoaderAndAttemptAssetSourcePublishApiErrorCodes() async throws {
        let bus = ApiErrorCodes()
        let stream = bus.stream()
        let receivedTask = Task<[String], Never> {
            var codes: [String] = []
            for await code in stream {
                codes.append(code)
                if codes.count == 2 { break }
            }
            return codes
        }
        await Task.yield()

        final class ErrorImageFetcher: ImageDataFetching {
            func fetch(_ request: URLRequest) async throws -> (Data, Int) {
                (Data(#"{"code":"APP_UPDATE_REQUIRED"}"#.utf8), 410)
            }
        }

        let apiOrigin = URL(string: "https://api.thi360.test")!
        let tokenStore = InMemoryTokenStore()
        let loader = ImageLoader(
            apiBaseURL: apiOrigin,
            tokenStore: tokenStore,
            fetcher: ErrorImageFetcher(),
            apiErrorCodes: bus
        )
        _ = try? await loader.loadImage(from: URL(string: "https://api.thi360.test/api/v1/public/cover")!, authenticated: false)

        let transport = ContractFakeTransport()
        transport.register(method: .get, path: "/api/v1/attempts/att-1/assets/a1") { _ in
            (HTTPResponse(status: HTTPResponse.Status(code: 410)), HTTPBody(Data(#"{"code":"APP_UPDATE_REQUIRED"}"#.utf8)))
        }
        let apiClient = MobileAPIClient(
            serverURL: apiOrigin,
            tokenStore: tokenStore,
            transport: transport,
            apiErrorCodes: bus,
            localeProvider: { .vi }
        )
        let assetSource = AttemptAssetSource(
            attemptId: "att-1",
            serverURL: apiOrigin,
            tokenStore: tokenStore,
            refresher: apiClient.refresher,
            transport: transport,
            apiErrorCodes: bus
        )
        _ = try? await assetSource.data(for: .attempt(assetId: "a1"))

        let codes = await receivedTask.value
        XCTAssertEqual(codes, ["APP_UPDATE_REQUIRED", "APP_UPDATE_REQUIRED"])
    }

    private static func makeRawDeflateData(_ input: Data) throws -> Data {
        try (input as NSData).compressed(using: .zlib) as Data
    }

    private static func makeGzipData(_ input: Data) throws -> Data {
        let rawDeflate = try makeRawDeflateData(input)
        var gzip = Data([0x1F, 0x8B, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x03])
        gzip.append(rawDeflate)
        gzip.append(Data(repeating: 0x00, count: 8))
        return gzip
    }
}
