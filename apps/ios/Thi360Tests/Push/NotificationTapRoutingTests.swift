import Foundation
import SwiftUI
import UserNotifications
import XCTest
@testable import Thi360

private actor TestFlagBox {
    private var value = false

    func set(_ newValue: Bool) {
        value = newValue
    }

    func get() -> Bool {
        value
    }
}

enum TestNotificationResponseFactory {
    private final class KeyedStubCoder: NSCoder {
        private let values: [String: Any]

        init(values: [String: Any]) {
            self.values = values
            super.init()
        }

        override var allowsKeyedCoding: Bool { true }
        override var requiresSecureCoding: Bool { false }

        override func containsValue(forKey key: String) -> Bool {
            values[key] != nil
        }

        override func decodeObject(forKey key: String) -> Any? {
            values[key]
        }
    }

    static func makeNotification(userInfo: [AnyHashable: Any]) -> UNNotification {
        let content = UNMutableNotificationContent()
        content.userInfo = userInfo
        let request = UNNotificationRequest(
            identifier: "test-\(UUID().uuidString)",
            content: content,
            trigger: nil
        )
        let notifCoder = KeyedStubCoder(values: [
            "request": request,
            "date": Date()
        ])
        return UNNotification(coder: notifCoder)!
    }

    static func makeResponse(userInfo: [AnyHashable: Any]) -> UNNotificationResponse {
        let notification = makeNotification(userInfo: userInfo)
        let responseCoder = KeyedStubCoder(values: [
            "notification": notification,
            "actionIdentifier": UNNotificationDefaultActionIdentifier
        ])
        return UNNotificationResponse(coder: responseCoder)!
    }

    @MainActor
    static func deliverTap(
        to delegate: UNUserNotificationCenterDelegate,
        userInfo: [AnyHashable: Any]
    ) async {
        let response = makeResponse(userInfo: userInfo)
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            delegate.userNotificationCenter?(
                UNUserNotificationCenter.current(),
                didReceive: response,
                withCompletionHandler: {
                    continuation.resume()
                }
            )
        }
    }
}

private final class NoOpPushDeviceAPI: PushDeviceAPIClient, @unchecked Sendable {
    func register(installationId: String, payload: PushRegisterPayload) async throws -> PushRegisterResult {
        .registered(version: 1)
    }

    func unregister(installationId: String, registrationVersion: Int32, sequence: Int64) async throws -> PushUnregisterResult {
        .unregistered
    }
}

@MainActor
final class NotificationTapRoutingTests: XCTestCase {
    private func makeBoundPipeline(
        sessionStore: SessionStore,
        router: AppRouter,
        repo: NotificationsRepository,
        bell: NotificationBellModel,
        runtime: PushRuntime? = nil,
        onOpenAttemptResult: @escaping @MainActor (String) -> Void,
        onOpenAnnouncementDetail: @escaping @MainActor (AnnouncementNotificationData) -> Void,
        onOpenUnavailableNotificationsList: @escaping @MainActor () -> Void
    ) -> (PushRuntime, PushNotificationTapCoordinator) {
        makeBoundPipeline(
            sessionStore: sessionStore,
            router: router,
            repositoryProvider: { repo },
            bellModelProvider: { bell },
            runtime: runtime,
            onOpenAttemptResult: onOpenAttemptResult,
            onOpenAnnouncementDetail: onOpenAnnouncementDetail,
            onOpenUnavailableNotificationsList: onOpenUnavailableNotificationsList
        )
    }

    private func makeBoundPipeline(
        sessionStore: SessionStore,
        router: AppRouter,
        repositoryProvider: @escaping @MainActor () -> NotificationsRepository?,
        bellModelProvider: @escaping @MainActor () -> NotificationBellModel?,
        runtime: PushRuntime? = nil,
        onOpenAttemptResult: @escaping @MainActor (String) -> Void,
        onOpenAnnouncementDetail: @escaping @MainActor (AnnouncementNotificationData) -> Void,
        onOpenUnavailableNotificationsList: @escaping @MainActor () -> Void
    ) -> (PushRuntime, PushNotificationTapCoordinator) {
        let runtime = runtime ?? PushRuntime()
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-tap-pipe-\(UUID().uuidString)", isDirectory: true)
        let installStore = InstallationIdStore(directoryURL: dir)
        let apsReader = BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        let pushCoord = PushRegistrationCoordinator(
            installationStore: installStore,
            stateStore: InMemoryPushStateStore(),
            api: NoOpPushDeviceAPI(),
            apsEnvironmentReader: apsReader
        )
        let permController = PushPermissionController(
            installationStore: installStore,
            apsEnvironmentReader: apsReader
        )
        let tapCoordinator = PushNotificationTapCoordinator(
            repositoryProvider: repositoryProvider,
            bellModelProvider: bellModelProvider,
            onOpenAttemptResult: onOpenAttemptResult,
            onOpenAnnouncementDetail: onOpenAnnouncementDetail,
            onOpenUnavailableNotificationsList: onOpenUnavailableNotificationsList
        )
        runtime.bind(
            sessionStore: sessionStore,
            router: router,
            coordinator: pushCoord,
            permissionController: permController,
            tapCoordinator: tapCoordinator,
            foregroundBellRefresh: {}
        )
        return (runtime, tapCoordinator)
    }

