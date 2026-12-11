import SwiftUI
import UIKit

enum QuestionSetStickySpace {
    static let name = "questionSet.stickyViewport"
}

private struct QuestionSetStickyViewportHeightKey: EnvironmentKey {
    static let defaultValue: CGFloat = 0
}

private struct QuestionSetStickyEnabledKey: EnvironmentKey {
    static let defaultValue: Bool = false
}

extension EnvironmentValues {
    var questionSetStickyViewportHeight: CGFloat {
        get { self[QuestionSetStickyViewportHeightKey.self] }
        set { self[QuestionSetStickyViewportHeightKey.self] = newValue }
    }

    var questionSetStickyEnabled: Bool {
        get { self[QuestionSetStickyEnabledKey.self] }
        set { self[QuestionSetStickyEnabledKey.self] = newValue }
    }
}

struct StickyPassageCandidate: Equatable, Sendable {
    let setId: String
    let rangeLabel: String
    let captionText: String
    let plainExcerpt: String
    let stemHtml: String?
    let passageHtml: String
    let blankNumbers: [Int]
    let richContentMode: RichContentMode
}

struct StickyPassagePreferenceKey: PreferenceKey {
    static var defaultValue: StickyPassageCandidate? = nil

    static func reduce(value: inout StickyPassageCandidate?, nextValue: () -> StickyPassageCandidate?) {
        if let next = nextValue() {
            value = next
        }
    }
}

enum QuestionSetPassageSummary {
    private static let maxExcerptChars = 260

    static func extractPlainExcerpt(
        stemHtml: String?,
        passageHtml: String,
        blankNumbers: [Int],
        fallbackLabel: String
    ) -> String {
        var parts: [String] = []
        if let stemHtml, !stemHtml.isEmpty {
            let doc = RichHTMLParser.parse(stemHtml)
            let stemText = flattenBlocks(doc.blocks, blankNumbers: blankNumbers)
            if !stemText.isEmpty {
                parts.append(stemText)
            }
        }
        if !passageHtml.isEmpty {
            let doc = RichHTMLParser.parse(passageHtml)
            let passageText = flattenBlocks(doc.blocks, blankNumbers: blankNumbers)
            if !passageText.isEmpty {
                parts.append(passageText)
            }
        }

        let collapsed = collapseWhitespace(parts.joined(separator: " "))
        guard !collapsed.isEmpty else {
            return fallbackLabel
        }
        if collapsed.count <= maxExcerptChars {
            return collapsed
        }
        let endIndex = collapsed.index(collapsed.startIndex, offsetBy: maxExcerptChars - 1)
        let prefix = collapsed[..<endIndex].trimmingCharacters(in: .whitespacesAndNewlines)
        return "\(prefix)…"
    }

    private static func flattenBlocks(_ blocks: [RichBlock], blankNumbers: [Int]) -> String {
        var segments: [String] = []
        for block in blocks {
            let text = flattenBlock(block, blankNumbers: blankNumbers)
            if !text.isEmpty {
                segments.append(text)
            }
        }
        return segments.joined(separator: " ")
    }

    private static func flattenBlock(_ block: RichBlock, blankNumbers: [Int]) -> String {
        switch block {
        case let .paragraph(inlines):
            return flattenInlines(inlines, blankNumbers: blankNumbers)
        case let .formulaBlock(formula):
            return cleanFormulaSource(formula.source)
        case let .list(_, items):
            return items
                .map { flattenBlocks($0.blocks, blankNumbers: blankNumbers) }
                .filter { !$0.isEmpty }
                .joined(separator: " · ")
        case let .table(table), let .crossFigure(table):
            return flattenTable(table, blankNumbers: blankNumbers)
        case let .dataTableFigure(caption, table, _, _):
            var pieces: [String] = []
            if let caption {
                let cap = flattenInlines(caption, blankNumbers: blankNumbers)
                if !cap.isEmpty { pieces.append(cap) }
            }
            let tableText = flattenTable(table, blankNumbers: blankNumbers)
            if !tableText.isEmpty { pieces.append(tableText) }
            return pieces.joined(separator: " ")
        case let .imageFigure(image, _, _, caption, _):
            if let caption {
                let cap = flattenInlines(caption, blankNumbers: blankNumbers)
                if !cap.isEmpty { return cap }
            }
            return image.alt.trimmingCharacters(in: .whitespacesAndNewlines)
        case let .quote(quote):
            return quote.paragraphs
                .map { flattenInlines($0, blankNumbers: blankNumbers) }
                .filter { !$0.isEmpty }
                .joined(separator: " ")
        }
    }

