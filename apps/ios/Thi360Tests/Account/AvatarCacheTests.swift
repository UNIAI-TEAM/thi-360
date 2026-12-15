import Foundation
import HTTPTypes
import OpenAPIRuntime
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class AvatarCacheTests: XCTestCase {
    private let avatarPathA = "/api/v1/avatars/00000000-0000-7000-8000-000000000001"

    func testSameAssetIdHitsMemoryCacheLogoutWipesCacheAndUserBNeverSeesUserAAvatar() async throws {
        URLCache.shared.removeAllCachedResponses()
        let pngA = try ProfileFixtureHelper.makeSamplePNG(width: 24, height: 24, color: .systemRed)
        let userAProfile = try ContractFixtureLoader.loadApiFixture("me-profile-200-avatar-pending-email.json")
        let userBProfile = try ContractFixtureLoader.loadApiFixture("me-profile-200-no-email.json")
        let userBLogin = try ContractFixtureLoader.loadAuthFixture("login-200.json")
        let meData = try ContractFixtureLoader.loadApiFixture("me-200.json")

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens(username: "userA", accountId: "acc-A", accessToken: "token-A", refreshToken: "refresh-A")
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: userAProfile)
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meData)
            transport.register(method: .get, path: avatarPathA) { _ in
                var fields = HTTPFields()
                fields[.contentType] = "image/png"
                return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngA))
            }
            transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
            transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: userBLogin)
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let imageLoader = ImageLoader(
            apiBaseURL: stack.sessionStore.apiClient.serverURL,
            tokenStore: stack.tokenStore,
            refresher: stack.sessionStore.apiClient.refresher,
            fetcher: ClientTransportImageDataFetcher(transport: stack.transport)
        )
        await stack.sessionCleanup.register(imageLoader)

        let accountVM = AccountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager
        )
        await accountVM.ensureCleanupRegistered()
        await accountVM.loadProfile()

        let resolvedURL = try XCTUnwrap(imageLoader.resolveURL(avatarPathA))
        _ = try await imageLoader.loadImage(from: avatarPathA, authenticated: true)
        _ = try await imageLoader.loadImage(from: avatarPathA, authenticated: true)
        XCTAssertEqual(
            stack.transport.callCount(method: .get, path: avatarPathA),
            1,
            "Second fetch for same assetId within session must hit memory cache with zero network calls"
        )
        XCTAssertNotNil(imageLoader.cachedImage(for: resolvedURL))
        XCTAssertNil(
            URLCache.shared.cachedResponse(for: URLRequest(url: resolvedURL)),
            "URLCache.shared must never cache authenticated avatar responses on disk or memory"
        )

        await accountVM.confirmLogout()

        XCTAssertNil(imageLoader.cachedImage(for: resolvedURL), "Logout must clear ImageLoader memory cache")
        XCTAssertNil(accountVM.loadedProfile, "Logout must wipe AccountProfileStore")
        XCTAssertNil(URLCache.shared.cachedResponse(for: URLRequest(url: resolvedURL)))

        stack.transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: userBProfile)
        try await stack.sessionStore.login(identifier: "student.noemail", password: "Password123!")
        await accountVM.loadProfile()

        XCTAssertEqual(accountVM.loadedProfile?.username, "student.noemail")
        XCTAssertNil(accountVM.loadedProfile?.avatarUrl)
        XCTAssertNil(imageLoader.cachedImage(for: resolvedURL), "User B must never see User A's cached avatar")
    }

    func testConcurrentAvatarCircleViewMountsIssueStrictlyOneGetRequestAndPopulateAllViews() async throws {
        URLCache.shared.removeAllCachedResponses()
        let pngA = try ProfileFixtureHelper.makeSamplePNG(width: 24, height: 24, color: .systemBlue)
        let gate = TestAsyncGate()

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens(username: "userA", accountId: "acc-A", accessToken: "token-A", refreshToken: "refresh-A")
        ) { transport in
            transport.register(method: .get, path: self.avatarPathA) { _ in
                await gate.enterAndWait()
                var fields = HTTPFields()
                fields[.contentType] = "image/png"
                return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngA))
            }
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let imageLoader = ImageLoader(
            apiBaseURL: stack.sessionStore.apiClient.serverURL,
            tokenStore: stack.tokenStore,
            refresher: stack.sessionStore.apiClient.refresher,
            fetcher: ClientTransportImageDataFetcher(transport: stack.transport)
        )

        let combinedView = HStack(spacing: 12) {
            AvatarCircleView(
                avatarUrl: avatarPathA,
                initials: "MA",
                size: 36,
                fontSize: 13,
                locale: .vi,
                exposeAvatarAccessibility: true,
                loaderOverride: imageLoader
            )
            AvatarCircleView(
                avatarUrl: avatarPathA,
                initials: "MA",
                size: 48,
                fontSize: 17,
                locale: .vi,
                exposeAvatarAccessibility: true,
                loaderOverride: imageLoader
            )
            AvatarCircleView(
                avatarUrl: avatarPathA,
                initials: "MA",
                size: 68,
                fontSize: 22,
                locale: .vi,
                exposeAvatarAccessibility: true,
                loaderOverride: imageLoader
            )
        }
        .environment(\.brandPalette, .defaultLight)

        let (window, controller) = ProfileFixtureHelper.host(
            combinedView,
            size: CGSize(width: 390, height: 200),
            sizeClass: .regular,
            themeMode: .light
        )
        defer { window.isHidden = true }

        await gate.waitUntilEntered()
        try await Task.sleep(nanoseconds: 80_000_000)
        XCTAssertEqual(
            stack.transport.callCount(method: .get, path: avatarPathA),
            1,
            "3 simultaneous AvatarCircleView mounts must coalesce into strictly 1 GET /api/v1/avatars/{assetId}"
        )

        await gate.release()
        let loadedLabel = ProfileStrings.text("account.profile.avatar.current", locale: .vi)
        let allRendered = await ProfileFixtureHelper.waitUntil(timeout: 5.0) {
            ProfileFixtureHelper.collectAccessibilityLabels(in: controller.view)
                .filter { $0 == loadedLabel }
                .count == 3
        }

        XCTAssertEqual(stack.transport.callCount(method: .get, path: avatarPathA), 1)
        XCTAssertTrue(
            allRendered,
            "All 3 mounted AvatarCircleView instances must render the loaded avatar after shared request completes"
        )
    }

    func testAttachedImageLoaderLogoutAndSessionResetWipePrivateAvatarButPreservePublicImages() async throws {
        URLCache.shared.removeAllCachedResponses()
        let pngPrivate = try ProfileFixtureHelper.makeSamplePNG(width: 24, height: 24, color: .systemRed)
        let pngPublic = try ProfileFixtureHelper.makeSamplePNG(width: 16, height: 16, color: .systemGreen)
        let userAProfile = try ContractFixtureLoader.loadApiFixture("me-profile-200-avatar-pending-email.json")
        let meData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let publicOptOutPath = "/api/v1/assets/public-optout-r2.png"
        let publicCoverPath = "/api/v1/public/storefront/covers/cover-r2.png"

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens(
                username: "userA",
                accountId: "acc-A",
                accessToken: "token-A",
                refreshToken: "refresh-A"
            )
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: userAProfile)
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meData)
            transport.register(method: .get, path: self.avatarPathA) { _ in
                var fields = HTTPFields()
                fields[.contentType] = "image/png"
                return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngPrivate))
            }
            for path in [publicOptOutPath, publicCoverPath] {
                transport.register(method: .get, path: path) { _ in
                    var fields = HTTPFields()
                    fields[.contentType] = "image/png"
                    return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngPublic))
                }
            }
            transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let imageLoader = ImageLoader(
            apiBaseURL: stack.sessionStore.apiClient.serverURL,
            tokenStore: stack.tokenStore,
            refresher: stack.sessionStore.apiClient.refresher,
            fetcher: ClientTransportImageDataFetcher(transport: stack.transport)
        )
        await stack.sessionCleanup.register(imageLoader)

        let accountVM = AccountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager
        )
        accountVM.attachImageLoader(imageLoader)
        await accountVM.ensureCleanupRegistered()
        await accountVM.loadProfile()

        let avatarURL = try XCTUnwrap(imageLoader.resolveURL(avatarPathA))
        let publicOptOutURL = try XCTUnwrap(imageLoader.resolveURL(publicOptOutPath))
        let publicCoverURL = try XCTUnwrap(imageLoader.resolveURL(publicCoverPath))

        _ = try await AvatarInFlightLoader.load(rawURL: avatarPathA, resolvedURL: avatarURL, using: imageLoader)
        _ = try await imageLoader.loadImage(from: publicOptOutURL, authenticated: false)
        _ = try await imageLoader.loadImage(from: publicCoverURL, authenticated: true)
        XCTAssertNotNil(imageLoader.cachedImage(for: avatarURL))
        XCTAssertNotNil(imageLoader.cachedImage(for: publicOptOutURL))
        XCTAssertNotNil(imageLoader.cachedImage(for: publicCoverURL))

        await accountVM.confirmLogout()

        XCTAssertNil(imageLoader.cachedImage(for: avatarURL), "confirmLogout must wipe private avatar cache")
        XCTAssertNotNil(
            imageLoader.cachedImage(for: publicOptOutURL),
            "confirmLogout with attachedImageLoader must preserve public (authenticated: false) image cache"
        )
        XCTAssertNotNil(
            imageLoader.cachedImage(for: publicCoverURL),
            "confirmLogout with attachedImageLoader must preserve /api/v1/public/ image cache"
        )
        _ = try await imageLoader.loadImage(from: publicOptOutURL, authenticated: false)
        _ = try await imageLoader.loadImage(from: publicCoverURL, authenticated: true)
        XCTAssertEqual(stack.transport.callCount(method: .get, path: publicOptOutPath), 1)
        XCTAssertEqual(stack.transport.callCount(method: .get, path: publicCoverPath), 1)

        try stack.tokenStore.write(
            AccountTestFactory.sampleTokens(
                username: "userB",
                accountId: "acc-B",
                accessToken: "token-B",
                refreshToken: "refresh-B"
            )
        )
        stack.sessionStore.apiClient.principalStore.reset()
        _ = try await AvatarInFlightLoader.load(rawURL: avatarPathA, resolvedURL: avatarURL, using: imageLoader)
        XCTAssertNotNil(imageLoader.cachedImage(for: avatarURL))
        XCTAssertEqual(stack.transport.callCount(method: .get, path: avatarPathA), 2)

        accountVM.resetForSessionChange()

        XCTAssertNil(imageLoader.cachedImage(for: avatarURL), "resetForSessionChange must wipe private avatar cache")
        XCTAssertNotNil(
            imageLoader.cachedImage(for: publicOptOutURL),
            "resetForSessionChange must preserve public (authenticated: false) image cache"
        )
        XCTAssertNotNil(
            imageLoader.cachedImage(for: publicCoverURL),
            "resetForSessionChange must preserve /api/v1/public/ image cache"
        )
        _ = try await imageLoader.loadImage(from: publicOptOutURL, authenticated: false)
        _ = try await imageLoader.loadImage(from: publicCoverURL, authenticated: true)
        XCTAssertEqual(stack.transport.callCount(method: .get, path: publicOptOutPath), 1)
        XCTAssertEqual(stack.transport.callCount(method: .get, path: publicCoverPath), 1)

        _ = try await AvatarInFlightLoader.load(rawURL: avatarPathA, resolvedURL: avatarURL, using: imageLoader)
        XCTAssertNotNil(imageLoader.cachedImage(for: avatarURL))
        XCTAssertEqual(stack.transport.callCount(method: .get, path: avatarPathA), 3)

        AvatarInFlightLoader.clearAllCaches()

        XCTAssertNil(imageLoader.cachedImage(for: avatarURL), "AvatarInFlightLoader.clearAllCaches must wipe private avatar cache")
        XCTAssertNotNil(
            imageLoader.cachedImage(for: publicOptOutURL),
            "AvatarInFlightLoader.clearAllCaches must preserve public (authenticated: false) image cache"
        )
        XCTAssertNotNil(
            imageLoader.cachedImage(for: publicCoverURL),
            "AvatarInFlightLoader.clearAllCaches must preserve /api/v1/public/ image cache"
        )
        _ = try await imageLoader.loadImage(from: publicOptOutURL, authenticated: false)
        _ = try await imageLoader.loadImage(from: publicCoverURL, authenticated: true)
        XCTAssertEqual(stack.transport.callCount(method: .get, path: publicOptOutPath), 1)
        XCTAssertEqual(stack.transport.callCount(method: .get, path: publicCoverPath), 1)
    }
}
