enum MatchingSource: Hashable {
    case tray(String)
    case slot(String)
}

struct MatchingDragState: Equatable {
    var pairs: [String: String?]
    var lifted: MatchingSource?
    var locked: Bool
    let reuseRight: Bool
}

enum MatchingEvent {
    case lift(MatchingSource)
    case dropOnSlot(String)
    case dropOnTray
    case dropOutside
    case unpair(String)
    case cancel
    case lock
}

struct MatchingDragResult {
    let state: MatchingDragState
    let change: [String: String?]?
}

enum MatchingReducer {
    static func reduce(_ state: MatchingDragState, _ event: MatchingEvent) -> MatchingDragResult {
        MatchingDragResult(state: state, change: nil)
    }
}
