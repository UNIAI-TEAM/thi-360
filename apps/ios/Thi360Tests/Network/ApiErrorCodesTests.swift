import Compression
import Darwin
import Foundation
import HTTPTypes
import OpenAPIRuntime
import OpenAPIURLSession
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
        transport.register(method: .get, path: "/api/v1/me/attempts/att-1/assets/a1") { _ in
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
        _ = try? await assetSource.load(.attempt(assetId: "a1"))

        let codes = await receivedTask.value
        XCTAssertEqual(codes, ["APP_UPDATE_REQUIRED", "APP_UPDATE_REQUIRED"])
    }

    func testImageLoaderIgnoresErrorCodesFromThirdPartyOriginWhilePublishingFromApiOrigin() async throws {
        final class ErrorImageFetcher: ImageDataFetching {
            func fetch(_ request: URLRequest) async throws -> (Data, Int) {
                (Data(#"{"code":"APP_UPDATE_REQUIRED"}"#.utf8), 410)
            }
        }

        let apiOrigin = URL(string: "https://api.thi360.test")!
        let bus = ApiErrorCodes()
        let stream = bus.stream()
        let firstCodeTask = Task<String?, Never> {
            for await code in stream { return code }
            return nil
        }
        await Task.yield()

        let loader = ImageLoader(
            apiBaseURL: apiOrigin,
            tokenStore: InMemoryTokenStore(),
            fetcher: ErrorImageFetcher(),
            apiErrorCodes: bus
        )

        _ = try? await loader.loadImage(
            from: URL(string: "https://cdn.other.example/cover.png")!,
            authenticated: false
        )
        _ = try? await loader.loadImage(
            from: URL(string: "https://api.thi360.test/static/cover.png")!,
            authenticated: false
        )

        let unexpectedCode = await Self.firstValue(from: firstCodeTask, timeoutSeconds: 0.25)
        XCTAssertNil(
            unexpectedCode,
            "ImageLoader must ignore error codes from third-party origins or non-/api/v1 paths"
        )

        let apiStream = bus.stream()
        let apiCodeTask = Task<String?, Never> {
            for await code in apiStream { return code }
            return nil
        }
        await Task.yield()

        _ = try? await loader.loadImage(
            from: URL(string: "https://api.thi360.test/api/v1/public/cover")!,
            authenticated: false
        )
        let apiCode = await Self.firstValue(from: apiCodeTask, timeoutSeconds: 1.0)
        XCTAssertEqual(
            apiCode,
            "APP_UPDATE_REQUIRED",
            "ImageLoader must still publish error codes from apiBaseURL /api/v1 responses"
        )
    }

    func testRealURLSessionAutoDecompressedGzipErrorResponsePublishesErrorCode() async throws {
        let payload = Data(#"{"code":"APP_UPDATE_REQUIRED","message":"Update required","fieldErrors":[],"traceId":"tr-gzip"}"#.utf8)
        let gzipped = try Self.makeValidGzipData(payload)
        let server = try LocalGzipHTTPServer(statusLine: "410 Gone", gzipBody: gzipped)
        defer { server.stop() }

        let baseURL = URL(string: "http://127.0.0.1:\(server.port)")!

        // Path 1: real URLSession via URLSessionAppearanceFetcher (auto-decompresses gzip while preserving Content-Encoding).
        let appearanceBus = ApiErrorCodes()
        let appearanceStream = appearanceBus.stream()
        let appearanceReceived = Task<String?, Never> {
            for await code in appearanceStream { return code }
            return nil
        }
        await Task.yield()

        let fetcher = URLSessionAppearanceFetcher(webBaseURL: baseURL, apiErrorCodes: appearanceBus)
        let fetchResult = await fetcher.fetch(ifNoneMatch: nil)
        XCTAssertEqual(fetchResult, .unavailable)

        let appearanceCode = await Self.firstValue(from: appearanceReceived, timeoutSeconds: 1.0)
        XCTAssertEqual(
            appearanceCode,
            "APP_UPDATE_REQUIRED",
            "URLSessionAppearanceFetcher must publish error code when URLSession auto-decompresses gzip keeping Content-Encoding header"
        )

        // Path 2: real URLSession via MobileAPIClient (URLSessionTransport + AppBuildHeaderMiddleware).
        let apiBus = ApiErrorCodes()
        let apiStream = apiBus.stream()
        let apiReceived = Task<String?, Never> {
            for await code in apiStream { return code }
            return nil
        }
        await Task.yield()

        let session = URLSession(configuration: .ephemeral)
        defer { session.invalidateAndCancel() }
        let apiClient = MobileAPIClient(
            serverURL: baseURL,
            tokenStore: InMemoryTokenStore(),
            transport: URLSessionTransport(configuration: .init(session: session)),
            apiErrorCodes: apiBus,
            localeProvider: { .vi }
        )
        _ = try? await apiClient.login(identifier: "student01", password: "wrong")

        let apiCode = await Self.firstValue(from: apiReceived, timeoutSeconds: 1.0)
        XCTAssertEqual(
            apiCode,
            "APP_UPDATE_REQUIRED",
            "MobileAPIClient via URLSessionTransport must publish error code when URLSession auto-decompresses gzip keeping Content-Encoding header"
        )
    }

    func testPublishErrorBodyHandlesPreDecompressedHeadersOversizedPlainJSONAndRetryAfterMiddleware() async throws {
        let bus = ApiErrorCodes()
        let plain = Data(#"{"code":"APP_UPDATE_REQUIRED","message":"Update","fieldErrors":[],"traceId":"t2"}"#.utf8)

        XCTAssertEqual(bus.publishErrorBody(plain, contentEncoding: "gzip"), "APP_UPDATE_REQUIRED")
        XCTAssertEqual(bus.publishErrorBody(plain, contentEncoding: "deflate"), "APP_UPDATE_REQUIRED")
        XCTAssertEqual(bus.publishErrorBody(plain, contentEncoding: "br"), "APP_UPDATE_REQUIRED")

        // Plain JSON exceeding 64 KiB cap must be ignored safely.
        let padding = String(repeating: "x", count: 70_000)
        let oversized = Data(#"{"code":"APP_UPDATE_REQUIRED","message":""#.utf8)
            + Data(padding.utf8)
            + Data(#""}"#.utf8)
        XCTAssertNil(bus.publishErrorBody(oversized, contentEncoding: nil))

        // RetryAfterMiddleware strips Content-Encoding when rewriting JSON body, and AppBuildHeaderMiddleware publishes code.
        let middlewareBus = ApiErrorCodes()
        let stream = middlewareBus.stream()
        let receivedTask = Task<String?, Never> {
            for await code in stream { return code }
            return nil
        }
        await Task.yield()

        let appMiddleware = AppBuildHeaderMiddleware(
            allowedOrigins: [URL(string: "https://api.thi360.test")!],
            buildInfo: AppBuildInfo(build: 100, version: "1.0.2"),
            apiErrorCodes: middlewareBus
        )
        let retryAfterMiddleware = RetryAfterMiddleware()
        let request = HTTPRequest(method: .get, scheme: nil, authority: nil, path: "/api/v1/me")
        let baseURL = URL(string: "https://api.thi360.test")!

        var headers = HTTPFields()
        headers[HTTPField.Name("Content-Encoding")!] = "gzip"
        headers[HTTPField.Name("Retry-After")!] = "5"
        let rateLimitedJSON = Data(#"{"code":"RATE_LIMITED","message":"Slow down","fieldErrors":[],"traceId":"tr-rl"}"#.utf8)

        let (finalResponse, _) = try await appMiddleware.intercept(
            request,
            body: nil,
            baseURL: baseURL,
            operationID: "me"
        ) { req, reqBody, url in
            try await retryAfterMiddleware.intercept(req, body: reqBody, baseURL: url, operationID: "me") { _, _, _ in
                (HTTPResponse(status: .tooManyRequests, headerFields: headers), HTTPBody(rateLimitedJSON))
            }
        }

        XCTAssertNil(
            finalResponse.headerFields[HTTPField.Name("Content-Encoding")!],
            "RetryAfterMiddleware must remove Content-Encoding after rewriting plain JSON body"
        )
        let emitted = await Self.firstValue(from: receivedTask, timeoutSeconds: 1.0)
        XCTAssertEqual(emitted, "RATE_LIMITED")
    }

    private static func firstValue(from task: Task<String?, Never>, timeoutSeconds: TimeInterval) async -> String? {
        let winner = await withTaskGroup(of: String?.self) { group in
            group.addTask {
                await withTaskCancellationHandler {
                    await task.value
                } onCancel: {
                    task.cancel()
                }
            }
            group.addTask {
                try? await Task.sleep(nanoseconds: UInt64(timeoutSeconds * 1_000_000_000))
                return nil
            }
            let first = await group.next() ?? nil
            group.cancelAll()
            return first
        }
        task.cancel()
        return winner
    }

    private static func makeRawDeflateData(_ input: Data) throws -> Data {
        try (input as NSData).compressed(using: .zlib) as Data
    }

    private static func makeGzipData(_ input: Data) throws -> Data {
        try makeValidGzipData(input)
    }

    private static func makeValidGzipData(_ input: Data) throws -> Data {
        let rawDeflate = try makeRawDeflateData(input)
        var gzip = Data([0x1F, 0x8B, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x03])
        gzip.append(rawDeflate)
        var crc = ieeeCRC32(input).littleEndian
        var isize = UInt32(truncatingIfNeeded: input.count).littleEndian
        withUnsafeBytes(of: &crc) { gzip.append(contentsOf: $0) }
        withUnsafeBytes(of: &isize) { gzip.append(contentsOf: $0) }
        return gzip
    }

    private static func ieeeCRC32(_ data: Data) -> UInt32 {
        var crc: UInt32 = 0xFFFF_FFFF
        for byte in data {
            crc ^= UInt32(byte)
            for _ in 0..<8 {
                if (crc & 1) != 0 {
                    crc = (crc >> 1) ^ 0xEDB8_8320
                } else {
                    crc >>= 1
                }
            }
        }
        return crc ^ 0xFFFF_FFFF
    }
}

private final class LocalGzipHTTPServer: @unchecked Sendable {
    let port: UInt16
    private let listenFD: Int32
    private let queue = DispatchQueue(label: "test.local.gzip.http.server", qos: .userInitiated)
    private let lock = NSLock()
    private var stopped = false

    init(statusLine: String, gzipBody: Data) throws {
        let fd = Darwin.socket(AF_INET, SOCK_STREAM, IPPROTO_TCP)
        guard fd >= 0 else {
            throw NSError(domain: NSPOSIXErrorDomain, code: Int(errno))
        }
        var yes: Int32 = 1
        Darwin.setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &yes, socklen_t(MemoryLayout<Int32>.size))

        var addr = sockaddr_in()
        addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = 0
        addr.sin_addr = in_addr(s_addr: inet_addr("127.0.0.1"))

        let bindResult = withUnsafePointer(to: &addr) { ptr in
            ptr.withMemoryRebound(to: sockaddr.self, capacity: 1) { sockPtr in
                Darwin.bind(fd, sockPtr, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }
        guard bindResult == 0 else {
            Darwin.close(fd)
            throw NSError(domain: NSPOSIXErrorDomain, code: Int(errno))
        }

        guard Darwin.listen(fd, 8) == 0 else {
            Darwin.close(fd)
            throw NSError(domain: NSPOSIXErrorDomain, code: Int(errno))
        }

        var boundAddr = sockaddr_in()
        var addrLen = socklen_t(MemoryLayout<sockaddr_in>.size)
        let nameResult = withUnsafeMutablePointer(to: &boundAddr) { ptr in
            ptr.withMemoryRebound(to: sockaddr.self, capacity: 1) { sockPtr in
                Darwin.getsockname(fd, sockPtr, &addrLen)
            }
        }
        guard nameResult == 0 else {
            Darwin.close(fd)
            throw NSError(domain: NSPOSIXErrorDomain, code: Int(errno))
        }

        self.listenFD = fd
        self.port = UInt16(bigEndian: boundAddr.sin_port)

        let header = "HTTP/1.1 \(statusLine)\r\n"
            + "Content-Type: application/json\r\n"
            + "Content-Encoding: gzip\r\n"
            + "Content-Length: \(gzipBody.count)\r\n"
            + "Connection: close\r\n\r\n"
        var responseData = Data(header.utf8)
        responseData.append(gzipBody)

        queue.async { [weak self] in
            self?.acceptLoop(responseData: responseData)
        }
    }

    private func acceptLoop(responseData: Data) {
        while true {
            let clientFD = Darwin.accept(listenFD, nil, nil)
            if clientFD < 0 {
                break
            }
            var buffer = [UInt8](repeating: 0, count: 4096)
            _ = Darwin.read(clientFD, &buffer, buffer.count)
            responseData.withUnsafeBytes { raw in
                guard let base = raw.baseAddress else { return }
                var written = 0
                while written < raw.count {
                    let n = Darwin.write(clientFD, base.advanced(by: written), raw.count - written)
                    if n <= 0 { break }
                    written += n
                }
            }
            Darwin.close(clientFD)
        }
    }

    func stop() {
        lock.lock()
        defer { lock.unlock() }
        guard !stopped else { return }
        stopped = true
        Darwin.shutdown(listenFD, SHUT_RDWR)
        Darwin.close(listenFD)
    }
}
