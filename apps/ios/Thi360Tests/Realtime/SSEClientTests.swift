import Foundation
import HTTPTypes
import OpenAPIRuntime
import OpenAPIURLSession
import XCTest
@testable import Thi360

@MainActor
final class SSEClientTests: XCTestCase {
    override func tearDown() {
        MockSSEURLProtocol.reset()
        super.tearDown()
    }

    private func makeURLProtocolTransport() -> URLSessionTransport {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [MockSSEURLProtocol.self]
        config.urlCache = nil
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        let session = URLSession(configuration: config)
        return URLSessionTransport(configuration: .init(session: session))
    }

    func testExpiredAccessRefreshesOnce() async throws {
        let refreshFixture = try ContractFixtureLoader.loadAuthFixture("refresh-200.json")
        let unauthorizedFixture = try ContractFixtureLoader.loadApiFixture("me-401-unauthenticated.json")
        let principal = "principal-student-1"

        let initialTokens = SessionTokens(
            accessToken: "expired-access-token",
            refreshToken: "valid-refresh-token",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.demo",
            accountId: "acc-1"
        )
        let tokenStore = InMemoryTokenStore(initialTokens: initialTokens)
        let transport = makeURLProtocolTransport()
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        apiClient.principalStore.bind(principal)

        let refreshCalls = LockedBox<Int>(0)
        let streamCalls = LockedBox<Int>(0)
        let activeProtocol = LockedBox<UncheckedSendableRef<MockSSEURLProtocol>?>(nil)

        MockSSEURLProtocol.configure { request, proto in
            let path = request.url?.path ?? ""
            if path == "/api/v1/auth/mobile/refresh" {
                refreshCalls.modify { $0 += 1 }
                proto.sendResponse(statusCode: 200, headers: ["Content-Type": "application/json"])
                proto.sendData(refreshFixture)
                proto.finish()
            } else if path == "/api/v1/me/events" {
                let auth = request.value(forHTTPHeaderField: "Authorization")
                streamCalls.modify { $0 += 1 }
                if auth == "Bearer expired-access-token" {
                    proto.sendResponse(statusCode: 401, headers: ["Content-Type": "application/json"])
                    proto.sendData(unauthorizedFixture)
                    proto.finish()
                } else {
                    XCTAssertEqual(auth, "Bearer fixture-access-token")
                    activeProtocol.set(UncheckedSendableRef(value: proto))
                    proto.sendResponse(
                        statusCode: 200,
                        headers: [
                            "Content-Type": "text/event-stream",
                            "Thi360-Principal": principal
                        ]
                    )
                    proto.sendChunk("event: ready\ndata: {}\n\n")
                }
            } else {
                proto.sendResponse(statusCode: 404, headers: [:])
                proto.finish()
            }
        }

        let hub = RealtimeHub(openStream: SSEClient.makeOpener(apiClient: apiClient))
        await hub.setSession(RealtimeSessionContext(
            accountId: "acc-1",
            principal: principal,
            epoch: apiClient.principalStore.epoch()
        ))

        let subTask = Task {
            let stream = await hub.subscribe(topic: .attempt, key: "att-1")
            for await _ in stream {}
        }
        defer {
            subTask.cancel()
            activeProtocol.snapshot()?.value.finish()
        }

        let healthy = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(healthy, "401 on stream open must refresh once and open one healthy stream")
        XCTAssertEqual(refreshCalls.snapshot(), 1)
        XCTAssertEqual(streamCalls.snapshot(), 2)
    }

