import SwiftUI

extension EnvironmentValues {
    @Entry var announceMatch: @MainActor (String) -> Void = { message in
        UIAccessibility.post(notification: .announcement, argument: message)
    }
}

private enum MatchRegion: Hashable {
    case tray, slot(String)
}

private struct MatchFrames: PreferenceKey {
    static let defaultValue: [MatchRegion: CGRect] = [:]
    static func reduce(value: inout [MatchRegion: CGRect], nextValue: () -> [MatchRegion: CGRect]) {
        value.merge(nextValue(), uniquingKeysWith: { _, next in next })
    }
}

private extension View {
    func matchRegion(_ region: MatchRegion) -> some View {
        background {
            GeometryReader { proxy in
                Color.clear.preference(key: MatchFrames.self, value: [region: proxy.frame(in: .global)])
            }
        }
    }
}

private struct MatchingRichColumn: View {
    let content: (CGFloat?) -> QuestionRichText
    @State private var width: CGFloat?

    var body: some View {
        content(width)
            .frame(minWidth: 0, maxWidth: .infinity, alignment: .leading)
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
    }
}

private struct MatchViewport: Equatable {
    var board: CGRect = .zero
    var scroll: CGRect?
}

private enum MatchCarry: Equatable {
    case picked(MatchingSource), dragging(MatchingSource, UUID, CGPoint)
    var source: MatchingSource {
        switch self {
        case let .picked(source), let .dragging(source, _, _): source
        }
    }
    var point: CGPoint? {
        if case let .dragging(_, _, point) = self { return point }
        return nil
    }
    var contact: UUID? {
        if case let .dragging(_, id, _) = self { return id }
        return nil
    }
}

struct MatchingBoard: View {
    let item: QuestionItem
    private let left: [MatchingEntry]
    private let right: [MatchingEntry]
    let reuseRight: Bool
    let pairs: [String: String]
    let mode: QuestionMode
    let onAnswer: (AnswerValue) -> Void
    let assets: AttemptAssetSource?
    let formulaEngine: any FormulaEngine
    let locale: AppLocale

    init(item: QuestionItem, left: [MatchingSideItem], right: [MatchingSideItem], reuseRight: Bool,
         pairs: [String: String], mode: QuestionMode, onAnswer: @escaping (AnswerValue) -> Void,
         assets: AttemptAssetSource?, formulaEngine: any FormulaEngine, locale: AppLocale) {
        self.item = item
        self.left = left.enumerated().map { MatchingEntry($1, mark: OptionOrder.formatInteger($0 + 1, locale: locale)) }
        self.right = right.enumerated().map { MatchingEntry($1, mark: OptionOrder.matchLetter(at: $0)) }
        self.reuseRight = reuseRight
        self.pairs = pairs
        self.mode = mode
        self.onAnswer = onAnswer
        self.assets = assets
        self.formulaEngine = formulaEngine
        self.locale = locale
    }

