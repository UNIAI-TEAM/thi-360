import Foundation
import HTTPTypes
import OpenAPIRuntime
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class CrossSessionReplayTests: XCTestCase {
    private static func makeLoginJSON(accessToken: String, refreshToken: String) -> Data {
        Data(
            """
            {
              "accessToken": "\(accessToken)",
              "refreshToken": "\(refreshToken)",
              "accessExpiresIn": 300,
              "refreshExpiresIn": 604800,
              "mustChangePassword": false
            }
            """.utf8
        )
    }

    func testUnauthorizedWriteOfUserANeverReplaysWithUserBTokenWhenAccountIdIsUnknown() async throws {
        let unauthorizedData = try ContractFixtureLoader.loadApiFixture("me-401-unauthenticated.json")
        let updatedProfileData = try ContractFixtureLoader.loadApiFixture("me-profile-update-200.json")
        let meUserBData = try ProfileFixtureHelper.mutateJSON("me-200.json") { dict in
            dict["id"] = ""
            dict["username"] = "userB"
        }
        let userBLoginData = Self.makeLoginJSON(accessToken: "userB-access", refreshToken: "userB-refresh")
        let writeGate = TestAsyncGate()

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: SessionTokens(
                accessToken: "userA-access",
                refreshToken: "userA-refresh",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "userA",
                accountId: nil
            )
        ) { transport in
            transport.register(method: .patch, path: "/api/v1/me/profile") { request in
                if request.header(.authorization) == "Bearer userA-access" {
                    await writeGate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(statusCode: 401, data: unauthorizedData)
                }
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: updatedProfileData)
            }
            transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
            transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: userBLoginData)
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meUserBData)
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let apiClient = stack.sessionStore.apiClient
        let writeTask = Task<Bool, Never> {
            do {
                let output = try await apiClient.authenticatedClient.updateMyProfile(
                    body: .json(.init(fullName: "User A Stale Write", phone: nil))
                )
                if case .ok = output { return true }
                return false
            } catch {
                return false
            }
        }

        await writeGate.waitUntilEntered()
        await stack.sessionStore.signOut()
        try await stack.sessionStore.login(identifier: "userB", password: "Password123!")
        XCTAssertEqual(try stack.tokenStore.read()?.accessToken, "userB-access")
        XCTAssertNil(try stack.tokenStore.read()?.accountId)

        await writeGate.release()
        let writeSucceeded = await writeTask.value

        let replayedWithUserB = stack.transport
            .requests(method: .patch, path: "/api/v1/me/profile")
            .filter { $0.header(.authorization) == "Bearer userB-access" }
        XCTAssertEqual(
            replayedWithUserB.count,
            0,
            "User A's 401 write must never replay with User B's token even when requiredAccount and accountId are nil"
        )
        XCTAssertFalse(writeSucceeded, "User A's stale write must not succeed under User B's session")
        XCTAssertEqual(stack.transport.callCount(method: .post, path: "/api/v1/auth/mobile/refresh"), 0)
        XCTAssertEqual(stack.sessionStore.state, .active, "Cancelling stale request A must not sign out User B")
        XCTAssertEqual(try stack.tokenStore.read()?.accessToken, "userB-access")
    }

    func testUnauthorizedRequestAfterSignOutAndReloginSameAccountNeverReplaysWithNewSessionToken() async throws {
        let unauthorizedData = try ContractFixtureLoader.loadApiFixture("me-401-unauthenticated.json")
        let updatedProfileData = try ContractFixtureLoader.loadApiFixture("me-profile-update-200.json")
        let meUserAData = try ProfileFixtureHelper.mutateJSON("me-200.json") { dict in
            dict["id"] = "acc-same-A"
            dict["username"] = "userA"
        }
        let session2LoginData = Self.makeLoginJSON(accessToken: "session2-access", refreshToken: "session2-refresh")
        let writeGate = TestAsyncGate()

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: SessionTokens(
                accessToken: "session1-access",
                refreshToken: "session1-refresh",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "userA",
                accountId: "acc-same-A"
            )
        ) { transport in
            transport.register(method: .patch, path: "/api/v1/me/profile") { request in
                if request.header(.authorization) == "Bearer session1-access" {
                    await writeGate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(statusCode: 401, data: unauthorizedData)
                }
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: updatedProfileData)
            }
            transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
            transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: session2LoginData)
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meUserAData)
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let apiClient = stack.sessionStore.apiClient
        let writeTask = Task<Bool, Never> {
            do {
                let output = try await apiClient.authenticatedClient.updateMyProfile(
                    body: .json(.init(fullName: "Session 1 Late Write", phone: nil))
                )
                if case .ok = output { return true }
                return false
            } catch {
                return false
            }
        }

        await writeGate.waitUntilEntered()
        await stack.sessionStore.signOut()
        try await stack.sessionStore.login(identifier: "userA", password: "Password123!")
        XCTAssertEqual(try stack.tokenStore.read()?.accessToken, "session2-access")
        XCTAssertEqual(try stack.tokenStore.read()?.accountId, "acc-same-A")

        await writeGate.release()
        let writeSucceeded = await writeTask.value

        let replayedWithSession2 = stack.transport
            .requests(method: .patch, path: "/api/v1/me/profile")
            .filter { $0.header(.authorization) == "Bearer session2-access" }
        XCTAssertEqual(
            replayedWithSession2.count,
            0,
            "Late 401 from session 1 must never replay with session 2 token after logout and re-login as the same account"
        )
        XCTAssertFalse(writeSucceeded)
        XCTAssertEqual(stack.sessionStore.state, .active)
        XCTAssertEqual(try stack.tokenStore.read()?.accessToken, "session2-access")
    }

    func testUnauthorizedRequestSentWithoutBearerNeverReplaysWithNewSessionToken() async throws {
        let unauthorizedData = try ContractFixtureLoader.loadApiFixture("me-401-unauthenticated.json")
        let updatedProfileData = try ContractFixtureLoader.loadApiFixture("me-profile-update-200.json")
        let meUserBData = try ProfileFixtureHelper.mutateJSON("me-200.json") { dict in
            dict["id"] = "acc-B"
            dict["username"] = "userB"
        }
        let userBLoginData = Self.makeLoginJSON(accessToken: "userB-access", refreshToken: "userB-refresh")

        let initialCases: [(label: String, tokens: SessionTokens?)] = [
            (
                "empty accessToken",
                SessionTokens(
                    accessToken: "",
                    refreshToken: "userA-refresh",
                    accessExpiresIn: 300,
                    refreshExpiresIn: 604_800,
                    mustChangePassword: false,
                    username: "userA",
                    accountId: "acc-A"
                )
            ),
            ("nil tokens", nil)
        ]

        for testCase in initialCases {
            let writeGate = TestAsyncGate()
            let stack = AccountTestFactory.makeContractStack(
                initialTokens: testCase.tokens
            ) { transport in
                transport.register(method: .patch, path: "/api/v1/me/profile") { request in
                    if request.header(.authorization) == nil {
                        await writeGate.enterAndWait()
                        return ContractFakeTransport.jsonResponse(statusCode: 401, data: unauthorizedData)
                    }
                    return ContractFakeTransport.jsonResponse(statusCode: 200, data: updatedProfileData)
                }
                transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: userBLoginData)
                transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meUserBData)
            }
            defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

            let apiClient = stack.sessionStore.apiClient
            let writeTask = Task<Bool, Never> {
                do {
                    let output = try await apiClient.authenticatedClient.updateMyProfile(
                        body: .json(.init(fullName: "No Bearer Write", phone: nil))
                    )
                    if case .ok = output { return true }
                    return false
                } catch {
                    return false
                }
            }

            await writeGate.waitUntilEntered()
            try await stack.sessionStore.login(identifier: "userB", password: "Password123!")
            await writeGate.release()
            let writeSucceeded = await writeTask.value

            let replayedWithUserB = stack.transport
                .requests(method: .patch, path: "/api/v1/me/profile")
                .filter { $0.header(.authorization) == "Bearer userB-access" }
            XCTAssertEqual(
                replayedWithUserB.count,
                0,
                "Request sent without Bearer (\(testCase.label)) must never replay with User B's token"
            )
            XCTAssertFalse(writeSucceeded)
            XCTAssertEqual(stack.sessionStore.state, .active)
            XCTAssertEqual(try stack.tokenStore.read()?.accessToken, "userB-access")
        }
    }

    func testInFlightRefreshOfUserADuringAccountSwitchToUserBNeverReplaysOrSignsOutUserB() async throws {
        let unauthorizedData = try ContractFixtureLoader.loadApiFixture("me-401-unauthenticated.json")
        let updatedProfileData = try ContractFixtureLoader.loadApiFixture("me-profile-update-200.json")
        let meUserBData = try ProfileFixtureHelper.mutateJSON("me-200.json") { dict in
            dict["id"] = "acc-B"
            dict["username"] = "userB"
        }
        let userBLoginData = Self.makeLoginJSON(accessToken: "userB-access", refreshToken: "userB-refresh")
        let staleRefreshAData = Self.makeLoginJSON(accessToken: "userA-stale-refreshed", refreshToken: "userA-refresh-2")
        let refreshGate = TestAsyncGate()

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: SessionTokens(
                accessToken: "userA-access",
                refreshToken: "userA-refresh",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "userA",
                accountId: "acc-A"
            )
        ) { transport in
            transport.register(method: .patch, path: "/api/v1/me/profile") { request in
                if request.header(.authorization) == "Bearer userA-access" {
                    return ContractFakeTransport.jsonResponse(statusCode: 401, data: unauthorizedData)
                }
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: updatedProfileData)
            }
            transport.register(method: .post, path: "/api/v1/auth/mobile/refresh") { _ in
                await refreshGate.enterAndWait()
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: staleRefreshAData)
            }
            transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
            transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: userBLoginData)
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meUserBData)
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let apiClient = stack.sessionStore.apiClient
        let writeTask = Task<Bool, Never> {
            do {
                let output = try await apiClient.authenticatedClient.updateMyProfile(
                    body: .json(.init(fullName: "Refresh Race Write", phone: nil))
                )
                if case .ok = output { return true }
                return false
            } catch {
                return false
            }
        }

        await refreshGate.waitUntilEntered()
        await stack.sessionStore.signOut()
        try await stack.sessionStore.login(identifier: "userB", password: "Password123!")

        await refreshGate.release()
        let writeSucceeded = await writeTask.value

        let replayed = stack.transport
            .requests(method: .patch, path: "/api/v1/me/profile")
            .filter {
                $0.header(.authorization) == "Bearer userB-access"
                    || $0.header(.authorization) == "Bearer userA-stale-refreshed"
            }
        XCTAssertEqual(replayed.count, 0, "Stale refresh completing after account switch must not replay request A")
        XCTAssertFalse(writeSucceeded)
        XCTAssertEqual(stack.sessionStore.state, .active)
        XCTAssertEqual(try stack.tokenStore.read()?.accessToken, "userB-access")
    }

    func testUnauthorizedRequestOfUserANeverCoalescesOntoUserBInFlightRefresh() async throws {
        let unauthorizedData = try ContractFixtureLoader.loadApiFixture("me-401-unauthenticated.json")
        let updatedProfileData = try ContractFixtureLoader.loadApiFixture("me-profile-update-200.json")
        let meUserBData = try ProfileFixtureHelper.mutateJSON("me-200.json") { dict in
            dict["id"] = "acc-B"
            dict["username"] = "userB"
        }
        let userBLoginData = Self.makeLoginJSON(accessToken: "userB-access-1", refreshToken: "userB-refresh-1")
        let userBRefreshedData = Self.makeLoginJSON(accessToken: "userB-access-2", refreshToken: "userB-refresh-2")
        let writeAGate = TestAsyncGate()
        let refreshBGate = TestAsyncGate()

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: SessionTokens(
                accessToken: "userA-access",
                refreshToken: "userA-refresh",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "userA",
                accountId: "acc-A"
            )
        ) { transport in
            transport.register(method: .patch, path: "/api/v1/me/profile") { request in
                if request.header(.authorization) == "Bearer userA-access" {
                    await writeAGate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(statusCode: 401, data: unauthorizedData)
                }
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: updatedProfileData)
            }
            transport.register(method: .post, path: "/api/v1/auth/mobile/refresh") { _ in
                await refreshBGate.enterAndWait()
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: userBRefreshedData)
            }
            transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
            transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: userBLoginData)
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meUserBData)
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let apiClient = stack.sessionStore.apiClient
        let writeATask = Task<Bool, Never> {
            do {
                let output = try await apiClient.authenticatedClient.updateMyProfile(
                    body: .json(.init(fullName: "User A Coalesce Write", phone: nil))
                )
                if case .ok = output { return true }
                return false
            } catch {
                return false
            }
        }

        await writeAGate.waitUntilEntered()
        await stack.sessionStore.signOut()
        try await stack.sessionStore.login(identifier: "userB", password: "Password123!")

        let refreshBTask = Task {
            try await apiClient.refresher.refreshIfNeeded(failedAccessToken: "userB-access-1")
        }
        await refreshBGate.waitUntilEntered()

        await writeAGate.release()
        await refreshBGate.release()

        let refreshedB = try await refreshBTask.value
        let writeASucceeded = await writeATask.value

        XCTAssertEqual(refreshedB.accessToken, "userB-access-2")
        let replayedWithUserB = stack.transport
            .requests(method: .patch, path: "/api/v1/me/profile")
            .filter {
                $0.header(.authorization) == "Bearer userB-access-1"
                    || $0.header(.authorization) == "Bearer userB-access-2"
            }
        XCTAssertEqual(
            replayedWithUserB.count,
            0,
            "User A's 401 must never coalesce onto User B's in-flight refresh and replay with User B's new token"
        )
        XCTAssertFalse(writeASucceeded)
        XCTAssertEqual(stack.sessionStore.state, .active)
        XCTAssertEqual(try stack.tokenStore.read()?.accessToken, "userB-access-2")
    }

    func testImageLoaderUnauthorizedOfUserANeverReplaysWithUserBTokenOrEmptyBearer() async throws {
        let pngData = try ProfileFixtureHelper.makeSamplePNG()
        let meUserBData = try ProfileFixtureHelper.mutateJSON("me-200.json") { dict in
            dict["id"] = "acc-B"
            dict["username"] = "userB"
        }
        let userBLoginData = Self.makeLoginJSON(accessToken: "userB-access", refreshToken: "userB-refresh")
        let avatarPath = "/api/v1/avatars/private-user-a"

        let initialCases: [(label: String, accessToken: String)] = [
            ("userA bearer", "userA-access"),
            ("empty accessToken", "")
        ]

        for testCase in initialCases {
            let imageGate = TestAsyncGate()
            let stack = AccountTestFactory.makeContractStack(
                initialTokens: SessionTokens(
                    accessToken: testCase.accessToken,
                    refreshToken: "userA-refresh",
                    accessExpiresIn: 300,
                    refreshExpiresIn: 604_800,
                    mustChangePassword: false,
                    username: "userA",
                    accountId: "acc-A"
                )
            ) { transport in
                transport.register(method: .get, path: avatarPath) { request in
                    if request.header(.authorization) == "Bearer userB-access" {
                        var fields = HTTPFields()
                        fields[.contentType] = "image/png"
                        return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngData))
                    }
                    await imageGate.enterAndWait()
                    return ContractFakeTransport.emptyResponse(statusCode: 401)
                }
                transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
                transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: userBLoginData)
                transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meUserBData)
            }
            defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

            let imageLoader = ImageLoader(
                apiBaseURL: stack.sessionStore.apiClient.serverURL,
                tokenStore: stack.tokenStore,
                refresher: stack.sessionStore.apiClient.refresher,
                fetcher: ClientTransportImageDataFetcher(transport: stack.transport)
            )
            let targetURL = try XCTUnwrap(imageLoader.resolveURL(avatarPath))

            let loadTask = Task<Bool, Never> {
                do {
                    _ = try await imageLoader.loadImage(from: targetURL, authenticated: true)
                    return true
                } catch {
                    return false
                }
            }

            await imageGate.waitUntilEntered()
            await stack.sessionStore.signOut()
            try await stack.sessionStore.login(identifier: "userB", password: "Password123!")

            await imageGate.release()
            let loadedImage = await loadTask.value

            let replayedWithUserB = stack.transport
                .requests(method: .get, path: avatarPath)
                .filter { $0.header(.authorization) == "Bearer userB-access" }
            XCTAssertEqual(
                replayedWithUserB.count,
                0,
                "ImageLoader 401 (\(testCase.label)) must never replay with User B's token after account switch"
            )
            XCTAssertFalse(loadedImage)
            XCTAssertNil(imageLoader.cachedImage(for: targetURL))
            XCTAssertEqual(stack.sessionStore.state, .active)
            XCTAssertEqual(try stack.tokenStore.read()?.accessToken, "userB-access")
        }
    }

    func testImageLoaderLate200OfUserADoesNotPolluteCacheAfterSwitchToUserB() async throws {
        let pngData = try ProfileFixtureHelper.makeSamplePNG()
        let meUserBData = try ProfileFixtureHelper.mutateJSON("me-200.json") { dict in
            dict["id"] = "acc-B"
            dict["username"] = "userB"
        }
        let userBLoginData = Self.makeLoginJSON(accessToken: "userB-access", refreshToken: "userB-refresh")
        let avatarPath = "/api/v1/avatars/private-late-200"
        let imageGate = TestAsyncGate()

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: SessionTokens(
                accessToken: "userA-access",
                refreshToken: "userA-refresh",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "userA",
                accountId: "acc-A"
            )
        ) { transport in
            transport.register(method: .get, path: avatarPath) { _ in
                await imageGate.enterAndWait()
                var fields = HTTPFields()
                fields[.contentType] = "image/png"
                return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngData))
            }
            transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
            transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: userBLoginData)
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meUserBData)
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let imageLoader = ImageLoader(
            apiBaseURL: stack.sessionStore.apiClient.serverURL,
            tokenStore: stack.tokenStore,
            refresher: stack.sessionStore.apiClient.refresher,
            fetcher: ClientTransportImageDataFetcher(transport: stack.transport)
        )
        let targetURL = try XCTUnwrap(imageLoader.resolveURL(avatarPath))

        let loadTask = Task<Bool, Never> {
            do {
                _ = try await imageLoader.loadImage(from: targetURL, authenticated: true)
                return true
            } catch {
                return false
            }
        }

        await imageGate.waitUntilEntered()
        await stack.sessionStore.signOut()
        try await stack.sessionStore.login(identifier: "userB", password: "Password123!")

        await imageGate.release()
        let loaded = await loadTask.value

        XCTAssertFalse(loaded, "Late 200 image response of User A must be cancelled after switching to User B")
        XCTAssertNil(imageLoader.cachedImage(for: targetURL), "Late 200 image of User A must never pollute NSCache for User B")
        XCTAssertEqual(stack.sessionStore.state, .active)
        XCTAssertEqual(try stack.tokenStore.read()?.accessToken, "userB-access")
    }

    func testGetAvatarUnauthorizedOfUserANeverReplaysWithUserBToken() async throws {
        let pngData = try ProfileFixtureHelper.makeSamplePNG()
        let unauthorizedData = try ContractFixtureLoader.loadApiFixture("me-401-unauthenticated.json")
        let meUserBData = try ProfileFixtureHelper.mutateJSON("me-200.json") { dict in
            dict["id"] = "acc-B"
            dict["username"] = "userB"
        }
        let userBLoginData = Self.makeLoginJSON(accessToken: "userB-access", refreshToken: "userB-refresh")
        let assetId = "00000000-0000-7000-8000-000000000001"
        let avatarPath = "/api/v1/avatars/\(assetId)"
        let avatarGate = TestAsyncGate()

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: SessionTokens(
                accessToken: "userA-access",
                refreshToken: "userA-refresh",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "userA",
                accountId: "acc-A"
            )
        ) { transport in
            transport.register(method: .get, path: avatarPath) { request in
                if request.header(.authorization) == "Bearer userA-access" {
                    await avatarGate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(statusCode: 401, data: unauthorizedData)
                }
                var fields = HTTPFields()
                fields[.contentType] = "image/png"
                return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngData))
            }
            transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
            transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: userBLoginData)
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meUserBData)
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let apiClient = stack.sessionStore.apiClient
        let avatarTask = Task<Bool, Never> {
            do {
                let output = try await apiClient.authenticatedClient.getAvatar(path: .init(assetId: assetId))
                if case .ok = output { return true }
                return false
            } catch {
                return false
            }
        }

        await avatarGate.waitUntilEntered()
        await stack.sessionStore.signOut()
        try await stack.sessionStore.login(identifier: "userB", password: "Password123!")

        await avatarGate.release()
        let succeeded = await avatarTask.value

        let replayedWithUserB = stack.transport
            .requests(method: .get, path: avatarPath)
            .filter { $0.header(.authorization) == "Bearer userB-access" }
        XCTAssertEqual(
            replayedWithUserB.count,
            0,
            "getAvatar bypasses PrincipalMiddleware and must still cancel User A's 401 without replaying with User B's token"
        )
        XCTAssertFalse(succeeded)
        XCTAssertEqual(stack.transport.callCount(method: .post, path: "/api/v1/auth/mobile/refresh"), 0)
        XCTAssertEqual(stack.sessionStore.state, .active)
        XCTAssertEqual(try stack.tokenStore.read()?.accessToken, "userB-access")
    }

    func testAttemptAssetSourceUnauthorizedOfUserANeverReplaysWithUserBToken() async throws {
        let pngData = try ProfileFixtureHelper.makeSamplePNG()
        let unauthorizedData = try ContractFixtureLoader.loadApiFixture("me-401-unauthenticated.json")
        let meUserBData = try ProfileFixtureHelper.mutateJSON("me-200.json") { dict in
            dict["id"] = "acc-B"
            dict["username"] = "userB"
        }
        let userBLoginData = Self.makeLoginJSON(accessToken: "userB-access", refreshToken: "userB-refresh")
        let attemptId = "11111111-1111-4111-8111-111111111111"
        let assetId = "9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b8f"
        let assetPath = "/api/v1/me/attempts/\(attemptId)/assets/\(assetId)"
        let assetGate = TestAsyncGate()

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: SessionTokens(
                accessToken: "userA-access",
                refreshToken: "userA-refresh",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "userA",
                accountId: "acc-A"
            )
        ) { transport in
            transport.register(method: .get, path: assetPath) { request in
                if request.header(.authorization) == "Bearer userA-access" {
                    await assetGate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(statusCode: 401, data: unauthorizedData)
                }
                var fields = HTTPFields()
                fields[.contentType] = "image/png"
                return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngData))
            }
            transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
            transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: userBLoginData)
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meUserBData)
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let apiClient = stack.sessionStore.apiClient
        let assetSource = AttemptAssetSource(
            attemptId: attemptId,
            serverURL: apiClient.serverURL,
            tokenStore: stack.tokenStore,
            refresher: apiClient.refresher,
            transport: stack.transport
        )
        let ref = AttemptAssetRef.attempt(assetId: assetId)

        let loadTask = Task<Bool, Never> {
            do {
                _ = try await assetSource.load(ref)
                return true
            } catch {
                return false
            }
        }

        await assetGate.waitUntilEntered()
        await stack.sessionStore.signOut()
        try await stack.sessionStore.login(identifier: "userB", password: "Password123!")

        await assetGate.release()
        let succeeded = await loadTask.value

        let replayedWithUserB = stack.transport
            .requests(method: .get, path: assetPath)
            .filter { $0.header(.authorization) == "Bearer userB-access" }
        XCTAssertEqual(
            replayedWithUserB.count,
            0,
            "AttemptAssetSource 401 of User A must never replay with User B's token"
        )
        XCTAssertFalse(succeeded)
        XCTAssertNil(assetSource.cachedData(for: ref))
        XCTAssertEqual(stack.transport.callCount(method: .post, path: "/api/v1/auth/mobile/refresh"), 0)
        XCTAssertEqual(stack.sessionStore.state, .active)
        XCTAssertEqual(try stack.tokenStore.read()?.accessToken, "userB-access")
    }

    func testAttemptAPIUnauthorizedOfUserANeverReplaysWithUserBToken() async throws {
        let stateData = try AttemptFixtureCatalog.loadData(
            operationId: Operations.getState.id,
            status: 200,
            variant: "in-progress-shared"
        )
        let unauthorizedData = try ContractFixtureLoader.loadApiFixture("me-401-unauthenticated.json")
        let meUserBData = try ProfileFixtureHelper.mutateJSON("me-200.json") { dict in
            dict["id"] = "acc-B"
            dict["username"] = "userB"
        }
        let userBLoginData = Self.makeLoginJSON(accessToken: "userB-access", refreshToken: "userB-refresh")
        let attemptId = "11111111-1111-4111-8111-111111111111"
        let statePath = "/api/v1/me/attempts/\(attemptId)"
        let stateGate = TestAsyncGate()

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: SessionTokens(
                accessToken: "userA-access",
                refreshToken: "userA-refresh",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "userA",
                accountId: "acc-A"
            )
        ) { transport in
            transport.register(method: .get, path: statePath) { request in
                if request.header(.authorization) == "Bearer userA-access" {
                    await stateGate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(statusCode: 401, data: unauthorizedData)
                }
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: stateData)
            }
            transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
            transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: userBLoginData)
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meUserBData)
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let apiClient = stack.sessionStore.apiClient
        let attemptAPI = AttemptAPI(
            serverURL: apiClient.serverURL,
            tokenStore: stack.tokenStore,
            refresher: apiClient.refresher,
            transport: stack.transport
        )

        let stateTask = Task<Bool, Never> {
            do {
                _ = try await attemptAPI.getState(attemptId: attemptId)
                return true
            } catch {
                return false
            }
        }

        await stateGate.waitUntilEntered()
        await stack.sessionStore.signOut()
        try await stack.sessionStore.login(identifier: "userB", password: "Password123!")

        await stateGate.release()
        let succeeded = await stateTask.value

        let replayedWithUserB = stack.transport
            .requests(method: .get, path: statePath)
            .filter { $0.header(.authorization) == "Bearer userB-access" }
        XCTAssertEqual(
            replayedWithUserB.count,
            0,
            "AttemptAPI 401 of User A must never replay with User B's token even without PrincipalMiddleware"
        )
        XCTAssertFalse(succeeded)
        XCTAssertEqual(stack.transport.callCount(method: .post, path: "/api/v1/auth/mobile/refresh"), 0)
        XCTAssertEqual(stack.sessionStore.state, .active)
        XCTAssertEqual(try stack.tokenStore.read()?.accessToken, "userB-access")
    }

    func testSameSessionRotatingRefreshAndConcurrent401SingleFlightStillWork() async throws {
        let unauthorizedData = try ContractFixtureLoader.loadApiFixture("me-401-unauthenticated.json")
        let updatedProfileData = try ContractFixtureLoader.loadApiFixture("me-profile-update-200.json")
        let rotatedRefreshData = Self.makeLoginJSON(accessToken: "fresh-access-2", refreshToken: "rotated-refresh-2")
        let refreshGate = TestAsyncGate()

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: SessionTokens(
                accessToken: "expired-access-1",
                refreshToken: "initial-refresh-1",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "userA",
                accountId: "acc-A"
            )
        ) { transport in
            transport.register(method: .patch, path: "/api/v1/me/profile") { request in
                if request.header(.authorization) == "Bearer fresh-access-2" {
                    return ContractFakeTransport.jsonResponse(statusCode: 200, data: updatedProfileData)
                }
                return ContractFakeTransport.jsonResponse(statusCode: 401, data: unauthorizedData)
            }
            transport.register(method: .post, path: "/api/v1/auth/mobile/refresh") { _ in
                await refreshGate.enterAndWait()
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: rotatedRefreshData)
            }
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let apiClient = stack.sessionStore.apiClient
        async let req1: Bool = {
            let output = try await apiClient.authenticatedClient.updateMyProfile(
                body: .json(.init(fullName: "Same Session 1", phone: nil))
            )
            if case .ok = output { return true }
            return false
        }()
        async let req2: Bool = {
            let output = try await apiClient.authenticatedClient.updateMyProfile(
                body: .json(.init(fullName: "Same Session 2", phone: nil))
            )
            if case .ok = output { return true }
            return false
        }()

        await refreshGate.waitUntilEntered()
        let bothHit401 = await ProfileFixtureHelper.waitUntil(timeout: 5.0) {
            stack.transport.callCount(method: .patch, path: "/api/v1/me/profile") >= 2
        }
        XCTAssertTrue(bothHit401)
        await refreshGate.release()

        let (ok1, ok2) = try await (req1, req2)
        XCTAssertTrue(ok1)
        XCTAssertTrue(ok2)
        XCTAssertEqual(
            stack.transport.callCount(method: .post, path: "/api/v1/auth/mobile/refresh"),
            1,
            "Two concurrent 401 requests in the same session must trigger strictly one rotating refresh"
        )
        XCTAssertEqual(try stack.tokenStore.read()?.accessToken, "fresh-access-2")
        XCTAssertEqual(try stack.tokenStore.read()?.refreshToken, "rotated-refresh-2")
        XCTAssertEqual(stack.sessionStore.state, .active)
    }

    func testImageLoaderCachedImageOfUserAInvalidatedAcrossAllSessionSwitchPaths() async throws {
        enum SessionSwitchPath: CaseIterable {
            case reauthenticateFromLock
            case directLogin
            case adoptSession
            case clearLocalSession
            case refreshExpired
            case refreshStudentOnly
            case signOutWithoutAccountId

            var label: String {
                switch self {
                case .reauthenticateFromLock: "reauthenticateFromLock"
                case .directLogin: "directLogin"
                case .adoptSession: "adoptSession"
                case .clearLocalSession: "clearLocalSession"
                case .refreshExpired: "applyRefreshEvent(.expired)"
                case .refreshStudentOnly: "applyRefreshEvent(.studentOnly)"
                case .signOutWithoutAccountId: "signOut(accountId: nil)"
                }
            }
        }

        let pngA = try ProfileFixtureHelper.makeSamplePNG(width: 8, height: 8, color: .systemRed)
        let pngB = try ProfileFixtureHelper.makeSamplePNG(width: 16, height: 16, color: .systemBlue)
        let pngPublic = try ProfileFixtureHelper.makeSamplePNG(width: 12, height: 12, color: .systemGreen)
        let unauthorizedData = try ContractFixtureLoader.loadApiFixture("me-401-unauthenticated.json")
        let studentOnlyData = try ContractFixtureLoader.loadAuthFixture("refresh-403-app-student-only.json")
        let meUserBData = try ProfileFixtureHelper.mutateJSON("me-200.json") { dict in
            dict["id"] = "acc-B"
            dict["username"] = "userB"
        }
        let userBLoginData = Self.makeLoginJSON(accessToken: "userB-access", refreshToken: "userB-refresh")
        let privatePath = "/api/v1/avatars/cached-user-a"
        let publicPath = "/api/v1/assets/public-banner-keep"

        for switchPath in SessionSwitchPath.allCases {
            let initialAccountId: String? = switchPath == .signOutWithoutAccountId ? nil : "acc-A"
            let stack = AccountTestFactory.makeContractStack(
                initialTokens: SessionTokens(
                    accessToken: "userA-access",
                    refreshToken: "userA-refresh",
                    accessExpiresIn: 300,
                    refreshExpiresIn: 604_800,
                    mustChangePassword: false,
                    username: "userA",
                    accountId: initialAccountId
                )
            ) { transport in
                transport.register(method: .get, path: privatePath) { request in
                    var fields = HTTPFields()
                    fields[.contentType] = "image/png"
                    if request.header(.authorization) == "Bearer userB-access" {
                        return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngB))
                    }
                    return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngA))
                }
                transport.register(method: .get, path: publicPath) { _ in
                    var fields = HTTPFields()
                    fields[.contentType] = "image/png"
                    return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(pngPublic))
                }
                transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
                transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: userBLoginData)
                transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meUserBData)
                if switchPath == .refreshExpired {
                    transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/refresh", statusCode: 401, data: unauthorizedData)
                } else if switchPath == .refreshStudentOnly {
                    transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/refresh", statusCode: 403, data: studentOnlyData)
                }
            }
            defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

            let imageLoader = ImageLoader(
                apiBaseURL: stack.sessionStore.apiClient.serverURL,
                tokenStore: stack.tokenStore,
                refresher: stack.sessionStore.apiClient.refresher,
                fetcher: ClientTransportImageDataFetcher(transport: stack.transport)
            )
            if switchPath == .signOutWithoutAccountId {
                await stack.sessionCleanup.register(imageLoader)
            }

            let privateURL = try XCTUnwrap(imageLoader.resolveURL(privatePath))
            let publicURL = try XCTUnwrap(imageLoader.resolveURL(publicPath))

            let loadedA = try await imageLoader.loadImage(from: privateURL, authenticated: true)
            XCTAssertEqual(Int(loadedA.size.width), 8, switchPath.label)
            XCTAssertNotNil(imageLoader.cachedImage(for: privateURL), switchPath.label)

            _ = try await imageLoader.loadImage(from: publicURL, authenticated: false)
            XCTAssertNotNil(imageLoader.cachedImage(for: publicURL), switchPath.label)

            switch switchPath {
            case .reauthenticateFromLock:
                stack.sessionStore.lockSession()
                try await stack.sessionStore.reauthenticateFromLock(identifier: "userB", password: "Password123!")
            case .directLogin:
                try await stack.sessionStore.login(identifier: "userB", password: "Password123!")
            case .adoptSession:
                try await stack.sessionStore.adoptSession(
                    SessionTokens(
                        accessToken: "userB-access",
                        refreshToken: "userB-refresh",
                        accessExpiresIn: 300,
                        refreshExpiresIn: 604_800,
                        mustChangePassword: false,
                        username: "userB",
                        accountId: "acc-B"
                    )
                )
            case .clearLocalSession:
                await stack.sessionStore.clearLocalSession()
                XCTAssertNil(
                    imageLoader.cachedImage(for: privateURL),
                    "Private image must be evicted immediately after clearLocalSession"
                )
                try await stack.sessionStore.login(identifier: "userB", password: "Password123!")
            case .refreshExpired:
                _ = try? await stack.sessionStore.apiClient.refresher.refreshIfNeeded(failedAccessToken: "userA-access")
                XCTAssertEqual(stack.sessionStore.state, .signedOut(reason: .expired))
                XCTAssertNil(
                    imageLoader.cachedImage(for: privateURL),
                    "Private image must be evicted immediately after applyRefreshEvent(.expired)"
                )
                try await stack.sessionStore.login(identifier: "userB", password: "Password123!")
            case .refreshStudentOnly:
                _ = try? await stack.sessionStore.apiClient.refresher.refreshIfNeeded(failedAccessToken: "userA-access")
                XCTAssertEqual(stack.sessionStore.state, .signedOut(reason: .studentOnly(username: "userA")))
                XCTAssertNil(
                    imageLoader.cachedImage(for: privateURL),
                    "Private image must be evicted immediately after applyRefreshEvent(.studentOnly)"
                )
                try await stack.sessionStore.login(identifier: "userB", password: "Password123!")
            case .signOutWithoutAccountId:
                await stack.sessionStore.signOut()
                XCTAssertNil(
                    imageLoader.cachedImage(for: privateURL),
                    "Private image must be evicted after signOut even when accountId is nil"
                )
                try await stack.sessionStore.login(identifier: "userB", password: "Password123!")
            }

            XCTAssertNil(
                imageLoader.cachedImage(for: privateURL),
                "User A's cached image must not remain readable after \(switchPath.label)"
            )
            XCTAssertNotNil(
                imageLoader.cachedImage(for: publicURL),
                "Public image (authenticated: false) must survive \(switchPath.label)"
            )

            let loadedB = try await imageLoader.loadImage(from: privateURL, authenticated: true)
            let userBRequests = stack.transport
                .requests(method: .get, path: privatePath)
                .filter { $0.header(.authorization) == "Bearer userB-access" }
            XCTAssertEqual(
                userBRequests.count,
                1,
                "User B must refetch private image with User B's token after \(switchPath.label)"
            )
            XCTAssertEqual(
                Int(loadedB.size.width),
                16,
                "User B must receive User B's image rather than User A's cached image after \(switchPath.label)"
            )

            _ = try await imageLoader.loadImage(from: publicURL, authenticated: false)
            XCTAssertEqual(
                stack.transport.callCount(method: .get, path: publicPath),
                1,
                "Public image must continue hitting memory cache after \(switchPath.label)"
            )
        }
    }

    func testImageLoaderRaceBetweenSessionCheckAndCacheWriteNeverLeaksToNextSession() async throws {
        let pngData = try ProfileFixtureHelper.makeSamplePNG(width: 1, height: 1, color: .systemRed)
        let tokenStore = InMemoryTokenStore(
            initialTokens: SessionTokens(
                accessToken: "userA-access",
                refreshToken: "userA-refresh",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "userA",
                accountId: "acc-A"
            )
        )
        let principalStore = PrincipalStore()
        let refresher = TokenRefresher(
            tokenStore: tokenStore,
            principalStore: principalStore,
            refreshExecutor: { _ in throw CancellationError() }
        )
        let fetcher = RaceBarrierFetcher(pngData: pngData)
        let imageLoader = ImageLoader(
            apiBaseURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            refresher: refresher,
            fetcher: fetcher
        )

        let leakedRound: Int? = await Task.detached(priority: .userInitiated) {
            let batchSize = 32
            for round in 0..<1500 {
                let delaySeconds = Double(round % 60) * 0.000_002
                let urls = (0..<batchSize).map { index in
                    URL(string: "https://api.thi360.test/api/v1/avatars/race-\(round)-\(index).png")!
                }
                let invalidateDone = AsyncCompletionSignal()
                fetcher.prepareRound(expectedCount: batchSize, triggerOnResumeIndex: 12) {
                    DispatchQueue.global(qos: .userInteractive).async {
                        if delaySeconds > 0 {
                            let deadline = CFAbsoluteTimeGetCurrent() + delaySeconds
                            while CFAbsoluteTimeGetCurrent() < deadline {}
                        }
                        principalStore.reset()
                        imageLoader.clearMemoryCache()
                        invalidateDone.signal()
                    }
                }

                await withTaskGroup(of: Void.self) { group in
                    for url in urls {
                        group.addTask {
                            _ = try? await imageLoader.loadImage(from: url, authenticated: true)
                        }
                    }
                    await group.waitForAll()
                }
                await invalidateDone.wait()

                for url in urls {
                    if imageLoader.cachedImage(for: url) != nil {
                        return round
                    }
                }
            }
            return nil
        }.value

        XCTAssertNil(
            leakedRound,
            "In-flight image write of User A raced past session check and clearMemoryCache and leaked into NSCache"
        )
    }
}

