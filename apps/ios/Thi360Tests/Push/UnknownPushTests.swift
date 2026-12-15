import Foundation
import UserNotifications
import XCTest
@testable import Thi360

@MainActor
final class UnknownPushTests: XCTestCase {
    func testPendingNotificationTapPreservesIdFallsBackForUnknownPayloadAndRejectsEmpty() {
        let withId = PendingNotificationTap(userInfo: [
            "notificationId": "notif-future-1",
            "kind": "FUTURE_PUSH_TYPE",
            "extra": ["nested": true]
        ])
        XCTAssertEqual(withId?.notificationId, "notif-future-1")

        let withoutId = PendingNotificationTap(userInfo: [
            "kind": "FUTURE_PUSH_TYPE",
            "futureTarget": "foo/bar"
        ])
        XCTAssertNotNil(withoutId, "Unknown non-empty push payload without notificationId must create fallback tap")
        XCTAssertNil(withoutId?.notificationId)

        let empty = PendingNotificationTap(userInfo: [:])
        XCTAssertNil(empty)
    }

    func testTapWithUnknownNotificationKindMarksReadAndOpensNotificationsList() async throws {
        let unknownId = "00000000-0000-4000-8000-000000000077"
        let unknownNotificationJSON = Data(
            """
            {
              "id": "\(unknownId)",
              "kind": "FUTURE_NOTIFICATION_KIND",
              "createdAt": "2026-12-15T10:00:00Z",
              "readAt": null,
              "futureField": { "nested": 123 }
            }
            """.utf8
        )

        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(
                method: .get,
                path: "/api/v1/me/notifications/\(unknownId)",
                statusCode: 200,
                data: unknownNotificationJSON
            )
            transport.registerEmpty(
                method: .post,
                path: "/api/v1/me/notifications/\(unknownId)/read",
                statusCode: 204
            )
        }

        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())
        bell.applyUnreadCount(3)

        var openedResults: [String] = []
        var openedAnnouncements: [AnnouncementNotificationData] = []
        var openedUnavailableCount = 0

        let coordinator = PushNotificationTapCoordinator(
            repositoryProvider: { repo },
            bellModelProvider: { bell },
            onOpenAttemptResult: { openedResults.append($0) },
            onOpenAnnouncementDetail: { openedAnnouncements.append($0) },
            onOpenUnavailableNotificationsList: { openedUnavailableCount += 1 }
        )
        coordinator.notifySessionChanged(state: .active, sessionId: "session-v5")

        let tap = try XCTUnwrap(PendingNotificationTap(userInfo: [
            "notificationId": unknownId,
            "kind": "FUTURE_NOTIFICATION_KIND"
        ]))
        let task = coordinator.resolveTap(tap)
        await task?.value

        XCTAssertEqual(openedUnavailableCount, 1)
        XCTAssertTrue(openedResults.isEmpty)
        XCTAssertTrue(openedAnnouncements.isEmpty)
        XCTAssertNil(coordinator.loadFailure)
        XCTAssertEqual(
            transport.callCount(method: .post, path: "/api/v1/me/notifications/\(unknownId)/read"),
            1,
            "Unknown notification tap should still mark notification read"
        )
    }

    func testTapWithUnknownPayloadWithoutIdOpensNotificationsListDirectly() async throws {
        let (sessionStore, _, _, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        )
        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: FakePollClock())

        var openedResults: [String] = []
        var openedUnavailableCount = 0

        let coordinator = PushNotificationTapCoordinator(
            repositoryProvider: { repo },
            bellModelProvider: { bell },
            onOpenAttemptResult: { openedResults.append($0) },
            onOpenAnnouncementDetail: { _ in },
            onOpenUnavailableNotificationsList: { openedUnavailableCount += 1 }
        )
        coordinator.notifySessionChanged(state: .active, sessionId: "session-v5")

        let tap = try XCTUnwrap(PendingNotificationTap(userInfo: ["kind": "FUTURE_PUSH_TYPE"]))
        XCTAssertNil(tap.notificationId)
        _ = coordinator.resolveTap(tap)

        XCTAssertEqual(openedUnavailableCount, 1)
        XCTAssertTrue(openedResults.isEmpty)
        XCTAssertNil(coordinator.loadFailure)
    }

    func testForegroundPushWithUnknownKeysDoesNotCrashAndNotifiesCallback() async {
        var foregroundCalls = 0
        let delegate = Thi360NotificationCenterDelegate(
            onForegroundNotification: {
                foregroundCalls += 1
            },
            onNotificationTap: { _ in }
        )

        let notification = TestNotificationResponseFactory.makeNotification(userInfo: [
            "kind": "FUTURE_PUSH_TYPE",
            "extra": ["a": 1, "b": "two"]
        ])
        let options: UNNotificationPresentationOptions = await withCheckedContinuation { continuation in
            delegate.userNotificationCenter(
                UNUserNotificationCenter.current(),
                willPresent: notification,
                withCompletionHandler: { resolved in
                    continuation.resume(returning: resolved)
                }
            )
        }
        XCTAssertEqual(options, [.banner, .list, .sound])
        XCTAssertEqual(foregroundCalls, 1)
    }
}
