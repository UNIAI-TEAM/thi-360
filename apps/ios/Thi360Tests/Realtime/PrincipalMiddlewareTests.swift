import Foundation
import HTTPTypes
import OpenAPIRuntime
import XCTest
@testable import Thi360

@MainActor
final class PrincipalMiddlewareTests: XCTestCase {
    func testMismatchTriggersResetClosesChannelAndDiscardsResponse() async throws {
        let meData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let driver = MockSseHubDriver()
        let sseStream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: SessionTokens(
                accessToken: "acc-1-token",
                refreshToken: "acc-1-refresh",
                accessExpiresIn: 300,
                refreshExpiresIn: 604_800,
                mustChangePassword: false,
                username: "student.demo",
                accountId: "019320a0-0000-7000-8000-000000000001"
            )
        ) { transport in
            transport.registerJSON(
                method: .get,
                path: "/api/v1/me",
                statusCode: 200,
                data: meData,
                headers: ["Thi360-Principal": "principal-B"]
            )
        }
        sessionStore.apiClient.principalStore.bind("principal-A")
        await hub.setSession(RealtimeSessionContext(
            accountId: "019320a0-0000-7000-8000-000000000001",
            principal: "principal-A",
            epoch: sessionStore.apiClient.principalStore.epoch()
        ))

        var clearedCalled = false
        sessionStore.onSessionCleared = {
            clearedCalled = true
        }
        let subTask = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { subTask.cancel() }

        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        sseStream.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        let mismatchObserver = sessionStore.apiClient.principalStore.addMismatchListener {
            Task { await hub.setSession(nil, invalidateSubscribers: true) }
        }
        defer { sessionStore.apiClient.principalStore.removeMismatchListener(mismatchObserver) }

        do {
            _ = try await sessionStore.apiClient.me()
            XCTFail("Expected PrincipalError.mismatch on mismatched Thi360-Principal header")
        } catch let error as PrincipalError {
            XCTAssertEqual(error, .mismatch(expected: "principal-A", received: "principal-B"))
        }

