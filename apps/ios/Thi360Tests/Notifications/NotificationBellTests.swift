import Foundation
import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class NotificationBellTests: XCTestCase {
    func testBellCount3TapOneDecrementsTo2OpensResultAndMarkAllZeroes() async throws {
        let listData = try ContractFixtureLoader.loadApiFixture("me-notifications-list-200.json")
        let unread3Data = Data(#"{"count":3}"#.utf8)

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications/unread-count", statusCode: 200, data: unread3Data)
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications", statusCode: 200, data: listData)
            transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/00000000-0000-7000-8000-000000000001/read", statusCode: 204)
            transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/read-all", statusCode: 204)
        }
        sessionStore.apiClient.principalStore.bind("principal-test-bell")

        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        await bell.refreshUnreadCountNow()
        XCTAssertEqual(bell.unreadCount, 3)
        XCTAssertEqual(bell.badgeText, "3")

        let (bellWin, _, bellSink, _) = ResultViewTestHelper.host(
            NotificationBellButton(model: bell, locale: .vi, action: {}),
            size: CGSize(width: 120, height: 80)
        )
        XCTAssertEqual(bellSink.nodes["notifications.bell.badge"]?.label, "3")
        bellWin.isHidden = true

        let listVM = NotificationsViewModel(repository: repo, bellModel: bell)
        await listVM.loadInitial()

        var openedAttemptId: String?
        let (listWin, _, listSink, _) = ResultViewTestHelper.host(
            NavigationStack {
                NotificationsView(
                    viewModel: listVM,
                    locale: .vi,
                    onOpenAttemptResult: { openedAttemptId = $0 },
                    autoLoadOnAppear: false
                )
            },
            size: CGSize(width: 390, height: 844)
        )
        defer { listWin.isHidden = true }

        XCTAssertTrue(listSink.nodes["notifications.item.00000000-0000-7000-8000-000000000001"]?.label.contains("Phúc khảo không được chấp nhận") == true)
        XCTAssertTrue(listSink.nodes["notifications.item.00000000-0000-7000-8000-000000000002"]?.label.contains("7 → 8") == true)
        XCTAssertTrue(listSink.nodes["notifications.item.00000000-0000-7000-8000-000000000003"]?.label.contains("Câu 1") == true)
        XCTAssertTrue(listSink.nodes["notifications.item.00000000-0000-7000-8000-000000000004"]?.label.contains("7/47,75") == true)

        let firstItem: StudentNotificationItem
        if case let .loaded(items, _) = listVM.loadState, let first = items.first {
            firstItem = first
        } else {
            return XCTFail("Expected loaded notifications")
        }

        await listVM.openNotification(firstItem) { openedAttemptId = $0 }
        XCTAssertEqual(openedAttemptId, "00000000-0000-7000-8000-000000000011")
        XCTAssertEqual(bell.unreadCount, 2)
        XCTAssertEqual(bell.badgeText, "2")
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/00000000-0000-7000-8000-000000000001/read"), 1)

        await listVM.markAllRead()
        XCTAssertEqual(bell.unreadCount, 0)
        XCTAssertNil(bell.badgeText)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/read-all"), 1)
    }

    func testBadgeDisplays99PlusWhenOver99AndSupportsFourStatesAndEnglish() async throws {
        let emptyData = try ContractFixtureLoader.loadApiFixture("me-notifications-list-200-empty.json")
        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications/unread-count", statusCode: 200, data: Data(#"{"count":100}"#.utf8))
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications", statusCode: 200, data: emptyData)
        }

        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        await bell.refreshUnreadCountNow()
        XCTAssertEqual(bell.badgeText, "99+")

        let vm = NotificationsViewModel(repository: repo, bellModel: bell)

        let (loadingWin, _, loadingSink, _) = ResultViewTestHelper.host(
            NotificationsView(viewModel: vm, locale: .en, onOpenAttemptResult: { _ in }, autoLoadOnAppear: false)
        )
        XCTAssertEqual(loadingSink.nodes["notifications.state.loading"]?.label, "Loading notifications")
        loadingWin.isHidden = true

        await vm.loadInitial()
        let (emptyWin, _, emptySink, _) = ResultViewTestHelper.host(
            NotificationsView(viewModel: vm, locale: .en, onOpenAttemptResult: { _ in }, autoLoadOnAppear: false)
        )
        XCTAssertEqual(emptySink.nodes["notifications.empty.title"]?.label, "No notifications yet")
        emptyWin.isHidden = true

        transport.registerEmpty(method: .get, path: "/api/v1/me/notifications", statusCode: 500)
        await vm.loadInitial()
        let (errWin, _, errSink, _) = ResultViewTestHelper.host(
            NotificationsView(viewModel: vm, locale: .en, onOpenAttemptResult: { _ in }, autoLoadOnAppear: false)
        )
        XCTAssertEqual(errSink.nodes["notifications.error.title"]?.label, "Could not load notifications")
        XCTAssertNotNil(errSink.nodes["notifications.error.retryButton"])
        errWin.isHidden = true
    }

    func testForeground60sPollingPausesInBackgroundAndRefreshesOnForegroundReturn() async throws {
        let clock = FakePollClock()
        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications/unread-count", statusCode: 200, data: Data(#"{"count":2}"#.utf8))
        }
        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: clock)

        bell.start(isSceneActive: true)
        await clock.waitForWaiter()
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"), 1)

        await clock.advance(by: .seconds(60))
        await clock.waitForWaiter()
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"), 2)

        bell.setSceneActive(false)
        await clock.advance(by: .seconds(600))
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"), 2, "0 polls while in background")

        bell.setSceneActive(true)
        await clock.waitForWaiter()
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"), 3, "Immediate poll on foreground return")

        bell.stop()
    }

    func testMyExamsBellNavigatesToNotificationsRouteAndTappingRowOpensResult() async throws {
        let listData = try ContractFixtureLoader.loadApiFixture("me-notifications-list-200.json")
        let meData = try MyExamsTestFixtures.makeMePayload(fullName: "Nguyễn Minh Anh", username: "hv01")
        let myExamsData = try MyExamsTestFixtures.makeMyExamsPayload(items: [])

        NotificationBellRegistry.shared.reset()
        defer { NotificationBellRegistry.shared.reset() }

        let (sessionStore, _, transport, preferences) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meData)
            transport.registerJSON(method: .get, path: "/api/v1/me/exams", statusCode: 200, data: myExamsData)
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications/unread-count", statusCode: 200, data: Data(#"{"count":3}"#.utf8))
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications", statusCode: 200, data: listData)
            transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/00000000-0000-7000-8000-000000000001/read", statusCode: 204)
        }

        XCTAssertEqual(AppRoute.decode(path: "notifications"), .notifications)
        XCTAssertEqual(AppRoute.decode(path: "/notifications"), .notifications)
        XCTAssertEqual(AppRoute.notifications.logicalName, "notifications")
        XCTAssertEqual(NotificationsStrings.text(AppRoute.notifications.nameKey, locale: .vi), "Thông báo")
        XCTAssertEqual(NotificationsStrings.text(AppRoute.notifications.nameKey, locale: .en), "Notifications")

        let sharedBell = NotificationBellRegistry.shared.model(sessionStore: sessionStore)
        await sharedBell.refreshUnreadCountNow()
        XCTAssertEqual(sharedBell.unreadCount, 3)

        let router = AppRouter(initialDestination: .myExams)

        let (homeWin, _, homeSink, _) = ResultViewTestHelper.host(
            MyExamsRoutes.myExamsRoot(router: router, preferences: preferences, showsBrandHeader: false)
                .environment(\.sessionStore, sessionStore),
            size: CGSize(width: 390, height: 844),
            settleSeconds: 0.15
        )
        try await MyExamsTestStackFactory.waitUntil(window: homeWin) {
            homeSink.nodes["notifications.bell.badge"]?.label == "3"
                && homeSink.nodes["notifications.bell.button"] != nil
        }

        XCTAssertTrue(homeSink.performAction(for: "notifications.bell.button"))
        XCTAssertEqual(router.path(for: .myExams), [.notifications])
        homeWin.isHidden = true

        let (routeWin, _, routeSink, _) = ResultViewTestHelper.host(
            NavigationStack {
                AppRouteView(
                    route: .notifications,
                    destination: .myExams,
                    router: router,
                    preferences: preferences
                )
            }
            .environment(\.sessionStore, sessionStore),
            size: CGSize(width: 390, height: 844),
            settleSeconds: 0.15
        )
        defer { routeWin.isHidden = true }

        let firstRowId = "notifications.item.00000000-0000-7000-8000-000000000001"
        try await MyExamsTestStackFactory.waitUntil(window: routeWin) {
            routeSink.nodes[firstRowId] != nil
        }

        XCTAssertTrue(routeSink.performAction(for: firstRowId))
        let expectedAttemptId = "00000000-0000-7000-8000-000000000011"
        try await MyExamsTestStackFactory.waitUntil(window: routeWin) {
            router.path(for: .myExams).last == .result(attemptId: expectedAttemptId)
                && transport.callCount(method: .post, path: "/api/v1/me/notifications/00000000-0000-7000-8000-000000000001/read") == 1
        }

        XCTAssertEqual(router.path(for: .myExams), [.notifications, .result(attemptId: expectedAttemptId)])
        XCTAssertEqual(sharedBell.unreadCount, 2)
        XCTAssertEqual(sharedBell.badgeText, "2")
    }

    func testSupportsAnnouncementQuerySentOnListUnreadAndReadAllAndAnnouncementOpensAndReadsOnce() async throws {
        let listData = try ContractFixtureLoader.loadApiFixture("me-notifications-list-200-with-announcement.json")
        let unreadData = try ContractFixtureLoader.loadApiFixture("me-notifications-unread-200-with-announcement.json")

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications/unread-count", statusCode: 200, data: unreadData)
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications", statusCode: 200, data: listData)
            transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/00000000-0000-4000-8000-000000000001/read", statusCode: 204)
            transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/read-all", statusCode: 204)
        }
        sessionStore.apiClient.principalStore.bind("principal-test-ann")

        XCTAssertEqual(NotificationBellModel.pollInterval, .seconds(60))

        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        await bell.refreshUnreadCountNow()
        let initialCount = bell.unreadCount
        XCTAssertGreaterThan(initialCount, 0)

        let listVM = NotificationsViewModel(repository: repo, bellModel: bell)
        await listVM.loadInitial()

        guard case let .loaded(items, _) = listVM.loadState,
              let annItem = items.first,
              case .announcement = annItem
        else {
            return XCTFail("Expected first item to be ANNOUNCEMENT")
        }

        var openedAnnouncements: [AnnouncementNotificationData] = []
        await listVM.openNotification(annItem, onOpenAttemptResult: { _ in }, onOpenAnnouncement: { openedAnnouncements.append($0) })
        XCTAssertEqual(openedAnnouncements.count, 1)
        XCTAssertEqual(bell.unreadCount, initialCount - 1)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/00000000-0000-4000-8000-000000000001/read"), 1)

        if case let .loaded(updatedItems, _) = listVM.loadState, let updatedFirst = updatedItems.first {
            await listVM.openNotification(updatedFirst, onOpenAttemptResult: { _ in }, onOpenAnnouncement: { openedAnnouncements.append($0) })
        }
        XCTAssertEqual(openedAnnouncements.count, 2)
        XCTAssertEqual(bell.unreadCount, initialCount - 1, "Reopening already-read announcement must not decrement badge again")
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/00000000-0000-4000-8000-000000000001/read"), 1, "Reopening already-read announcement must not POST read again")

        await listVM.markAllRead()

        let requests = transport.recordedRequests
        let listReq = try XCTUnwrap(requests.first { $0.method == .get && $0.path.hasPrefix("/api/v1/me/notifications?") })
        let unreadReq = try XCTUnwrap(requests.first { $0.method == .get && $0.path.hasPrefix("/api/v1/me/notifications/unread-count") })
        let readAllReq = try XCTUnwrap(requests.first { $0.method == .post && $0.path.hasPrefix("/api/v1/me/notifications/read-all") })
        XCTAssertTrue(listReq.path.contains("supports=ANNOUNCEMENT"), "List must send supports=ANNOUNCEMENT: \(listReq.path)")
        XCTAssertTrue(unreadReq.path.contains("supports=ANNOUNCEMENT"), "Unread-count must send supports=ANNOUNCEMENT: \(unreadReq.path)")
        XCTAssertTrue(readAllReq.path.contains("supports=ANNOUNCEMENT"), "Read-all must send supports=ANNOUNCEMENT: \(readAllReq.path)")
    }

    func testFailedMarkReadInListDoesNotDecrementBadgeAndRetriesWithoutDoubleDecrement() async throws {
        let listData = try ContractFixtureLoader.loadApiFixture("me-notifications-list-200-with-announcement.json")
        let annId = "00000000-0000-4000-8000-000000000001"

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/notifications", statusCode: 200, data: listData)
            transport.enqueue(method: .post, path: "/api/v1/me/notifications/\(annId)/read", handlers: [
                { _ in throw URLError(.notConnectedToInternet) },
                { _ in ContractFakeTransport.emptyResponse(statusCode: 204) }
            ])
        }

        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        bell.applyUnreadCount(3)

        let listVM = NotificationsViewModel(repository: repo, bellModel: bell)
        await listVM.loadInitial()

        guard case let .loaded(items, _) = listVM.loadState, let annItem = items.first else {
            return XCTFail("Expected loaded announcement item")
        }

        var openedCount = 0
        await listVM.openNotification(annItem, onOpenAttemptResult: { _ in }, onOpenAnnouncement: { _ in openedCount += 1 })
        XCTAssertEqual(openedCount, 1)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(annId)/read"), 1)
        XCTAssertEqual(bell.unreadCount, 3, "Failed POST /read must not decrement unread badge")

        if case let .loaded(itemsAfterFailure, _) = listVM.loadState, let itemAfterFailure = itemsAfterFailure.first {
            await listVM.openNotification(itemAfterFailure, onOpenAttemptResult: { _ in }, onOpenAnnouncement: { _ in openedCount += 1 })
        }
        XCTAssertEqual(openedCount, 2)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(annId)/read"), 2, "Re-opening after failed POST /read must retry")
        XCTAssertEqual(bell.unreadCount, 2, "Badge must decrement exactly once when retry succeeds")

        if case let .loaded(itemsAfterSuccess, _) = listVM.loadState, let itemAfterSuccess = itemsAfterSuccess.first {
            await listVM.openNotification(itemAfterSuccess, onOpenAttemptResult: { _ in }, onOpenAnnouncement: { _ in openedCount += 1 })
        }
        XCTAssertEqual(openedCount, 3)
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/\(annId)/read"), 2)
        XCTAssertEqual(bell.unreadCount, 2, "Confirmed read must not decrement badge a second time")
    }

    func testOverlappingUnreadRefreshWithMarkReadConvergesWithoutDoubleDecrementOrStaleRollback() async throws {
        let listData = try ContractFixtureLoader.loadApiFixture("me-notifications-list-200-with-announcement.json")
        let annId = "00000000-0000-4000-8000-000000000001"

        do {
            let postGate = TestAsyncGate()
            let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
                initialTokens: AccountTestFactory.sampleTokens()
            ) { transport in
                transport.registerJSON(method: .get, path: "/api/v1/me/notifications", statusCode: 200, data: listData)
                transport.register(method: .post, path: "/api/v1/me/notifications/\(annId)/read") { _ in
                    await postGate.enterAndWait()
                    return ContractFakeTransport.emptyResponse(statusCode: 204)
                }
                transport.registerJSON(
                    method: .get,
                    path: "/api/v1/me/notifications/unread-count",
                    statusCode: 200,
                    data: Data(#"{"count":2}"#.utf8)
                )
            }

            let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
            let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
            bell.applyUnreadCount(3)

            let listVM = NotificationsViewModel(repository: repo, bellModel: bell)
            await listVM.loadInitial()
            guard case let .loaded(items, _) = listVM.loadState, let annItem = items.first else {
                return XCTFail("Expected loaded announcement item")
            }

            let openTask = Task {
                await listVM.openNotification(annItem, onOpenAttemptResult: { _ in }, onOpenAnnouncement: { _ in })
            }
            await postGate.waitUntilEntered()

            await bell.refreshUnreadCountNow()
            XCTAssertEqual(bell.unreadCount, 2)
            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"), 1)

            await postGate.release()
            await openTask.value

            XCTAssertEqual(bell.unreadCount, 2, "POST /read overlapping an absolute refresh must resync instead of decrementing 2->1")
            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"), 2)
        }

        do {
            let staleRefreshGate = TestAsyncGate()
            let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
                initialTokens: AccountTestFactory.sampleTokens()
            ) { transport in
                transport.registerJSON(method: .get, path: "/api/v1/me/notifications", statusCode: 200, data: listData)
                transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/\(annId)/read", statusCode: 204)
                transport.enqueue(method: .get, path: "/api/v1/me/notifications/unread-count", handlers: [
                    { _ in
                        await staleRefreshGate.enterAndWait()
                        return ContractFakeTransport.jsonResponse(statusCode: 200, data: Data(#"{"count":3}"#.utf8))
                    },
                    { _ in
                        ContractFakeTransport.jsonResponse(statusCode: 200, data: Data(#"{"count":2}"#.utf8))
                    }
                ])
            }

            let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
            let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
            bell.applyUnreadCount(3)

            let listVM = NotificationsViewModel(repository: repo, bellModel: bell)
            await listVM.loadInitial()
            guard case let .loaded(items, _) = listVM.loadState, let annItem = items.first else {
                return XCTFail("Expected loaded announcement item")
            }

            let refreshTask = Task {
                await bell.refreshUnreadCountNow()
            }
            await staleRefreshGate.waitUntilEntered()

            await listVM.openNotification(annItem, onOpenAttemptResult: { _ in }, onOpenAnnouncement: { _ in })
            XCTAssertEqual(bell.unreadCount, 2)

            await staleRefreshGate.release()
            await refreshTask.value

            XCTAssertEqual(bell.unreadCount, 2, "Stale GET /unread-count started before POST /read must not roll badge back to 3")
            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"), 2)
        }
    }

    func testStaleReadAllDoesNotZeroBadge() async throws {
        let meData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let refreshData = try ContractFixtureLoader.loadAuthFixture("refresh-200.json")
        let principalHeaders = ["Thi360-Principal": "principal-student-1"]

        let initialListData = Data("""
        {
          "items": [
            {
              "id": "00000000-0000-4000-8000-000000000002",
              "kind": "ESSAY_GRADED",
              "attemptId": "00000000-0000-7000-8000-000000000011",
              "payload": {
                "examName": "BCA",
                "score": 7,
                "scaleMax": 10
              },
              "createdAt": "2026-01-01T00:00:00Z",
              "readAt": null
            }
          ],
          "page": 0,
          "size": 20,
          "totalItems": 1,
          "totalPages": 1
        }
        """.utf8)

        let newerListData = Data("""
        {
          "items": [
            {
              "id": "00000000-0000-4000-8000-000000000099",
              "kind": "ANNOUNCEMENT",
              "title": "Thông báo mới",
              "body": "Nội dung mới đến khi read-all đang chạy.",
              "createdAt": "2026-01-01T00:01:00Z",
              "readAt": null
            },
            {
              "id": "00000000-0000-4000-8000-000000000002",
              "kind": "ESSAY_GRADED",
              "attemptId": "00000000-0000-7000-8000-000000000011",
              "payload": {
                "examName": "BCA",
                "score": 7,
                "scaleMax": 10
              },
              "createdAt": "2026-01-01T00:00:00Z",
              "readAt": "2026-01-01T00:00:30Z"
            }
          ],
          "page": 0,
          "size": 20,
          "totalItems": 2,
          "totalPages": 1
        }
        """.utf8)

        let readAllGate = TestAsyncGate()
        let initialTokens = SessionTokens(
            accessToken: "access-token-1",
            refreshToken: "refresh-token-1",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: false,
            username: "student.demo",
            accountId: "019320a0-0000-7000-8000-000000000001"
        )

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: initialTokens
        ) { transport in
            transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/refresh", statusCode: 200, data: refreshData)
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meData, headers: principalHeaders)
            transport.enqueue(method: .get, path: "/api/v1/me/notifications/unread-count", handlers: [
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: Data(#"{"count":2}"#.utf8), headers: principalHeaders) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: Data(#"{"count":1}"#.utf8), headers: principalHeaders) }
            ])
            transport.enqueue(method: .get, path: "/api/v1/me/notifications", handlers: [
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: initialListData, headers: principalHeaders) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: newerListData, headers: principalHeaders) }
            ])
            transport.register(method: .post, path: "/api/v1/me/notifications/read-all") { _ in
                await readAllGate.enterAndWait()
                return ContractFakeTransport.emptyResponse(statusCode: 204, headers: principalHeaders)
            }
        }

        await sessionStore.validateSessionOnLaunch()

        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        await bell.refreshUnreadCountNow()
        XCTAssertEqual(bell.unreadCount, 2)

        let listVM = NotificationsViewModel(repository: repo, bellModel: bell)
        await listVM.loadInitial()

        let readAllTask = Task {
            await listVM.markAllRead()
        }
        await readAllGate.waitUntilEntered()

        await bell.refreshUnreadCountNow()
        await listVM.loadInitial()
        XCTAssertEqual(bell.unreadCount, 1)

        await readAllGate.release()
        await readAllTask.value

        XCTAssertEqual(bell.unreadCount, 1, "Stale 204 from read-all must not zero badge after newer sync")
        guard case let .loaded(items, _) = listVM.loadState,
              let arrivedItem = items.first(where: { $0.id == "00000000-0000-4000-8000-000000000099" })
        else {
            return XCTFail("Expected newly arrived unread notification in list")
        }
        XCTAssertTrue(arrivedItem.isUnread, "Stale 204 from read-all must leave newly arrived notification unread")
        XCTAssertEqual(transport.callCount(method: .post, path: "/api/v1/me/notifications/read-all"), 1)
    }

    func testForegroundPushCoalescesWithSseSignalAndReadAllSendsExpectedPrincipal() async throws {
        let principal = "principal-bell-sync-1"
        let inFlightGate = TestAsyncGate()
        let driver = MockSseHubDriver()
        let sseStream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: principal, epoch: 1))

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.enqueue(method: .get, path: "/api/v1/me/notifications/unread-count", handlers: [
                { _ in
                    await inFlightGate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(
                        statusCode: 200,
                        data: Data(#"{"count":1}"#.utf8),
                        headers: ["Thi360-Principal": principal]
                    )
                },
                { _ in
                    ContractFakeTransport.jsonResponse(
                        statusCode: 200,
                        data: Data(#"{"count":4}"#.utf8),
                        headers: ["Thi360-Principal": principal]
                    )
                }
            ])
            transport.registerEmpty(
                method: .post,
                path: "/api/v1/me/notifications/read-all",
                statusCode: 204,
                headers: ["Thi360-Principal": principal]
            )
        }
        sessionStore.apiClient.principalStore.bind(principal)

        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock(), realtimeHub: hub)
        bell.start(isSceneActive: true)
        defer { bell.stop() }

        await inFlightGate.waitUntilEntered()
        let opened = await waitUntilCondition { driver.openCalls.count == 1 }
        XCTAssertTrue(opened)
        sseStream.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        // While GET #1 is in flight, both foreground push AND SSE learner.bell arrive -> coalesce to ONE follow-up GET!
        sseStream.send(SseFrame(event: "learner.bell"))
        let pushRefreshTask = Task {
            await bell.refreshUnreadCountNow()
        }

        await inFlightGate.release()
        await pushRefreshTask.value
        let updated = await waitUntilCondition { await MainActor.run { bell.unreadCount == 4 } }
        XCTAssertTrue(updated)
        XCTAssertEqual(
            transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"),
            2,
            "Foreground push and SSE signal during an in-flight GET must coalesce into exactly one follow-up GET"
        )

        let listVM = NotificationsViewModel(repository: repo, bellModel: bell)
        await listVM.markAllRead()
        let readAllReq = try XCTUnwrap(
            transport.recordedRequests.first { $0.method == .post && $0.path.hasPrefix("/api/v1/me/notifications/read-all") }
        )
        XCTAssertTrue(readAllReq.path.contains("supports=ANNOUNCEMENT"), "Read-all must send supports=ANNOUNCEMENT: \(readAllReq.path)")
        XCTAssertTrue(readAllReq.path.contains("expectedPrincipal=\(principal)"), "Read-all must send expectedPrincipal: \(readAllReq.path)")
    }

    func testStopAndBackgroundCancelInFlightAndQueuedFollowUpGet() async throws {
        let principal = "principal-bell-stop-1"

        for mode in ["stop", "background"] {
            let inFlightGate = TestAsyncGate()
            let driver = MockSseHubDriver()
            let sseStream = driver.enqueueOpen()
            let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
            await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: principal, epoch: 1))

            let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
                initialTokens: AccountTestFactory.sampleTokens()
            ) { transport in
                transport.enqueue(method: .get, path: "/api/v1/me/notifications/unread-count", handlers: [
                    { _ in
                        await inFlightGate.enterAndWait()
                        return ContractFakeTransport.jsonResponse(
                            statusCode: 200,
                            data: Data(#"{"count":2}"#.utf8),
                            headers: ["Thi360-Principal": principal]
                        )
                    },
                    { _ in
                        ContractFakeTransport.jsonResponse(
                            statusCode: 200,
                            data: Data(#"{"count":9}"#.utf8),
                            headers: ["Thi360-Principal": principal]
                        )
                    }
                ])
            }
            sessionStore.apiClient.principalStore.bind(principal)

            let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
            let bell = NotificationBellModel(repository: repo, clock: FakePollClock(), realtimeHub: hub)
            bell.start(isSceneActive: true)
            defer { bell.stop() }

            await inFlightGate.waitUntilEntered()
            _ = await waitUntilCondition { driver.openCalls.count == 1 }
            sseStream.send(SseFrame(event: "ready"))
            _ = await waitUntilCondition { await hub.health().isHealthy }

            // Queue both an SSE signal and a foreground push refresh while GET #1 is still in flight.
            sseStream.send(SseFrame(event: "learner.bell"))
            let queuedPushTask = Task {
                await bell.refreshUnreadCountNow()
            }
            for _ in 0..<10 { await Task.yield() }

            if mode == "stop" {
                bell.stop()
            } else {
                bell.setSceneActive(false)
            }

            await inFlightGate.release()
            await queuedPushTask.value
            for _ in 0..<25 { await Task.yield() }

            XCTAssertEqual(
                transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"),
                1,
                "NotificationBellModel.\(mode) must cancel queued follow-up GET in syncGate"
            )
        }
    }
}