    @Environment(\.brandPalette) private var palette
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.announceMatch) private var announce
    @State private var carry: MatchCarry?
    @State private var viewport = MatchViewport()
    @State private var frames: [MatchRegion: CGRect] = [:]
    @State private var previewHeight: CGFloat = 52

    private var wide: Bool { viewport.board.width >= 600 }
    private var prefix: String { "question.\(item.id).match" }
    private var dragOption: MatchingEntry? { carry.flatMap { option(at: $0.source) } }
    private var counter: String { QuestionStrings.matchDone(done: pairs.count, total: left.count, locale: locale) }

    private func text(_ key: String, _ replacements: [String: String] = [:]) -> String {
        QuestionStrings.text("question.drag." + key, locale: locale, replacements: replacements)
    }

    private func option(at source: MatchingSource) -> MatchingEntry? {
        let id: String?
        switch source {
        case let .tray(right): id = right
        case let .slot(left): id = pairs[left]
        }
        return right.first { $0.id == id }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if mode.isAnswering {
                Text(QuestionStrings.text(reuseRight ? "question.matchReusable" : "question.matchExclusive", locale: locale))
                    .font(.subheadline).foregroundStyle(palette.textSecondaryColor)
            } else {
                Label(text("locked"), systemImage: "lock.fill")
                    .font(.subheadline.weight(.semibold)).foregroundStyle(palette.textSecondaryColor)
            }
            Text(counter)
                .font(.caption.weight(.semibold).monospacedDigit())
                .accessibilityIdentifier(prefix + "Counter")
                .questionProbe(id: prefix + "Counter", label: counter)
            if mode.isAnswering {
                Text(dragOption.map { text(carry?.point == nil ? "holding" : "dragging", ["letter": $0.mark]) } ?? " ")
                    .font(.subheadline.weight(.semibold)).foregroundStyle(palette.primaryTextColor)
                    .accessibilityHidden(dragOption == nil)
                    .accessibilityIdentifier(prefix + ".status")
            }

            Group {
                if wide {
                    HStack(alignment: .top, spacing: 16) {
                        rows
                        tray.frame(width: min(380, viewport.board.width * 0.34))
                            .offset(y: stickyOffset)
                    }
                } else {
                    VStack(alignment: .leading, spacing: 12) {
                        tray.offset(y: stickyOffset).zIndex(1)
                        rows
                    }
                }
            }
            .onGeometryChange(for: MatchViewport.self) { proxy in
                let board = proxy.frame(in: .global)
                return MatchViewport(board: board, scroll: proxy.bounds(of: .scrollView)?.offsetBy(dx: board.minX, dy: board.minY))
            } action: { viewport = $0 }
            .overlay(alignment: .topLeading) {
                if let point = carry?.point, let option = dragOption {
                    let width = min(viewport.board.width, frames[.tray]?.width ?? 220, 300)
                    let above = point.y - previewHeight - 12
                    let y = above < (viewport.scroll ?? viewport.board).minY ? point.y + 12 : above
                    card(option).frame(width: width)
                        .background(palette.bgSurfaceColor, in: RoundedRectangle(cornerRadius: 14))
                        .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(palette.primaryFillColor, lineWidth: 2))
                        .shadow(radius: 4)
                        .questionProbe(id: prefix + ".dragPreview", label: option.id)
                        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { previewHeight = $0 }
                        .offset(x: min(max(0, point.x - viewport.board.minX - width / 2), viewport.board.width - width),
                                y: y - viewport.board.minY)
                        .allowsHitTesting(false).accessibilityHidden(true)
                }
            }
        }
        .foregroundStyle(palette.textColor)
        .onPreferenceChange(MatchFrames.self) { frames = $0 }
        .onChange(of: mode) { _, new in
            if new.isLocked, carry != nil { announce(text("locked") + ". " + counter) }
            carry = nil
        }
        .onChange(of: pairs) { _, _ in carry = nil }
        .onChange(of: scenePhase) { _, phase in if phase != .active { carry = nil } }
        .onDisappear { carry = nil }
    }

    private var stickyOffset: CGFloat {
        guard let scroll = viewport.scroll, let height = frames[.tray]?.height else { return 0 }
        // When the tray itself exceeds the viewport, scroll through all its cards before pinning the tail.
        let tail = max(0, height - scroll.height * 0.45)
        return min(max(0, viewport.board.height - height), max(0, scroll.minY - viewport.board.minY - tail))
    }

    private var tray: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(text("tray")).font(.subheadline.weight(.semibold))
            let columns = wide || typeSize.isAccessibilitySize ? 1 : 2
            Grid(horizontalSpacing: 8, verticalSpacing: 8) {
                ForEach(0..<((right.count + columns - 1) / columns), id: \.self) { row in
                    GridRow {
                        ForEach(0..<columns, id: \.self) { column in
                            let index = row * columns + column
                            if index < right.count {
                                let option = right[index]
                                if reuseRight || !pairs.values.contains(option.id) {
                                    tile(.tray(option.id), option: option)
                                } else {
                                    RoundedRectangle(cornerRadius: 12)
                                        .strokeBorder(palette.borderColor, style: StrokeStyle(lineWidth: 1, dash: [4]))
                                        .frame(height: 52).accessibilityHidden(true)
                                }
                            } else {
                                Color.clear.gridCellUnsizedAxes(.vertical).accessibilityHidden(true)
                            }
                        }
                    }
                }
            }
        }
        .padding(10)
        .background(palette.bgSubtleColor, in: RoundedRectangle(cornerRadius: 16))
        .matchRegion(.tray)
    }

    private var rows: some View {
        VStack(alignment: .leading, spacing: 10) {
            ForEach(Array(left.enumerated()), id: \.element.id) { index, entry in
                VStack(alignment: .leading, spacing: 8) {
                    HStack(alignment: .top, spacing: 8) {
                        Text(verbatim: number(index)).font(.subheadline.bold().monospacedDigit())
                            .padding(5).background(palette.primaryContainerColor, in: Capsule())
                        rich(entry.document)
                    }
                    let source = MatchingSource.slot(entry.id)
                    let option = option(at: source)
                    HStack(spacing: 4) {
                        tile(source, option: option, row: index)
                            .matchRegion(.slot(entry.id))
                        if mode.isAnswering, option != nil {
                            let label = QuestionStrings.matchClear(leftNo: index + 1, locale: locale)
                            Button { send(.unpair(entry.id)) } label: {
                                Image(systemName: "xmark.circle").frame(minWidth: 44, minHeight: 44)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(label)
                            .accessibilityIdentifier(prefix + ".\(entry.id).clear")
                            .questionProbe(id: prefix + ".\(entry.id).clear", label: label, isButton: true)
                        }
                    }
                }
                .padding(10)
                .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(palette.borderColor))
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func number(_ index: Int) -> String { left[index].mark }

    private func rich(_ document: RichDocument) -> some View {
        MatchingRichColumn { width in
            QuestionRichText(document: document, assets: assets, mode: mode.richContentMode,
                             formulaEngine: formulaEngine, locale: locale, fixedWidth: width)
        }
    }

    private func card(_ option: MatchingEntry) -> some View {
        HStack(alignment: .top, spacing: 5) {
            if mode.isAnswering, !typeSize.isAccessibilitySize {
                Image(systemName: "square.grid.3x2.fill").font(.caption2).rotationEffect(.degrees(90))
                    .foregroundStyle(palette.textMutedColor)
            }
            Text(option.mark + ".").font(.subheadline.bold())
            rich(option.document)
        }
        .padding(8).frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
        .fixedSize(horizontal: false, vertical: true)
    }

    private func tile(_ source: MatchingSource, option: MatchingEntry?, row: Int? = nil) -> some View {
        let selected = carry?.source == source
        let destination = row != nil && carry != nil && !selected
        let hovered = row.map { index in carry?.point.map { target(at: $0) == .slot(left[index].id) } ?? false } ?? false
        let empty = mode.isLocked ? QuestionStrings.text("question.notMatched", locale: locale)
            : (dragOption.map { text("placeHere", ["letter": $0.mark]) } ?? text("empty"))
        let action: String? = selected ? text("cancel") : (destination ? text("place") : (option == nil ? nil : text("pick")))
        let title = option.map { $0.mark + ". " + $0.spoken } ?? empty
        let label = row.map { text("slot", ["number": number($0), "prompt": left[$0].spoken, "choice": title]) } ?? title
        let id: String
        switch source {
        case let .tray(right): id = prefix + ".tray." + right
        case let .slot(left): id = prefix + ".slot." + left
        }
        return Group {
            if let option {
                card(option)
            } else {
                Text(empty).font(.subheadline).foregroundStyle(palette.textSecondaryColor)
                    .padding(10).frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
            }
        }
        .opacity(selected && carry?.point != nil ? 0.36 : 1)
        .background(selected || hovered ? palette.primaryContainerColor : palette.bgSurfaceColor, in: RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(
            selected || destination ? palette.primaryFillColor : palette.borderStrongColor,
            style: StrokeStyle(lineWidth: selected || destination ? 2 : 1, dash: option == nil && mode.isAnswering ? [5] : [])
        ))
        .accessibilityHidden(true)
        .overlay {
            MatchingTouchControl(identifier: id, label: label, actionName: action,
                                 enabled: mode.isAnswering, selected: selected, activate: { activate(source) },
                                 unpair: row.flatMap { index in
                                     guard option != nil, case let .slot(left) = source else { return nil }
                                     return (QuestionStrings.matchClear(leftNo: index + 1, locale: locale), { send(.unpair(left)) })
                                 }, drag: option == nil ? nil : { id, phase, point in drag(source, id, phase, point) })
        }
    }

    private func activate(_ source: MatchingSource) {
        guard mode.isAnswering, carry?.point == nil else { return }
        if case let .slot(left) = source, let carry, carry.source != source {
            send(.dropOnSlot(left))
        } else {
            send(.lift(source))
        }
    }

    private func target(at point: CGPoint) -> MatchRegion? {
        if let scroll = viewport.scroll, !scroll.contains(point) { return nil }
        if frames[.tray]?.contains(point) == true { return .tray }
        return frames.first { $0.value.contains(point) }?.key
    }

    private func drag(_ source: MatchingSource, _ contact: UUID, _ phase: UIGestureRecognizer.State, _ point: CGPoint) -> Bool {
        guard mode.isAnswering else { return false }
        guard phase == .began || carry?.contact == contact else { return false }
        switch phase {
        case .began:
            guard carry?.point == nil else { return false }
            if carry?.source != source { send(.lift(source)) }
            guard carry?.source == source else { return false }
            carry = .dragging(source, contact, point)
        case .changed:
            carry = .dragging(source, contact, point)
        case .ended:
            switch target(at: point) {
            case .tray: send(.dropOnTray)
            case let .slot(id): send(.dropOnSlot(id))
            case nil: send(.dropOutside)
            }
        default:
            if carry?.source == source { send(.cancel) }
        }
        return true
    }

    private func send(_ event: MatchingEvent) {
        if case .unpair = event, carry?.contact != nil { return }
        let state = MatchingDragState(pairs: Dictionary(uniqueKeysWithValues: left.map { ($0.id, pairs[$0.id]) }),
                                      lifted: carry?.source, locked: !mode.isAnswering, reuseRight: reuseRight)
        let result = MatchingReducer.reduce(state, event)
        let previous = dragOption
        carry = result.state.lifted.map(MatchCarry.picked)
        if let change = result.change {
            onAnswer(AnswerValues.matching(item: item, pairs: change))
        }
        guard state != result.state else { return }
        let message: String?
        switch event {
        case let .dropOnSlot(id) where result.change != nil:
            message = left.firstIndex(where: { $0.id == id }).flatMap { index in
                previous.map { text("placed", ["letter": $0.mark, "number": number(index)]) }
            }
        case .unpair, .dropOnTray:
            message = left.firstIndex(where: { pairs[$0.id] != nil && (result.state.pairs[$0.id] ?? nil) == nil })
                .map { text("unpaired", ["number": number($0)]) }
        default:
            message = dragOption.map { text("holding", ["letter": $0.mark]) } ?? text("cancelled")
        }
        if let message {
            let count = result.state.pairs.values.compactMap { $0 }.count
            announce(message + ". " + QuestionStrings.matchDone(done: count, total: left.count, locale: locale))
        }
    }
}
