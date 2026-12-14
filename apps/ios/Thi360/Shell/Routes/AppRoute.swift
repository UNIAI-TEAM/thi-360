import Foundation
import Observation

enum AppRoute: Hashable, Sendable {
    case orders
    case order(orderCode: String)
    case myExams
    case notifications
    case announcementDetail(AnnouncementNotificationData)
    case history(resetFilters: Bool = false)
    case analysis(AnalysisRouteTarget = AnalysisRouteTarget())
    case prepare(entitlementId: String)
    case attempt(attemptId: String)
    case result(attemptId: String)
    case review(attemptId: String)
    case reviewItem(attemptId: String, itemId: String)
    case profile
    case support(SupportScreen)
    case profileVerifyEmail
    case deleteAccount
    case legal(LegalId)

    var nameKey: String {
        switch self {
        case .orders: "shell.route.name.orders"
        case .order: "shell.route.name.order"
        case .myExams: "shell.route.name.myExams"
        case .notifications: "notifications.title"
        case .announcementDetail: "notifications.announcement.detailTitle"
        case .history: "shell.route.name.history"
        case .analysis: "shell.route.name.analysis"
        case .prepare: "shell.route.name.prepare"
        case .attempt: "shell.route.name.attempt"
        case .result: "shell.route.name.result"
        case .review, .reviewItem: "shell.route.name.review"
        case .profile: "shell.route.name.profile"
        case .support: "shell.route.name.support"
        case .profileVerifyEmail: "shell.route.name.profileVerifyEmail"
        case .deleteAccount: "shell.route.name.deleteAccount"
        case .legal: "shell.route.name.legal"
        }
    }

    var logicalName: String {
        switch self {
        case .orders: "orders"
        case .order: "order"
        case .myExams: "my-exams"
        case .notifications: "notifications"
        case .announcementDetail: "notifications/detail"
        case .history: "history"
        case .analysis: "analysis"
        case .prepare: "prepare"
        case .attempt: "attempt"
        case .result: "result"
        case .review: "review"
        case .reviewItem: "review-item"
        case .profile: "profile"
        case let .support(screen): screen.logicalName
        case .profileVerifyEmail: "profile/verify-email"
        case .deleteAccount: "account/delete"
        case .legal: "legal"
        }
    }

    var parameterSummary: [(key: String, value: String)] {
        switch self {
        case .support: return []
        case .orders, .myExams, .notifications, .profile, .profileVerifyEmail, .deleteAccount:
            return []
        case let .announcementDetail(announcement):
            return [("id", announcement.id)]
        case let .order(orderCode):
            return [("orderCode", orderCode)]
        case let .history(resetFilters):
            return [("resetFilters", resetFilters ? "true" : "false")]
        case let .analysis(target):
            var items: [(key: String, value: String)] = []
            if let kindCode = target.kindCode { items.append(("kind", kindCode)) }
            if let subjectCode = target.subjectCode { items.append(("subject", subjectCode)) }
            if let subjectItemId = target.subjectItemId { items.append(("subjectItemId", subjectItemId)) }
            if let range = target.range { items.append(("range", range.rawValue)) }
            return items
        case let .prepare(entitlementId):
            return [("entitlementId", entitlementId)]
        case let .attempt(attemptId), let .result(attemptId), let .review(attemptId):
            return [("attemptId", attemptId)]
        case let .reviewItem(attemptId, itemId):
            return [("attemptId", attemptId), ("itemId", itemId)]
        case let .legal(id):
            return [("id", id.rawValue)]
        }
    }

    var accessibilityIdentifier: String {
        "route.\(logicalName.replacingOccurrences(of: "/", with: "."))"
    }

    var isAttemptFlowRoute: Bool {
        switch self {
        case .attempt, .prepare:
            true
        default:
            false
        }
    }

    static func decode(path rawPath: String) -> AppRoute? {
        let trimmed = rawPath.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }

        let normalized = trimmed.hasPrefix("/") ? trimmed : "/\(trimmed)"
        guard let components = URLComponents(string: "https://route.local\(normalized)") else {
            return nil
        }
        let segments = components.path
            .split(separator: "/", omittingEmptySubsequences: false)
            .dropFirst()
            .map(String.init)
        guard !segments.isEmpty else { return nil }

