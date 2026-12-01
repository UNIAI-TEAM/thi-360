import Foundation

enum MoreExamsOpenResult: Equatable, Sendable {
    case opened
    case offline
    case openFailed
    case ignored

    var noticeKey: String? {
        switch self {
        case .offline: "home.moreExams.offline"
        case .openFailed: "home.moreExams.openFailed"
        case .opened, .ignored: nil
        }
    }
}

@MainActor
final class MoreExamsLink {
    private let url: URL
    private let debouncer: MyExamsNavigationDebouncer
    private let isOnline: @MainActor () -> Bool
    private let open: @MainActor (URL) async -> Bool

    init(
        webBaseURL: URL,
        debouncer: MyExamsNavigationDebouncer,
        isOnline: @escaping @MainActor () -> Bool,
        open: @escaping @MainActor (URL) async -> Bool
    ) {
        self.url = Self.catalogURL(webBaseURL: webBaseURL)
        self.debouncer = debouncer
        self.isOnline = isOnline
        self.open = open
    }

    nonisolated static func catalogURL(webBaseURL: URL) -> URL {
        var components = URLComponents(url: webBaseURL, resolvingAgainstBaseURL: false) ?? URLComponents()
        if !components.path.hasSuffix("/") {
            components.path += "/"
        }
        components.query = nil
        components.fragment = "exams"
        return components.url ?? webBaseURL
    }

    func tap() async -> MoreExamsOpenResult {
        guard debouncer.shouldAllow(key: "moreExams") else { return .ignored }
        guard isOnline() else { return .offline }
        return await open(url) ? .opened : .openFailed
    }
}
