import Foundation
import UserNotifications

final class Thi360NotificationCenterDelegate: NSObject, UNUserNotificationCenterDelegate, @unchecked Sendable {
    private let lock = NSLock()
    private var _onForegroundNotification: (@Sendable () -> Void)?
    private var _onNotificationTap: (@Sendable (PendingNotificationTap) -> Void)?

    init(
        onForegroundNotification: (@Sendable () -> Void)? = nil,
        onNotificationTap: (@Sendable (PendingNotificationTap) -> Void)? = nil
    ) {
        self._onForegroundNotification = onForegroundNotification
        self._onNotificationTap = onNotificationTap
        super.init()
    }

    func setHandlers(
        onForegroundNotification: @escaping @Sendable () -> Void,
        onNotificationTap: @escaping @Sendable (PendingNotificationTap) -> Void
    ) {
        lock.lock()
        self._onForegroundNotification = onForegroundNotification
        self._onNotificationTap = onNotificationTap
        lock.unlock()
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        let options = handleWillPresent(userInfo: notification.request.content.userInfo)
        completionHandler(options)
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        handleDidReceive(userInfo: response.notification.request.content.userInfo)
        completionHandler()
    }

    @discardableResult
    func handleWillPresent(userInfo: [AnyHashable: Any]) -> UNNotificationPresentationOptions {
        _ = userInfo
        let callback: (@Sendable () -> Void)? = {
            lock.lock()
            defer { lock.unlock() }
            return _onForegroundNotification
        }()
        callback?()
        return [.banner, .list, .sound]
    }

    func handleDidReceive(userInfo: [AnyHashable: Any]) {
        guard let tap = PendingNotificationTap(userInfo: userInfo) else {
            return
        }
        let callback: (@Sendable (PendingNotificationTap) -> Void)? = {
            lock.lock()
            defer { lock.unlock() }
            return _onNotificationTap
        }()
        callback?(tap)
    }
}
