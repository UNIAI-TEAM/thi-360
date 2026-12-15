import Foundation

struct PendingNotificationTap: Equatable, Hashable, Sendable {
    let notificationId: String?

    init?(notificationId raw: String?) {
        guard let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
              !trimmed.isEmpty
        else {
            return nil
        }
        self.notificationId = trimmed
    }

    init(openNotificationsListFallback: Bool) {
        _ = openNotificationsListFallback
        self.notificationId = nil
    }

    init?(userInfo: [AnyHashable: Any]) {
        if let raw = userInfo["notificationId"] as? String,
           let tap = PendingNotificationTap(notificationId: raw)
        {
            self = tap
            return
        }
        guard !userInfo.isEmpty else {
            return nil
        }
        self.notificationId = nil
    }
}
