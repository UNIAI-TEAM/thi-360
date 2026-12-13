import Foundation
import OpenAPIRuntime

enum StudentNotificationKind: String, Codable, Equatable, Hashable, Sendable, CaseIterable {
    case essayGraded = "ESSAY_GRADED"
    case essayRegraded = "ESSAY_REGRADED"
    case appealApproved = "APPEAL_APPROVED"
    case appealRejected = "APPEAL_REJECTED"

    init(contractKind: Components.Schemas.StudentNotificationView.kindPayload) {
        switch contractKind {
        case .ESSAY_GRADED:
            self = .essayGraded
        case .ESSAY_REGRADED:
            self = .essayRegraded
        case .APPEAL_APPROVED:
            self = .appealApproved
        case .APPEAL_REJECTED:
            self = .appealRejected
        }
    }
}

struct StudentNotificationPayload: Equatable, Hashable, Sendable {
    let examName: String?
    let score: Double?
    let scaleMax: Double?
    let before: Double?
    let after: Double?
    let isAppeal: Bool
    let itemNumbers: [Int]
    let rejectReason: String?

    init(
        examName: String? = nil,
        score: Double? = nil,
        scaleMax: Double? = nil,
        before: Double? = nil,
        after: Double? = nil,
        isAppeal: Bool = false,
        itemNumbers: [Int] = [],
        rejectReason: String? = nil
    ) {
        self.examName = examName
        self.score = score
        self.scaleMax = scaleMax
        self.before = before
        self.after = after
        self.isAppeal = isAppeal
        self.itemNumbers = itemNumbers
        self.rejectReason = rejectReason
    }

    init(container: OpenAPIObjectContainer?) {
        let dict = container?.value ?? [:]
        self.examName = Self.parseString(dict["examName"])
        self.score = Self.parseDouble(dict["score"])
        self.scaleMax = Self.parseDouble(dict["scaleMax"])
        self.before = Self.parseDouble(dict["before"])
        self.after = Self.parseDouble(dict["after"])
        self.isAppeal = (dict["isAppeal"] as? Bool) == true
        self.itemNumbers = Self.parseIntArray(dict["itemNumbers"])
        self.rejectReason = Self.parseString(dict["rejectReason"])
    }

    private static func parseString(_ raw: (any Sendable)??) -> String? {
        guard let raw, let text = raw as? String else { return nil }
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }

    private static func parseDouble(_ raw: (any Sendable)??) -> Double? {
        guard let raw, let value = raw else { return nil }
        if let d = value as? Double { return d }
        if let i = value as? Int { return Double(i) }
        if let i64 = value as? Int64 { return Double(i64) }
        if let i32 = value as? Int32 { return Double(i32) }
        if let num = value as? NSNumber { return num.doubleValue }
        if let s = value as? String { return Double(s) }
        return nil
    }

    private static func parseIntArray(_ raw: (any Sendable)??) -> [Int] {
        guard let raw, let array = raw as? [Any] else { return [] }
        return array.compactMap { item in
            if let i = item as? Int { return i }
            if let i64 = item as? Int64 { return Int(i64) }
            if let i32 = item as? Int32 { return Int(i32) }
            if let d = item as? Double { return Int(d) }
            if let num = item as? NSNumber { return num.intValue }
            if let s = item as? String { return Int(s) }
            return nil
        }
    }
}

struct StudentNotificationItem: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let kind: StudentNotificationKind
    let attemptId: String
    let payload: StudentNotificationPayload
    let createdAt: Date
    let readAt: Date?

    var isUnread: Bool {
        readAt == nil
    }

    init(
        id: String,
        kind: StudentNotificationKind,
        attemptId: String,
        payload: StudentNotificationPayload,
        createdAt: Date,
        readAt: Date?
    ) {
        self.id = id
        self.kind = kind
        self.attemptId = attemptId
        self.payload = payload
        self.createdAt = createdAt
        self.readAt = readAt
    }

    init(dto: Components.Schemas.StudentNotificationView) {
        self.id = dto.id
        self.kind = StudentNotificationKind(contractKind: dto.kind)
        self.attemptId = dto.attemptId
        self.payload = StudentNotificationPayload(container: dto.payload?.additionalProperties)
        self.createdAt = dto.createdAt
        self.readAt = dto.readAt
    }

    func markedRead(at date: Date) -> StudentNotificationItem {
        StudentNotificationItem(
            id: id,
            kind: kind,
            attemptId: attemptId,
            payload: payload,
            createdAt: createdAt,
            readAt: readAt ?? date
        )
    }
}