    func testAccountSwitchDuringRefreshPreventsStreamOpeningWithOldToken() async throws {
        let unauthorizedFixture = try ContractFixtureLoader.loadApiFixture("me-401-unauthenticated.json")
        let refreshGate = TestAsyncGate()

        let userATokens = SessionTokens(
            accessToken: "accA-expired-access",
            refreshToken: "accA-refresh",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "userA",
            accountId: "acc-A"
        )
        let userBTokens = SessionTokens(
            accessToken: "accB-access",
            refreshToken: "accB-refresh",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "userB",
            accountId: "acc-B"
        )

        let transport = ContractFakeTransport()
        let tokenStore = InMemoryTokenStore(initialTokens: userATokens)
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        apiClient.principalStore.bind("principal-A")

        transport.register(method: .get, path: "/api/v1/me/events") { req in
            if req.header(.authorization) == "Bearer accA-expired-access" {
                return ContractFakeTransport.jsonResponse(statusCode: 401, data: unauthorizedFixture)
            }
            return (
                HTTPResponse(status: .ok, headerFields: HTTPFields([
                    HTTPField(name: .contentType, value: "text/event-stream"),
                    HTTPField(name: PrincipalMiddleware.headerField, value: "principal-A")
                ])),
                HTTPBody("event: ready\ndata: {}\n\n")
            )
        }
        transport.register(method: .post, path: "/api/v1/auth/mobile/refresh") { _ in
            await refreshGate.enterAndWait()
            let refreshJSON = Data("""
            {
              "accessToken": "accA-refreshed-access",
              "refreshToken": "accA-refresh-2",
              "accessExpiresIn": 300,
              "refreshExpiresIn": 604800,
              "mustChangePassword": false
            }
            """.utf8)
            return ContractFakeTransport.jsonResponse(statusCode: 200, data: refreshJSON)
        }

        let sessionA = RealtimeSessionContext(
            accountId: "acc-A",
            principal: "principal-A",
            epoch: apiClient.principalStore.epoch()
        )
        let openTask = Task {
            try await SSEClient.openStream(apiClient: apiClient, session: sessionA)
        }
        await refreshGate.waitUntilEntered()

        // Switch to account B while account A's refresh is in flight.
        await apiClient.refresher.invalidate()
        apiClient.principalStore.reset()
        try tokenStore.write(userBTokens)
        apiClient.principalStore.bind("principal-B")

        await refreshGate.release()
        do {
            _ = try await openTask.value
            XCTFail("Account A stream must not open after account switched to B during refresh")
        } catch {
            // Expected cancellation or unauthorized error; ensure stream was NOT retried for account B.
        }

        let streamRequests = transport.requests(method: .get, path: "/api/v1/me/events")
        XCTAssertEqual(streamRequests.count, 1, "Bound client must never retry stream open after account switch")
    }

    func testTransientRefreshFailureRetainsSessionAndRecovers() async throws {
        let unauthorizedFixture = try ContractFixtureLoader.loadApiFixture("me-401-unauthenticated.json")
        let refreshFixture = try ContractFixtureLoader.loadAuthFixture("refresh-200.json")
        let principal = "principal-student-1"

        let initialTokens = SessionTokens(
            accessToken: "expired-access",
            refreshToken: "valid-refresh",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.demo",
            accountId: "acc-1"
        )

        let (sessionStore, tokenStore, _, _) = try SessionTestFactory.makeContractStack(
            initialTokens: initialTokens
        ) { transport in
            transport.enqueue(method: .post, path: "/api/v1/auth/mobile/refresh", handlers: [
                { _ in throw URLError(.notConnectedToInternet) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: refreshFixture) }
            ])
            transport.register(method: .get, path: "/api/v1/me/events") { req in
                if req.header(.authorization) == "Bearer expired-access" {
                    return ContractFakeTransport.jsonResponse(statusCode: 401, data: unauthorizedFixture)
                }
                return (
                    HTTPResponse(status: .ok, headerFields: HTTPFields([
                        HTTPField(name: .contentType, value: "text/event-stream"),
                        HTTPField(name: PrincipalMiddleware.headerField, value: principal)
                    ])),
                    HTTPBody("event: ready\ndata: {}\n\n")
                )
            }
        }
        sessionStore.apiClient.principalStore.bind(principal)

        let sessionCtx = RealtimeSessionContext(
            accountId: "acc-1",
            principal: principal,
            epoch: sessionStore.apiClient.principalStore.epoch()
        )
        do {
            _ = try await SSEClient.openStream(apiClient: sessionStore.apiClient, session: sessionCtx)
            XCTFail("Expected transient network error from failed refresh")
        } catch let error as MobileApiError {
            XCTAssertTrue(error.isOfflineOrConnectivity)
        }

        XCTAssertEqual(sessionStore.state, .active, "Transient refresh error must not clear session")
        XCTAssertNotNil(try tokenStore.read(), "Transient refresh error must retain tokens")

