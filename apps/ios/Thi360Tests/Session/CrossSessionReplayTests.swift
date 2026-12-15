import Foundation
import HTTPTypes
import OpenAPIRuntime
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
        let statePath = "/api/v1/me/attempts/\(attemptId)/state"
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
}
