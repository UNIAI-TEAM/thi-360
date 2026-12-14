import Foundation
import UserNotifications
import XCTest
@testable import Thi360

@MainActor
final class NotificationTapRoutingTests: XCTestCase {
    func testTapFlowsThroughNotificationCenterDelegateQueuesUntilActiveLastTapWinsAndRoutesSystemAndAnnouncement() async throws {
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

        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        bell.applyUnreadCount(5)

        var openedResults: [String] = []
        var openedAnnouncements: [AnnouncementNotificationData] = []
        var openedUnavailableCount = 0

        let tapCoordinator = PushNotificationTapCoordinator(
            repositoryProvider: { repo },
            bellModelProvider: { bell },
            onOpenAttemptResult: { openedResults.append($0) },
            onOpenAnnouncementDetail: { openedAnnouncements.append($0) },
            onOpenUnavailableNotificationsList: { openedUnavailableCount += 1 }
        )

        let delegate = Thi360NotificationCenterDelegate(
            onForegroundNotification: {},
            onNotificationTap: { tap in
                Task { @MainActor in
                    tapCoordinator.receiveTap(tap)
                }
            }
        )

        tapCoordinator.notifySessionChanged(state: .locked, sessionId: "sid:A")
        delegate.handleDidReceive(userInfo: ["notificationId": "ignored-1", "kind": "ESSAY_GRADED"])
        delegate.handleDidReceive(userInfo: ["notificationId": "ignored-2", "kind": "ANNOUNCEMENT"])
        delegate.handleDidReceive(userInfo: ["notificationId": sysId, "kind": "ESSAY_GRADED"])
        await Task.yield()
        try await Task.sleep(for: .milliseconds(30))

        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)"), 0, "Must not GET while locked")
        XCTAssertEqual(tapCoordinator.pendingTap?.notificationId, sysId)

        tapCoordinator.notifySessionChanged(state: .mustChangePassword, sessionId: "sid:A")
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)"), 0)

        tapCoordinator.notifySessionChanged(state: .active, sessionId: "sid:A")
        try await waitUntil { openedResults.count == 1 }

        XCTAssertEqual(openedResults, ["00000000-0000-4000-8000-000000000012"])
        XCTAssertEqual(bell.unreadCount, 4)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 1)

        tapCoordinator.receiveTap(PendingNotificationTap(notificationId: sysId)!)
        try await waitUntil { openedResults.count == 2 }
        XCTAssertEqual(bell.unreadCount, 4)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 1)

        tapCoordinator.receiveTap(PendingNotificationTap(notificationId: annId)!)
        try await waitUntil { openedAnnouncements.count == 1 }
        XCTAssertEqual(openedAnnouncements[0].id, annId)
        XCTAssertEqual(openedAnnouncements[0].title, "Lịch thi thử đợt mới")
        XCTAssertEqual(bell.unreadCount, 3)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(annId)/read"), 1)

        tapCoordinator.receiveTap(PendingNotificationTap(notificationId: annId)!)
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
        }

        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        bell.applyUnreadCount(2)

        var openedResults: [String] = []
        var openedAnnouncements: [AnnouncementNotificationData] = []
        var unavailableCount = 0

        let tapCoordinator = PushNotificationTapCoordinator(
            repositoryProvider: { repo },
            bellModelProvider: { bell },
            onOpenAttemptResult: { openedResults.append($0) },
            onOpenAnnouncementDetail: { openedAnnouncements.append($0) },
            onOpenUnavailableNotificationsList: { unavailableCount += 1 }
        )
        tapCoordinator.notifySessionChanged(state: .active, sessionId: "sid:A")

        tapCoordinator.receiveTap(PendingNotificationTap(notificationId: missingId)!)
        try await waitUntil { unavailableCount == 1 }
        XCTAssertTrue(openedResults.isEmpty)
        XCTAssertTrue(openedAnnouncements.isEmpty)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(missingId)/read"), 0)
        XCTAssertEqual(bell.unreadCount, 2)

        tapCoordinator.receiveTap(PendingNotificationTap(notificationId: retryId)!)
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

        tapCoordinator.notifySessionChanged(state: .locked, sessionId: "sid:A")
        tapCoordinator.receiveTap(PendingNotificationTap(notificationId: "pending-before-signout")!)
        XCTAssertTrue(tapCoordinator.hasPendingTap)
        tapCoordinator.clearForSignOut()
        XCTAssertFalse(tapCoordinator.hasPendingTap)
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

        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        bell.applyUnreadCount(3)

        var openedResults: [String] = []
        let tapCoordinator = PushNotificationTapCoordinator(
            repositoryProvider: { repo },
            bellModelProvider: { bell },
            onOpenAttemptResult: { openedResults.append($0) },
            onOpenAnnouncementDetail: { _ in },
            onOpenUnavailableNotificationsList: {}
        )
        tapCoordinator.notifySessionChanged(state: .active, sessionId: "sid:A")
        tapCoordinator.receiveTap(PendingNotificationTap(notificationId: sysId)!)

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
                initialTokens: AccountTestFactory.sampleTokens(username: "student.a", accountId: "acc-a")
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
            let tapCoordinator = PushNotificationTapCoordinator(
                repositoryProvider: { repo },
                bellModelProvider: { bell },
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
            tapCoordinator.receiveTap(PendingNotificationTap(notificationId: sysId)!)
            await refreshGate.release()

            try await waitUntil { sessionStore.state == .signedOut(reason: .expired) }
            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/\(sysId)"), 0)

            try await sessionStore.login(identifier: "student.a", password: "Password123!")
            try await Task.sleep(for: .milliseconds(250))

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
                initialTokens: AccountTestFactory.sampleTokens(username: "student.a", accountId: "acc-a")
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
            let tapCoordinator = PushNotificationTapCoordinator(
                repositoryProvider: { repo },
                bellModelProvider: { bell },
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
            tapCoordinator.receiveTap(PendingNotificationTap(notificationId: sysId)!)
            await refreshGate.release()

            try await waitUntil { sessionStore.state == .signedOut(reason: .expired) }
            try await sessionStore.login(identifier: "student.b", password: "Password123!")
            try await Task.sleep(for: .milliseconds(250))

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

        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        bell.applyUnreadCount(3)

        var openedResults: [String] = []
        let tapCoordinator = PushNotificationTapCoordinator(
            repositoryProvider: { repo },
            bellModelProvider: { bell },
            onOpenAttemptResult: { openedResults.append($0) },
            onOpenAnnouncementDetail: { _ in },
            onOpenUnavailableNotificationsList: {}
        )
        tapCoordinator.notifySessionChanged(state: .active, sessionId: "sid:A")

        tapCoordinator.receiveTap(PendingNotificationTap(notificationId: sysId)!)
        try await waitUntil { openedResults.count == 1 }
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 1)
        XCTAssertEqual(bell.unreadCount, 3, "Failed POST /read must not decrement unread badge")

        tapCoordinator.receiveTap(PendingNotificationTap(notificationId: sysId)!)
        try await waitUntil { openedResults.count == 2 }
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 2, "Must retry POST /read when prior POST failed and GET is still unread")
        XCTAssertEqual(bell.unreadCount, 2, "Badge must decrement exactly once after POST /read succeeds")

        tapCoordinator.receiveTap(PendingNotificationTap(notificationId: sysId)!)
        try await waitUntil { openedResults.count == 3 }
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(sysId)/read"), 2, "Confirmed read must not send POST /read again")
        XCTAssertEqual(bell.unreadCount, 2, "Badge must not decrement twice")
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
