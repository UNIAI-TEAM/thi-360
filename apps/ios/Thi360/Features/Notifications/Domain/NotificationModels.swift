import Foundation
import OpenAPIRuntime

enum StudentNotificationKind: String, Codable, Equatable, Hashable, Sendable, CaseIterable {
    case essayGraded = "ESSAY_GRADED"
    case essayRegraded = "ESSAY_REGRADED"
    case appealApproved = "APPEAL_APPROVED"
    case appealRejected = "APPEAL_REJECTED"
    case announcement = "ANNOUNCEMENT"
    case unknown = "UNKNOWN"
}

struct AnnouncementLink: Codable, Equatable, Hashable, Sendable {
    enum ProductType: String, Codable, Equatable, Hashable, Sendable {
        case exam = "EXAM"
        case bundle = "BUNDLE"
    }

    let type: ProductType
    let code: String

    init(type: ProductType, code: String) {
        self.type = type
        self.code = code
    }

    init?(dto: Components.Schemas.AnnouncementNotificationLink?) {
        guard let dto,
              let parsedType = ProductType(rawValue: dto._type.rawValue)
        else {
            return nil
        }
        let trimmed = dto.code.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        self.type = parsedType
        self.code = trimmed
    }

    func webURL(baseURL: URL) -> URL? {
        let trimmed = code.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              let encoded = trimmed.addingPercentEncoding(withAllowedCharacters: Self.pathSegmentAllowed),
              var components = URLComponents(url: baseURL, resolvingAgainstBaseURL: true)
        else {
            return nil
        }
        let existing = components.percentEncodedPath
        let normalizedBase = existing.hasSuffix("/") ? String(existing.dropLast()) : existing
        components.percentEncodedPath = "\(normalizedBase)/exams/\(encoded)"
        components.query = nil
        components.fragment = nil
        return components.url
    }

    private static let pathSegmentAllowed: CharacterSet = {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~")
        return allowed
    }()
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

struct SystemNotificationData: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let kind: StudentNotificationKind
    let attemptId: String
    let payload: StudentNotificationPayload
    let createdAt: Date
    let readAt: Date?

    var isUnread: Bool {
        readAt == nil
    }

    func markedRead(at date: Date) -> SystemNotificationData {
        SystemNotificationData(
            id: id,
            kind: kind,
            attemptId: attemptId,
            payload: payload,
            createdAt: createdAt,
            readAt: readAt ?? date
        )
    }
}

struct AnnouncementNotificationData: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let title: String
    let body: String
    let link: AnnouncementLink?
    let createdAt: Date
    let readAt: Date?

    var isUnread: Bool {
        readAt == nil
    }

    func markedRead(at date: Date) -> AnnouncementNotificationData {
        AnnouncementNotificationData(
            id: id,
            title: title,
            body: body,
            link: link,
            createdAt: createdAt,
            readAt: readAt ?? date
        )
    }
}

struct UnknownNotificationData: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let rawKind: String
    let createdAt: Date
    let readAt: Date?

    func markedRead(at date: Date) -> UnknownNotificationData {
        UnknownNotificationData(
            id: id,
            rawKind: rawKind,
            createdAt: createdAt,
            readAt: readAt ?? date
        )
    }
}

enum StudentNotification: Identifiable, Equatable, Hashable, Sendable {
    case system(SystemNotificationData)
    case announcement(AnnouncementNotificationData)
    case unknown(UnknownNotificationData)

    var id: String {
        switch self {
        case let .system(data): data.id
        case let .announcement(data): data.id
        case let .unknown(data): data.id
        }
    }

    var kind: StudentNotificationKind {
        switch self {
        case let .system(data): data.kind
        case .announcement: .announcement
        case .unknown: .unknown
        }
    }

    var attemptId: String? {
        switch self {
        case let .system(data): data.attemptId
        case .announcement, .unknown: nil
        }
    }

    var payload: StudentNotificationPayload {
        switch self {
        case let .system(data): data.payload
        case .announcement, .unknown: StudentNotificationPayload()
        }
    }

    var announcementData: AnnouncementNotificationData? {
        switch self {
        case .system, .unknown: nil
        case let .announcement(data): data
        }
    }

    var createdAt: Date {
        switch self {
        case let .system(data): data.createdAt
        case let .announcement(data): data.createdAt
        case let .unknown(data): data.createdAt
        }
    }

    var readAt: Date? {
        switch self {
        case let .system(data): data.readAt
        case let .announcement(data): data.readAt
        case let .unknown(data): data.readAt
        }
    }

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
        self = .system(
            SystemNotificationData(
                id: id,
                kind: kind,
                attemptId: attemptId,
                payload: payload,
                createdAt: createdAt,
                readAt: readAt
            )
        )
    }

    func markedRead(at date: Date) -> StudentNotification {
        switch self {
        case let .system(data):
            .system(data.markedRead(at: date))
        case let .announcement(data):
            .announcement(data.markedRead(at: date))
        case let .unknown(data):
            .unknown(data.markedRead(at: date))
        }
    }
}

typealias StudentNotificationItem = StudentNotification

extension StudentNotification: Decodable {
    private enum DiscriminatorKey: String, CodingKey {
        case id
        case kind
        case createdAt
        case readAt
    }

