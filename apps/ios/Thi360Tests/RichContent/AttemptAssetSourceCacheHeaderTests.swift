import Foundation
import UIKit
import XCTest
@testable import Thi360

/// Unlike `RecordingAssetURLProtocol`, reports responses as storable so a session with an HTTP cache would keep them.
private final class CacheableAssetURLProtocol: URLProtocol {
    private static let lock = NSLock()
    nonisolated(unsafe) private static var statusCode = 200
    nonisolated(unsafe) private static var extraHeaders: [String: String] = [:]
    nonisolated(unsafe) private static var cacheControl = "private, max-age=1800"
    nonisolated(unsafe) private static var payload = Data()
    nonisolated(unsafe) private static var requestCount = 0

    static func configure(
        cacheControl: String,
        payload: Data,
        statusCode: Int = 200,
        extraHeaders: [String: String] = [:]
    ) {
        lock.withLock {
            self.cacheControl = cacheControl
            self.payload = payload
            self.statusCode = statusCode
            self.extraHeaders = extraHeaders
            requestCount = 0
        }
    }

    static var requests: Int {
        lock.withLock { requestCount }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let (cacheControl, payload, statusCode, extraHeaders) = Self.lock.withLock { () -> (String, Data, Int, [String: String]) in
            Self.requestCount += 1
            return (Self.cacheControl, Self.payload, Self.statusCode, Self.extraHeaders)
        }
        let response = HTTPURLResponse(
            url: request.url!,
            statusCode: statusCode,
            httpVersion: "HTTP/1.1",
            headerFields: [
                "Content-Type": statusCode == 206 ? "application/octet-stream" : "image/png",
                "Content-Length": String(payload.count),
                "Cache-Control": cacheControl,
                "Accept-Ranges": "bytes"
            ].merging(extraHeaders) { _, new in new }
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .allowed)
        client?.urlProtocol(self, didLoad: payload)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class AttemptAssetSourceCacheHeaderTests: XCTestCase {
    private let attemptId = "11111111-1111-4111-8111-111111111111"
    private let assetId = "9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b8f"

    private func makeSource(session: URLSession, cachesDir: URL) -> AttemptAssetSource {
        let tokenStore = InMemoryTokenStore(
            initialTokens: SessionTokens(
                accessToken: "cache-header-access",
                refreshToken: "cache-header-refresh",
                accessExpiresIn: 3600,
                refreshExpiresIn: 86_400,
                mustChangePassword: false,
                username: "student1",
                accountId: "acc-1"
            )
        )
        return AttemptAssetSource(
            attemptId: attemptId,
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            refresher: TokenRefresher(tokenStore: tokenStore) { _ in
                throw MobileApiError.unexpectedResponse(statusCode: 401)
            },
            session: session,
            cachesDirectoryURL: cachesDir
        )
    }

    private func pngData() -> Data {
        UIGraphicsImageRenderer(size: CGSize(width: 16, height: 16)).image { ctx in
            UIColor.systemOrange.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 16, height: 16))
        }.pngData()!
    }

    func testMaxAgeImageIsNeverWrittenToHTTPCacheAndMemoryCacheStillClears() async throws {
        let session = AttemptAssetSource.makeNoDiskCacheSession(protocolClasses: [CacheableAssetURLProtocol.self])
        XCTAssertNil(session.configuration.urlCache, "Attempt assets use a session without URLCache")
        XCTAssertEqual(session.configuration.requestCachePolicy, .reloadIgnoringLocalCacheData)

        for cacheControl in ["private, no-store", "private, max-age=1800", "private, max-age=300"] {
            let png = pngData()
            CacheableAssetURLProtocol.configure(cacheControl: cacheControl, payload: png)
            let cachesDir = FileManager.default.temporaryDirectory
                .appendingPathComponent("thi360-cache-header-\(UUID().uuidString)", isDirectory: true)
            defer { try? FileManager.default.removeItem(at: cachesDir) }
            let ref = AttemptAssetRef.attempt(assetId: assetId)

            let source = makeSource(session: session, cachesDir: cachesDir)
            let first = try await source.load(ref)
            XCTAssertEqual(first, png, cacheControl)
            XCTAssertEqual(source.cachedData(for: ref), png, "\(cacheControl): kept in the per-attempt memory cache")
            XCTAssertEqual(CacheableAssetURLProtocol.requests, 1)
            XCTAssertNil(URLCache.shared.cachedResponse(for: URLRequest(url: URL(string: "https://api.thi360.test/api/v1/me/attempts/\(attemptId)/assets/\(assetId)")!)))
            XCTAssertFalse(
                FileManager.default.fileExists(atPath: source.tempDirectoryURL.path),
                "\(cacheControl): loading an image writes nothing to disk"
            )

            source.purgeAll()
            XCTAssertNil(source.cachedData(for: ref), "\(cacheControl): leaving the player clears the memory cache")
            _ = try await source.load(ref)
            XCTAssertEqual(CacheableAssetURLProtocol.requests, 2, "\(cacheControl): after clearing, the image comes from the network, not an HTTP cache")

            let cleanup = AttemptAssetTempCleanupParticipant(cachesDirectoryURL: cachesDir)
            try await cleanup.onLogout(accountId: "acc-1")
            XCTAssertNil(source.cachedData(for: ref), "\(cacheControl): logout clears the memory cache")

            _ = try await source.load(ref)
            XCTAssertNotNil(source.cachedData(for: ref))
            try await cleanup.onAppStart()
            XCTAssertNil(source.cachedData(for: ref), "\(cacheControl): app start clears the memory cache")
            XCTAssertEqual(CacheableAssetURLProtocol.requests, 3)
        }
    }

    func testRangeResponsesAreErrorsAndNeverYieldBytes() async throws {
        let session = AttemptAssetSource.makeNoDiskCacheSession(protocolClasses: [CacheableAssetURLProtocol.self])
        let png = pngData()
        let cases: [(status: Int, payload: Data, contentRange: String)] = [
            (206, png.prefix(8), "bytes 0-7/\(png.count)"),
            (416, Data(), "bytes */\(png.count)")
        ]
        for rangeCase in cases {
            CacheableAssetURLProtocol.configure(
                cacheControl: "private, no-store",
                payload: rangeCase.payload,
                statusCode: rangeCase.status,
                extraHeaders: ["Content-Range": rangeCase.contentRange]
            )
            let cachesDir = FileManager.default.temporaryDirectory
                .appendingPathComponent("thi360-range-\(UUID().uuidString)", isDirectory: true)
            defer { try? FileManager.default.removeItem(at: cachesDir) }
            let ref = AttemptAssetRef.attempt(assetId: assetId)
            let source = makeSource(session: session, cachesDir: cachesDir)

            do {
                let data = try await source.load(ref)
                XCTFail("\(rangeCase.status) must not load as a full asset, got \(data.count) bytes")
            } catch let error as AttemptAssetError {
                XCTAssertEqual(error, .httpStatus(rangeCase.status))
            }
            XCTAssertNil(source.cachedData(for: ref), "\(rangeCase.status): nothing kept in the memory cache")
        }
    }
}
