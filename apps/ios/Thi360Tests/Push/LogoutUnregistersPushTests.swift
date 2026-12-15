import Foundation
import HTTPTypes
import OpenAPIRuntime
import OpenAPIURLSession
import XCTest
@testable import Thi360

private final class LogoutPushStubURLProtocol: URLProtocol, @unchecked Sendable {
    private static let lock = NSLock()
    private static var handler: ((URLRequest) -> Result<(HTTPURLResponse, Data), Error>)?
    private static var delayProvider: ((URLRequest) -> TimeInterval)?
    private var scheduledWorkItem: DispatchWorkItem?

    static func configure(
        delaySeconds: TimeInterval = 0,
        delayPathContains: String? = nil,
        handler: @escaping (URLRequest) -> Result<(HTTPURLResponse, Data), Error>
    ) {
        lock.lock()
        self.delayProvider = { request in
            guard delaySeconds > 0 else { return 0 }
            if let delayPathContains {
                return (request.url?.path.contains(delayPathContains) == true) ? delaySeconds : 0
            }
            return delaySeconds
        }
        self.handler = handler
        lock.unlock()
    }

    static func reset() {
        lock.lock()
        self.delayProvider = nil
        self.handler = nil
        lock.unlock()
    }

    override class func canInit(with request: URLRequest) -> Bool {
        true
    }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest {
        request
    }

    override func startLoading() {
        let (currentHandler, currentDelay): (((URLRequest) -> Result<(HTTPURLResponse, Data), Error>)?, TimeInterval) = {
            Self.lock.lock()
            defer { Self.lock.unlock() }
            return (Self.handler, Self.delayProvider?(self.request) ?? 0)
        }()

        let workItem = DispatchWorkItem { [weak self] in
            guard let self else { return }
            guard let currentHandler else {
                self.client?.urlProtocol(self, didFailWithError: URLError(.badURL))
                return
            }
            switch currentHandler(self.request) {
            case let .success((response, data)):
                self.client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
                if !data.isEmpty {
                    self.client?.urlProtocol(self, didLoad: data)
                }
                self.client?.urlProtocolDidFinishLoading(self)
            case let .failure(error):
                self.client?.urlProtocol(self, didFailWithError: error)
            }
        }
        scheduledWorkItem = workItem

        if currentDelay > 0 {
            DispatchQueue.global().asyncAfter(deadline: .now() + currentDelay, execute: workItem)
        } else {
            workItem.perform()
        }
    }

    override func stopLoading() {
        scheduledWorkItem?.cancel()
        scheduledWorkItem = nil
    }
}

@MainActor
final class LogoutUnregistersPushTests: XCTestCase {
    override func tearDown() {
        LogoutPushStubURLProtocol.reset()
        super.tearDown()
    }

