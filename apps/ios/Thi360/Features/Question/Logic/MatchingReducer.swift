enum MatchingSource: Hashable {
    case tray(String)
    case slot(String)
}

struct MatchingDragState: Equatable {
    fileprivate enum Interaction: Equatable {
        case idle, holding(MatchingSource), locked
    }

    var pairs: [String: String?]
    let reuseRight: Bool
    fileprivate var interaction: Interaction

    var lifted: MatchingSource? {
        guard case let .holding(source) = interaction else { return nil }
        return source
    }

    var locked: Bool { interaction == .locked }

    init(pairs: [String: String?], lifted: MatchingSource?, locked: Bool, reuseRight: Bool) {
        self.pairs = pairs
        self.reuseRight = reuseRight
        interaction = locked ? .locked : (lifted.map(Interaction.holding) ?? .idle)
    }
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
        guard !state.locked else { return MatchingDragResult(state: state, change: nil) }
        var next = state
        switch event {
        case .lock:
            next.interaction = .locked
        case .cancel, .dropOutside:
            next.interaction = .idle
        case let .lift(source):
            if state.lifted == source {
                next.interaction = .idle
                break
            }
            let available = switch source {
            case let .tray(option): state.reuseRight || !state.pairs.values.contains(option)
            case let .slot(left): (state.pairs[left] ?? nil) != nil
            }
            if available { next.interaction = .holding(source) }
        case let .dropOnSlot(target):
            next.interaction = .idle
            guard let source = state.lifted, let displaced = state.pairs[target] else { break }
            switch source {
            case let .tray(option):
                next.pairs.updateValue(option, forKey: target)
            case let .slot(origin):
                guard origin != target, let option = state.pairs[origin] ?? nil else { break }
                next.pairs.updateValue(option, forKey: target)
                next.pairs.updateValue(state.reuseRight ? nil : displaced, forKey: origin)
            }
        case .dropOnTray:
            next.interaction = .idle
            if case let .slot(origin)? = state.lifted, (state.pairs[origin] ?? nil) != nil {
                next.pairs.updateValue(nil, forKey: origin)
            }
        case let .unpair(left):
            guard (state.pairs[left] ?? nil) != nil else { break }
            next.pairs.updateValue(nil, forKey: left)
            if state.lifted == .slot(left) { next.interaction = .idle }
        }
        return MatchingDragResult(state: next, change: next.pairs == state.pairs ? nil : next.pairs)
    }
}
