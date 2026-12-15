import Foundation
import XCTest
@testable import Thi360

@MainActor
final class SessionPrincipalRestoreTests: XCTestCase {
    func testRestoreWithExistingAccountIdFetchesMeBeforeOpeningStreamAndOfflineRetainsSession() async throws {
        let meData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let refreshData = try ContractFixtureLoader.loadAuthFixture("refresh-200.json")
        let accountId = "019320a0-0000-7000-8000-000000000001"
        let principal = "principal-restored-1"

        let driver = MockSseHubDriver()
        let sseStream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())

        let storedTokens = SessionTokens(
            accessToken: "restored-access",
            refreshToken: "restored-refresh",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.demo",
            accountId: accountId
        )

        let transport = ContractFakeTransport()
        transport.enqueue(method: .post, path: "/api/v1/auth/mobile/refresh", handlers: [
            { _ in throw URLError(.notConnectedToInternet) },
            { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: refreshData) }
        ])
        transport.registerJSON(
            method: .get,
            path: "/api/v1/me",
            statusCode: 200,
            data: meData,
            headers: ["Thi360-Principal": principal]
        )

        let tokenStore = InMemoryTokenStore(initialTokens: storedTokens)
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            realtimeHub: hub
        )

        let subTask = Task {
            let stream = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in stream {}
        }
        defer { subTask.cancel() }

        // Offline launch: retains session, does not open stream, does not allow read-all.
        await sessionStore.validateSessionOnLaunch()
        XCTAssertEqual(sessionStore.state, .active)
        XCTAssertEqual(sessionStore.connectivityState, .offline)
        XCTAssertNil(apiClient.principalStore.current())
        XCTAssertEqual(driver.openCalls.count, 0, "Must not open SSE stream while offline without principal")

        let notifAPI = OpenAPINotificationsAPI(apiClient: apiClient)
        do {
            try await notifAPI.markAllRead()
            XCTFail("Read-all must not send without principal")
        } catch let error as PrincipalError {
            XCTAssertEqual(error, .missingPrincipal)
        }
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/read-all"), 0)

        // Back online: /me verifies accountId, binds principal, then opens SSE stream.
        await sessionStore.retryConnection()
        XCTAssertEqual(sessionStore.state, .active)
        XCTAssertEqual(sessionStore.connectivityState, .online)
        XCTAssertEqual(apiClient.principalStore.current(), principal)
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me"), 1)

        let opened = await waitUntilCondition { driver.openCalls.count == 1 }
        XCTAssertTrue(opened, "SSE stream must open after /me restores principal")
        XCTAssertEqual(driver.openCalls.first?.accountId, accountId)
        XCTAssertEqual(driver.openCalls.first?.principal, principal)

        sseStream.send(SseFrame(event: "ready"))
        let healthy = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(healthy)
    }

    func testAccountSwitchClosesOldChannelBeforeOpeningNewChannel() async throws {
        let meAData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let meBData = Data("""
        {
          "id": "019320a0-0000-7000-8000-000000000002",
          "username": "student.b",
          "fullName": "Nguyễn Văn B",
          "realm": "APP",
          "access": "EXAM",
          "permissions": [],
          "homeUrl": "http://localhost:3000/home",
          "avatarUrl": null
        }
        """.utf8)
        let loginBData = Data("""
        {
          "accessToken": "accB-access",
          "refreshToken": "accB-refresh",
          "accessExpiresIn": 300,
          "refreshExpiresIn": 604800,
          "mustChangePassword": false
        }
        """.utf8)

        let driver = MockSseHubDriver()
        let streamA = driver.enqueueOpen()
        let streamB = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())

        let transport = ContractFakeTransport()
        transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: loginBData)
        transport.enqueue(method: .get, path: "/api/v1/me", handlers: [
            { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: meAData, headers: ["Thi360-Principal": "principal-A"]) },
            { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: meBData, headers: ["Thi360-Principal": "principal-B"]) }
        ])

        let tokenStore = InMemoryTokenStore(initialTokens: SessionTokens(
            accessToken: "accA-access",
            refreshToken: "accA-refresh",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.demo",
            accountId: "019320a0-0000-7000-8000-000000000001"
        ))
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            realtimeHub: hub
        )

        let subTask = Task {
            let stream = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in stream {}
        }
        defer { subTask.cancel() }

        await sessionStore.fetchAndPersistAccountIdIfMissing()
        let openedA = await waitUntilCondition { driver.openCalls.count == 1 }
        XCTAssertTrue(openedA)
        streamA.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        try await sessionStore.login(identifier: "student.b", password: "Password123!")
        XCTAssertTrue(streamA.isClosed, "Old account SSE channel must be closed before opening new account channel")

        let openedB = await waitUntilCondition { driver.openCalls.count == 2 }
        XCTAssertTrue(openedB)
        XCTAssertEqual(driver.openCalls[1].accountId, "019320a0-0000-7000-8000-000000000002")
        XCTAssertEqual(driver.openCalls[1].principal, "principal-B")
        streamB.send(SseFrame(event: "ready"))
        let healthyB = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(healthyB)
    }
}
