import Foundation

struct UpdateReminderSnooze: Equatable, Codable, Sendable {
    let recommendedBuild: Int64
    let snoozedAtMillis: Int64
}

@MainActor
protocol AppUpdateSnoozeStoring {
    func read() -> UpdateReminderSnooze?
    func save(_ snooze: UpdateReminderSnooze)
}

@MainActor
final class AppPreferencesUpdateSnoozeStore: AppUpdateSnoozeStoring {
    private let preferences: AppPreferences

    init(preferences: AppPreferences) {
        self.preferences = preferences
    }

    func read() -> UpdateReminderSnooze? {
        preferences.updateReminderSnooze
    }

    func save(_ snooze: UpdateReminderSnooze) {
        preferences.updateReminderSnooze = snooze
    }
}
