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