    func testDeleteSentBeforeWipe() async throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-logout-push-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempRoot) }

        let installationStore = InstallationIdStore(
            directoryURL: tempRoot.appendingPathComponent("push", isDirectory: true)
        )
        installationStore.markPermissionPrompted(deferred: false)
        let originalInstallationId = installationStore.installationId
        let initialSeq = installationStore.nextSequence()

        let tokens = SessionTokens(
            accessToken: "access-token-logout-1",
            refreshToken: "refresh-token-logout-1",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.logout",
            accountId: "account-logout-1"
        )
        let sessionContext = SessionStore.pushSessionContext(from: tokens)
        let stateStore = InMemoryPushStateStore(
            initialState: PushPersistedState(
                installationId: originalInstallationId,
                activeRegistration: ActivePushRegistration(
                    sessionId: sessionContext.sessionId,
                    accountId: sessionContext.accountId,
                    token: "test-token-11111111-1111-4111-8111-111111111111",
                    apnsEnvironment: .development,
                    registrationVersion: 1,
                    appVersion: "1.0.0",
                    appLocale: "vi",
                    sequence: initialSeq
                )
            )
        )

        let tokenStore = InMemoryTokenStore(initialTokens: tokens)
        let storeProvider = AccountScopedStoreProvider(
            rootDirectoryURL: tempRoot.appendingPathComponent("accounts", isDirectory: true)
        )
        _ = try await storeProvider.write(
            Data("draft".utf8),
            accountId: "account-logout-1",
            namespace: "drafts",
            key: "k1"
        )

        let lock = NSLock()
        var deleteRequests: [URLRequest] = []
        var tokenStoreIntactDuringDelete = false
        var accountDataIntactDuringDelete = false

        LogoutPushStubURLProtocol.configure { request in
            let url = request.url!
            let method = request.httpMethod?.uppercased() ?? ""
            if method == "DELETE", url.path == "/api/v1/me/push-devices/\(originalInstallationId)" {
                let hasTokens = (try? tokenStore.read()) != nil
                let hasAccountDir = storeProvider.accountDirectoryExists(for: "account-logout-1")
                lock.lock()
                deleteRequests.append(request)
                tokenStoreIntactDuringDelete = hasTokens
                accountDataIntactDuringDelete = hasAccountDir
                lock.unlock()
                let resp = HTTPURLResponse(url: url, statusCode: 204, httpVersion: nil, headerFields: nil)!
                return .success((resp, Data()))
            }
            if method == "POST", url.path == "/api/v1/auth/mobile/logout" {
                let resp = HTTPURLResponse(url: url, statusCode: 204, httpVersion: nil, headerFields: nil)!
                return .success((resp, Data()))
            }
            let resp = HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!
            return .success((resp, Data()))
        }

        let sessionConfig = URLSessionConfiguration.ephemeral
        sessionConfig.protocolClasses = [LogoutPushStubURLProtocol.self]
        let urlSession = URLSession(configuration: sessionConfig)
        let transport = URLSessionTransport(configuration: .init(session: urlSession))
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            logger: RedactingAppLogger(environment: .dev, sink: InMemoryLogSink()),
            localeProvider: { .vi }
        )
        let coordinator = PushRegistrationCoordinator(
            installationStore: installationStore,
            stateStore: stateStore,
            api: OpenAPIPushDeviceAPI(apiClient: apiClient),
            apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: storeProvider,
            sessionCleanup: SessionCleanup(storeProvider: storeProvider),
            onBeforeSignOut: { session in
                await coordinator.unregisterForLogout(session: session, timeout: .seconds(5))
            }
        )

        await sessionStore.signOut(reason: .none)

        let capturedDeletes: [URLRequest] = {
            lock.lock()
            defer { lock.unlock() }
            return deleteRequests
        }()
        XCTAssertEqual(capturedDeletes.count, 1, "Logout must send 1 DELETE /api/v1/me/push-devices/{installationId} before wiping local session")
        XCTAssertTrue(tokenStoreIntactDuringDelete, "Session tokens must still be present while DELETE is in flight")
        XCTAssertTrue(accountDataIntactDuringDelete, "Account data must still be present while DELETE is in flight")

        let queryItems = URLComponents(url: try XCTUnwrap(capturedDeletes.first?.url), resolvingAgainstBaseURL: false)?.queryItems ?? []
        XCTAssertEqual(queryItems.first(where: { $0.name == "registrationVersion" })?.value, "1")
        XCTAssertEqual(queryItems.first(where: { $0.name == "sequence" })?.value, "2")
        XCTAssertEqual(capturedDeletes.first?.value(forHTTPHeaderField: "Authorization"), "Bearer access-token-logout-1")

        XCTAssertNil(try tokenStore.read(), "Local tokens must be wiped after DELETE completes")
        XCTAssertFalse(storeProvider.accountDirectoryExists(for: "account-logout-1"), "Account data must be wiped after DELETE completes")
        XCTAssertEqual(installationStore.installationId, originalInstallationId, "Installation ID must survive logout")
        XCTAssertTrue(installationStore.hasPromptedPushPermission, "Push prompt flag must survive logout")
    }

    func testOfflineDeleteAndLogoutStillWipesLocalSessionWithinBudgetAndPreservesInstallation() async throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-logout-offline-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempRoot) }

        let installationStore = InstallationIdStore(
            directoryURL: tempRoot.appendingPathComponent("push", isDirectory: true)
        )
        installationStore.markPermissionPrompted(deferred: true)
        let originalInstallationId = installationStore.installationId
        let initialSeq = installationStore.nextSequence()

        let tokens = SessionTokens(
            accessToken: "access-token-offline-1",
            refreshToken: "refresh-token-offline-1",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.offline",
            accountId: "account-offline-1"
        )
        let sessionContext = SessionStore.pushSessionContext(from: tokens)
        let stateStore = InMemoryPushStateStore(
            initialState: PushPersistedState(
                installationId: originalInstallationId,
                activeRegistration: ActivePushRegistration(
                    sessionId: sessionContext.sessionId,
                    accountId: sessionContext.accountId,
                    token: "test-token-11111111-1111-4111-8111-111111111112",
                    apnsEnvironment: .development,
                    registrationVersion: 2,
                    appVersion: "1.0.0",
                    appLocale: "vi",
                    sequence: initialSeq
                )
            )
        )

        let tokenStore = InMemoryTokenStore(initialTokens: tokens)
        let storeProvider = AccountScopedStoreProvider(
            rootDirectoryURL: tempRoot.appendingPathComponent("accounts", isDirectory: true)
        )
        _ = try await storeProvider.write(
            Data("draft".utf8),
            accountId: "account-offline-1",
            namespace: "drafts",
            key: "k1"
        )

        LogoutPushStubURLProtocol.configure { _ in
            .failure(URLError(.notConnectedToInternet))
        }

        let sessionConfig = URLSessionConfiguration.ephemeral
        sessionConfig.protocolClasses = [LogoutPushStubURLProtocol.self]
        let urlSession = URLSession(configuration: sessionConfig)
        let transport = URLSessionTransport(configuration: .init(session: urlSession))
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            logger: RedactingAppLogger(environment: .dev, sink: InMemoryLogSink()),
            localeProvider: { .vi }
        )
        let coordinator = PushRegistrationCoordinator(
            installationStore: installationStore,
            stateStore: stateStore,
            api: OpenAPIPushDeviceAPI(apiClient: apiClient),
            apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: storeProvider,
            sessionCleanup: SessionCleanup(storeProvider: storeProvider),
            onBeforeSignOut: { session in
                await coordinator.unregisterForLogout(session: session, timeout: .seconds(5))
            }
        )

        await sessionStore.signOut(reason: .none)

        XCTAssertEqual(sessionStore.state, .signedOut(reason: .none))
        XCTAssertNil(try tokenStore.read(), "Local tokens must be wiped when offline")
        XCTAssertFalse(storeProvider.accountDirectoryExists(for: "account-offline-1"), "Account data must be wiped when offline")
        XCTAssertEqual(installationStore.installationId, originalInstallationId)
        XCTAssertTrue(installationStore.hasPromptedPushPermission)
    }

    func testSlowDeleteTimesOutAndStillWipesLocalSession() async throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-logout-timeout-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempRoot) }

        let installationStore = InstallationIdStore(
            directoryURL: tempRoot.appendingPathComponent("push", isDirectory: true)
        )
        let originalInstallationId = installationStore.installationId
        let initialSeq = installationStore.nextSequence()

        let tokens = SessionTokens(
            accessToken: "access-token-slow-1",
            refreshToken: "refresh-token-slow-1",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.slow",
            accountId: "account-slow-1"
        )
        let sessionContext = SessionStore.pushSessionContext(from: tokens)
        let stateStore = InMemoryPushStateStore(
            initialState: PushPersistedState(
                installationId: originalInstallationId,
                activeRegistration: ActivePushRegistration(
                    sessionId: sessionContext.sessionId,
                    accountId: sessionContext.accountId,
                    token: "test-token-11111111-1111-4111-8111-111111111113",
                    apnsEnvironment: .development,
                    registrationVersion: 1,
                    appVersion: "1.0.0",
                    appLocale: "vi",
                    sequence: initialSeq
                )
            )
        )

        let tokenStore = InMemoryTokenStore(initialTokens: tokens)
        let storeProvider = AccountScopedStoreProvider(
            rootDirectoryURL: tempRoot.appendingPathComponent("accounts", isDirectory: true)
        )

        LogoutPushStubURLProtocol.configure(delaySeconds: 10, delayPathContains: "/push-devices/") { request in
            let url = request.url!
            let resp = HTTPURLResponse(url: url, statusCode: 204, httpVersion: nil, headerFields: nil)!
            return .success((resp, Data()))
        }

        let sessionConfig = URLSessionConfiguration.ephemeral
        sessionConfig.protocolClasses = [LogoutPushStubURLProtocol.self]
        let urlSession = URLSession(configuration: sessionConfig)
        let transport = URLSessionTransport(configuration: .init(session: urlSession))
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            logger: RedactingAppLogger(environment: .dev, sink: InMemoryLogSink()),
            localeProvider: { .vi }
        )
        let coordinator = PushRegistrationCoordinator(
            installationStore: installationStore,
            stateStore: stateStore,
            api: OpenAPIPushDeviceAPI(apiClient: apiClient),
            apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: storeProvider,
            sessionCleanup: SessionCleanup(storeProvider: storeProvider),
            onBeforeSignOut: { session in
                await coordinator.unregisterForLogout(session: session, timeout: .milliseconds(300))
            }
        )

        let start = Date()
        await sessionStore.signOut(reason: .none)
        let elapsed = Date().timeIntervalSince(start)

        XCTAssertLessThan(elapsed, 4.0, "Logout must not block indefinitely when DELETE hangs")
        XCTAssertNil(try tokenStore.read(), "Local tokens must be wiped after timeout")
        XCTAssertEqual(installationStore.installationId, originalInstallationId)
    }

    func testLogoutWhileInFlightTokenChangePutCompletesBeforeTimeoutSendsDeleteV2BeforeWipe() async throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-logout-inflight-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempRoot) }

        let installationStore = InstallationIdStore(
            directoryURL: tempRoot.appendingPathComponent("push", isDirectory: true)
        )
        let originalInstallationId = installationStore.installationId
        let initialSeq = installationStore.nextSequence()

        let tokens = SessionTokens(
            accessToken: "access-token-inflight-1",
            refreshToken: "refresh-token-inflight-1",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.inflight",
            accountId: "account-inflight-1"
        )
        let sessionContext = SessionStore.pushSessionContext(from: tokens)
        let stateStore = InMemoryPushStateStore(
            initialState: PushPersistedState(
                installationId: originalInstallationId,
                activeRegistration: ActivePushRegistration(
                    sessionId: sessionContext.sessionId,
                    accountId: sessionContext.accountId,
                    token: "test-token-11111111-1111-4111-8111-111111111120",
                    apnsEnvironment: .development,
                    registrationVersion: 1,
                    appVersion: "1.0.0",
                    appLocale: "vi",
                    sequence: initialSeq
                )
            )
        )

        let tokenStore = InMemoryTokenStore(initialTokens: tokens)
        let storeProvider = AccountScopedStoreProvider(
            rootDirectoryURL: tempRoot.appendingPathComponent("accounts", isDirectory: true)
        )
        _ = try await storeProvider.write(
            Data("draft".utf8),
            accountId: "account-inflight-1",
            namespace: "drafts",
            key: "k1"
        )

        let putEntered = DispatchSemaphore(value: 0)
        let putRelease = DispatchSemaphore(value: 0)
        let lock = NSLock()
        var deleteRequests: [URLRequest] = []
        var tokenStoreIntactDuringDelete = false
        var accountDataIntactDuringDelete = false

        LogoutPushStubURLProtocol.configure { request in
            let url = request.url!
            let method = request.httpMethod?.uppercased() ?? ""
            if method == "PUT", url.path == "/api/v1/me/push-devices/\(originalInstallationId)" {
                putEntered.signal()
                _ = putRelease.wait(timeout: .now() + 5)
                let body = Data(#"{"registrationVersion":2}"#.utf8)
                let resp = HTTPURLResponse(
                    url: url,
                    statusCode: 200,
                    httpVersion: nil,
                    headerFields: ["Content-Type": "application/json"]
                )!
                return .success((resp, body))
            }
            if method == "DELETE", url.path == "/api/v1/me/push-devices/\(originalInstallationId)" {
                let hasTokens = (try? tokenStore.read()) != nil
                let hasAccountDir = storeProvider.accountDirectoryExists(for: "account-inflight-1")
                lock.lock()
                deleteRequests.append(request)
                tokenStoreIntactDuringDelete = hasTokens
                accountDataIntactDuringDelete = hasAccountDir
                lock.unlock()
                let resp = HTTPURLResponse(url: url, statusCode: 204, httpVersion: nil, headerFields: nil)!
                return .success((resp, Data()))
            }
            if method == "POST", url.path == "/api/v1/auth/mobile/logout" {
                let resp = HTTPURLResponse(url: url, statusCode: 204, httpVersion: nil, headerFields: nil)!
                return .success((resp, Data()))
            }
            let resp = HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!
            return .success((resp, Data()))
        }

        let sessionConfig = URLSessionConfiguration.ephemeral
        sessionConfig.protocolClasses = [LogoutPushStubURLProtocol.self]
        let urlSession = URLSession(configuration: sessionConfig)
        let transport = URLSessionTransport(configuration: .init(session: urlSession))
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            logger: RedactingAppLogger(environment: .dev, sink: InMemoryLogSink()),
            localeProvider: { .vi }
        )
        let coordinator = PushRegistrationCoordinator(
            installationStore: installationStore,
            stateStore: stateStore,
            api: OpenAPIPushDeviceAPI(apiClient: apiClient),
            apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        )
        await coordinator.updateSession(sessionContext)
        await coordinator.setPermissionGranted(true)

        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: storeProvider,
            sessionCleanup: SessionCleanup(storeProvider: storeProvider),
            onBeforeSignOut: { session in
                await coordinator.unregisterForLogout(session: session, timeout: .seconds(5))
            }
        )

        let putTask = Task {
            await coordinator.onDeviceToken("test-token-11111111-1111-4111-8111-111111111121")
        }
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            DispatchQueue.global().async {
                _ = putEntered.wait(timeout: .now() + 3)
                continuation.resume()
            }
        }

        let start = Date()
        let logoutTask = Task {
            await sessionStore.signOut(reason: .none)
        }
        try await Task.sleep(for: .milliseconds(40))
        putRelease.signal()

        await putTask.value
        await logoutTask.value
        let elapsed = Date().timeIntervalSince(start)

        let capturedDeletes: [URLRequest] = {
            lock.lock()
            defer { lock.unlock() }
            return deleteRequests
        }()
        XCTAssertLessThan(elapsed, 5.0)
        XCTAssertEqual(capturedDeletes.count, 1)
        XCTAssertTrue(tokenStoreIntactDuringDelete)
        XCTAssertTrue(accountDataIntactDuringDelete)
        let queryItems = URLComponents(url: try XCTUnwrap(capturedDeletes.first?.url), resolvingAgainstBaseURL: false)?.queryItems ?? []
        XCTAssertEqual(queryItems.first(where: { $0.name == "registrationVersion" })?.value, "2")
        XCTAssertEqual(queryItems.first(where: { $0.name == "sequence" })?.value, "3")
        XCTAssertNil(try tokenStore.read())
        XCTAssertFalse(storeProvider.accountDirectoryExists(for: "account-inflight-1"))
    }

    func testLogoutPreservesPrincipalDuringDeleteAndBlocksLateWriteDuringSessionCleanup() async throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-logout-principal-cleanup-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempRoot) }

        let installationStore = InstallationIdStore(
            directoryURL: tempRoot.appendingPathComponent("push", isDirectory: true)
        )
        let originalInstallationId = installationStore.installationId
        let initialSeq = installationStore.nextSequence()

        let tokens = SessionTokens(
            accessToken: "access-token-cleanup-1",
            refreshToken: "refresh-token-cleanup-1",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.cleanup",
            accountId: "account-cleanup-1"
        )
        let sessionContext = SessionStore.pushSessionContext(from: tokens)
        let stateStore = InMemoryPushStateStore(
            initialState: PushPersistedState(
                installationId: originalInstallationId,
                activeRegistration: ActivePushRegistration(
                    sessionId: sessionContext.sessionId,
                    accountId: sessionContext.accountId,
                    token: "test-token-11111111-1111-4111-8111-111111111130",
                    apnsEnvironment: .development,
                    registrationVersion: 1,
                    appVersion: "1.0.0",
                    appLocale: "vi",
                    sequence: initialSeq
                )
            )
        )

        let tokenStore = InMemoryTokenStore(initialTokens: tokens)
        let storeProvider = AccountScopedStoreProvider(
            rootDirectoryURL: tempRoot.appendingPathComponent("accounts", isDirectory: true)
        )
        _ = try await storeProvider.write(
            Data("initial".utf8),
            accountId: "account-cleanup-1",
            namespace: "drafts",
            key: "old"
        )

        let cleanupGate = TestAsyncGate()
        final class GatedCleanupParticipant: SessionCleanupParticipant, @unchecked Sendable {
            let id = "test.logout.cleanup.gate"
            let gate: TestAsyncGate
            init(gate: TestAsyncGate) { self.gate = gate }
            func onLogout(accountId: String) async throws {
                await gate.enterAndWait()
            }
        }
        let sessionCleanup = SessionCleanup(storeProvider: storeProvider)
        await sessionCleanup.register(GatedCleanupParticipant(gate: cleanupGate))

        let meData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let meGate = TestAsyncGate()
        let lock = NSLock()
        var principalDuringDelete: String?
        var epochDuringDelete: UInt64?

        let transport = ContractFakeTransport()
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            logger: RedactingAppLogger(environment: .dev, sink: InMemoryLogSink()),
            localeProvider: { .vi }
        )
        apiClient.principalStore.bind("principal-A")
        let initialEpoch = apiClient.principalStore.epoch()

        transport.register(method: .get, path: "/api/v1/me") { _ in
            await meGate.enterAndWait()
            return ContractFakeTransport.jsonResponse(
                statusCode: 200,
                data: meData,
                headers: ["Thi360-Principal": "principal-A"]
            )
        }
        transport.register(method: .delete, path: "/api/v1/me/push-devices/\(originalInstallationId)") { _ in
            let currentPrincipal = apiClient.principalStore.current()
            let currentEpoch = apiClient.principalStore.epoch()
            lock.withLock {
                principalDuringDelete = currentPrincipal
                epochDuringDelete = currentEpoch
            }
            return ContractFakeTransport.emptyResponse(
                statusCode: 204,
                headers: ["Thi360-Principal": "principal-A"]
            )
        }
        transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)

        let coordinator = PushRegistrationCoordinator(
            installationStore: installationStore,
            stateStore: stateStore,
            api: OpenAPIPushDeviceAPI(apiClient: apiClient),
            apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: storeProvider,
            sessionCleanup: sessionCleanup,
            onBeforeSignOut: { session in
                await coordinator.unregisterForLogout(session: session, timeout: .seconds(5))
            }
        )

        let lateTask = Task<PrincipalError?, Never> {
            do {
                _ = try await apiClient.authenticatedClient.me()
                _ = try? await storeProvider.write(
                    Data("late-write".utf8),
                    accountId: "account-cleanup-1",
                    namespace: "drafts",
                    key: "late"
                )
                return nil
            } catch {
                return (error as? PrincipalError) ?? ((error as? ClientError)?.underlyingError as? PrincipalError)
            }
        }
        await meGate.waitUntilEntered()

        let signOutTask = Task {
            await sessionStore.signOut(reason: .none)
        }
        await cleanupGate.waitUntilEntered()

        let observedPrincipalDuringDelete = lock.withLock { principalDuringDelete }
        let observedEpochDuringDelete = lock.withLock { epochDuringDelete }
        XCTAssertEqual(
            observedPrincipalDuringDelete,
            "principal-A",
            "DELETE /push-devices during onBeforeSignOut must still validate against old account's Thi360-Principal"
        )
        XCTAssertEqual(observedEpochDuringDelete, initialEpoch)
        XCTAssertNil(
            apiClient.principalStore.current(),
            "Principal must be reset after onBeforeSignOut and before sessionCleanup.runLogout"
        )
        XCTAssertGreaterThan(apiClient.principalStore.epoch(), initialEpoch)

        await meGate.release()
        let lateError = await lateTask.value
        XCTAssertEqual(
            lateError,
            .staleSessionEpoch,
            "Late response arriving during sessionCleanup must be rejected with staleSessionEpoch"
        )
        let lateWritten = await storeProvider.read(
            accountId: "account-cleanup-1",
            namespace: "drafts",
            key: "late"
        )
        XCTAssertNil(lateWritten, "Late response arriving during sessionCleanup must not repopulate account data")

        await cleanupGate.release()
        await signOutTask.value

        XCTAssertEqual(transport.callCount(method: .delete, path: "/api/v1/me/push-devices/\(originalInstallationId)"), 1)
        XCTAssertFalse(storeProvider.accountDirectoryExists(for: "account-cleanup-1"))
        XCTAssertNil(try tokenStore.read())
        XCTAssertNil(apiClient.principalStore.current())
    }

    func testAccountDeletedSignOutSkipsPushDeleteAndStillResetsPrincipalBeforeCleanup() async throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-logout-account-deleted-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempRoot) }

        let installationStore = InstallationIdStore(
            directoryURL: tempRoot.appendingPathComponent("push", isDirectory: true)
        )
        let originalInstallationId = installationStore.installationId
        let initialSeq = installationStore.nextSequence()

        let tokens = SessionTokens(
            accessToken: "access-token-del-1",
            refreshToken: "refresh-token-del-1",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.del",
            accountId: "account-del-1"
        )
        let sessionContext = SessionStore.pushSessionContext(from: tokens)
        let stateStore = InMemoryPushStateStore(
            initialState: PushPersistedState(
                installationId: originalInstallationId,
                activeRegistration: ActivePushRegistration(
                    sessionId: sessionContext.sessionId,
                    accountId: sessionContext.accountId,
                    token: "test-token-11111111-1111-4111-8111-111111111131",
                    apnsEnvironment: .development,
                    registrationVersion: 1,
                    appVersion: "1.0.0",
                    appLocale: "vi",
                    sequence: initialSeq
                )
            )
        )

        let tokenStore = InMemoryTokenStore(initialTokens: tokens)
        let storeProvider = AccountScopedStoreProvider(
            rootDirectoryURL: tempRoot.appendingPathComponent("accounts", isDirectory: true)
        )
        _ = try await storeProvider.write(
            Data("initial".utf8),
            accountId: "account-del-1",
            namespace: "drafts",
            key: "old"
        )

        let cleanupGate = TestAsyncGate()
        final class GatedCleanupParticipant: SessionCleanupParticipant, @unchecked Sendable {
            let id = "test.logout.deleted.cleanup.gate"
            let gate: TestAsyncGate
            init(gate: TestAsyncGate) { self.gate = gate }
            func onLogout(accountId: String) async throws {
                await gate.enterAndWait()
            }
        }
        let sessionCleanup = SessionCleanup(storeProvider: storeProvider)
        await sessionCleanup.register(GatedCleanupParticipant(gate: cleanupGate))

        let meData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let meGate = TestAsyncGate()
        let transport = ContractFakeTransport()
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            logger: RedactingAppLogger(environment: .dev, sink: InMemoryLogSink()),
            localeProvider: { .vi }
        )
        apiClient.principalStore.bind("principal-del")
        let initialEpoch = apiClient.principalStore.epoch()

        transport.register(method: .get, path: "/api/v1/me") { _ in
            await meGate.enterAndWait()
            return ContractFakeTransport.jsonResponse(
                statusCode: 200,
                data: meData,
                headers: ["Thi360-Principal": "principal-del"]
            )
        }

        let coordinator = PushRegistrationCoordinator(
            installationStore: installationStore,
            stateStore: stateStore,
            api: OpenAPIPushDeviceAPI(apiClient: apiClient),
            apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: storeProvider,
            sessionCleanup: sessionCleanup,
            onBeforeSignOut: { session in
                await coordinator.unregisterForLogout(session: session, timeout: .seconds(5))
            }
        )

        let lateTask = Task<PrincipalError?, Never> {
            do {
                _ = try await apiClient.authenticatedClient.me()
                _ = try? await storeProvider.write(
                    Data("late-write".utf8),
                    accountId: "account-del-1",
                    namespace: "drafts",
                    key: "late"
                )
                return nil
            } catch {
                return (error as? PrincipalError) ?? ((error as? ClientError)?.underlyingError as? PrincipalError)
            }
        }
        await meGate.waitUntilEntered()

        let signOutTask = Task {
            await sessionStore.signOut(reason: .accountDeleted)
        }
        await cleanupGate.waitUntilEntered()

        XCTAssertNil(apiClient.principalStore.current())
        XCTAssertGreaterThan(apiClient.principalStore.epoch(), initialEpoch)

        await meGate.release()
        let lateError = await lateTask.value
        XCTAssertEqual(lateError, .staleSessionEpoch)
        let lateWritten = await storeProvider.read(
            accountId: "account-del-1",
            namespace: "drafts",
            key: "late"
        )
        XCTAssertNil(lateWritten)

        await cleanupGate.release()
        await signOutTask.value

        XCTAssertEqual(transport.callCount(method: .delete, path: "/api/v1/me/push-devices/\(originalInstallationId)"), 0)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/auth/mobile/logout"), 0)
        XCTAssertFalse(storeProvider.accountDirectoryExists(for: "account-del-1"))
        XCTAssertNil(try tokenStore.read())
    }

    func testRefresh401DuringPushUnregisterDoesNotDoubleSignOutAndStillWipesAccountData() async throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-logout-r11-401-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempRoot) }

        let tokens = SessionTokens(
            accessToken: "access-r11-401",
            refreshToken: "refresh-r11-401",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.r11",
            accountId: "account-r11-401"
        )
        let tokenStore = InMemoryTokenStore(initialTokens: tokens)
        let storeProvider = AccountScopedStoreProvider(
            rootDirectoryURL: tempRoot.appendingPathComponent("accounts", isDirectory: true)
        )
        _ = try await storeProvider.write(
            Data("draft".utf8),
            accountId: "account-r11-401",
            namespace: "drafts",
            key: "k1"
        )

        let transport = ContractFakeTransport()
        let unauthorizedBody = Data(#"{"code":"SESSION_REVOKED","message":"expired","fieldErrors":[],"traceId":"t-1"}"#.utf8)
        transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 401, data: unauthorizedBody)
        transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/refresh", statusCode: 401, data: unauthorizedBody)
        transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)

        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            logger: RedactingAppLogger(environment: .dev, sink: InMemoryLogSink()),
            localeProvider: { .vi }
        )
        apiClient.principalStore.bind("principal-A")

        let beforeSignOutGate = TestAsyncGate()
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: storeProvider,
            sessionCleanup: SessionCleanup(storeProvider: storeProvider),
            onBeforeSignOut: { _ in
                await beforeSignOutGate.enterAndWait()
            }
        )
        var clearedStates: [SessionState] = []
        sessionStore.onSessionCleared = { [weak sessionStore] in
            if let state = sessionStore?.state {
                clearedStates.append(state)
            }
        }

        let signOutTask = Task {
            await sessionStore.signOut(reason: .none)
        }
        await beforeSignOutGate.waitUntilEntered()

        _ = try? await apiClient.authenticatedClient.me()

        XCTAssertTrue(
            clearedStates.isEmpty,
            "401 -> refresh 401 during onBeforeSignOut must not trigger an intermediate session-cleared signOut"
        )

        await beforeSignOutGate.release()
        await signOutTask.value

        XCTAssertEqual(clearedStates, [.signedOut(reason: .none)], "onSessionCleared must fire strictly once with signOut reason")
        XCTAssertEqual(sessionStore.state, .signedOut(reason: .none))
        XCTAssertFalse(storeProvider.accountDirectoryExists(for: "account-r11-401"))
        XCTAssertNil(try tokenStore.read())
        XCTAssertNil(apiClient.principalStore.current())
    }

    func testPrincipalMismatchDuringPushUnregisterDoesNotDoubleSignOutAndStillWipesAccountData() async throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-logout-r11-mismatch-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempRoot) }

        let tokens = SessionTokens(
            accessToken: "access-r11-mismatch",
            refreshToken: "refresh-r11-mismatch",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.mismatch",
            accountId: "account-r11-mismatch"
        )
        let tokenStore = InMemoryTokenStore(initialTokens: tokens)
        let storeProvider = AccountScopedStoreProvider(
            rootDirectoryURL: tempRoot.appendingPathComponent("accounts", isDirectory: true)
        )
        _ = try await storeProvider.write(
            Data("draft".utf8),
            accountId: "account-r11-mismatch",
            namespace: "drafts",
            key: "k1"
        )

        let meData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let transport = ContractFakeTransport()
        transport.registerJSON(
            method: .get,
            path: "/api/v1/me",
            statusCode: 200,
            data: meData,
            headers: ["Thi360-Principal": "principal-OTHER"]
        )
        transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)

        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            logger: RedactingAppLogger(environment: .dev, sink: InMemoryLogSink()),
            localeProvider: { .vi }
        )
        apiClient.principalStore.bind("principal-A")

        let beforeSignOutGate = TestAsyncGate()
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: storeProvider,
            sessionCleanup: SessionCleanup(storeProvider: storeProvider),
            onBeforeSignOut: { _ in
                await beforeSignOutGate.enterAndWait()
            }
        )
        var clearedStates: [SessionState] = []
        sessionStore.onSessionCleared = { [weak sessionStore] in
            if let state = sessionStore?.state {
                clearedStates.append(state)
            }
        }

        let signOutTask = Task {
            await sessionStore.signOut(reason: .none)
        }
        await beforeSignOutGate.waitUntilEntered()

        _ = try? await apiClient.authenticatedClient.me()
        try await Task.sleep(for: .milliseconds(50))

        XCTAssertTrue(
            clearedStates.isEmpty,
            "Principal mismatch during onBeforeSignOut must not trigger an intermediate expired signOut"
        )

        await beforeSignOutGate.release()
        await signOutTask.value

        XCTAssertEqual(clearedStates, [.signedOut(reason: .none)], "onSessionCleared must fire strictly once with signOut reason")
        XCTAssertEqual(sessionStore.state, .signedOut(reason: .none))
        XCTAssertFalse(storeProvider.accountDirectoryExists(for: "account-r11-mismatch"))
        XCTAssertNil(try tokenStore.read())
        XCTAssertNil(apiClient.principalStore.current())
    }

    func testAccountBLoginDuringPushUnregisterIsNotWipedByAccountASignOut() async throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-logout-r11-replace-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempRoot) }

        let tokensA = SessionTokens(
            accessToken: "access-r11-a",
            refreshToken: "refresh-r11-a",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.a",
            accountId: "019320a0-0000-7000-8000-000000000001"
        )
        let accountIdB = "019320a0-0000-7000-8000-000000000002"
        let tokenStore = InMemoryTokenStore(initialTokens: tokensA)
        let storeProvider = AccountScopedStoreProvider(
            rootDirectoryURL: tempRoot.appendingPathComponent("accounts", isDirectory: true)
        )

        let loginBData = Data("""
        {
          "accessToken": "access-r11-b",
          "refreshToken": "refresh-r11-b",
          "accessExpiresIn": 300,
          "refreshExpiresIn": 604800,
          "mustChangePassword": false
        }
        """.utf8)
        let meBData = Data("""
        {
          "id": "\(accountIdB)",
          "username": "student.b",
          "fullName": "Nguyễn Văn B",
          "realm": "APP",
          "access": "EXAM",
          "permissions": [],
          "homeUrl": "http://localhost:3000/home",
          "avatarUrl": null
        }
        """.utf8)

        let transport = ContractFakeTransport()
        transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: loginBData)
        transport.registerJSON(
            method: .get,
            path: "/api/v1/me",
            statusCode: 200,
            data: meBData,
            headers: ["Thi360-Principal": "principal-B"]
        )
        transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)

        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            logger: RedactingAppLogger(environment: .dev, sink: InMemoryLogSink()),
            localeProvider: { .vi }
        )
        apiClient.principalStore.bind("principal-A")

        let beforeSignOutGate = TestAsyncGate()
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: storeProvider,
            sessionCleanup: SessionCleanup(storeProvider: storeProvider),
            onBeforeSignOut: { _ in
                await beforeSignOutGate.enterAndWait()
            }
        )
        var clearedCount = 0
        sessionStore.onSessionCleared = { clearedCount += 1 }

        let signOutATask = Task {
            await sessionStore.signOut(reason: .none)
        }
        await beforeSignOutGate.waitUntilEntered()

        try await sessionStore.login(identifier: "student.b", password: "Password123!")
        _ = try await storeProvider.write(
            Data("b-draft".utf8),
            accountId: accountIdB,
            namespace: "drafts",
            key: "k1"
        )
        XCTAssertEqual(sessionStore.state, .active)
        XCTAssertEqual(apiClient.principalStore.current(), "principal-B")

        await beforeSignOutGate.release()
        await signOutATask.value

        XCTAssertEqual(sessionStore.state, .active, "Old signOut of A must not sign out newly active account B")
        XCTAssertEqual(try tokenStore.read()?.refreshToken, "refresh-r11-b", "Old signOut of A must not clear account B tokens")
        XCTAssertEqual(try tokenStore.read()?.accountId, accountIdB)
        XCTAssertEqual(apiClient.principalStore.current(), "principal-B", "Old signOut of A must not reset account B principal")
        XCTAssertTrue(storeProvider.accountDirectoryExists(for: accountIdB), "Old signOut of A must not wipe account B data")
        XCTAssertEqual(clearedCount, 0, "Old signOut of A must not invoke onSessionCleared for account B")

        let logoutBodies = transport.requests(method: .post, path: "/api/v1/auth/mobile/logout").compactMap { req -> String? in
            guard let data = req.bodyData,
                  let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
            else {
                return nil
            }
            return json["refreshToken"] as? String
        }
        XCTAssertFalse(logoutBodies.contains("refresh-r11-b"), "Old signOut of A must never revoke account B's refresh token")
    }

    func testTokenRotationDuringPushUnregisterRevokesLatestRefreshTokenOnServer() async throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-logout-r12-rotate-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempRoot) }

        let installationStore = InstallationIdStore(
            directoryURL: tempRoot.appendingPathComponent("push", isDirectory: true)
        )
        let originalInstallationId = installationStore.installationId
        let initialSeq = installationStore.nextSequence()

        let tokens = SessionTokens(
            accessToken: "access-r12-1",
            refreshToken: "refresh-r12-1",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.rotate",
            accountId: "account-r12"
        )
        let sessionContext = SessionStore.pushSessionContext(from: tokens)
        let stateStore = InMemoryPushStateStore(
            initialState: PushPersistedState(
                installationId: originalInstallationId,
                activeRegistration: ActivePushRegistration(
                    sessionId: sessionContext.sessionId,
                    accountId: sessionContext.accountId,
                    token: "test-token-11111111-1111-4111-8111-111111111140",
                    apnsEnvironment: .development,
                    registrationVersion: 1,
                    appVersion: "1.0.0",
                    appLocale: "vi",
                    sequence: initialSeq
                )
            )
        )

        let tokenStore = InMemoryTokenStore(initialTokens: tokens)
        let storeProvider = AccountScopedStoreProvider(
            rootDirectoryURL: tempRoot.appendingPathComponent("accounts", isDirectory: true)
        )

        let unauthorizedBody = Data(#"{"code":"TOKEN_EXPIRED","message":"expired","fieldErrors":[],"traceId":"t-2"}"#.utf8)
        let refreshRotatedBody = Data("""
        {
          "accessToken": "access-r12-2",
          "refreshToken": "refresh-r12-2",
          "accessExpiresIn": 300,
          "refreshExpiresIn": 604800,
          "mustChangePassword": false
        }
        """.utf8)

        let transport = ContractFakeTransport()
        transport.enqueue(method: .delete, path: "/api/v1/me/push-devices/\(originalInstallationId)", handlers: [
            { _ in ContractFakeTransport.jsonResponse(statusCode: 401, data: unauthorizedBody) },
            { _ in
                ContractFakeTransport.emptyResponse(
                    statusCode: 204,
                    headers: ["Thi360-Principal": "principal-A"]
                )
            }
        ])
        transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/refresh", statusCode: 200, data: refreshRotatedBody)
        transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)

        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            logger: RedactingAppLogger(environment: .dev, sink: InMemoryLogSink()),
            localeProvider: { .vi }
        )
        apiClient.principalStore.bind("principal-A")

        let coordinator = PushRegistrationCoordinator(
            installationStore: installationStore,
            stateStore: stateStore,
            api: OpenAPIPushDeviceAPI(apiClient: apiClient),
            apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: storeProvider,
            sessionCleanup: SessionCleanup(storeProvider: storeProvider),
            onBeforeSignOut: { session in
                await coordinator.unregisterForLogout(session: session, timeout: .seconds(5))
            }
        )

        await sessionStore.signOut(reason: .none)

        let deleteRequests = transport.requests(method: .delete, path: "/api/v1/me/push-devices/\(originalInstallationId)")
        XCTAssertEqual(deleteRequests.count, 2, "DELETE must retry with refreshed access token after 401")
        XCTAssertEqual(deleteRequests.last?.header(.authorization), "Bearer access-r12-2")
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/auth/mobile/refresh"), 1)

        let logoutCalls = transport.requests(method: .post, path: "/api/v1/auth/mobile/logout")
        XCTAssertEqual(logoutCalls.count, 1)
        let logoutBody = try XCTUnwrap(logoutCalls.first?.bodyData)
        let logoutJSON = try XCTUnwrap(JSONSerialization.jsonObject(with: logoutBody) as? [String: Any])
        XCTAssertEqual(
            logoutJSON["refreshToken"] as? String,
            "refresh-r12-2",
            "Logout must revoke the latest rotated refresh token on server, not the pre-rotation token"
        )
        XCTAssertNil(try tokenStore.read())
        XCTAssertEqual(sessionStore.state, .signedOut(reason: .none))
    }

    func testRealtimeAndSessionFlowsDuringPushUnregisterDoNotOpenSseOrLeaveActiveSession() async throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-logout-r13-sse-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempRoot) }

        let accountId = "019320a0-0000-7000-8000-000000000001"
        let meData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let refreshData = try ContractFixtureLoader.loadAuthFixture("refresh-200.json")
        let tokens = SessionTokens(
            accessToken: "access-r13-1",
            refreshToken: "refresh-r13-1",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.demo",
            accountId: accountId
        )

        let driver = MockSseHubDriver()
        _ = driver.enqueueOpen()
        _ = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())

        let transport = ContractFakeTransport()
        transport.registerJSON(
            method: .get,
            path: "/api/v1/me",
            statusCode: 200,
            data: meData,
            headers: ["Thi360-Principal": "principal-A"]
        )
        transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/refresh", statusCode: 200, data: refreshData)
        transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)

        let tokenStore = InMemoryTokenStore(initialTokens: tokens)
        let storeProvider = AccountScopedStoreProvider(
            rootDirectoryURL: tempRoot.appendingPathComponent("accounts", isDirectory: true)
        )
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            logger: RedactingAppLogger(environment: .dev, sink: InMemoryLogSink()),
            localeProvider: { .vi }
        )
        apiClient.principalStore.bind("principal-A")

        let beforeSignOutGate = TestAsyncGate()
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            realtimeHub: hub,
            storeProvider: storeProvider,
            sessionCleanup: SessionCleanup(storeProvider: storeProvider),
            onBeforeSignOut: { _ in
                await beforeSignOutGate.enterAndWait()
            }
        )

        let signOutTask = Task {
            await sessionStore.signOut(reason: .none)
        }
        await beforeSignOutGate.waitUntilEntered()

        let subDuringLogout = Task {
            let stream = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in stream {}
        }
        defer { subDuringLogout.cancel() }

        await sessionStore.syncRealtimeSessionNow()
        await sessionStore.fetchAndPersistAccountIdIfMissing()
        await sessionStore.setRealtimeForeground(true)
        await sessionStore.validateSessionAfterUnlock()
        try await Task.sleep(for: .milliseconds(40))

        XCTAssertEqual(
            driver.openCalls.count,
            0,
            "RealtimeHub must not open SSE stream while signOut is waiting for push unregister"
        )

        await beforeSignOutGate.release()
        await signOutTask.value

        let subAfterLogout = Task {
            let stream = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in stream {}
        }
        defer { subAfterLogout.cancel() }
        try await Task.sleep(for: .milliseconds(40))

        XCTAssertEqual(
            driver.openCalls.count,
            0,
            "RealtimeHub must not retain an active session after signOut completes"
        )
        XCTAssertEqual(sessionStore.state, .signedOut(reason: .none))

        let lockedDriver = MockSseHubDriver()
        _ = lockedDriver.enqueueOpen()
        let lockedHub = RealtimeHub(openStream: lockedDriver.makeOpener(), clock: FakeRealtimeClock())
        let lockedTokenStore = InMemoryTokenStore(initialTokens: tokens)
        let lockedApiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: lockedTokenStore,
            transport: transport,
            logger: RedactingAppLogger(environment: .dev, sink: InMemoryLogSink()),
            localeProvider: { .vi }
        )
        lockedApiClient.principalStore.bind("principal-A")

        let lockedBeforeSignOutGate = TestAsyncGate()
        let lockedSessionStore = SessionStore(
            tokenStore: lockedTokenStore,
            apiClient: lockedApiClient,
            realtimeHub: lockedHub,
            storeProvider: storeProvider,
            sessionCleanup: SessionCleanup(storeProvider: storeProvider),
            initialStateOverride: .locked,
            onBeforeSignOut: { _ in
                await lockedBeforeSignOutGate.enterAndWait()
            }
        )
        let lockedSub = Task {
            let stream = await lockedHub.subscribe(topic: .learnerBell, key: nil)
            for await _ in stream {}
        }
        defer { lockedSub.cancel() }

        let lockedSignOutTask = Task {
            await lockedSessionStore.signOut(reason: .none)
        }
        await lockedBeforeSignOutGate.waitUntilEntered()

        lockedSessionStore.unlockSession()
        try await Task.sleep(for: .milliseconds(40))
        XCTAssertEqual(
            lockedSessionStore.state,
            .locked,
            "unlockSession must not transition a signing-out locked session back to .active"
        )
        XCTAssertEqual(lockedDriver.openCalls.count, 0)

        await lockedBeforeSignOutGate.release()
        await lockedSignOutTask.value
        XCTAssertEqual(lockedSessionStore.state, .signedOut(reason: .none))
        XCTAssertEqual(lockedDriver.openCalls.count, 0)
    }
}