    func testTapFlowsThroughRealDelegateBeforeAndAfterAttachLastTapWinsAndRoutesSystemAndAnnouncement() async throws {
        let sysData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-system.json")
        let annData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-announcement.json")
        let sysId = "00000000-0000-4000-8000-000000000002"
        let annId = "00000000-0000-4000-8000-000000000001"

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(sysId)", statusCode: 200, data: sysData)
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(annId)", statusCode: 200, data: annData)
            transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/\(sysId)/read", statusCode: 204)
            transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/\(annId)/read", statusCode: 204)
        }

        let router = AppRouter()
        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        bell.applyUnreadCount(5)

        var openedResults: [String] = []
        var openedAnnouncements: [AnnouncementNotificationData] = []
        var openedUnavailableCount = 0

        let runtime = PushRuntime()
        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": "cold-launch-before-attach", "kind": "ESSAY_GRADED"]
        )
        try await Task.sleep(for: .milliseconds(30))

        let (_, tapCoordinator) = makeBoundPipeline(
            sessionStore: sessionStore,
            router: router,
            repo: repo,
            bell: bell,
            runtime: runtime,
            onOpenAttemptResult: { openedResults.append($0) },
            onOpenAnnouncementDetail: { openedAnnouncements.append($0) },
            onOpenUnavailableNotificationsList: { openedUnavailableCount += 1 }
        )

        XCTAssertEqual(
            router.inboundLinkRouter.currentPendingNotificationTap?.notificationId,
            "cold-launch-before-attach",
            "Pre-attach tap must transfer into InboundLinkRouter upon bind/attach"
        )

        tapCoordinator.notifySessionChanged(state: .locked, sessionId: "sid:A")
        await router.inboundLinkRouter.notifySessionStateChanged(.locked)

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": "ignored-1", "kind": "ESSAY_GRADED"]
        )
        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": "ignored-2", "kind": "ANNOUNCEMENT"]
        )
        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
        )
        try await waitUntil { router.inboundLinkRouter.currentPendingNotificationTap?.notificationId == sysId }

        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)"), 0, "Must not GET while locked")

        tapCoordinator.notifySessionChanged(state: .mustChangePassword, sessionId: "sid:A")
        await router.inboundLinkRouter.notifySessionStateChanged(.mustChangePassword)
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)"), 0)

        tapCoordinator.notifySessionChanged(state: .active, sessionId: "sid:A")
        await router.inboundLinkRouter.notifySessionStateChanged(.active)
        try await waitUntil { openedResults.count == 1 }

        XCTAssertEqual(openedResults, ["00000000-0000-4000-8000-000000000012"])
        XCTAssertEqual(bell.unreadCount, 4)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 1)

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
        )
        try await waitUntil { openedResults.count == 2 }
        XCTAssertEqual(bell.unreadCount, 4)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 1)

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": annId, "kind": "ANNOUNCEMENT"]
        )
        try await waitUntil { openedAnnouncements.count == 1 }
        XCTAssertEqual(openedAnnouncements[0].id, annId)
        XCTAssertEqual(openedAnnouncements[0].title, "Lịch thi thử đợt mới")
        XCTAssertEqual(bell.unreadCount, 3)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(annId)/read"), 1)

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": annId, "kind": "ANNOUNCEMENT"]
        )
        try await waitUntil { openedAnnouncements.count == 2 }
        XCTAssertEqual(bell.unreadCount, 3)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(annId)/read"), 1)
        XCTAssertEqual(openedUnavailableCount, 0)
    }

    func test404OpensUnavailableListTimeoutStaysOnCurrentScreenWithRetryAndSignOutDropsPending() async throws {
        let notFoundData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-404-not-found.json")
        let annData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-announcement.json")
        let missingId = "00000000-0000-4000-8000-000000000404"
        let retryId = "00000000-0000-4000-8000-000000000001"

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(missingId)", statusCode: 404, data: notFoundData)
            transport.registerNetworkError(method: .get, path: "/api/v1/me/notifications/\(retryId)", code: .timedOut)
            transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/\(retryId)/read", statusCode: 204)
            transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
        }

        let router = AppRouter()
        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        bell.applyUnreadCount(2)

        var openedResults: [String] = []
        var openedAnnouncements: [AnnouncementNotificationData] = []
        var unavailableCount = 0

        let (runtime, tapCoordinator) = makeBoundPipeline(
            sessionStore: sessionStore,
            router: router,
            repo: repo,
            bell: bell,
            onOpenAttemptResult: { openedResults.append($0) },
            onOpenAnnouncementDetail: { openedAnnouncements.append($0) },
            onOpenUnavailableNotificationsList: { unavailableCount += 1 }
        )
        tapCoordinator.notifySessionChanged(state: .active, sessionId: "sid:A")
        await router.inboundLinkRouter.notifySessionStateChanged(.active)

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": missingId, "kind": "ANNOUNCEMENT"]
        )
        try await waitUntil { unavailableCount == 1 }
        XCTAssertTrue(openedResults.isEmpty)
        XCTAssertTrue(openedAnnouncements.isEmpty)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(missingId)/read"), 0)
        XCTAssertEqual(bell.unreadCount, 2)

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": retryId, "kind": "ANNOUNCEMENT"]
        )
        try await waitUntil { tapCoordinator.loadFailure != nil }
        XCTAssertEqual(tapCoordinator.loadFailure?.notificationId, retryId)
        XCTAssertTrue(openedAnnouncements.isEmpty)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(retryId)/read"), 0)

        transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(retryId)", statusCode: 200, data: annData)
        tapCoordinator.retryFailedTap()
        try await waitUntil { openedAnnouncements.count == 1 }
        XCTAssertNil(tapCoordinator.loadFailure)
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(retryId)"), 2)
        XCTAssertEqual(bell.unreadCount, 1)

        sessionStore.lockSession()
        tapCoordinator.notifySessionChanged(state: .locked, sessionId: "sid:A")
        await router.inboundLinkRouter.notifySessionStateChanged(.locked)
        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": "pending-before-signout", "kind": "ESSAY_GRADED"]
        )
        try await waitUntil { router.inboundLinkRouter.hasPendingNotificationTap }

        await sessionStore.signOut(reason: .none)
        XCTAssertFalse(
            router.inboundLinkRouter.hasPendingNotificationTap,
            "Biometric cancel followed by explicit sign-out must drop pending tap"
        )
    }

    func testStaleResponseFromAccountADiscardedAfterSwitchingToAccountB() async throws {
        let sysData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-system.json")
        let sysId = "00000000-0000-4000-8000-000000000002"
        let gate = TestAsyncGate()

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.register(method: .get, path: "/api/v1/me/notifications/\(sysId)") { _ in
                await gate.enterAndWait()
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: sysData)
            }
            transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/\(sysId)/read", statusCode: 204)
        }

        let router = AppRouter()
        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        bell.applyUnreadCount(3)

        var openedResults: [String] = []
        let (runtime, tapCoordinator) = makeBoundPipeline(
            sessionStore: sessionStore,
            router: router,
            repo: repo,
            bell: bell,
            onOpenAttemptResult: { openedResults.append($0) },
            onOpenAnnouncementDetail: { _ in },
            onOpenUnavailableNotificationsList: {}
        )
        tapCoordinator.notifySessionChanged(state: .active, sessionId: "sid:A")
        await router.inboundLinkRouter.notifySessionStateChanged(.active)

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
        )

        await gate.waitUntilEntered()
        tapCoordinator.notifySessionChanged(state: .active, sessionId: "sid:B")
        await gate.release()
        try await Task.sleep(for: .milliseconds(50))

        XCTAssertTrue(openedResults.isEmpty, "Response belonging to account A must be discarded after switching to B")
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 0)
        XCTAssertEqual(bell.unreadCount, 3)
    }

    func testColdStartTapBeforeExpiredSessionProbeSurvivesReloginForAccountAAndB() async throws {
        let sysData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-system.json")
        let notFoundData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-404-not-found.json")
        let revokedData = try ContractFixtureLoader.loadAuthFixture("refresh-401-session-revoked.json")
        let loginData = try ContractFixtureLoader.loadAuthFixture("login-200.json")
        let meData = try MyExamsTestFixtures.makeMePayload(fullName: "Nguyễn Minh Anh", username: "student.a")
        let sysId = "00000000-0000-4000-8000-000000000002"

        do {
            let refreshGate = TestAsyncGate()
            let (sessionStore, _, transport, preferences) = try SessionTestFactory.makeContractStack(
                initialTokens: AccountTestFactory.sampleTokens(
                    username: "student.a",
                    accountId: "019320a0-0000-7000-8000-000000000001"
                )
            ) { transport in
                transport.register(method: .post, path: "/api/v1/auth/mobile/refresh") { _ in
                    await refreshGate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(statusCode: 401, data: revokedData)
                }
                transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: loginData)
                transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meData)
                transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(sysId)", statusCode: 200, data: sysData)
                transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/\(sysId)/read", statusCode: 204)
            }

            let router = AppRouter()
            let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
            let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
            bell.applyUnreadCount(3)

            var openedResults: [String] = []
            let runtime = PushRuntime()
            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
            )
            try await Task.sleep(for: .milliseconds(25))

            let (_, tapCoordinator) = makeBoundPipeline(
                sessionStore: sessionStore,
                router: router,
                repo: repo,
                bell: bell,
                runtime: runtime,
                onOpenAttemptResult: { openedResults.append($0) },
                onOpenAnnouncementDetail: { _ in },
                onOpenUnavailableNotificationsList: {}
            )

            let (win, _, _, _) = ResultViewTestHelper.host(
                AppRootView(
                    router: router,
                    preferences: preferences,
                    sessionStore: sessionStore,
                    pushTapCoordinator: tapCoordinator
                ),
                size: CGSize(width: 390, height: 844),
                settleSeconds: 0.05
            )
            defer { win.isHidden = true }

            await refreshGate.waitUntilEntered()
            await refreshGate.release()

            try await waitUntil { sessionStore.state == .signedOut(reason: .expired) }
            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)"), 0)
            XCTAssertEqual(router.inboundLinkRouter.currentPendingNotificationTap?.notificationId, sysId)

            try await sessionStore.login(identifier: "student.a", password: "Password123!")
            try await waitUntil { openedResults.count == 1 }

            XCTAssertEqual(
                transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)"),
                1,
                "Pending tap from cold launch must survive session .expired and GET after re-login"
            )
            XCTAssertEqual(openedResults, ["00000000-0000-4000-8000-000000000012"])
            XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 1)
            XCTAssertEqual(bell.unreadCount, 2)
        }

        do {
            let refreshGate = TestAsyncGate()
            let (sessionStore, _, transport, preferences) = try SessionTestFactory.makeContractStack(
                initialTokens: AccountTestFactory.sampleTokens(
                    username: "student.a",
                    accountId: "019320a0-0000-7000-8000-000000000001"
                )
            ) { transport in
                transport.register(method: .post, path: "/api/v1/auth/mobile/refresh") { _ in
                    await refreshGate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(statusCode: 401, data: revokedData)
                }
                transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: loginData)
                transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meData)
                transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(sysId)", statusCode: 404, data: notFoundData)
                transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/\(sysId)/read", statusCode: 204)
            }

            let router = AppRouter()
            let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
            let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
            bell.applyUnreadCount(2)

            var unavailableCount = 0
            let runtime = PushRuntime()
            let (_, tapCoordinator) = makeBoundPipeline(
                sessionStore: sessionStore,
                router: router,
                repo: repo,
                bell: bell,
                runtime: runtime,
                onOpenAttemptResult: { _ in },
                onOpenAnnouncementDetail: { _ in },
                onOpenUnavailableNotificationsList: { unavailableCount += 1 }
            )

            let (win, _, _, _) = ResultViewTestHelper.host(
                AppRootView(
                    router: router,
                    preferences: preferences,
                    sessionStore: sessionStore,
                    pushTapCoordinator: tapCoordinator
                ),
                size: CGSize(width: 390, height: 844),
                settleSeconds: 0.05
            )
            defer { win.isHidden = true }

            await refreshGate.waitUntilEntered()
            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
            )
            try await waitUntil { router.inboundLinkRouter.currentPendingNotificationTap?.notificationId == sysId }
            await refreshGate.release()

            try await waitUntil { sessionStore.state == .signedOut(reason: .expired) }
            try await sessionStore.login(identifier: "student.b", password: "Password123!")
            try await waitUntil { unavailableCount == 1 }

            XCTAssertEqual(
                transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)"),
                1,
                "Pending tap must survive .expired and GET under Account B to trigger 404 unavailable banner"
            )
            XCTAssertEqual(unavailableCount, 1)
            XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 0)
            XCTAssertEqual(bell.unreadCount, 2)
        }
    }

    func testFailedMarkReadDoesNotDecrementBadgeAndRetriesOnNextTapWithoutDoubleDecrement() async throws {
        let sysData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-system.json")
        let sysId = "00000000-0000-4000-8000-000000000002"

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(sysId)", statusCode: 200, data: sysData)
            transport.enqueue(method: .post, path: "/api/v1/me/notifications/\(sysId)/read", handlers: [
                { _ in throw URLError(.notConnectedToInternet) },
                { _ in ContractFakeTransport.emptyResponse(statusCode: 204) }
            ])
        }

        let router = AppRouter()
        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        bell.applyUnreadCount(3)

        var openedResults: [String] = []
        let (runtime, tapCoordinator) = makeBoundPipeline(
            sessionStore: sessionStore,
            router: router,
            repo: repo,
            bell: bell,
            onOpenAttemptResult: { openedResults.append($0) },
            onOpenAnnouncementDetail: { _ in },
            onOpenUnavailableNotificationsList: {}
        )
        tapCoordinator.notifySessionChanged(state: .active, sessionId: "sid:A")
        await router.inboundLinkRouter.notifySessionStateChanged(.active)

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
        )
        try await waitUntil { openedResults.count == 1 }
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 1)
        XCTAssertEqual(bell.unreadCount, 3, "Failed POST /read must not decrement unread badge")

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
        )
        try await waitUntil { openedResults.count == 2 }
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 2, "Must retry POST /read when prior POST failed and GET is still unread")
        XCTAssertEqual(bell.unreadCount, 2, "Badge must decrement exactly once after POST /read succeeds")

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
        )
        try await waitUntil { openedResults.count == 3 }
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 2, "Confirmed read must not send POST /read again")
        XCTAssertEqual(bell.unreadCount, 2, "Badge must not decrement twice")
    }

    func testUnreadRefreshAfterFailedMarkReadDiscardsStaleNavigationOnNewTapOrSessionSwitch() async throws {
        let sysData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-system.json")
        let annData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-announcement.json")
        let sysId = "00000000-0000-4000-8000-000000000002"
        let annId = "00000000-0000-4000-8000-000000000001"

        for throwCancellation in [false, true] {
            let unreadGate = TestAsyncGate()
            let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
                initialTokens: AccountTestFactory.sampleTokens()
            ) { transport in
                transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(sysId)", statusCode: 200, data: sysData)
                transport.registerNetworkError(method: .post, path: "/api/v1/me/notifications/\(sysId)/read", code: .notConnectedToInternet)
                transport.enqueue(method: .get, path: "/api/v1/me/notifications/unread-count", handlers: [
                    { _ in
                        await unreadGate.enterAndWait()
                        if throwCancellation {
                            throw CancellationError()
                        }
                        return ContractFakeTransport.jsonResponse(statusCode: 200, data: Data(#"{"count":9}"#.utf8))
                    },
                    { _ in
                        ContractFakeTransport.jsonResponse(statusCode: 200, data: Data(#"{"count":4}"#.utf8))
                    }
                ])
                transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(annId)", statusCode: 200, data: annData)
                transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/\(annId)/read", statusCode: 204)
            }

            let router = AppRouter()
            let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
            let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
            bell.applyUnreadCount(5)

            var openedResults: [String] = []
            var openedAnnouncements: [AnnouncementNotificationData] = []
            let (runtime, tapCoordinator) = makeBoundPipeline(
                sessionStore: sessionStore,
                router: router,
                repo: repo,
                bell: bell,
                onOpenAttemptResult: { openedResults.append($0) },
                onOpenAnnouncementDetail: { openedAnnouncements.append($0) },
                onOpenUnavailableNotificationsList: {}
            )
            tapCoordinator.notifySessionChanged(state: .active, sessionId: "sid:A")
            await router.inboundLinkRouter.notifySessionStateChanged(.active)

            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
            )
            await unreadGate.waitUntilEntered()

            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": annId, "kind": "ANNOUNCEMENT"]
            )
            try await waitUntil { openedAnnouncements.count == 1 }

            await unreadGate.release()
            try await Task.sleep(for: .milliseconds(50))

            XCTAssertTrue(
                openedResults.isEmpty,
                "Stale tap A must not navigate after tap B superseded it during unread-count refresh (throwCancellation=\(throwCancellation))"
            )
            XCTAssertEqual(openedAnnouncements.map(\.id), [annId])
            if !throwCancellation {
                XCTAssertEqual(
                    transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"),
                    2,
                    "Stale pre-tap-B unread count must be discarded and resynced after tap B mark-read"
                )
            }
            XCTAssertEqual(bell.unreadCount, 4)
        }

        let meBData = try ProfileFixtureHelper.mutateJSON("me-200.json") { dict in
            dict["id"] = "019320a0-0000-7000-8000-000000000002"
            dict["username"] = "student.b"
            dict["fullName"] = "Nguyễn Văn B"
        }
        let loginBData = Data(
            """
            {
              "accessToken": "accB-access-token",
              "refreshToken": "accB-refresh-token",
              "accessExpiresIn": 300,
              "refreshExpiresIn": 604800,
              "mustChangePassword": false
            }
            """.utf8
        )

        for throwCancellation in [false, true] {
            NotificationBellRegistry.shared.reset()
            defer { NotificationBellRegistry.shared.reset() }

            let unreadGate = TestAsyncGate()
            let (sessionStore, _, _, _) = try SessionTestFactory.makeContractStack(
                initialTokens: AccountTestFactory.sampleTokens(
                    username: "student.a",
                    accountId: "019320a0-0000-7000-8000-000000000001"
                )
            ) { transport in
                transport.registerJSON(
                    method: .get,
                    path: "/api/v1/me/notifications/\(sysId)",
                    statusCode: 200,
                    data: sysData,
                    headers: ["Thi360-Principal": "principal-A"]
                )
                transport.registerNetworkError(method: .post, path: "/api/v1/me/notifications/\(sysId)/read", code: .notConnectedToInternet)
                transport.register(method: .get, path: "/api/v1/me/notifications/unread-count") { _ in
                    await unreadGate.enterAndWait()
                    if throwCancellation {
                        throw CancellationError()
                    }
                    return ContractFakeTransport.jsonResponse(
                        statusCode: 200,
                        data: Data(#"{"count":9}"#.utf8),
                        headers: ["Thi360-Principal": "principal-A"]
                    )
                }
                transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: loginBData)
                transport.registerJSON(
                    method: .get,
                    path: "/api/v1/me",
                    statusCode: 200,
                    data: meBData,
                    headers: ["Thi360-Principal": "principal-B"]
                )
            }
            sessionStore.apiClient.principalStore.bind("principal-A")

            let router = AppRouter()
            var openedResults: [String] = []
            let (runtime, tapCoordinator) = makeBoundPipeline(
                sessionStore: sessionStore,
                router: router,
                repositoryProvider: {
                    NotificationBellRegistry.shared.model(sessionStore: sessionStore).repository
                },
                bellModelProvider: {
                    NotificationBellRegistry.shared.model(sessionStore: sessionStore)
                },
                onOpenAttemptResult: { openedResults.append($0) },
                onOpenAnnouncementDetail: { _ in },
                onOpenUnavailableNotificationsList: {}
            )
            let bellA = NotificationBellRegistry.shared.model(sessionStore: sessionStore)
            bellA.applyUnreadCount(5)
            tapCoordinator.notifySessionChanged(
                state: .active,
                sessionId: sessionStore.currentPushSessionContext?.sessionId
            )
            await router.inboundLinkRouter.notifySessionStateChanged(.active)

            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
            )
            await unreadGate.waitUntilEntered()

            try await sessionStore.login(identifier: "student.b", password: "Password123!")
            let bellB = NotificationBellRegistry.shared.model(sessionStore: sessionStore)
            XCTAssertTrue(bellB !== bellA, "Account switch must allocate a fresh NotificationBellModel for account B")
            bellB.applyUnreadCount(5)

            await unreadGate.release()
            try await Task.sleep(for: .milliseconds(50))

            XCTAssertTrue(
                openedResults.isEmpty,
                "Stale tap A must not navigate after switching to account B during unread-count refresh (throwCancellation=\(throwCancellation))"
            )
            XCTAssertEqual(bellA.unreadCount, 5)
            XCTAssertEqual(bellB.unreadCount, 5, "Account B unread badge must never inherit stale unread count from account A")
        }
    }

    func testColdStartSceneActivationDuringSessionProbePreservesLatestTapForValidAndExpiredSessions() async throws {
        let sysData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-system.json")
        let annData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-announcement.json")
        let refresh200Data = try ContractFixtureLoader.loadAuthFixture("refresh-200.json")
        let revokedData = try ContractFixtureLoader.loadAuthFixture("refresh-401-session-revoked.json")
        let loginData = try ContractFixtureLoader.loadAuthFixture("login-200.json")
        let meData = try MyExamsTestFixtures.makeMePayload(fullName: "Nguyễn Minh Anh", username: "student.a")
        let annId = "00000000-0000-4000-8000-000000000001"
        let sysId = "00000000-0000-4000-8000-000000000002"

        do {
            let refreshGate = TestAsyncGate()
            let (sessionStore, _, transport, preferences) = try SessionTestFactory.makeContractStack(
                initialTokens: AccountTestFactory.sampleTokens(
                    username: "student.a",
                    accountId: "019320a0-0000-7000-8000-000000000001"
                )
            ) { transport in
                transport.register(method: .post, path: "/api/v1/auth/mobile/refresh") { _ in
                    await refreshGate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(statusCode: 200, data: refresh200Data)
                }
                transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meData)
                transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(annId)", statusCode: 200, data: annData)
                transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(sysId)", statusCode: 200, data: sysData)
                transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/\(annId)/read", statusCode: 204)
                transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/\(sysId)/read", statusCode: 204)
            }

            let router = AppRouter()
            let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
            let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
            bell.applyUnreadCount(3)

            var openedResults: [String] = []
            var openedAnnouncements: [AnnouncementNotificationData] = []
            let runtime = PushRuntime()
            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": annId, "kind": "ANNOUNCEMENT"]
            )
            try await Task.sleep(for: .milliseconds(25))

            let (_, tapCoordinator) = makeBoundPipeline(
                sessionStore: sessionStore,
                router: router,
                repo: repo,
                bell: bell,
                runtime: runtime,
                onOpenAttemptResult: { openedResults.append($0) },
                onOpenAnnouncementDetail: { openedAnnouncements.append($0) },
                onOpenUnavailableNotificationsList: {}
            )

            let (win, _, _, _) = ResultViewTestHelper.host(
                AppRootView(
                    router: router,
                    preferences: preferences,
                    sessionStore: sessionStore,
                    pushTapCoordinator: tapCoordinator
                ),
                size: CGSize(width: 390, height: 844),
                settleSeconds: 0.05
            )
            defer { win.isHidden = true }

            await refreshGate.waitUntilEntered()
            await router.inboundLinkRouter.notifyScenePhaseChanged(.inactive, sessionState: sessionStore.state)
            await router.inboundLinkRouter.notifyScenePhaseChanged(.active, sessionState: sessionStore.state)

            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(annId)"), 0)
            XCTAssertEqual(
                router.inboundLinkRouter.currentPendingNotificationTap?.notificationId,
                annId,
                "Scene activation before launch probe completes must not consume or drop pending tap"
            )

            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
            )
            try await Task.sleep(for: .milliseconds(30))

            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(annId)"), 0)
            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)"), 0)
            XCTAssertEqual(
                router.inboundLinkRouter.currentPendingNotificationTap?.notificationId,
                sysId,
                "Tap arriving after scene activation while probe is still pending must stay queued"
            )

            await refreshGate.release()
            try await waitUntil { openedResults.count == 1 }

            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(annId)"), 0)
            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)"), 1)
            XCTAssertTrue(openedAnnouncements.isEmpty)
            XCTAssertEqual(openedResults, ["00000000-0000-4000-8000-000000000012"])
            XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 1)
            XCTAssertEqual(bell.unreadCount, 2)
        }

        do {
            let refreshGate = TestAsyncGate()
            let (sessionStore, _, transport, preferences) = try SessionTestFactory.makeContractStack(
                initialTokens: AccountTestFactory.sampleTokens(
                    username: "student.a",
                    accountId: "019320a0-0000-7000-8000-000000000001"
                )
            ) { transport in
                transport.register(method: .post, path: "/api/v1/auth/mobile/refresh") { _ in
                    await refreshGate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(statusCode: 401, data: revokedData)
                }
                transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: loginData)
                transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meData)
                transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(annId)", statusCode: 200, data: annData)
                transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(sysId)", statusCode: 200, data: sysData)
                transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/\(sysId)/read", statusCode: 204)
            }

            let router = AppRouter()
            let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
            let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
            bell.applyUnreadCount(3)

            var openedResults: [String] = []
            let runtime = PushRuntime()
            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": annId, "kind": "ANNOUNCEMENT"]
            )
            try await Task.sleep(for: .milliseconds(25))

            let (_, tapCoordinator) = makeBoundPipeline(
                sessionStore: sessionStore,
                router: router,
                repo: repo,
                bell: bell,
                runtime: runtime,
                onOpenAttemptResult: { openedResults.append($0) },
                onOpenAnnouncementDetail: { _ in },
                onOpenUnavailableNotificationsList: {}
            )

            let (win, _, _, _) = ResultViewTestHelper.host(
                AppRootView(
                    router: router,
                    preferences: preferences,
                    sessionStore: sessionStore,
                    pushTapCoordinator: tapCoordinator
                ),
                size: CGSize(width: 390, height: 844),
                settleSeconds: 0.05
            )
            defer { win.isHidden = true }

            await refreshGate.waitUntilEntered()
            await router.inboundLinkRouter.notifyScenePhaseChanged(.inactive, sessionState: sessionStore.state)
            await router.inboundLinkRouter.notifyScenePhaseChanged(.active, sessionState: sessionStore.state)

            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
            )
            try await Task.sleep(for: .milliseconds(30))

            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)"), 0)
            XCTAssertEqual(router.inboundLinkRouter.currentPendingNotificationTap?.notificationId, sysId)

            await refreshGate.release()
            try await waitUntil { sessionStore.state == .signedOut(reason: .expired) }

            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)"), 0)
            XCTAssertEqual(router.inboundLinkRouter.currentPendingNotificationTap?.notificationId, sysId)

            try await sessionStore.login(identifier: "student.a", password: "Password123!")
            try await waitUntil { openedResults.count == 1 }

            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(annId)"), 0)
            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)"), 1)
            XCTAssertEqual(openedResults, ["00000000-0000-4000-8000-000000000012"])
            XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 1)
            XCTAssertEqual(bell.unreadCount, 2)
        }
    }

    func testRetappingSameNotificationWhileMarkReadInFlightSharesResultAndRetriesAfterFailure() async throws {
        let sysData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-system.json")
        let sysId = "00000000-0000-4000-8000-000000000002"

        do {
            let postGate = TestAsyncGate()
            let postObservedCancellation = TestFlagBox()

            let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
                initialTokens: AccountTestFactory.sampleTokens()
            ) { transport in
                transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(sysId)", statusCode: 200, data: sysData)
                transport.register(method: .post, path: "/api/v1/me/notifications/\(sysId)/read") { _ in
                    await postGate.enterAndWait()
                    await postObservedCancellation.set(Task.isCancelled)
                    return ContractFakeTransport.emptyResponse(statusCode: 204)
                }
            }

            let router = AppRouter()
            let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
            let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
            bell.applyUnreadCount(3)

            var openedResults: [String] = []
            let (runtime, tapCoordinator) = makeBoundPipeline(
                sessionStore: sessionStore,
                router: router,
                repo: repo,
                bell: bell,
                onOpenAttemptResult: { openedResults.append($0) },
                onOpenAnnouncementDetail: { _ in },
                onOpenUnavailableNotificationsList: {}
            )
            tapCoordinator.notifySessionChanged(state: .active, sessionId: "sid:A")
            await router.inboundLinkRouter.notifySessionStateChanged(.active)

            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
            )
            await postGate.waitUntilEntered()

            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
            )
            try await waitUntil { transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)") == 2 }
            try await Task.sleep(for: .milliseconds(30))

            await postGate.release()
            try await waitUntil { openedResults.count == 1 }
            try await Task.sleep(for: .milliseconds(40))

            let wasCancelled = await postObservedCancellation.get()
            XCTAssertFalse(wasCancelled, "Retapping same notification must not cancel in-flight POST /read")
            XCTAssertEqual(openedResults, ["00000000-0000-4000-8000-000000000012"])
            XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 1)
            XCTAssertEqual(bell.unreadCount, 2, "Shared successful POST /read must decrement badge once")

            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
            )
            try await waitUntil { openedResults.count == 2 }
            XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 1)
            XCTAssertEqual(bell.unreadCount, 2, "Confirmed read must not decrement badge a second time")
        }

        do {
            let postGate = TestAsyncGate()

            let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
                initialTokens: AccountTestFactory.sampleTokens()
            ) { transport in
                transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(sysId)", statusCode: 200, data: sysData)
                transport.registerJSON(method: .get, path: "/api/v1/me/notifications/unread-count", statusCode: 200, data: Data(#"{"count":3}"#.utf8))
                transport.enqueue(method: .post, path: "/api/v1/me/notifications/\(sysId)/read", handlers: [
                    { _ in
                        await postGate.enterAndWait()
                        throw CancellationError()
                    },
                    { _ in ContractFakeTransport.emptyResponse(statusCode: 204) }
                ])
            }

            let router = AppRouter()
            let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
            let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
            bell.applyUnreadCount(3)

            var openedResults: [String] = []
            let (runtime, tapCoordinator) = makeBoundPipeline(
                sessionStore: sessionStore,
                router: router,
                repo: repo,
                bell: bell,
                onOpenAttemptResult: { openedResults.append($0) },
                onOpenAnnouncementDetail: { _ in },
                onOpenUnavailableNotificationsList: {}
            )
            tapCoordinator.notifySessionChanged(state: .active, sessionId: "sid:A")
            await router.inboundLinkRouter.notifySessionStateChanged(.active)

            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
            )
            await postGate.waitUntilEntered()

            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
            )
            try await waitUntil { transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)") == 2 }
            try await Task.sleep(for: .milliseconds(30))

            await postGate.release()
            try await waitUntil { openedResults.count == 1 }
            try await Task.sleep(for: .milliseconds(40))

            XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 1)
            XCTAssertEqual(
                transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"),
                1,
                "Failed shared POST /read must refresh unread count"
            )
            XCTAssertEqual(bell.unreadCount, 3, "Failed POST /read must not decrement badge")

            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
            )
            try await waitUntil { openedResults.count == 2 }

            XCTAssertEqual(
                transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"),
                2,
                "Next tap must retry POST /read when shared POST failed and item is still unread"
            )
            XCTAssertEqual(bell.unreadCount, 2, "Badge must decrement once after retry succeeds")
        }
    }

    func testRetappingSameNotificationWhenSecondGetReturnsAlreadyReadWaitsForInFlightPostAndDecrementsOnce() async throws {
        let sysUnreadData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-system.json")
        var sysReadObject = try XCTUnwrap(
            try JSONSerialization.jsonObject(with: sysUnreadData) as? [String: Any]
        )
        sysReadObject["readAt"] = "2026-01-01T00:05:00Z"
        let sysReadData = try JSONSerialization.data(withJSONObject: sysReadObject)
        let sysId = "00000000-0000-4000-8000-000000000002"

        let postGate = TestAsyncGate()
        let postObservedCancellation = TestFlagBox()

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.enqueue(method: .get, path: "/api/v1/me/notifications/\(sysId)", handlers: [
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: sysUnreadData) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: sysReadData) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: sysReadData) }
            ])
            transport.register(method: .post, path: "/api/v1/me/notifications/\(sysId)/read") { _ in
                await postGate.enterAndWait()
                await postObservedCancellation.set(Task.isCancelled)
                return ContractFakeTransport.emptyResponse(statusCode: 204)
            }
        }

        let router = AppRouter()
        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        bell.applyUnreadCount(3)

        var openedResults: [String] = []
        let (runtime, tapCoordinator) = makeBoundPipeline(
            sessionStore: sessionStore,
            router: router,
            repo: repo,
            bell: bell,
            onOpenAttemptResult: { openedResults.append($0) },
            onOpenAnnouncementDetail: { _ in },
            onOpenUnavailableNotificationsList: {}
        )
        tapCoordinator.notifySessionChanged(state: .active, sessionId: "sid:A")
        await router.inboundLinkRouter.notifySessionStateChanged(.active)

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
        )
        await postGate.waitUntilEntered()

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
        )
        try await waitUntil { transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)") == 2 }
        try await Task.sleep(for: .milliseconds(30))

        XCTAssertTrue(
            openedResults.isEmpty,
            "Second tap whose GET returns already-read must wait for in-flight POST /read before processing read state"
        )

        await postGate.release()
        try await waitUntil { openedResults.count == 1 }
        try await Task.sleep(for: .milliseconds(40))

        let wasCancelled = await postObservedCancellation.get()
        XCTAssertFalse(wasCancelled, "Retapping same notification must not cancel in-flight POST /read")
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 1)
        XCTAssertEqual(openedResults, ["00000000-0000-4000-8000-000000000012"])
        XCTAssertEqual(
            bell.unreadCount,
            2,
            "In-flight POST /read finishing with 204 after second GET returned read must decrement badge 3->2"
        )

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
        )
        try await waitUntil { openedResults.count == 2 }
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 1)
        XCTAssertEqual(bell.unreadCount, 2, "Subsequent tap must keep badge at 2 without another decrement")
    }

    func testLatePostCompletionAfterOverlappingUnreadCountRefreshReconcilesInsteadOfDoubleDecrementing() async throws {
        let sysData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-system.json")
        let annData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-announcement.json")
        let sysId = "00000000-0000-4000-8000-000000000002"
        let annId = "00000000-0000-4000-8000-000000000001"

        let postAGate = TestAsyncGate()

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(sysId)", statusCode: 200, data: sysData)
            transport.register(method: .post, path: "/api/v1/me/notifications/\(sysId)/read") { _ in
                await postAGate.enterAndWait()
                return ContractFakeTransport.emptyResponse(statusCode: 204)
            }
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications/\(annId)", statusCode: 200, data: annData)
            transport.registerNetworkError(method: .post, path: "/api/v1/me/notifications/\(annId)/read", code: .notConnectedToInternet)
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications/unread-count", statusCode: 200, data: Data(#"{"count":2}"#.utf8))
        }

        let router = AppRouter()
        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        bell.applyUnreadCount(3)

        var openedResults: [String] = []
        var openedAnnouncements: [AnnouncementNotificationData] = []
        let (runtime, tapCoordinator) = makeBoundPipeline(
            sessionStore: sessionStore,
            router: router,
            repo: repo,
            bell: bell,
            onOpenAttemptResult: { openedResults.append($0) },
            onOpenAnnouncementDetail: { openedAnnouncements.append($0) },
            onOpenUnavailableNotificationsList: {}
        )
        tapCoordinator.notifySessionChanged(state: .active, sessionId: "sid:A")
        await router.inboundLinkRouter.notifySessionStateChanged(.active)

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"]
        )
        await postAGate.waitUntilEntered()

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": annId, "kind": "ANNOUNCEMENT"]
        )
        try await waitUntil { openedAnnouncements.count == 1 }
        XCTAssertEqual(bell.unreadCount, 2)
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"), 1)

        await postAGate.release()
        try await waitUntil {
            !bell.isRefreshing && (
                transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count") >= 2
                    || bell.unreadCount != 2
            )
        }
        try await Task.sleep(for: .milliseconds(30))

        XCTAssertTrue(openedResults.isEmpty, "Superseded notification A must not navigate")
        XCTAssertEqual(openedAnnouncements.map(\.id), [annId])
        XCTAssertEqual(
            bell.unreadCount,
            2,
            "Late 204 for A after overlapping unread-count refresh must resync to 2 instead of decrementing 2->1"
        )
        XCTAssertEqual(
            transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"),
            2,
            "Late 204 overlapping an absolute unread-count refresh must trigger a post-POST server resync"
        )
    }

    private func waitUntil(timeout: TimeInterval = 3.0, condition: @escaping @MainActor () -> Bool) async throws {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if condition() { return }
            try await Task.sleep(for: .milliseconds(20))
        }
        XCTFail("Timed out waiting for condition")
    }
}