    init(from decoder: any Decoder) throws {
        let container = try decoder.container(keyedBy: DiscriminatorKey.self)
        let rawKind = try container.decode(String.self, forKey: .kind)
        guard let kind = StudentNotificationKind(rawValue: rawKind), kind != .unknown else {
            let id = (try? container.decodeIfPresent(String.self, forKey: .id)) ?? UUID().uuidString
            let createdAt = (try? container.decodeIfPresent(Date.self, forKey: .createdAt)) ?? Date()
            let readAt = try? container.decodeIfPresent(Date.self, forKey: .readAt)
            self = .unknown(
                UnknownNotificationData(
                    id: id,
                    rawKind: rawKind,
                    createdAt: createdAt,
                    readAt: readAt
                )
            )
            return
        }
        switch kind {
        case .announcement:
            let dto = try Components.Schemas.AnnouncementNotificationView(from: decoder)
            guard let id = dto.value2.id,
                  let title = dto.value2.title,
                  let body = dto.value2.body,
                  let createdAt = dto.value2.createdAt
            else {
                throw DecodingError.dataCorruptedError(
                    forKey: .kind,
                    in: container,
                    debugDescription: "Missing required AnnouncementNotificationView fields"
                )
            }
            self = .announcement(
                AnnouncementNotificationData(
                    id: id,
                    title: title,
                    body: body,
                    link: AnnouncementLink(dto: dto.value2.link),
                    createdAt: createdAt,
                    readAt: dto.value2.readAt
                )
            )
        case .essayGraded, .essayRegraded, .appealApproved, .appealRejected:
            let dto = try Components.Schemas.SystemNotificationView(from: decoder)
            guard let id = dto.value2.id,
                  let attemptId = dto.value2.attemptId,
                  let createdAt = dto.value2.createdAt
            else {
                throw DecodingError.dataCorruptedError(
                    forKey: .kind,
                    in: container,
                    debugDescription: "Missing required SystemNotificationView fields"
                )
            }
            self = .system(
                SystemNotificationData(
                    id: id,
                    kind: kind,
                    attemptId: attemptId,
                    payload: StudentNotificationPayload(container: dto.value2.payload?.additionalProperties),
                    createdAt: createdAt,
                    readAt: dto.value2.readAt
                )
            )
        case .unknown:
            let id = (try? container.decodeIfPresent(String.self, forKey: .id)) ?? UUID().uuidString
            let createdAt = (try? container.decodeIfPresent(Date.self, forKey: .createdAt)) ?? Date()
            let readAt = try? container.decodeIfPresent(Date.self, forKey: .readAt)
            self = .unknown(
                UnknownNotificationData(
                    id: id,
                    rawKind: rawKind,
                    createdAt: createdAt,
                    readAt: readAt
                )
            )
        }
    }
}

struct NotificationPage: Equatable, Sendable, Decodable {
    let items: [StudentNotification]
    let page: Int
    let size: Int
    let totalItems: Int
    let totalPages: Int

    var hasMorePages: Bool {
        page + 1 < totalPages
    }

    init(items: [StudentNotification], page: Int, size: Int, totalItems: Int, totalPages: Int) {
        self.items = items
        self.page = page
        self.size = size
        self.totalItems = totalItems
        self.totalPages = totalPages
    }

    static func decode(from data: Data) throws -> NotificationPage {
        try MobileAPIClient.makeJSONDecoder().decode(NotificationPage.self, from: data)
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

    static func title(for item: StudentNotification, locale: AppLocale) -> String {
        switch item {
        case let .announcement(data):
            return data.title
        case .unknown:
            return UnknownDataStrings.updateToView(locale: locale)
        case let .system(data):
            switch data.kind {
            case .essayGraded:
                return NotificationsStrings.text("notifications.kind.essayGraded.title", locale: locale)
            case .essayRegraded:
                let key = data.payload.isAppeal
                    ? "notifications.kind.appealRegraded.title"
                    : "notifications.kind.essayRegraded.title"
                return NotificationsStrings.text(key, locale: locale)
            case .appealApproved:
                return NotificationsStrings.text("notifications.kind.appealApproved.title", locale: locale)
            case .appealRejected:
                return NotificationsStrings.text("notifications.kind.appealRejected.title", locale: locale)
            case .announcement, .unknown:
                return ""
            }
        }
    }

    static func body(for item: StudentNotification, locale: AppLocale) -> String {
        switch item {
        case let .announcement(data):
            return data.body
        case .unknown:
            return UnknownDataStrings.notificationBody(locale: locale)
        case let .system(data):
            let examName = data.payload.examName ?? ""
            var parts: [String] = []
            if !examName.isEmpty {
                parts.append(examName)
            }

            switch data.kind {
            case .essayGraded:
                if let score = data.payload.score {
                    let scoreStr = ResultFormat.formatScore(score, locale: locale)
                    if let scaleMax = data.payload.scaleMax {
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
                if let before = data.payload.before, let after = data.payload.after {
                    let beforeStr = ResultFormat.formatScore(before, locale: locale)
                    let afterStr = ResultFormat.formatScore(after, locale: locale)
                    if let scaleMax = data.payload.scaleMax {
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
                if !data.payload.itemNumbers.isEmpty {
                    let joined = data.payload.itemNumbers.map(String.init).joined(separator: ", ")
                    parts.append(
                        NotificationsStrings.text(
                            "notifications.kind.appealApproved.items",
                            locale: locale,
                            replacements: ["items": joined]
                        )
                    )
                }
            case .appealRejected:
                if let reason = data.payload.rejectReason, !reason.isEmpty {
                    parts.append(reason)
                }
            case .announcement, .unknown:
                break
            }

            return parts.joined(separator: " · ")
        }
    }

    static func symbolName(for kind: StudentNotificationKind) -> String {
        switch kind {
        case .essayGraded: "checkmark.seal.fill"
        case .essayRegraded: "arrow.triangle.2.circlepath"
        case .appealApproved: "hand.thumbsup.fill"
        case .appealRejected: "xmark.circle.fill"
        case .announcement: "megaphone.fill"
        case .unknown: "bell.fill"
        }
    }
}