struct NotificationPage: Equatable, Sendable {
    let items: [StudentNotificationItem]
    let page: Int
    let size: Int
    let totalItems: Int
    let totalPages: Int

    var hasMorePages: Bool {
        page + 1 < totalPages
    }

    init(items: [StudentNotificationItem], page: Int, size: Int, totalItems: Int, totalPages: Int) {
        self.items = items
        self.page = page
        self.size = size
        self.totalItems = totalItems
        self.totalPages = totalPages
    }

    init(dto: Components.Schemas.PageResponseStudentNotificationView) {
        self.items = dto.items.map(StudentNotificationItem.init(dto:))
        self.page = Int(dto.page)
        self.size = Int(dto.size)
        self.totalItems = Int(dto.totalItems)
        self.totalPages = Int(dto.totalPages)
    }
}

enum NotificationFormat {
    static func badgeText(unreadCount: Int) -> String? {
        guard unreadCount > 0 else { return nil }
        if unreadCount > 99 {
            return "99+"
        }
        return String(unreadCount)
    }

    static func title(for item: StudentNotificationItem, locale: AppLocale) -> String {
        switch item.kind {
        case .essayGraded:
            return NotificationsStrings.text("notifications.kind.essayGraded.title", locale: locale)
        case .essayRegraded:
            let key = item.payload.isAppeal
                ? "notifications.kind.appealRegraded.title"
                : "notifications.kind.essayRegraded.title"
            return NotificationsStrings.text(key, locale: locale)
        case .appealApproved:
            return NotificationsStrings.text("notifications.kind.appealApproved.title", locale: locale)
        case .appealRejected:
            return NotificationsStrings.text("notifications.kind.appealRejected.title", locale: locale)
        }
    }

    static func body(for item: StudentNotificationItem, locale: AppLocale) -> String {
        let examName = item.payload.examName ?? ""
        var parts: [String] = []
        if !examName.isEmpty {
            parts.append(examName)
        }

        switch item.kind {
        case .essayGraded:
            if let score = item.payload.score {
                let scoreStr = ResultFormat.formatScore(score, locale: locale)
                if let scaleMax = item.payload.scaleMax {
                    let maxStr = ResultFormat.formatScore(scaleMax, locale: locale)
                    parts.append(
                        NotificationsStrings.text(
                            "notifications.kind.essayGraded.scoreWithMax",
                            locale: locale,
                            replacements: ["score": scoreStr, "max": maxStr]
                        )
                    )
                } else {
                    parts.append(
                        NotificationsStrings.text(
                            "notifications.kind.essayGraded.scoreOnly",
                            locale: locale,
                            replacements: ["score": scoreStr]
                        )
                    )
                }
            }
        case .essayRegraded:
            if let before = item.payload.before, let after = item.payload.after {
                let beforeStr = ResultFormat.formatScore(before, locale: locale)
                let afterStr = ResultFormat.formatScore(after, locale: locale)
                if let scaleMax = item.payload.scaleMax {
                    let maxStr = ResultFormat.formatScore(scaleMax, locale: locale)
                    parts.append(
                        NotificationsStrings.text(
                            "notifications.kind.essayRegraded.changeWithMax",
                            locale: locale,
                            replacements: ["before": beforeStr, "after": afterStr, "max": maxStr]
                        )
                    )
                } else {
                    parts.append(
                        NotificationsStrings.text(
                            "notifications.kind.essayRegraded.changeOnly",
                            locale: locale,
                            replacements: ["before": beforeStr, "after": afterStr]
                        )
                    )
                }
            }
        case .appealApproved:
            if !item.payload.itemNumbers.isEmpty {
                let joined = item.payload.itemNumbers.map(String.init).joined(separator: ", ")
                parts.append(
                    NotificationsStrings.text(
                        "notifications.kind.appealApproved.items",
                        locale: locale,
                        replacements: ["items": joined]
                    )
                )
            }
        case .appealRejected:
            if let reason = item.payload.rejectReason, !reason.isEmpty {
                parts.append(reason)
            }
        }

        return parts.joined(separator: " · ")
    }

    static func symbolName(for kind: StudentNotificationKind) -> String {
        switch kind {
        case .essayGraded: "checkmark.seal.fill"
        case .essayRegraded: "arrow.triangle.2.circlepath"
        case .appealApproved: "hand.thumbsup.fill"
        case .appealRejected: "xmark.circle.fill"
        }
    }
}