        let recovered = try await SSEClient.openStream(apiClient: sessionStore.apiClient, session: sessionCtx)
        guard case let .open(_, frames, close) = recovered else {
            return XCTFail("Expected stream recovery once refresh succeeds")
        }
        defer { close() }
        var iterator = frames.makeAsyncIterator()
        let first = try await iterator.next()
        XCTAssertEqual(first, SseFrame(event: "ready"))
        XCTAssertEqual(sessionStore.state, .active)
    }

    func testURLProtocolRealFramesDriveResultViewModelAndMissedSignalResolvesOnSafetyNet() async throws {
        let attemptId = "00000000-0000-7000-8000-000000000011"
        let principal = "principal-student-1"
        let gradingData = try ContractFixtureLoader.loadApiFixture("attempts-result-200-grading.json")
        let scoredData = try ContractFixtureLoader.loadApiFixture("attempts-result-200-scored.json")

        let initialTokens = SessionTokens(
            accessToken: "valid-access",
            refreshToken: "valid-refresh",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.demo",
            accountId: "acc-1"
        )
        let tokenStore = InMemoryTokenStore(initialTokens: initialTokens)
        let transport = makeURLProtocolTransport()
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        apiClient.principalStore.bind(principal)

        let resultCallCount = LockedBox<Int>(0)
        let streamProto = LockedBox<UncheckedSendableRef<MockSSEURLProtocol>?>(nil)

        MockSSEURLProtocol.configure { request, proto in
            let path = request.url?.path ?? ""
            if path == "/api/v1/me/events" {
                streamProto.set(UncheckedSendableRef(value: proto))
                proto.sendResponse(
                    statusCode: 200,
                    headers: [
                        "Content-Type": "text/event-stream",
                        "Thi360-Principal": principal
                    ]
                )
                proto.sendChunk("event: ready\ndata: {}\n\n")
            } else if path == "/api/v1/me/attempts/\(attemptId)/result" {
                let call = resultCallCount.modify { value in
                    value += 1
                    return value
                }
                proto.sendResponse(
                    statusCode: 200,
                    headers: [
                        "Content-Type": "application/json",
                        "Thi360-Principal": principal
                    ]
                )
                // Call 1 = initial load, Call 2 = immediate sync on SSE ready, Call 3 = sync on attempt frame.
                proto.sendData(call <= 2 ? gradingData : scoredData)
                proto.finish()
            } else {
                proto.sendResponse(statusCode: 200, headers: ["Content-Type": "application/json"])
                proto.sendData(Data("[]".utf8))
                proto.finish()
            }
        }

        let hub = RealtimeHub(openStream: SSEClient.makeOpener(apiClient: apiClient))
        await hub.setSession(RealtimeSessionContext(
            accountId: "acc-1",
            principal: principal,
            epoch: apiClient.principalStore.epoch()
        ))

        let pollClock = FakePollClock()
        let poller = GradingPoller(clock: pollClock, interval: .seconds(3), window: .seconds(120))
        let repo = ResultRepository(
            api: OpenAPIResultAPI(apiClient: apiClient),
            catalogOptionsCache: CatalogOptionsCache(apiClient: apiClient)
        )
        let vm = ResultViewModel(
            attemptId: attemptId,
            repository: repo,
            poller: poller,
            realtimeHub: hub
        )

        await vm.loadResultNow(isSceneActive: true)
        XCTAssertEqual(vm.currentResult?.state, .grading)

        let becameHealthy = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(becameHealthy)
        let syncedOnReady = await waitUntilCondition { resultCallCount.snapshot() == 2 }
        XCTAssertTrue(syncedOnReady, "Ready frame must trigger immediate sync while still grading")

        // Push real SSE frame through URLProtocol -> ResultViewModel fetches GET /result and updates to .scored.
        streamProto.snapshot()?.value.sendChunk("event: attempt\ndata: {\"key\":\"\(attemptId)\"}\n\n")
        let becameScored = await waitUntilCondition { await MainActor.run { vm.currentResult?.state == .scored } }
        XCTAssertTrue(becameScored, "Real SSE attempt frame must trigger GET /result and update ResultViewModel state")
        XCTAssertEqual(resultCallCount.snapshot(), 3)

        vm.onDisappear()
        streamProto.snapshot()?.value.finish()
    }

    func testMissedSignalWhileHealthyResolvesOn60SecondSafetyNet() async throws {
        let attemptId = "00000000-0000-7000-8000-000000000012"
        let gradingData = try ContractFixtureLoader.loadApiFixture("attempts-result-200-grading.json")
        let scoredData = try ContractFixtureLoader.loadApiFixture("attempts-result-200-scored.json")

        let driver = MockSseHubDriver()
        let stream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))
        let preSub = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { preSub.cancel() }
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        stream.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.enqueue(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result", handlers: [
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: gradingData) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: scoredData) }
            ])
            transport.registerJSON(method: .get, path: "/api/v1/catalog/options", statusCode: 200, data: Data("[]".utf8))
        }

        let pollClock = FakePollClock()
        let poller = GradingPoller(clock: pollClock, interval: .seconds(3), window: .seconds(120))
        let repo = ResultRepository(
            api: OpenAPIResultAPI(apiClient: sessionStore.apiClient),
            catalogOptionsCache: CatalogOptionsCache(apiClient: sessionStore.apiClient)
        )
        let vm = ResultViewModel(attemptId: attemptId, repository: repo, poller: poller, realtimeHub: hub)
        await vm.loadResultNow(isSceneActive: true)
        await pollClock.waitForWaiter()
        XCTAssertEqual(vm.currentResult?.state, .grading)
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result"), 1)

        // Advance 30s -> still dilated (no 3s poll).
        await pollClock.advance(by: .seconds(30))
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result"), 1)

        // Advance to 60s safety net -> missed signal resolved.
        await pollClock.advance(by: .seconds(30))
        let resolved = await waitUntilCondition { await MainActor.run { vm.currentResult?.state == .scored } }
        XCTAssertTrue(resolved, "Missed signal on healthy channel must resolve at 60s safety net")
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/result"), 2)

        vm.onDisappear()
        stream.finish()
    }

    func testNonSSE200HtmlAnd200MissingPrincipalBackoffWithoutMismatch() async throws {
        let principal = "principal-student-1"
        let initialTokens = SessionTokens(
            accessToken: "valid-access",
            refreshToken: "valid-refresh",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.demo",
            accountId: "acc-1"
        )
        let tokenStore = InMemoryTokenStore(initialTokens: initialTokens)
        let transport = makeURLProtocolTransport()
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        apiClient.principalStore.bind(principal)

        let attemptCount = LockedBox<Int>(0)
        let activeProto = LockedBox<UncheckedSendableRef<MockSSEURLProtocol>?>(nil)
        let mismatchTriggered = LockedBox<Bool>(false)

        MockSSEURLProtocol.configure { _, proto in
            let attempt = attemptCount.modify { value in
                value += 1
                return value
            }
            switch attempt {
            case 1:
                // Captive portal / proxy returns 200 text/html instead of text/event-stream.
                proto.sendResponse(statusCode: 200, headers: ["Content-Type": "text/html"])
                proto.sendChunk("<html>login portal</html>")
                proto.finish()
            case 2:
                // Proxy returns 200 text/event-stream without Thi360-Principal header.
                proto.sendResponse(statusCode: 200, headers: ["Content-Type": "text/event-stream"])
                proto.sendChunk("event: ready\ndata: {}\n\n")
                proto.finish()
            default:
                activeProto.set(UncheckedSendableRef(value: proto))
                proto.sendResponse(
                    statusCode: 200,
                    headers: [
                        "Content-Type": "text/event-stream",
                        "Thi360-Principal": principal
                    ]
                )
                proto.sendChunk("event: ready\ndata: {}\n\n")
            }
        }

        let hubClock = FakeRealtimeClock()
        let hub = RealtimeHub(
            openStream: SSEClient.makeOpener(apiClient: apiClient),
            clock: hubClock,
            onMismatch: {
                mismatchTriggered.set(true)
            }
        )
        await hub.setSession(RealtimeSessionContext(
            accountId: "acc-1",
            principal: principal,
            epoch: apiClient.principalStore.epoch()
        ))

        let subTask = Task {
            let stream = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in stream {}
        }
        defer {
            subTask.cancel()
            activeProto.snapshot()?.value.finish()
        }

        // Attempt 1 (200 text/html) -> unhealthy(.error), schedules 5s backoff, NO mismatch.
        let unhealthy1 = await waitUntilCondition { await hub.health() == .unhealthy(.error) }
        XCTAssertTrue(unhealthy1, "200 text/html must be treated as transport error")
        XCTAssertFalse(mismatchTriggered.snapshot())

        // Backoff 5s -> Attempt 2 (200 SSE missing Thi360-Principal) -> unhealthy(.error), schedules 10s backoff, NO mismatch.
        await hubClock.waitForWaiter()
        await hubClock.advance(by: .seconds(5))
        let reached2 = await waitUntilCondition { attemptCount.snapshot() == 2 }
        XCTAssertTrue(reached2)
        await hubClock.waitForWaiter()
        XCTAssertFalse(mismatchTriggered.snapshot(), "200 missing Thi360-Principal must not trigger principal mismatch")
        XCTAssertEqual(apiClient.principalStore.current(), principal, "Principal must remain bound across proxy errors")

        // Backoff 10s -> Attempt 3 (valid 200 SSE with Thi360-Principal) -> healthy!
        await hubClock.advance(by: .seconds(10))
        let healthy = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(healthy, "Hub must recover via backoff once valid SSE stream returns")
        XCTAssertEqual(attemptCount.snapshot(), 3)
    }
}