    private static func flattenTable(_ table: RichTable, blankNumbers: [Int]) -> String {
        table.rows
            .map { row in
                row.cells
                    .map { flattenBlocks($0.blocks, blankNumbers: blankNumbers) }
                    .filter { !$0.isEmpty }
                    .joined(separator: " | ")
            }
            .filter { !$0.isEmpty }
            .joined(separator: " ; ")
    }

    private static func flattenInlines(_ inlines: [RichInline], blankNumbers: [Int]) -> String {
        var buffer = ""
        for inline in inlines {
            switch inline {
            case let .text(str, _):
                buffer.append(str)
            case .lineBreak:
                buffer.append(" ")
            case let .formula(formula):
                let cleaned = cleanFormulaSource(formula.source)
                if !cleaned.isEmpty {
                    if !buffer.isEmpty && !buffer.hasSuffix(" ") {
                        buffer.append(" ")
                    }
                    buffer.append(cleaned)
                }
            case let .labeledUnderline(_, children):
                buffer.append(flattenInlines(children, blankNumbers: blankNumbers))
            case let .blank(ordinal):
                let displayNo = resolveBlankNumber(ordinal: ordinal, blankNumbers: blankNumbers)
                if !buffer.isEmpty && !buffer.hasSuffix(" ") {
                    buffer.append(" ")
                }
                buffer.append("(\(displayNo)) ____")
            case let .image(img):
                let alt = img.alt.trimmingCharacters(in: .whitespacesAndNewlines)
                if !alt.isEmpty {
                    if !buffer.isEmpty && !buffer.hasSuffix(" ") {
                        buffer.append(" ")
                    }
                    buffer.append(alt)
                }
            case .slot:
                if !buffer.isEmpty && !buffer.hasSuffix(" ") {
                    buffer.append(" ")
                }
                buffer.append("____")
            }
        }
        return buffer.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func cleanFormulaSource(_ raw: String) -> String {
        var s = raw
        // Unwrap common LaTeX wrappers: \ce{...}, \pu{...}, \text{...}, \mathrm{...}
        let wrappers = ["\\ce{", "\\pu{", "\\text{", "\\mathrm{", "\\textbf{", "\\textit{", "\\mathbf{"]
        for wrapper in wrappers {
            s = s.replacingOccurrences(of: wrapper, with: "")
        }
        // Simple \frac{a}{b} -> a/b
        while let fracRange = s.range(of: "\\frac{") {
            let afterFrac = fracRange.upperBound
            guard let numEnd = findMatchingBrace(in: s, from: afterFrac) else { break }
            let numerator = String(s[afterFrac..<numEnd])
            let afterNum = s.index(after: numEnd)
            if afterNum < s.endIndex, s[afterNum] == "{" {
                let denStart = s.index(after: afterNum)
                if let denEnd = findMatchingBrace(in: s, from: denStart) {
                    let denominator = String(s[denStart..<denEnd])
                    let replaceEnd = s.index(after: denEnd)
                    s.replaceSubrange(fracRange.lowerBound..<replaceEnd, with: "\(numerator)/\(denominator)")
                    continue
                }
            }
            s.replaceSubrange(fracRange, with: "")
        }
        let replacements: [(String, String)] = [
            ("\\times", "×"),
            ("\\cdot", "·"),
            ("\\div", "÷"),
            ("\\pm", "±"),
            ("\\le", "≤"),
            ("\\ge", "≥"),
            ("\\neq", "≠"),
            ("\\approx", "≈"),
            ("\\rightarrow", "→"),
            ("\\to", "→"),
            ("\\leftarrow", "←"),
            ("\\leftrightarrow", "↔"),
            ("\\infty", "∞"),
            ("\\pi", "π"),
            ("\\alpha", "α"),
            ("\\beta", "β"),
            ("\\gamma", "γ"),
            ("\\Delta", "Δ"),
            ("\\delta", "δ"),
            ("\\theta", "θ"),
            ("\\lambda", "λ"),
            ("\\mu", "μ"),
            ("\\omega", "ω"),
            ("\\Omega", "Ω"),
            ("\\degree", "°"),
            ("^\\circ", "°"),
            ("\\left", ""),
            ("\\right", ""),
            ("\\,", " "),
            ("\\;", " "),
            ("\\!", ""),
            ("{", ""),
            ("}", ""),
            ("\\", "")
        ]
        for (token, replacement) in replacements {
            s = s.replacingOccurrences(of: token, with: replacement)
        }
        return collapseWhitespace(s)
    }

    private static func findMatchingBrace(in text: String, from start: String.Index) -> String.Index? {
        var depth = 1
        var idx = start
        while idx < text.endIndex {
            let ch = text[idx]
            if ch == "{" {
                depth += 1
            } else if ch == "}" {
                depth -= 1
                if depth == 0 {
                    return idx
                }
            }
            idx = text.index(after: idx)
        }
        return nil
    }

    private static func collapseWhitespace(_ input: String) -> String {
        input
            .components(separatedBy: .whitespacesAndNewlines)
            .filter { !$0.isEmpty }
            .joined(separator: " ")
    }
}

struct QuestionSetStickyHost<Content: View>: View {
    let assets: AttemptAssetSource?
    let formulaEngine: any FormulaEngine
    let locale: AppLocale
    let enabled: Bool
    @ViewBuilder let content: () -> Content