        let closed = await waitUntilCondition { sseStream.isClosed }
        XCTAssertTrue(closed, "Principal mismatch must close active SSE channel")
        let cleared = await waitUntilCondition {
            await MainActor.run { clearedCalled && sessionStore.state == .signedOut(reason: .expired) }
        }
        XCTAssertTrue(cleared, "Principal mismatch must sign out and clear cached session data without looping /me")
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me"), 1)
    }

    func testThreeClientPathsDiscardStaleEpochResponseAcrossAToBToA() async throws {
        let meData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let ticketData = try ContractFixtureLoader.loadApiFixture("support-getMySupportTicket-200.json")
        let examsData = try ContractFixtureLoader.loadApiFixture("my-exams-list-200.json")
        let ticketId = "00000000-0000-7000-8000-000000000011"

        let gate1 = TestAsyncGate()
        let gate2 = TestAsyncGate()
        let gate3 = TestAsyncGate()

        let tokens = SessionTokens(
            accessToken: "token-A",
            refreshToken: "refresh-A",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "userA",
            accountId: "acc-A"
        )
        let (_, _, _, _) = try SessionTestFactory.makeContractStack(initialTokens: tokens)
        let tokenStore = InMemoryTokenStore(initialTokens: tokens)
        let transport = ContractFakeTransport()
        transport.register(method: .get, path: "/api/v1/me") { _ in
            await gate1.enterAndWait()
            return ContractFakeTransport.jsonResponse(statusCode: 200, data: meData, headers: ["Thi360-Principal": "principal-A"])
        }
        transport.register(method: .get, path: "/api/v1/me/support/tickets/\(ticketId)") { _ in
            await gate2.enterAndWait()
            return ContractFakeTransport.jsonResponse(statusCode: 200, data: ticketData, headers: ["Thi360-Principal": "principal-A"])
        }
        transport.register(method: .get, path: "/api/v1/me/exams") { _ in
            await gate3.enterAndWait()
            return ContractFakeTransport.jsonResponse(statusCode: 200, data: examsData, headers: ["Thi360-Principal": "principal-A"])
        }

        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        apiClient.principalStore.bind("principal-A")

        let supportClient = apiClient.makeSupportClient(account: "acc-A")
        let customClient = apiClient.makeAuthenticatedClient(leadingMiddlewares: [])

        let req1 = Task { try await apiClient.authenticatedClient.me() }
        let req2 = Task { try await supportClient.getMySupportTicket(path: .init(id: ticketId)) }
        let req3 = Task { try await customClient.listMyExams() }

        await gate1.waitUntilEntered()
        await gate2.waitUntilEntered()
        await gate3.waitUntilEntered()

        // Cycle A -> B -> A so current principal is "principal-A" again, but epoch advanced.
        apiClient.principalStore.reset()
        apiClient.principalStore.bind("principal-B")
        apiClient.principalStore.reset()
        apiClient.principalStore.bind("principal-A")

        await gate1.release()
        await gate2.release()
        await gate3.release()

        for (label, result) in [
            ("authenticatedClient", await TaskResult.capture { _ = try await req1.value }),
            ("makeSupportClient", await TaskResult.capture { _ = try await req2.value }),
            ("makeAuthenticatedClient", await TaskResult.capture { _ = try await req3.value })
        ] {
            guard case let .failure(error) = result else {
                XCTFail("\(label) must discard response from stale epoch even after A -> B -> A")
                continue
            }
            let principalError = (error as? PrincipalError) ?? ((error as? ClientError)?.underlyingError as? PrincipalError)
            XCTAssertEqual(principalError, .staleSessionEpoch, "\(label) should fail with staleSessionEpoch")
        }
    }

    func testPublicCacheableGetSkipsPrincipalCheckAndSameSessionMeDoesNotBumpEpoch() async throws {
        let meData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let filtersData = try ContractFixtureLoader.loadApiFixture("storefront-filters-200.json")

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(
                method: .get,
                path: "/api/v1/me",
                statusCode: 200,
                data: meData,
                headers: ["Thi360-Principal": "principal-A"]
            )
            transport.registerJSON(
                method: .get,
                path: "/api/v1/public/storefront/filters",
                statusCode: 200,
                data: filtersData,
                headers: ["Thi360-Principal": "unrelated-public-value"]
            )
        }

        sessionStore.apiClient.principalStore.bind("principal-A")
        let epochBefore = sessionStore.apiClient.principalStore.epoch()

        // Public cacheable GET must not compare principal even when called via authenticatedClient.
        let filtersOut = try await sessionStore.apiClient.authenticatedClient.getStorefrontFilters()
        guard case .ok = filtersOut else {
            return XCTFail("Expected 200 for public cacheable storefront filters")
        }
        XCTAssertEqual(sessionStore.apiClient.principalStore.epoch(), epochBefore)

        // Periodic /me recheck with same principal must not bump epoch.
        _ = try await sessionStore.apiClient.me()
        _ = try await sessionStore.apiClient.me()
        XCTAssertEqual(sessionStore.apiClient.principalStore.epoch(), epochBefore)
    }

    func testFirstBindIfUnboundDoesNotBumpEpochOrKillInFlightSameSessionRequest() async throws {
        let meData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let examsData = try ContractFixtureLoader.loadApiFixture("my-exams-list-200.json")
        let examsGate = TestAsyncGate()
        let wrongPrincipalGate = TestAsyncGate()

        let initialTokens = SessionTokens(
            accessToken: "accA-access",
            refreshToken: "accA-refresh",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.demo",
            accountId: "019320a0-0000-7000-8000-000000000001"
        )
        let (sessionStore, _, _, _) = try SessionTestFactory.makeContractStack(
            initialTokens: initialTokens
        ) { transport in
            transport.registerJSON(
                method: .get,
                path: "/api/v1/me",
                statusCode: 200,
                data: meData,
                headers: ["Thi360-Principal": "principal-A"]
            )
            transport.enqueue(method: .get, path: "/api/v1/me/exams", handlers: [
                { _ in
                    await examsGate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(
                        statusCode: 200,
                        data: examsData,
                        headers: ["Thi360-Principal": "principal-A"]
                    )
                },
                { _ in
                    await wrongPrincipalGate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(
                        statusCode: 200,
                        data: examsData,
                        headers: ["Thi360-Principal": "principal-B"]
                    )
                }
            ])
        }

        XCTAssertNil(sessionStore.apiClient.principalStore.current())
        let epochBefore = sessionStore.apiClient.principalStore.epoch()

        // Both requests start on the open session before /me binds the principal for the first time.
        let sameOwnerTask = Task { try await sessionStore.apiClient.authenticatedClient.listMyExams() }
        await examsGate.waitUntilEntered()
        let wrongOwnerTask = Task { try await sessionStore.apiClient.authenticatedClient.listMyExams() }
        await wrongPrincipalGate.waitUntilEntered()

        await sessionStore.fetchAndPersistAccountIdIfMissing()
        XCTAssertEqual(sessionStore.apiClient.principalStore.current(), "principal-A")
        XCTAssertEqual(
            sessionStore.apiClient.principalStore.epoch(),
            epochBefore,
            "First bindIfUnbound for an already-open session must not bump sessionEpoch"
        )

        await examsGate.release()
        let sameOwnerOutput = try await sameOwnerTask.value
        guard case .ok = sameOwnerOutput else {
            return XCTFail("In-flight same-session request started before first bindIfUnbound must succeed")
        }

        await wrongPrincipalGate.release()
        let wrongOwnerResult = await TaskResult.capture { _ = try await wrongOwnerTask.value }
        guard case let .failure(error) = wrongOwnerResult else {
            return XCTFail("In-flight response carrying another principal after bindIfUnbound must still trigger mismatch")
        }
        let principalError = (error as? PrincipalError) ?? ((error as? ClientError)?.underlyingError as? PrincipalError)
        XCTAssertEqual(principalError, .mismatch(expected: "principal-A", received: "principal-B"))
    }
}

private enum TaskResult {
    case success
    case failure(Error)

    static func capture(_ operation: () async throws -> Void) async -> TaskResult {
        do {
            try await operation()
            return .success
        } catch {
            return .failure(error)
        }
    }
}
