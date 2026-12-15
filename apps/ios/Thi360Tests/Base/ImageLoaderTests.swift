import Foundation
import HTTPTypes
import OpenAPIRuntime
import UIKit
import XCTest
@testable import Thi360

final class ImageLoaderTests: XCTestCase {
    private static func makeSamplePNGData() throws -> Data {
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8))
        let image = renderer.image { context in
            UIColor.systemGreen.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
        }
        return try XCTUnwrap(image.pngData())
    }

    func testAttachesBearerOnlyForApiHostAndClearsMemoryCacheOnLogout() async throws {
        let pngData = try Self.makeSamplePNGData()
        let tokenStore = InMemoryTokenStore(
            initialTokens: SessionTokens(
                accessToken: "img-access-token",
                refreshToken: "img-refresh-token",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "student.demo",
                accountId: "acc-1"
            )
        )

        let transport = ContractFakeTransport()
        transport.register(method: .get, path: "/api/v1/assets/avatar.png") { _ in
            var fields = HTTPFields()
            fields[.contentType] = "image/png"
            return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngData))
        }
        transport.register(method: .get, path: "/public/banner.png") { _ in
            var fields = HTTPFields()
            fields[.contentType] = "image/png"
            return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngData))
        }
        transport.register(method: .get, path: "/api/v1/public/storefront/covers/cover-1.png") { _ in
            var fields = HTTPFields()
            fields[.contentType] = "image/png"
            return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngData))
        }
        transport.register(method: .get, path: "/api/v1/assets/avatar-noauth.png") { _ in
            var fields = HTTPFields()
            fields[.contentType] = "image/png"
            return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngData))
        }

        let apiBase = URL(string: "https://api.thi360.test")!
        let loader = ImageLoader(
            apiBaseURL: apiBase,
            tokenStore: tokenStore,
            fetcher: ClientTransportImageDataFetcher(transport: transport)
        )

        XCTAssertTrue(loader.shouldAttachBearer(for: URL(string: "https://api.thi360.test/api/v1/assets/avatar.png")!))
        XCTAssertFalse(loader.shouldAttachBearer(for: URL(string: "http://api.thi360.test:443/api/v1/assets/avatar.png")!))
        XCTAssertFalse(loader.shouldAttachBearer(for: URL(string: "https://api.thi360.test:8443/api/v1/assets/avatar.png")!))
        XCTAssertFalse(loader.shouldAttachBearer(for: URL(string: "https://api.thi360.test/api/v1/public/storefront/covers/cover-1.png")!))
        XCTAssertFalse(loader.shouldAttachBearer(for: URL(string: "https://cdn.example.com/public/banner.png")!))

        let first = try await loader.loadImage(from: "/api/v1/assets/avatar.png")
        XCTAssertGreaterThan(first.size.width, 0)
        let second = try await loader.loadImage(from: "/api/v1/assets/avatar.png")
        XCTAssertGreaterThan(second.size.width, 0)

        let apiRequests = transport.requests(method: .get, path: "/api/v1/assets/avatar.png")
        XCTAssertEqual(apiRequests.count, 1, "Second read must hit NSCache without extra network call")
        XCTAssertEqual(apiRequests.first?.header(.authorization), "Bearer img-access-token")

        _ = try await loader.loadImage(from: "/api/v1/public/storefront/covers/cover-1.png")
        let publicCoverRequests = transport.requests(method: .get, path: "/api/v1/public/storefront/covers/cover-1.png")
        XCTAssertEqual(publicCoverRequests.count, 1)
        XCTAssertNil(
            publicCoverRequests.first?.header(.authorization),
            "Public storefront cover URL must never receive Authorization header"
        )

        _ = try await loader.loadImage(from: "/api/v1/assets/avatar-noauth.png", authenticated: false)
        let optOutRequests = transport.requests(method: .get, path: "/api/v1/assets/avatar-noauth.png")
        XCTAssertEqual(optOutRequests.count, 1)
        XCTAssertNil(optOutRequests.first?.header(.authorization))

        _ = try await loader.loadImage(from: "https://cdn.example.com/public/banner.png")
        let foreignRequests = transport.requests(method: .get, path: "/public/banner.png")
        XCTAssertEqual(foreignRequests.count, 1)
        XCTAssertNil(foreignRequests.first?.header(.authorization), "Foreign host must never receive Bearer token")

        let cleanup = SessionCleanup(
            storeProvider: AccountScopedStoreProvider(
                rootDirectoryURL: FileManager.default.temporaryDirectory
                    .appendingPathComponent("img-cleanup-\(UUID().uuidString)", isDirectory: true)
            )
        )
        await cleanup.register(loader)
        await cleanup.runLogout(accountId: "acc-1")

        XCTAssertNil(loader.cachedImage(for: URL(string: "https://api.thi360.test/api/v1/assets/avatar.png")!))
        _ = try await loader.loadImage(from: "/api/v1/assets/avatar.png")
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/assets/avatar.png"), 2)
    }

    func testRefreshesOnceAndRetriesOn401ForAuthenticatedImage() async throws {
        let pngData = try Self.makeSamplePNGData()
        let refreshData = try ContractFixtureLoader.loadAuthFixture("refresh-200.json")
        let tokenStore = InMemoryTokenStore(
            initialTokens: SessionTokens(
                accessToken: "expired-img-token",
                refreshToken: "valid-refresh-token",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                accountId: "acc-1"
            )
        )

        let transport = ContractFakeTransport()
        transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/refresh", statusCode: 200, data: refreshData)
        transport.enqueue(method: .get, path: "/api/v1/assets/question-1.png", handlers: [
            { _ in ContractFakeTransport.emptyResponse(statusCode: 401) },
            { req in
                XCTAssertEqual(req.header(.authorization), "Bearer fixture-access-token")
                var fields = HTTPFields()
                fields[.contentType] = "image/png"
                return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngData))
            }
        ])

        let client = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        let loader = ImageLoader(
            apiBaseURL: client.serverURL,
            tokenStore: tokenStore,
            refresher: client.refresher,
            fetcher: ClientTransportImageDataFetcher(transport: transport)
        )

        let image = try await loader.loadImage(from: "/api/v1/assets/question-1.png")
        XCTAssertGreaterThan(image.size.width, 0)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/auth/mobile/refresh"), 1)
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/assets/question-1.png"), 2)
    }

    func testPublicImageRequiresNoSessionAndSurvivesLogoutAndSessionSwitch() async throws {
        let pngData = try Self.makeSamplePNGData()
        let tokenStore = CountingTokenStore(initialTokens: nil)
        let transport = ContractFakeTransport()
        for path in [
            "/api/v1/assets/public-optout.png",
            "/api/v1/public/storefront/covers/cover-1.png",
            "/api/v1/assets/private-user-a.png"
        ] {
            transport.register(method: .get, path: path) { _ in
                var fields = HTTPFields()
                fields[.contentType] = "image/png"
                return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngData))
            }
        }

        let client = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        let loader = ImageLoader(
            apiBaseURL: client.serverURL,
            tokenStore: tokenStore,
            refresher: client.refresher,
            fetcher: ClientTransportImageDataFetcher(transport: transport)
        )

        let publicOptOutURL = try XCTUnwrap(loader.resolveURL("/api/v1/assets/public-optout.png"))
        let publicCoverURL = try XCTUnwrap(loader.resolveURL("/api/v1/public/storefront/covers/cover-1.png"))
        let privateURL = try XCTUnwrap(loader.resolveURL("/api/v1/assets/private-user-a.png"))

        _ = try await loader.loadImage(from: publicOptOutURL, authenticated: false)
        _ = try await loader.loadImage(from: publicCoverURL, authenticated: true)
        XCTAssertEqual(tokenStore.readCount, 0, "Public images must not read token store or require an active session")
        XCTAssertNotNil(loader.cachedImage(for: publicOptOutURL))
        XCTAssertNotNil(loader.cachedImage(for: publicCoverURL))

        try tokenStore.write(
            SessionTokens(
                accessToken: "userA-access",
                refreshToken: "userA-refresh",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "userA",
                accountId: "acc-1"
            )
        )
        _ = try await loader.loadImage(from: privateURL, authenticated: true)
        XCTAssertNotNil(loader.cachedImage(for: privateURL))

        let cleanup = SessionCleanup(
            storeProvider: AccountScopedStoreProvider(
                rootDirectoryURL: FileManager.default.temporaryDirectory
                    .appendingPathComponent("img-public-cleanup-\(UUID().uuidString)", isDirectory: true)
            )
        )
        await cleanup.register(loader)
        await cleanup.runLogout(accountId: "acc-1")
        client.principalStore.reset()

        let readsAfterLogout = tokenStore.readCount
        XCTAssertNil(loader.cachedImage(for: privateURL))
        XCTAssertNotNil(
            loader.cachedImage(for: publicOptOutURL),
            "Public image (authenticated: false) must not be evicted by logout or session switch"
        )
        XCTAssertNotNil(
            loader.cachedImage(for: publicCoverURL),
            "Public storefront cover must not be evicted by logout or session switch"
        )
        _ = try await loader.loadImage(from: publicOptOutURL, authenticated: false)
        _ = try await loader.loadImage(from: publicCoverURL, authenticated: true)
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/assets/public-optout.png"), 1)
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/public/storefront/covers/cover-1.png"), 1)
        XCTAssertEqual(tokenStore.readCount, readsAfterLogout)
    }

    func testSameSessionTokenRefreshPreservesCachedImageWithoutReadingTokenStoreOnCacheHit() async throws {
        let pngData = try Self.makeSamplePNGData()
        let refreshData = try ContractFixtureLoader.loadAuthFixture("refresh-200.json")
        let tokenStore = CountingTokenStore(
            initialTokens: SessionTokens(
                accessToken: "access-before-refresh",
                refreshToken: "valid-refresh-token",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "userA",
                accountId: "acc-1"
            )
        )
        let transport = ContractFakeTransport()
        transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/refresh", statusCode: 200, data: refreshData)
        transport.register(method: .get, path: "/api/v1/assets/avatar-same-session.png") { _ in
            var fields = HTTPFields()
            fields[.contentType] = "image/png"
            return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngData))
        }

        let client = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        let loader = ImageLoader(
            apiBaseURL: client.serverURL,
            tokenStore: tokenStore,
            refresher: client.refresher,
            fetcher: ClientTransportImageDataFetcher(transport: transport)
        )
        let avatarURL = try XCTUnwrap(loader.resolveURL("/api/v1/assets/avatar-same-session.png"))

        _ = try await loader.loadImage(from: avatarURL, authenticated: true)
        let readsAfterInitialLoad = tokenStore.readCount
        XCTAssertNotNil(loader.cachedImage(for: avatarURL))
        _ = try await loader.loadImage(from: avatarURL, authenticated: true)
        XCTAssertEqual(
            tokenStore.readCount,
            readsAfterInitialLoad,
            "Cache hit must not read Keychain/TokenStore"
        )
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/assets/avatar-same-session.png"), 1)

        let refreshed = try await client.refresher.refreshIfNeeded(failedAccessToken: "access-before-refresh")
        XCTAssertEqual(refreshed.accessToken, "fixture-access-token")

        let readsAfterRefresh = tokenStore.readCount
        XCTAssertNotNil(
            loader.cachedImage(for: avatarURL),
            "Cached image from the same session must stay valid after rotating token refresh"
        )
        _ = try await loader.loadImage(from: avatarURL, authenticated: true)
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/assets/avatar-same-session.png"), 1)
        XCTAssertEqual(
            tokenStore.readCount,
            readsAfterRefresh,
            "Cache hit after same-session token refresh must not read Keychain/TokenStore"
        )
    }

    func testClearMemoryCacheWipesAuthenticatedImagesButPreservesPublicImages() async throws {
        let pngData = try Self.makeSamplePNGData()
        let tokenStore = CountingTokenStore(
            initialTokens: SessionTokens(
                accessToken: "userA-access",
                refreshToken: "userA-refresh",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "userA",
                accountId: "acc-1"
            )
        )
        let privatePath = "/api/v1/assets/private-clear-r2.png"
        let publicOptOutPath = "/api/v1/assets/public-optout-clear-r2.png"
        let publicCoverPath = "/api/v1/public/storefront/covers/cover-clear-r2.png"
        let transport = ContractFakeTransport()
        for path in [privatePath, publicOptOutPath, publicCoverPath] {
            transport.register(method: .get, path: path) { _ in
                var fields = HTTPFields()
                fields[.contentType] = "image/png"
                return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngData))
            }
        }

        let client = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        let loader = ImageLoader(
            apiBaseURL: client.serverURL,
            tokenStore: tokenStore,
            refresher: client.refresher,
            fetcher: ClientTransportImageDataFetcher(transport: transport)
        )

        let privateURL = try XCTUnwrap(loader.resolveURL(privatePath))
        let publicOptOutURL = try XCTUnwrap(loader.resolveURL(publicOptOutPath))
        let publicCoverURL = try XCTUnwrap(loader.resolveURL(publicCoverPath))

        _ = try await loader.loadImage(from: privateURL, authenticated: true)
        _ = try await loader.loadImage(from: publicOptOutURL, authenticated: false)
        _ = try await loader.loadImage(from: publicCoverURL, authenticated: true)
        XCTAssertNotNil(loader.cachedImage(for: privateURL))
        XCTAssertNotNil(loader.cachedImage(for: publicOptOutURL))
        XCTAssertNotNil(loader.cachedImage(for: publicCoverURL))

        loader.clearMemoryCache()

        XCTAssertNil(loader.cachedImage(for: privateURL), "clearMemoryCache must wipe authenticated image cache")
        XCTAssertNotNil(
            loader.cachedImage(for: publicOptOutURL),
            "clearMemoryCache must preserve public (authenticated: false) image cache by default"
        )
        XCTAssertNotNil(
            loader.cachedImage(for: publicCoverURL),
            "clearMemoryCache must preserve /api/v1/public/ image cache by default"
        )

        _ = try await loader.loadImage(from: publicOptOutURL, authenticated: false)
        _ = try await loader.loadImage(from: publicCoverURL, authenticated: true)
        XCTAssertEqual(transport.callCount(method: .get, path: publicOptOutPath), 1)
        XCTAssertEqual(transport.callCount(method: .get, path: publicCoverPath), 1)

        _ = try await loader.loadImage(from: privateURL, authenticated: true)
        XCTAssertEqual(transport.callCount(method: .get, path: privatePath), 2)
    }
}

private final class CountingTokenStore: TokenStore, @unchecked Sendable {
    private let lock = NSLock()
    private var tokens: SessionTokens?
    private var reads = 0

    init(initialTokens: SessionTokens?) {
        self.tokens = initialTokens
    }

    var readCount: Int {
        lock.withLock { reads }
    }

    func read() throws -> SessionTokens? {
        lock.withLock {
            reads += 1
            return tokens
        }
    }

    func write(_ tokens: SessionTokens) throws {
        lock.withLock {
            self.tokens = tokens
        }
    }

    func clear() throws {
        lock.withLock {
            self.tokens = nil
        }
    }
}