    @Environment(\.brandPalette) private var brandPalette
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var viewportSize: CGSize = .zero
    @State private var activeCandidate: StickyPassageCandidate?
    @State private var isExpanded: Bool = false
    @State private var isKeyboardVisible: Bool = false

    init(
        assets: AttemptAssetSource?,
        formulaEngine: any FormulaEngine = SwaTexFormulaEngine.shared,
        locale: AppLocale,
        enabled: Bool = true,
        @ViewBuilder content: @escaping () -> Content
    ) {
        self.assets = assets
        self.formulaEngine = formulaEngine
        self.locale = locale
        self.enabled = enabled
        self.content = content
    }

    private var expandedBodyMaxHeight: CGFloat {
        let halfViewport = viewportSize.height * 0.5
        if halfViewport <= 0 {
            return 280
        }
        return max(140, min(halfViewport, 420))
    }

    var body: some View {
        ZStack(alignment: .top) {
            content()
                .environment(\.questionSetStickyViewportHeight, viewportSize.height)
                .environment(\.questionSetStickyEnabled, enabled)

            if enabled, let candidate = activeCandidate {
                StickyPassageOverlayBar(
                    candidate: candidate,
                    isExpanded: isExpanded && !isKeyboardVisible,
                    isKeyboardVisible: isKeyboardVisible,
                    maxBodyHeight: expandedBodyMaxHeight,
                    availableWidth: viewportSize.width,
                    assets: assets,
                    formulaEngine: formulaEngine,
                    locale: locale,
                    onToggle: {
                        if isKeyboardVisible {
                            UIApplication.shared.sendAction(
                                #selector(UIResponder.resignFirstResponder),
                                to: nil,
                                from: nil,
                                for: nil
                            )
                            isKeyboardVisible = false
                            Motion.withAnimation(reduceMotion: reduceMotion, Motion.fast) {
                                isExpanded = true
                            }
                        } else {
                            Motion.withAnimation(reduceMotion: reduceMotion, Motion.fast) {
                                isExpanded.toggle()
                            }
                        }
                    }
                )
                .transition(Motion.bannerTransition(edge: .top, reduceMotion: reduceMotion))
                .zIndex(20)
            }
        }
        .coordinateSpace(name: QuestionSetStickySpace.name)
        .background {
            GeometryReader { proxy in
                let size = proxy.size
                Color.clear
                    .onAppear {
                        if abs(size.width - viewportSize.width) > 1 || abs(size.height - viewportSize.height) > 1 {
                            viewportSize = size
                        }
                    }
                    .onChange(of: size) { _, newSize in
                        if abs(newSize.width - viewportSize.width) > 1 || abs(newSize.height - viewportSize.height) > 1 {
                            viewportSize = newSize
                        }
                    }
            }
        }
        .onPreferenceChange(StickyPassagePreferenceKey.self) { next in
            let nextCandidate = enabled ? next : nil
            if nextCandidate?.setId != activeCandidate?.setId || nextCandidate == nil {
                isExpanded = false
            }
            if activeCandidate != nextCandidate {
                Motion.withAnimation(reduceMotion: reduceMotion, Motion.fast) {
                    activeCandidate = nextCandidate
                }
            }
        }
        .onChange(of: enabled) { _, isEnabled in
            if !isEnabled {
                isExpanded = false
                activeCandidate = nil
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in
            isKeyboardVisible = true
            if isExpanded {
                Motion.withAnimation(reduceMotion: reduceMotion, Motion.fast) {
                    isExpanded = false
                }
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in
            isKeyboardVisible = false
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidHideNotification)) { _ in
            isKeyboardVisible = false
        }
    }
}

private struct StickyPassageOverlayBar: View {
    let candidate: StickyPassageCandidate
    let isExpanded: Bool
    let isKeyboardVisible: Bool
    let maxBodyHeight: CGFloat
    let availableWidth: CGFloat
    let assets: AttemptAssetSource?
    let formulaEngine: any FormulaEngine
    let locale: AppLocale
    let onToggle: () -> Void