private final class AsyncCompletionSignal: @unchecked Sendable {
    private let lock = NSLock()
    private var completed = false
    private var waiters: [CheckedContinuation<Void, Never>] = []

    func signal() {
        let pending: [CheckedContinuation<Void, Never>] = lock.withLock {
            guard !completed else { return [] }
            completed = true
            let current = waiters
            waiters.removeAll()
            return current
        }
        pending.forEach { $0.resume() }
    }

    func wait() async {
        await withCheckedContinuation { continuation in
            let shouldResumeImmediately: Bool = lock.withLock {
                if completed {
                    return true
                }
                waiters.append(continuation)
                return false
            }
            if shouldResumeImmediately {
                continuation.resume()
            }
        }
    }
}

private final class RaceBarrierFetcher: ImageDataFetching, @unchecked Sendable {
    private let pngData: Data
    private let lock = NSLock()
    private var expectedCount = 0
    private var arrivedCount = 0
    private var resumedCount = 0
    private var triggerOnResumeIndex = 1
    private var waiters: [CheckedContinuation<Void, Never>] = []
    private var onTrigger: (@Sendable () -> Void)?

    init(pngData: Data) {
        self.pngData = pngData
    }

    func prepareRound(
        expectedCount: Int,
        triggerOnResumeIndex: Int,
        onTrigger: @escaping @Sendable () -> Void
    ) {
        lock.withLock {
            self.expectedCount = expectedCount
            self.arrivedCount = 0
            self.resumedCount = 0
            self.triggerOnResumeIndex = triggerOnResumeIndex
            self.waiters.removeAll()
            self.onTrigger = onTrigger
        }
    }

    func fetch(_ request: URLRequest) async throws -> (Data, Int) {
        await withCheckedContinuation { continuation in
            let allWaiters: [CheckedContinuation<Void, Never>]? = lock.withLock {
                arrivedCount += 1
                waiters.append(continuation)
                if arrivedCount >= expectedCount {
                    let pending = waiters
                    waiters.removeAll()
                    return pending
                }
                return nil
            }
            allWaiters?.forEach { $0.resume() }
        }
        let callback: (@Sendable () -> Void)? = lock.withLock {
            resumedCount += 1
            if resumedCount == triggerOnResumeIndex {
                let pending = onTrigger
                onTrigger = nil
                return pending
            }
            return nil
        }
        callback?()
        return (pngData, 200)
    }
}
