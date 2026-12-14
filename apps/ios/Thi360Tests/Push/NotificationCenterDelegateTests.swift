import Foundation
import UserNotifications
import XCTest
@testable import Thi360

@MainActor
final class NotificationCenterDelegateTests: XCTestCase {
    func testWillPresentReturnsBannerListSoundAndRefreshesUnreadCountImmediatelyWithoutChanging60sPollInterval() async throws {
        let clock = FakePollClock()
        let (sessionStore, _, transport, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.enqueue(method: .get, path: "/api/v1/me/notifications/unread-count", handlers: [
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: Data(#"{"count":1}"#.utf8)) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: Data(#"{"count":2}"#.utf8)) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: Data(#"{"count":3}"#.utf8)) }
            ])
        }

        XCTAssertEqual(NotificationBellModel.pollInterval, .seconds(60))

        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bell = NotificationBellModel(repository: repo, clock: clock)
        bell.start(isSceneActive: true)
        await clock.waitForWaiter()
        XCTAssertEqual(bell.unreadCount, 1)
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"), 1)

        var foregroundRefreshCalls = 0
        let delegate = Thi360NotificationCenterDelegate(
            onForegroundNotification: {
                Task { @MainActor in
                    foregroundRefreshCalls += 1
                    await bell.refreshUnreadCountNow()
                }
            },
            onNotificationTap: { _ in }
        )

        let notification = TestNotificationResponseFactory.makeNotification(userInfo: [
            "notificationId": "00000000-0000-4000-8000-000000000001",
            "kind": "ANNOUNCEMENT"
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

        let deadline = Date().addingTimeInterval(2.0)
        while bell.unreadCount != 2 && Date() < deadline {
            try await Task.sleep(for: .milliseconds(15))
        }
        XCTAssertEqual(foregroundRefreshCalls, 1)
        XCTAssertEqual(bell.unreadCount, 2, "Foreground push must refresh unread count immediately")

        await clock.advance(by: .seconds(60))
        await clock.waitForWaiter()
        XCTAssertEqual(bell.unreadCount, 3)
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"), 3)

        bell.stop()
    }
}
