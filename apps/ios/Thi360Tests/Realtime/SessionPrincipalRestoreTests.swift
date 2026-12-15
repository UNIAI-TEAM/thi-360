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

        let receivedForA = LockedBox<[SyncReason]>([])
        let subAFinished = LockedBox<Bool>(false)
        let subTaskA = Task {
            let stream = await hub.subscribe(topic: .learnerBell, key: nil)
            for await reasons in stream {
                receivedForA.append(contentsOf: reasons)
            }
            subAFinished.set(true)
        }
        defer { subTaskA.cancel() }

        await sessionStore.fetchAndPersistAccountIdIfMissing()
        let openedA = await waitUntilCondition { driver.openCalls.count == 1 }
        XCTAssertTrue(openedA)
        streamA.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }
        let receivedReadyForA = await waitUntilCondition { receivedForA.snapshot().contains(.ready) }
        XCTAssertTrue(receivedReadyForA, "Account A subscriber should drain its own ready signal before switch measurement")
        let aCountBeforeSwitch = receivedForA.snapshot().count

        try await sessionStore.login(identifier: "student.b", password: "Password123!")
        XCTAssertTrue(streamA.isClosed, "Old account SSE channel must be closed before opening new account channel")
        let finishedA = await waitUntilCondition { subAFinished.snapshot() }
        XCTAssertTrue(finishedA, "Switching account must terminate A's subscribers so B signals never reach A")
        XCTAssertEqual(driver.openCalls.count, 1, "Must not open B stream using A's stale subscribers")

        let subTaskB = Task {
            let stream = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in stream {}
        }
        defer { subTaskB.cancel() }

        let openedB = await waitUntilCondition { driver.openCalls.count == 2 }
        XCTAssertTrue(openedB)
        XCTAssertEqual(driver.openCalls[1].accountId, "019320a0-0000-7000-8000-000000000002")
        XCTAssertEqual(driver.openCalls[1].principal, "principal-B")
        streamB.send(SseFrame(event: "ready"))
        streamB.send(SseFrame(event: "learner.bell"))
        let healthyB = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(healthyB)
        XCTAssertEqual(receivedForA.snapshot().count, aCountBeforeSwitch, "Account A subscriber must receive zero signals from account B")
    }

    func testLogoutAnd401ExpiredThenReloginRevivesChannelAndPollers() async throws {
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
        let meCData = Data("""
        {
          "id": "019320a0-0000-7000-8000-000000000003",
          "username": "student.c",
          "fullName": "Nguyễn Văn C",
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
        let loginCData = Data("""
        {
          "accessToken": "accC-access",
          "refreshToken": "accC-refresh",
          "accessExpiresIn": 300,
          "refreshExpiresIn": 604800,
          "mustChangePassword": false
        }
        """.utf8)
        let unreadData = Data(#"{"count":2}"#.utf8)

        let driver = MockSseHubDriver()
        let streamA = driver.enqueueOpen()
        let streamB = driver.enqueueOpen()
        let streamC = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())

        let transport = ContractFakeTransport()
        transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
        transport.enqueue(method: .post, path: "/api/v1/auth/mobile/login", handlers: [
            { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: loginBData) },
            { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: loginCData) }
        ])
        transport.enqueue(method: .get, path: "/api/v1/me", handlers: [
            { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: meAData, headers: ["Thi360-Principal": "principal-A"]) },
            { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: meBData, headers: ["Thi360-Principal": "principal-B"]) },
            { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: meCData, headers: ["Thi360-Principal": "principal-C"]) }
        ])
        transport.registerJSON(method: .get, path: "/api/v1/me/notifications/unread-count", statusCode: 200, data: unreadData)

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
        let sessionStore = SessionStore(tokenStore: tokenStore, apiClient: apiClient, realtimeHub: hub)

        // 1) Active(A) -> signOut -> login(B): channel and bell poller revive cleanly.
        let subA = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { subA.cancel() }
        await sessionStore.fetchAndPersistAccountIdIfMissing()
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        streamA.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        await sessionStore.signOut()
        XCTAssertTrue(streamA.isClosed)
        XCTAssertEqual(sessionStore.state, .signedOut(reason: .none))

        try await sessionStore.login(identifier: "student.b", password: "Password123!")
        XCTAssertEqual(sessionStore.state, .active)

        let bellB = NotificationBellModel(
            repository: NotificationsRepository(apiClient: apiClient),
            clock: FakePollClock(),
            realtimeHub: hub
        )
        bellB.start(isSceneActive: true)
        defer { bellB.stop() }
        let openedB = await waitUntilCondition { driver.openCalls.count == 2 }
        XCTAssertTrue(openedB, "SSE must revive after signOut -> login(B)")
        XCTAssertEqual(driver.openCalls[1].principal, "principal-B")
        streamB.send(SseFrame(event: "ready"))
        let healthyB = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(healthyB)
        let bellBLoaded = await waitUntilCondition { await MainActor.run { bellB.unreadCount == 2 } }
        XCTAssertTrue(bellBLoaded, "Bell poller must stay alive after signOut -> login(B)")
        bellB.stop()

        // 2) Active(B) -> 401 refresh expired -> login(C): channel and poller revive cleanly.
        sessionStore.applyRefreshEvent(.expired)
        let closedB = await waitUntilCondition { streamB.isClosed }
        XCTAssertTrue(closedB)
        XCTAssertEqual(sessionStore.state, .signedOut(reason: .expired))

        try await sessionStore.login(identifier: "student.c", password: "Password123!")
        XCTAssertEqual(sessionStore.state, .active)

        let bellC = NotificationBellModel(
            repository: NotificationsRepository(apiClient: apiClient),
            clock: FakePollClock(),
            realtimeHub: hub
        )
        bellC.start(isSceneActive: true)
        defer { bellC.stop() }
        let openedC = await waitUntilCondition { driver.openCalls.count == 3 }
        XCTAssertTrue(openedC, "SSE must revive after 401 expired -> login(C)")
        XCTAssertEqual(driver.openCalls[2].principal, "principal-C")
        streamC.send(SseFrame(event: "ready"))
        let healthyC = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(healthyC)
        let bellCLoaded = await waitUntilCondition { await MainActor.run { bellC.unreadCount == 2 } }
        XCTAssertTrue(bellCLoaded, "Bell poller must stay alive after 401 expired -> login(C)")
    }

    func testLockClosesStreamBeforeForegroundUnlockReopensAndReauthFromLockIsolatesBFromA() async throws {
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
        let streamA1 = driver.enqueueOpen()
        let streamA2 = driver.enqueueOpen()
        let streamB = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())

        let transport = ContractFakeTransport()
        transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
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
        let sessionStore = SessionStore(tokenStore: tokenStore, apiClient: apiClient, realtimeHub: hub)

        let signalsForA = LockedBox<[SyncReason]>([])
        let subAClosed = LockedBox<Bool>(false)
        let subA = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await reasons in s {
                signalsForA.append(contentsOf: reasons)
            }
            subAClosed.set(true)
        }
        defer { subA.cancel() }

        await sessionStore.fetchAndPersistAccountIdIfMissing()
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        streamA1.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        // Background -> return to foreground with lockSession() BEFORE setRealtimeForeground(true): must NOT open SSE while locked.
        await sessionStore.setRealtimeForeground(false)
        XCTAssertTrue(streamA1.isClosed)
        sessionStore.lockSession()
        await sessionStore.setRealtimeForeground(true)
        XCTAssertEqual(sessionStore.state, .locked)
        XCTAssertEqual(driver.openCalls.count, 1, "Must not open SSE when returning to foreground into locked state")

        // Unlock same account A -> reopens stream A2 for A's existing subscriber.
        sessionStore.unlockSession()
        let reopenedA = await waitUntilCondition { driver.openCalls.count == 2 }
        XCTAssertTrue(reopenedA, "Unlocking same account must reopen SSE")
        streamA2.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        // Lock while healthy -> closes immediately and drops late frames.
        sessionStore.lockSession()
        let closedOnLock = await waitUntilCondition { streamA2.isClosed }
        XCTAssertTrue(closedOnLock, "lockSession() must immediately close healthy stream")
        let countBeforeLateFrame = signalsForA.snapshot().count
        streamA2.send(SseFrame(event: "learner.bell"))
        try? await Task.sleep(for: .milliseconds(30))
        XCTAssertEqual(signalsForA.snapshot().count, countBeforeLateFrame, "Late frame after lock must be dropped")

        // Reauthenticate from lock as B -> terminates A's subscriber so B's signals never reach A.
        try await sessionStore.reauthenticateFromLock(identifier: "student.b", password: "Password123!")
        let finishedA = await waitUntilCondition { subAClosed.snapshot() }
        XCTAssertTrue(finishedA, "reauthenticateFromLock(B) must terminate A's subscribers")
        XCTAssertEqual(driver.openCalls.count, 2, "Must not open B stream on A's subscriber")

        let subB = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { subB.cancel() }
        let openedB = await waitUntilCondition { driver.openCalls.count == 3 }
        XCTAssertTrue(openedB)
        streamB.send(SseFrame(event: "ready"))
        streamB.send(SseFrame(event: "learner.bell"))
        _ = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertEqual(signalsForA.snapshot().count, countBeforeLateFrame, "A must receive zero signals from B")
    }

    func testMeAccountIdMismatchSignsOutWithoutLoopAndTransientMeRetriesWhileLegacy200DoesNotSpam() async throws {
        let meAData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let meWrongIdData = Data("""
        {
          "id": "019320a0-0000-7000-8000-000000000099",
          "username": "student.other",
          "fullName": "Người khác",
          "realm": "APP",
          "access": "EXAM",
          "permissions": [],
          "homeUrl": "http://localhost:3000/home",
          "avatarUrl": null
        }
        """.utf8)

        // Case 1 (R1-3 part 2): /me returns different id than storedAccountId -> signs out cleanly, no infinite /me loop.
        do {
            let transport = ContractFakeTransport()
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meWrongIdData, headers: ["Thi360-Principal": "principal-other"])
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
            let hub = RealtimeHub(openStream: MockSseHubDriver().makeOpener(), clock: FakeRealtimeClock())
            let sessionStore = SessionStore(tokenStore: tokenStore, apiClient: apiClient, realtimeHub: hub)

            await sessionStore.fetchAndPersistAccountIdIfMissing()
            XCTAssertEqual(sessionStore.state, .signedOut(reason: .expired), "Account ID mismatch on /me must sign out cleanly")
            XCTAssertNil(try tokenStore.read(), "Tokens must be cleared on account mismatch")
            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me"), 1, "Must not loop calling /me after mismatch")
        }

        // Case 2 (R1-7 part 2a): Transient 503 on /me retains session and retries with 5s backoff, then opens SSE.
        do {
            let retryClock = FakeRealtimeClock()
            let driver = MockSseHubDriver()
            let sseStream = driver.enqueueOpen()
            let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())

            let transport = ContractFakeTransport()
            transport.enqueue(method: .get, path: "/api/v1/me", handlers: [
                { _ in ContractFakeTransport.emptyResponse(statusCode: 503) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: meAData, headers: ["Thi360-Principal": "principal-A"]) }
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
                realtimeHub: hub,
                principalRetryClock: retryClock
            )
            let sub = Task {
                let s = await hub.subscribe(topic: .learnerBell, key: nil)
                for await _ in s {}
            }
            defer { sub.cancel() }

            await sessionStore.fetchAndPersistAccountIdIfMissing()
            XCTAssertEqual(sessionStore.state, .active, "Transient 503 on /me must retain session")
            XCTAssertNil(apiClient.principalStore.current())
            XCTAssertEqual(driver.openCalls.count, 0)

            await retryClock.waitForWaiter()
            await retryClock.advance(by: .seconds(5))
            let restored = await waitUntilCondition { apiClient.principalStore.current() == "principal-A" }
            XCTAssertTrue(restored, "Transient /me error must retry on 5s backoff and bind principal")
            let opened = await waitUntilCondition { driver.openCalls.count == 1 }
            XCTAssertTrue(opened, "SSE must open once retried /me succeeds")
            sseStream.send(SseFrame(event: "ready"))
            _ = await waitUntilCondition { await hub.health().isHealthy }
        }

        // Case 3 (R1-7 part 2b): Legacy server returning 200 /me without Thi360-Principal keeps session Idle and does NOT spam /me.
        do {
            let retryClock = FakeRealtimeClock()
            let driver = MockSseHubDriver()
            let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())

            let transport = ContractFakeTransport()
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meAData)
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
                realtimeHub: hub,
                principalRetryClock: retryClock
            )

            await sessionStore.fetchAndPersistAccountIdIfMissing()
            await retryClock.advance(by: .seconds(300))
            await sessionStore.setRealtimeForeground(false)
            await sessionStore.setRealtimeForeground(true)
            XCTAssertEqual(sessionStore.state, .active)
            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me"), 1, "Legacy 200 without Thi360-Principal must not spam /me")
            XCTAssertEqual(driver.openCalls.count, 0)
        }
    }

    func testPrincipalRestoreAndRetrySurviveRefreshTokenRotation() async throws {
        let meAData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let unauthorizedData = try ContractFixtureLoader.loadApiFixture("me-401-unauthenticated.json")
        let accountId = "019320a0-0000-7000-8000-000000000001"
        let rotatedRefreshJSON = Data("""
        {
          "accessToken": "fresh-access-A2",
          "refreshToken": "rotated-refresh-RT2",
          "accessExpiresIn": 300,
          "refreshExpiresIn": 604800,
          "mustChangePassword": false
        }
        """.utf8)

        // Subcase A: /me returns 401 -> refresh rotates refreshToken (RT1 -> RT2) -> retried /me returns 200 + principal.
        do {
            let driver = MockSseHubDriver()
            let sseStream = driver.enqueueOpen()
            let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())

            let transport = ContractFakeTransport()
            transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/refresh", statusCode: 200, data: rotatedRefreshJSON)
            transport.register(method: .get, path: "/api/v1/me") { req in
                if req.header(.authorization) == "Bearer expired-access-A1" {
                    return ContractFakeTransport.jsonResponse(statusCode: 401, data: unauthorizedData)
                }
                return ContractFakeTransport.jsonResponse(
                    statusCode: 200,
                    data: meAData,
                    headers: ["Thi360-Principal": "principal-A"]
                )
            }
            transport.registerEmpty(
                method: .post,
                path: "/api/v1/me/notifications/read-all",
                statusCode: 204,
                headers: ["Thi360-Principal": "principal-A"]
            )

            let tokenStore = InMemoryTokenStore(initialTokens: SessionTokens(
                accessToken: "expired-access-A1",
                refreshToken: "initial-refresh-RT1",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "student.demo",
                accountId: accountId
            ))
            let apiClient = MobileAPIClient(
                serverURL: URL(string: "https://api.thi360.test")!,
                tokenStore: tokenStore,
                transport: transport,
                localeProvider: { .vi }
            )
            let sessionStore = SessionStore(tokenStore: tokenStore, apiClient: apiClient, realtimeHub: hub)

            let subTask = Task {
                let s = await hub.subscribe(topic: .learnerBell, key: nil)
                for await _ in s {}
            }
            defer { subTask.cancel() }

            await sessionStore.fetchAndPersistAccountIdIfMissing()
            XCTAssertEqual(try tokenStore.read()?.refreshToken, "rotated-refresh-RT2")
            XCTAssertEqual(
                apiClient.principalStore.current(),
                "principal-A",
                "Rotating refreshToken during same-session /me 401 refresh must not cancel principal binding"
            )
            let opened = await waitUntilCondition { driver.openCalls.count == 1 }
            XCTAssertTrue(opened, "SSE must open after /me succeeds via rotated refreshToken")
            sseStream.send(SseFrame(event: "ready"))
            _ = await waitUntilCondition { await hub.health().isHealthy }

            let notifAPI = OpenAPINotificationsAPI(apiClient: apiClient)
            try await notifAPI.markAllRead()
            XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/read-all"), 1)
        }

        // Subcase B: /me returns 503 -> schedules 5s backoff -> refresh rotates RT1 -> RT2 while waiting -> retry still binds principal.
        do {
            let retryClock = FakeRealtimeClock()
            let driver = MockSseHubDriver()
            let sseStream = driver.enqueueOpen()
            let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())

            let transport = ContractFakeTransport()
            transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/refresh", statusCode: 200, data: rotatedRefreshJSON)
            transport.enqueue(method: .get, path: "/api/v1/me", handlers: [
                { _ in ContractFakeTransport.emptyResponse(statusCode: 503) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: meAData, headers: ["Thi360-Principal": "principal-A"]) }
            ])

            let tokenStore = InMemoryTokenStore(initialTokens: SessionTokens(
                accessToken: "valid-access-A1",
                refreshToken: "initial-refresh-RT1",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "student.demo",
                accountId: accountId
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
                realtimeHub: hub,
                principalRetryClock: retryClock
            )

            let subTask = Task {
                let s = await hub.subscribe(topic: .learnerBell, key: nil)
                for await _ in s {}
            }
            defer { subTask.cancel() }

            await sessionStore.fetchAndPersistAccountIdIfMissing()
            XCTAssertNil(apiClient.principalStore.current())
            await retryClock.waitForWaiter()

            // Same-session refresh rotates refreshToken while /me backoff timer is sleeping.
            _ = try await apiClient.refresher.refreshIfNeeded(failedAccessToken: "valid-access-A1")
            XCTAssertEqual(try tokenStore.read()?.refreshToken, "rotated-refresh-RT2")

            await retryClock.advance(by: .seconds(5))
            let restored = await waitUntilCondition { apiClient.principalStore.current() == "principal-A" }
            XCTAssertTrue(restored, "Principal retry after 503 backoff must survive same-session refreshToken rotation")
            let opened = await waitUntilCondition { driver.openCalls.count == 1 }
            XCTAssertTrue(opened)
            sseStream.send(SseFrame(event: "ready"))
            _ = await waitUntilCondition { await hub.health().isHealthy }
        }
    }

    func testStalePrincipalMismatchOfAccountANeverClearsNewSessionOfAccountB() async throws {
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

        let accountAId = "019320a0-0000-7000-8000-000000000001"
        let tempRoot = FileManager.default.temporaryDirectory.appendingPathComponent("s11-r1-5-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tempRoot, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempRoot) }

        let storeProvider = AccountScopedStoreProvider(rootDirectoryURL: tempRoot)
        let cleanup = SessionCleanup(storeProvider: storeProvider)
        let cleanupGate = TestAsyncGate()
        let cleanupDone = LockedBox<Bool>(false)
        await cleanup.register(GatedLogoutCleanupParticipant(
            targetAccountId: accountAId,
            gate: cleanupGate,
            onDone: { cleanupDone.set(true) }
        ))

        let transport = ContractFakeTransport()
        transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: loginBData)
        transport.enqueue(method: .get, path: "/api/v1/me", handlers: [
            { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: meAData, headers: ["Thi360-Principal": "principal-WRONG"]) },
            { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: meBData, headers: ["Thi360-Principal": "principal-B"]) }
        ])

        let tokenStore = InMemoryTokenStore(initialTokens: SessionTokens(
            accessToken: "accA-access",
            refreshToken: "accA-refresh",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.demo",
            accountId: accountAId
        ))
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        apiClient.principalStore.bind("principal-A")
        let hub = RealtimeHub(openStream: MockSseHubDriver().makeOpener(), clock: FakeRealtimeClock())
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            realtimeHub: hub,
            storeProvider: storeProvider,
            sessionCleanup: cleanup
        )

        // Trigger principal mismatch on account A -> pauses inside sessionCleanup.runLogout.
        _ = try? await apiClient.me()
        await cleanupGate.waitUntilEntered()

        // While account A's mismatch handler is mid-cleanup, account B signs in cleanly.
        try await sessionStore.login(identifier: "student.b", password: "Password123!")
        XCTAssertEqual(sessionStore.state, .active)
        XCTAssertEqual(try tokenStore.read()?.accessToken, "accB-access")
        XCTAssertEqual(apiClient.principalStore.current(), "principal-B")

        // Release account A's stale mismatch cleanup -> must NEVER wipe account B's tokens or sign out B.
        await cleanupGate.release()
        let finishedCleanup = await waitUntilCondition { cleanupDone.snapshot() }
        XCTAssertTrue(finishedCleanup)
        for _ in 0..<20 { await Task.yield() }

        XCTAssertEqual(sessionStore.state, .active, "Stale mismatch cleanup from account A must never sign out account B")
        XCTAssertEqual(try tokenStore.read()?.accessToken, "accB-access", "Stale mismatch cleanup from account A must never wipe account B tokens")
        XCTAssertEqual(apiClient.principalStore.current(), "principal-B", "Stale mismatch cleanup from account A must never reset account B principal")
    }

    func testSetRealtimeForegroundTrueReturnsImmediatelyWhenMeHangs() async throws {
        let meAData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let meGate = TestAsyncGate()

        let transport = ContractFakeTransport()
        transport.register(method: .get, path: "/api/v1/me") { _ in
            await meGate.enterAndWait()
            return ContractFakeTransport.jsonResponse(
                statusCode: 200,
                data: meAData,
                headers: ["Thi360-Principal": "principal-A"]
            )
        }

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
        let hub = RealtimeHub(openStream: MockSseHubDriver().makeOpener(), clock: FakeRealtimeClock())
        let sessionStore = SessionStore(tokenStore: tokenStore, apiClient: apiClient, realtimeHub: hub)

        let fgCompleted = LockedBox<Bool>(false)
        let fgTask = Task {
            await sessionStore.setRealtimeForeground(true)
            fgCompleted.set(true)
        }
        defer {
            Task { await meGate.release() }
            fgTask.cancel()
        }

        await meGate.waitUntilEntered()
        let returnedWhileMeHung = await waitUntilCondition(timeoutSeconds: 0.4) { fgCompleted.snapshot() }
        XCTAssertTrue(
            returnedWhileMeHung,
            "setRealtimeForeground(true) must return immediately without awaiting /me so foreground attempt recovery and inbound links are never blocked"
        )

        await meGate.release()
        await fgTask.value
        let bound = await waitUntilCondition { apiClient.principalStore.current() == "principal-A" }
        XCTAssertTrue(bound, "Backgrounded /me fetch should still complete and bind principal once network responds")
    }

    func testBufferedSignalOfAccountAIsHarmlessOnSwitchAndColdLaunchOnlineAndRefreshMismatchRace() async throws {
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
        let refreshData = try ContractFixtureLoader.loadAuthFixture("refresh-200.json")

        // Case 1: Cold launch online binds principal without bumping epoch and opens SSE.
        do {
            let driver = MockSseHubDriver()
            let sseStream = driver.enqueueOpen()
            let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())

            let transport = ContractFakeTransport()
            transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/refresh", statusCode: 200, data: refreshData)
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meAData, headers: ["Thi360-Principal": "principal-A"])

            let tokenStore = InMemoryTokenStore(initialTokens: SessionTokens(
                accessToken: "cold-access-A",
                refreshToken: "cold-refresh-A",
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
            let sessionStore = SessionStore(tokenStore: tokenStore, apiClient: apiClient, realtimeHub: hub)
            let epochBefore = apiClient.principalStore.epoch()
            let subTask = Task {
                let s = await hub.subscribe(topic: .learnerBell, key: nil)
                for await _ in s {}
            }
            defer { subTask.cancel() }

            await sessionStore.validateSessionOnLaunch()
            XCTAssertEqual(sessionStore.state, .active)
            XCTAssertEqual(sessionStore.connectivityState, .online)
            XCTAssertEqual(apiClient.principalStore.current(), "principal-A")
            XCTAssertEqual(apiClient.principalStore.epoch(), epochBefore, "Cold launch online first bind must not bump epoch")
            let opened = await waitUntilCondition { driver.openCalls.count == 1 }
            XCTAssertTrue(opened)
            sseStream.send(SseFrame(event: "ready"))
            let healthy = await waitUntilCondition { await hub.health().isHealthy }
            XCTAssertTrue(healthy)
        }

        // Case 2 (T-1 app-level safety): Buffered unread signal from A is discarded on switch -> 0 extra GETs for A, B bell stays clean.
        do {
            NotificationBellRegistry.shared.reset()
            defer { NotificationBellRegistry.shared.reset() }

            let bellAInFlightGate = TestAsyncGate()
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
            transport.register(method: .get, path: "/api/v1/me/notifications/unread-count") { req in
                if req.header(.authorization) == "Bearer accB-access" {
                    return ContractFakeTransport.jsonResponse(
                        statusCode: 200,
                        data: Data(#"{"count":7}"#.utf8),
                        headers: ["Thi360-Principal": "principal-B"]
                    )
                }
                await bellAInFlightGate.enterAndWait()
                return ContractFakeTransport.jsonResponse(
                    statusCode: 200,
                    data: Data(#"{"count":3}"#.utf8),
                    headers: ["Thi360-Principal": "principal-A"]
                )
            }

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
            let sessionStore = SessionStore(tokenStore: tokenStore, apiClient: apiClient, realtimeHub: hub)
            await sessionStore.fetchAndPersistAccountIdIfMissing()

            // Hold bellA's initial GET in flight while A's channel becomes healthy and queues buffered signals.
            let bellA = NotificationBellRegistry.shared.model(sessionStore: sessionStore)
            bellA.start(isSceneActive: true)
            await bellAInFlightGate.waitUntilEntered()
            let openedA = await waitUntilCondition { driver.openCalls.count == 1 }
            XCTAssertTrue(openedA)
            streamA.send(SseFrame(event: "ready"))
            _ = await waitUntilCondition { await hub.health().isHealthy }

            // Also keep a raw paused subscriber whose stream has an unread buffered signal from A when login(B) executes.
            let rawStreamA = await hub.subscribe(topic: .learnerBell, key: nil)
            streamA.send(SseFrame(event: "learner.bell"))

            let aBellCallsBeforeSwitch = transport.requests(method: .get, path: "/api/v1/me/notifications/unread-count")
                .filter { $0.header(.authorization) == "Bearer accA-access" }
                .count
            XCTAssertEqual(aBellCallsBeforeSwitch, 1)

            try await sessionStore.login(identifier: "student.b", password: "Password123!")
            await bellAInFlightGate.release()

            // Draining rawStreamA after switch must yield ZERO stale buffered elements from A.
            var drainedAfterSwitch: [SyncReason] = []
            for await reasons in rawStreamA {
                drainedAfterSwitch.append(contentsOf: reasons)
            }
            XCTAssertTrue(drainedAfterSwitch.isEmpty, "Closing A's channel on account switch must discard unread buffered signals of A")

            let bellB = NotificationBellRegistry.shared.model(sessionStore: sessionStore)
            XCTAssertFalse(bellB === bellA)
            bellB.start(isSceneActive: true)
            defer { bellB.stop() }
            let loadedB = await waitUntilCondition { await MainActor.run { bellB.unreadCount == 7 } }
            XCTAssertTrue(loadedB)
            let openedB = await waitUntilCondition { driver.openCalls.count == 2 }
            XCTAssertTrue(openedB)
            streamB.send(SseFrame(event: "ready"))
            _ = await waitUntilCondition { await hub.health().isHealthy }

            let aBellCallsAfterSwitch = transport.requests(method: .get, path: "/api/v1/me/notifications/unread-count")
                .filter { $0.header(.authorization) == "Bearer accA-access" }
                .count
            XCTAssertEqual(aBellCallsAfterSwitch, aBellCallsBeforeSwitch, "Buffered signal from A must cause zero extra GETs for A after switching to B")
            XCTAssertEqual(bellB.unreadCount, 7, "Account B bell data must stay intact")
        }

        // Case 3 (S10 R2-2(c) cross-check): In-flight refresh completing after principal mismatch must not resurrect cleared session.
        do {
            let refreshGate = TestAsyncGate()
            let transport = ContractFakeTransport()
            transport.register(method: .post, path: "/api/v1/auth/mobile/refresh") { _ in
                await refreshGate.enterAndWait()
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: refreshData)
            }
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
            let hub = RealtimeHub(openStream: MockSseHubDriver().makeOpener(), clock: FakeRealtimeClock())
            let sessionStore = SessionStore(tokenStore: tokenStore, apiClient: apiClient, realtimeHub: hub)
            let epochA = apiClient.principalStore.bind("principal-A")

            let refreshTask = Task {
                try? await apiClient.refresher.refreshIfNeeded(failedAccessToken: "accA-access")
            }
            await refreshGate.waitUntilEntered()

            // Principal mismatch fires while refresh is in flight -> signs out and clears tokens.
            apiClient.principalStore.reportMismatch(expected: "principal-A", received: "principal-WRONG", requestEpoch: epochA)
            let signedOut = await waitUntilCondition { await MainActor.run { sessionStore.state == .signedOut(reason: .expired) } }
            XCTAssertTrue(signedOut)

            await refreshGate.release()
            _ = await refreshTask.value

            XCTAssertEqual(sessionStore.state, .signedOut(reason: .expired), "Late refresh after mismatch must not resurrect session")
            XCTAssertNil(try tokenStore.read(), "Late refresh after mismatch must not re-write tokens")
        }
    }
}

private struct GatedLogoutCleanupParticipant: SessionCleanupParticipant {
    let id = "s11.test.gated-logout-cleanup"
    let targetAccountId: String
    let gate: TestAsyncGate
    let onDone: @Sendable () -> Void

    func onLogout(accountId: String) async throws {
        guard accountId == targetAccountId else { return }
        await gate.enterAndWait()
        onDone()
    }
}
