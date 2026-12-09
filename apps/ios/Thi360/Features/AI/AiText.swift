import SwiftUI
import UIKit

enum AiTextSegment: Equatable, Hashable, Sendable {
    case text(String)
    case math(latex: String, display: FormulaDisplay, raw: String)
}

enum AiTextBlock: Equatable, Hashable, Sendable {
    case plainText(String)
    case richInline([RichInline])
    case formulaBlock(Formula)
}

enum AiTextParser {
    static func parseSegments(_ text: String) -> [AiTextSegment] {
        guard !text.isEmpty else { return [] }
        var segments: [AiTextSegment] = []
        var cursor = text.startIndex

        while cursor < text.endIndex {
            let inlineRange = text.range(of: "\\(", range: cursor..<text.endIndex)
            let blockRange = text.range(of: "\\[", range: cursor..<text.endIndex)

            let openRange: Range<String.Index>
            let display: FormulaDisplay
            switch (inlineRange, blockRange) {
            case let (i?, b?):
                if i.lowerBound <= b.lowerBound {
                    openRange = i
                    display = .inline
                } else {
                    openRange = b
                    display = .block
                }
            case let (i?, nil):
                openRange = i
                display = .inline
            case let (nil, b?):
                openRange = b
                display = .block
            case (nil, nil):
                segments.append(.text(String(text[cursor..<text.endIndex])))
                return segments
            }

            let closeDelimiter = display == .block ? "\\]" : "\\)"
            guard let closeRange = text.range(of: closeDelimiter, range: openRange.upperBound..<text.endIndex) else {
                segments.append(.text(String(text[cursor..<text.endIndex])))
                return segments
            }

            if openRange.lowerBound > cursor {
                segments.append(.text(String(text[cursor..<openRange.lowerBound])))
            }

            let latex = String(text[openRange.upperBound..<closeRange.lowerBound])
            let raw = String(text[openRange.lowerBound..<closeRange.upperBound])
            segments.append(.math(latex: latex, display: display, raw: raw))
            cursor = closeRange.upperBound
        }

        return segments
    }

    static func buildBlocks(_ text: String) -> [AiTextBlock] {
        let segments = parseSegments(text)
        guard !segments.isEmpty else { return [] }

        var blocks: [AiTextBlock] = []
        var currentRun: [AiTextSegment] = []

        func flushRun() {
            guard !currentRun.isEmpty else { return }
            let hasInlineMath = currentRun.contains {
                if case .math(_, .inline, _) = $0 { return true }
                return false
            }
            if !hasInlineMath {
                let combined = currentRun.compactMap { segment -> String? in
                    if case let .text(value) = segment { return value }
                    return nil
                }.joined()
                if !combined.isEmpty {
                    blocks.append(.plainText(combined))
                }
            } else {
                var inlines: [RichInline] = []
                for segment in currentRun {
                    switch segment {
                    case let .text(value):
                        appendPlainTextAsInlines(value, to: &inlines)
                    case let .math(latex, display, _):
                        inlines.append(.formula(Formula(source: latex, display: display)))
                    }
                }
                if !inlines.isEmpty {
                    blocks.append(.richInline(inlines))
                }
            }
            currentRun.removeAll(keepingCapacity: true)
        }

        for segment in segments {
            switch segment {
            case let .math(latex, .block, _):
                flushRun()
                blocks.append(.formulaBlock(Formula(source: latex, display: .block)))
            case .text, .math(_, .inline, _):
                currentRun.append(segment)
            }
        }

        flushRun()
        return blocks
    }

    private static func appendPlainTextAsInlines(_ value: String, to inlines: inout [RichInline]) {
        let normalized = value.replacingOccurrences(of: "\r\n", with: "\n")
        let lines = normalized.split(separator: "\n", omittingEmptySubsequences: false)
        for (idx, line) in lines.enumerated() {
            if !line.isEmpty {
                inlines.append(.text(String(line), style: []))
            }
            if idx + 1 < lines.count {
                inlines.append(.lineBreak)
            }
        }
    }
}

struct AiText: View {
    let text: String
    let locale: AppLocale
    var baseSize: CGFloat = 15
    var textStyle: UIFont.TextStyle = .subheadline
    var isSecondary: Bool = true
    var fixedWidth: CGFloat? = nil
    var formulaEngine: any FormulaEngine = SwaTexFormulaEngine.shared

    @Environment(\.brandPalette) private var brandPalette
    @Environment(\.statusPalette) private var statusPalette
    @Environment(\.colorScheme) private var colorScheme
    @State private var measuredWidth: CGFloat = 0

    private var effectiveWidth: CGFloat {
        if let fixedWidth, fixedWidth > 0 {
            return fixedWidth
        }
        return measuredWidth > 0 ? measuredWidth : 326
    }

    var body: some View {
        let tokens = RichContentTokens(
            brand: brandPalette,
            status: statusPalette,
            colorScheme: colorScheme
        )
        let textColor = isSecondary ? brandPalette.textSecondaryColor : brandPalette.textColor
        let textUIColor = isSecondary ? tokens.textSecondaryUIColor : tokens.textUIColor
        let blocks = AiTextParser.buildBlocks(text)

        VStack(alignment: .leading, spacing: 6) {
            ForEach(Array(blocks.enumerated()), id: \.offset) { _, block in
                switch block {
                case let .plainText(literal):
                    Text(verbatim: literal)
                        .font(swiftUIFont)
                        .foregroundStyle(textColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity, alignment: .leading)
                case let .richInline(inlines):
                    RichParagraphView(
                        inlines: inlines,
                        baseSize: baseSize,
                        textStyle: textStyle,
                        textColor: textUIColor,
                        alignment: .left,
                        lineSpacing: 3,
                        blankNumbers: [],
                        tokens: tokens,
                        assets: nil,
                        mode: .review,
                        formulaEngine: formulaEngine,
                        slots: [:],
                        locale: locale,
                        availableWidth: effectiveWidth
                    )
                case let .formulaBlock(formula):
                    RichFormulaBlockView(
                        formula: formula,
                        tokens: tokens,
                        formulaEngine: formulaEngine,
                        availableWidth: effectiveWidth,
                        centered: true
                    )
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            if fixedWidth == nil {
                GeometryReader { proxy in
                    Color.clear
                        .onAppear {
                            if proxy.size.width > 0 {
                                measuredWidth = proxy.size.width
                            }
                        }
                        .onChange(of: proxy.size.width) { _, newWidth in
                            if newWidth > 0 {
                                measuredWidth = newWidth
                            }
                        }
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("ai.text")
    }

    private var swiftUIFont: Font {
        switch textStyle {
        case .body:
            .body
        case .footnote:
            .footnote
        case .caption1:
            .caption
        default:
            .subheadline
        }
    }
}