    @Environment(\.brandPalette) private var brandPalette

    private var labelText: String {
        QuestionStrings.stickyPassageLabel(locale: locale)
    }

    private var toggleActionLabel: String {
        isExpanded
            ? QuestionStrings.stickyPassageCollapse(locale: locale)
            : QuestionStrings.stickyPassageExpand(locale: locale)
    }

    private var stateLabel: String {
        isExpanded
            ? QuestionStrings.stickyPassageStateExpanded(locale: locale)
            : QuestionStrings.stickyPassageStateCollapsed(locale: locale)
    }

    private var richContentWidth: CGFloat? {
        guard availableWidth > 0 else { return nil }
        return max(availableWidth - 56, 120)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Button(action: onToggle) {
                VStack(alignment: .leading, spacing: isKeyboardVisible ? 0 : 6) {
                    HStack(alignment: .center, spacing: 8) {
                        Text(labelText)
                            .font(.caption.weight(.bold))
                            .foregroundStyle(brandPalette.primaryTextColor)
                            .lineLimit(1)

                        Text(candidate.rangeLabel)
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(brandPalette.primaryTextColor)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 2)
                            .background(Capsule().fill(brandPalette.primaryContainerColor))
                            .lineLimit(1)

                        Spacer(minLength: 8)

                        Image(systemName: isExpanded ? "chevron.up" : "chevron.down")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(brandPalette.primaryTextColor)
                            .accessibilityHidden(true)
                    }

                    if !isExpanded && !isKeyboardVisible {
                        Text(candidate.plainExcerpt)
                            .font(.caption)
                            .foregroundStyle(brandPalette.textSecondaryColor)
                            .lineLimit(2)
                            .truncationMode(.tail)
                            .multilineTextAlignment(.leading)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilityIdentifier("question.set.stickyExcerpt")
                            .questionProbe(id: "question.set.stickyExcerpt", label: candidate.plainExcerpt)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, isKeyboardVisible ? 10 : 10)
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .accessibilityLabel("\(labelText), \(candidate.rangeLabel)")
            .accessibilityValue(stateLabel)
            .accessibilityHint(toggleActionLabel)
            .accessibilityIdentifier("question.set.stickyToggle")
            .questionProbe(
                id: "question.set.stickyToggle",
                label: "\(labelText) · \(candidate.rangeLabel) · \(stateLabel)",
                value: isExpanded ? "expanded" : "collapsed",
                isButton: true,
                action: onToggle
            )

            if isExpanded {
                Rectangle()
                    .fill(brandPalette.borderColor)
                    .frame(height: 1)

                ScrollView {
                    // Intentionally excludes attachments()/AttemptAudioPlayerView so only the inline
                    // passage card mounts the audio player (strictly 1 player, never duplicated).
                    VStack(alignment: .leading, spacing: 10) {
                        if let stemHtml = candidate.stemHtml, !stemHtml.isEmpty {
                            QuestionRichText(
                                document: RichHTMLParser.parse(stemHtml),
                                assets: assets,
                                mode: candidate.richContentMode,
                                formulaEngine: formulaEngine,
                                locale: locale,
                                fixedWidth: richContentWidth
                            )
                        }
                        if !candidate.passageHtml.isEmpty {
                            QuestionRichText(
                                document: RichHTMLParser.parse(candidate.passageHtml),
                                assets: assets,
                                mode: candidate.richContentMode,
                                blankNumbers: candidate.blankNumbers,
                                formulaEngine: formulaEngine,
                                locale: locale,
                                fixedWidth: richContentWidth
                            )
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .frame(maxHeight: maxBodyHeight)
                .accessibilityIdentifier("question.set.stickyExpandedBody")
                .questionProbe(id: "question.set.stickyExpandedBody", label: candidate.captionText)
            }
        }
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(brandPalette.bgSurfaceColor)
                .shadow(color: Color.black.opacity(0.08), radius: 6, x: 0, y: 2)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(brandPalette.primaryFillColor.opacity(0.35), lineWidth: 1)
        )
        .padding(.horizontal, 12)
        .padding(.top, 6)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("question.set.stickyBar")
        .questionProbe(
            id: "question.set.stickyBar",
            label: "\(labelText) · \(candidate.rangeLabel)",
            value: isExpanded ? "expanded" : "collapsed"
        )
    }
}

struct StickyInlineSplitRow<Passage: View, Children: View>: View {
    let setId: String
    let rangeBarText: String
    let captionText: String
    @ViewBuilder let passage: () -> Passage
    @ViewBuilder let children: () -> Children

    @Environment(\.questionSetStickyViewportHeight) private var stickyViewportHeight

    @State private var rowFrame: CGRect = .zero
    @State private var passageNaturalHeight: CGFloat = 0

    private var maxPaneHeight: CGFloat {
        guard stickyViewportHeight > 0 else { return .greatestFiniteMagnitude }
        return max(220, stickyViewportHeight - 32)
    }

    private var needsInternalScroll: Bool {
        stickyViewportHeight > 0 && passageNaturalHeight > maxPaneHeight
    }

    private var effectivePassageHeight: CGFloat {
        guard stickyViewportHeight > 0 else { return passageNaturalHeight }
        if passageNaturalHeight <= 0 {
            return maxPaneHeight
        }
        return min(passageNaturalHeight, maxPaneHeight)
    }

    private var stickyOffsetY: CGFloat {
        guard stickyViewportHeight > 0, rowFrame.height > 0 else { return 0 }
        let maxOffset = max(0, rowFrame.height - effectivePassageHeight)
        guard maxOffset > 0 else { return 0 }
        let desired = max(0, -rowFrame.minY + 12)
        return min(desired, maxOffset)
    }

    private var resolvedScrollFrameHeight: CGFloat? {
        if passageNaturalHeight > 0 {
            if stickyViewportHeight > 0 {
                return min(passageNaturalHeight, maxPaneHeight)
            }
            return passageNaturalHeight
        }
        return stickyViewportHeight > 0 ? maxPaneHeight : nil
    }

    var body: some View {
        HStack(alignment: .top, spacing: 20) {
            ScrollView {
                passage()
                    .background {
                        GeometryReader { proxy in
                            let height = proxy.size.height
                            Color.clear
                                .onAppear {
                                    if height > 0, abs(height - passageNaturalHeight) > 1 {
                                        passageNaturalHeight = height
                                    }
                                }
                                .onChange(of: height) { _, newHeight in
                                    if newHeight > 0, abs(newHeight - passageNaturalHeight) > 1 {
                                        passageNaturalHeight = newHeight
                                    }
                                }
                        }
                    }
            }
            .scrollDisabled(!needsInternalScroll)
            .frame(maxWidth: .infinity, alignment: .topLeading)
            .frame(height: resolvedScrollFrameHeight)
            .accessibilityIdentifier("question.\(setId).passageScroll")
            .questionProbe(id: "question.\(setId).passageScroll", label: rangeBarText)
            .offset(y: stickyOffsetY)
            .zIndex(1)

            children()
                .frame(maxWidth: .infinity, alignment: .topLeading)
                .accessibilityIdentifier("question.\(setId).childrenScroll")
                .questionProbe(id: "question.\(setId).childrenScroll")
        }
        .background {
            GeometryReader { proxy in
                let frame = proxy.frame(in: .named(QuestionSetStickySpace.name))
                Color.clear
                    .onAppear {
                        if abs(frame.minY - rowFrame.minY) > 1 || abs(frame.height - rowFrame.height) > 1 {
                            rowFrame = frame
                        }
                    }
                    .onChange(of: frame) { _, newFrame in
                        if abs(newFrame.minY - rowFrame.minY) > 1 || abs(newFrame.height - rowFrame.height) > 1 {
                            rowFrame = newFrame
                        }
                    }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("question.\(setId).setRegularSplit")
        .questionProbe(id: "question.\(setId).setRegularSplit", label: captionText)
    }
}

struct StickyPassageCompactContainer<Passage: View, Children: View, Footer: View>: View {
    let candidate: StickyPassageCandidate
    @ViewBuilder let passage: () -> Passage
    @ViewBuilder let children: () -> Children
    @ViewBuilder let footer: () -> Footer

    @Environment(\.questionSetStickyViewportHeight) private var stickyViewportHeight
    @Environment(\.questionSetStickyEnabled) private var stickyEnabled

    @State private var passageMaxY: CGFloat = .greatestFiniteMagnitude
    @State private var childrenFrame: CGRect = .zero

    private var shouldShowSticky: Bool {
        stickyEnabled
            && stickyViewportHeight > 0
            && passageMaxY <= 8
            && childrenFrame.height > 0
            && childrenFrame.maxY > 48
            && childrenFrame.minY < stickyViewportHeight
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            passage()
                .background {
                    GeometryReader { proxy in
                        let maxY = proxy.frame(in: .named(QuestionSetStickySpace.name)).maxY
                        Color.clear
                            .onAppear {
                                if abs(maxY - passageMaxY) > 1 {
                                    passageMaxY = maxY
                                }
                            }
                            .onChange(of: maxY) { _, newValue in
                                if abs(newValue - passageMaxY) > 1 {
                                    passageMaxY = newValue
                                }
                            }
                    }
                }

            children()
                .background {
                    GeometryReader { proxy in
                        let frame = proxy.frame(in: .named(QuestionSetStickySpace.name))
                        Color.clear
                            .onAppear {
                                if abs(frame.minY - childrenFrame.minY) > 1 || abs(frame.maxY - childrenFrame.maxY) > 1 {
                                    childrenFrame = frame
                                }
                            }
                            .onChange(of: frame) { _, newValue in
                                if abs(newValue.minY - childrenFrame.minY) > 1 || abs(newValue.maxY - childrenFrame.maxY) > 1 {
                                    childrenFrame = newValue
                                }
                            }
                    }
                }

            footer()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .preference(key: StickyPassagePreferenceKey.self, value: shouldShowSticky ? candidate : nil)
    }
}
