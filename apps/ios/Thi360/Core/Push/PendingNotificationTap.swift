import Foundation

struct PendingNotificationTap: Equatable, Hashable, Sendable {
    let notificationId: String

    init?(notificationId raw: String?) {
        guard let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
              !trimmed.isEmpty
        else {
            return nil
        }
        self.notificationId = trimmed
    }

    init?(userInfo: [AnyHashable: Any]) {
        guard let raw = userInfo["notificationId"] as? String else {
            return nil
        }
        self.init(notificationId: raw)
    }
}