        let queryMap: [String: String] = (components.queryItems ?? []).reduce(into: [:]) { acc, item in
            if let value = item.value {
                acc[item.name] = value
            }
        }

        switch (segments.count, segments.first, segments.count > 1 ? segments[1] : nil) {
        case (2, "account", "support"): return .support(.list)
        case (3, "account", "support"):
            if segments[2] == "new" { return .support(.compose(nil, nil)) }
            return UUID(uuidString: segments[2]).map { .support(.detail($0)) }
        case (1, "orders", _):
            return .orders
        case (2, "order", let orderCode?) where !orderCode.isEmpty:
            return .order(orderCode: orderCode)
        case (1, "my-exams", _):
            return .myExams
        case (1, "notifications", _):
            return .notifications
        case (1, "history", _):
            if let raw = queryMap["resetFilters"] {
                switch raw.lowercased() {
                case "true": return .history(resetFilters: true)
                case "false": return .history(resetFilters: false)
                default: return nil
                }
            }
            return .history(resetFilters: false)
        case (1, "analysis", _):
            let range = queryMap["range"].flatMap(AnalysisRange.init(rawValue:))
            return .analysis(
                AnalysisRouteTarget(
                    kindCode: queryMap["kind"],
                    subjectCode: queryMap["subject"],
                    subjectItemId: queryMap["subjectItemId"],
                    range: range
                )
            )
        case (2, "prepare", let entitlementId?) where !entitlementId.isEmpty:
            return .prepare(entitlementId: entitlementId)
        case (2, "attempt", let attemptId?) where !attemptId.isEmpty:
            return .attempt(attemptId: attemptId)
        case (2, "result", let attemptId?) where !attemptId.isEmpty:
            return .result(attemptId: attemptId)
        case (2, "review", let attemptId?) where !attemptId.isEmpty:
            if let itemId = queryMap["item"], !itemId.isEmpty {
                return .reviewItem(attemptId: attemptId, itemId: itemId)
            }
            return .review(attemptId: attemptId)
        case (1, "profile", _):
            return .profile
        case (2, "profile", "verify-email"):
            return .profileVerifyEmail
        case (2, "account", "delete"):
            return .deleteAccount
        case (2, "legal", let rawId?):
            guard let id = LegalId(rawValue: rawId) else { return nil }
            return .legal(id)
        default:
            return nil
        }
    }
}

struct AttemptRef: Hashable, Sendable {
    let attemptId: String
    let originDestination: Destination
}

struct RouteStateKey: Hashable, Sendable {
    let destination: Destination
    let route: AppRoute
}

struct RouteScreenState: Equatable, Sendable {
    var draftText: String = ""
    var scrollRowIndex: Int = 0
}

@Observable
@MainActor
final class RouteStateStore {
    private var states: [RouteStateKey: RouteScreenState] = [:]

    func state(for destination: Destination, route: AppRoute) -> RouteScreenState {
        states[RouteStateKey(destination: destination, route: route)] ?? RouteScreenState()
    }

    func setDraftText(_ text: String, for destination: Destination, route: AppRoute) {
        let key = RouteStateKey(destination: destination, route: route)
        var current = states[key] ?? RouteScreenState()
        current.draftText = text
        states[key] = current
    }

    func setScrollRowIndex(_ index: Int, for destination: Destination, route: AppRoute) {
        let key = RouteStateKey(destination: destination, route: route)
        var current = states[key] ?? RouteScreenState()
        current.scrollRowIndex = index
        states[key] = current
    }

    func removeState(for destination: Destination, route: AppRoute) {
        states.removeValue(forKey: RouteStateKey(destination: destination, route: route))
    }

    func removeStates(for destination: Destination, notIn activeRoutes: Set<AppRoute>) {
        states = states.filter { key, _ in
            key.destination != destination || activeRoutes.contains(key.route)
        }
    }

    func removeAll() {
        states.removeAll()
    }

    var count: Int {
        states.count
    }
}
