import CoreGraphics
import CoreText
import Foundation
import SwaTex
import SwaTexRender

/// A laid-out formula plus the `.glyphPath` items (indices into `list.items`) that the web draws bold as ion charge
/// signs (`math-charge-sign`, UNI-2901).
struct ChargeSignLayout {
    let list: DisplayList
    let chargeSigns: Set<Int>
}

/// The display list is flat and carries no provenance, so the rule of `markChargeSigns`
/// (`packages/ui/src/rich-text/math-render.ts`) is applied to the parse tree instead: a visible `+`/`−` leaf whose
/// nearest script pair is a superscript attached to the `{\vphantom{X}}` anchor that mhchem emits for charges.
/// Chosen leaves are wrapped in a marker colour so their glyphs can be found after layout; their real colours come
/// from an unmarked layout of the same tree.
func selectChargeSigns(source: String, style: MathStyle, color: SwaTex.Color) throws(ParseError) -> ChargeSignLayout {
    let nodes = try parseLaTeX(source)
    let options = LayoutOptions(style: style, color: color)
    let list = toDisplayList(layout(nodes, options: options))
    guard source.range(of: #"\\ce(?![A-Za-z])"#, options: .regularExpression) != nil else {
        return ChargeSignLayout(list: list, chargeSigns: [])
    }
    var marker = ChargeSignMarker()
    let markedNodes = marker.mark(nodes, ChargeSignMarker.Context())
    guard marker.markedLeaves > 0 else {
        return ChargeSignLayout(list: list, chargeSigns: [])
    }
    let marked = toDisplayList(layout(markedNodes, options: options))
    return ChargeSignLayout(list: list, chargeSigns: chargeSignItems(plain: list, marked: marked))
}

private let chargeSignMarkerHex = "#0A0B0C"
private let chargeSignMarkerColor = SwaTex.Color.parse(chargeSignMarkerHex)!

/// Wrapping a leaf in a colour group must not move anything; if it ever does, no sign is drawn bold rather than
/// stroking a glyph the selection did not mean.
private func chargeSignItems(plain: DisplayList, marked: DisplayList) -> Set<Int> {
    guard plain.items.count == marked.items.count else { return [] }
    var selected = Set<Int>()
    for (index, (plainItem, markedItem)) in zip(plain.items, marked.items).enumerated() {
        switch (plainItem, markedItem) {
        case let (.glyphPath(px, py, ps, pf, pc, plainColor), .glyphPath(mx, my, ms, mf, mc, markedColor)):
            guard px == mx, py == my, ps == ms, pf == mf, pc == mc else { return [] }
            if markedColor == chargeSignMarkerColor, plainColor != chargeSignMarkerColor, pc == 0x2B || pc == 0x2212 {
                selected.insert(index)
            }
        case (.line, .line), (.rect, .rect), (.path, .path):
            continue
        default:
            return []
        }
    }
    return selected
}

private struct ChargeSignMarker {
    /// The innermost font command over a leaf, as SwaTex's `layoutWithFont` applies it: a font reaches a leaf only
    /// through `.ordGroup` and `.supSub`; any other node lays its subtree out in the default font. The marker's
    /// `.color` is such a node, so a marked leaf carries its font inside the marker.
    enum FontWrapper {
        case font(String)
        case text(String?)
    }

    struct Context {
        var inPhantom = false
        var inChargeSuperscript = false
        var font: FontWrapper?
    }

    private(set) var markedLeaves = 0

    mutating func mark(_ nodes: [ParseNode], _ context: Context) -> [ParseNode] {
        nodes.map { mark($0, context) }
    }

    private mutating func mark(_ node: ParseNode?, _ context: Context) -> ParseNode? {
        node.map { mark($0, context) }
    }

    private mutating func markLeaf(_ node: ParseNode, text: String, _ context: Context) -> ParseNode {
        guard text == "+" || text == "-" || text == "\u{2212}", !context.inPhantom, context.inChargeSuperscript
        else { return node }
        markedLeaves += 1
        let leaf: ParseNode
        switch context.font {
        case nil:
            leaf = node
        case let .font(font):
            leaf = ParseNode(.font(font: font, body: node), mode: node.mode, loc: node.loc)
        case let .text(font):
            leaf = ParseNode(.text(body: [node], font: font), mode: node.mode, loc: node.loc)
        }
        return ParseNode(.color(color: chargeSignMarkerHex, body: [leaf]), mode: node.mode, loc: node.loc)
    }

    mutating func mark(_ node: ParseNode, _ outer: Context) -> ParseNode {
        var context = outer
        context.font = nil
        var phantom = context
        phantom.inPhantom = true
        var out = node
        switch node.kind {
        case let .atom(_, text), let .mathOrd(text), let .textOrd(text):
            return markLeaf(node, text: text, outer)
        case .opToken, .accentToken, .spacing, .colorToken, .size, .delimSizing, .leftRightRight, .middle, .rule,
             .kern, .environment, .cr, .infix, .internalNode, .verb, .url, .raw, .noNumber, .includeGraphics:
            return node
        case let .supSub(base, sup, sub):
            var supContext = outer
            supContext.inChargeSuperscript = Self.isChargeAnchor(base)
            var subContext = outer
            subContext.inChargeSuperscript = false
            out.kind = .supSub(base: mark(base, outer), sup: mark(sup, supContext), sub: mark(sub, subContext))
        case let .phantom(body):
            out.kind = .phantom(body: mark(body, phantom))
        case let .vphantom(body):
            out.kind = .vphantom(body: mark(body, phantom))
        case let .ordGroup(body, semisimple):
            out.kind = .ordGroup(body: mark(body, outer), semisimple: semisimple)
        case let .genfrac(continued, numer, denom, hasBarLine, leftDelim, rightDelim, barSize):
            out.kind = .genfrac(
                continued: continued, numer: mark(numer, context), denom: mark(denom, context),
                hasBarLine: hasBarLine, leftDelim: leftDelim, rightDelim: rightDelim, barSize: barSize)
        case let .sqrt(body, index):
            out.kind = .sqrt(body: mark(body, context), index: mark(index, context))
        case let .accent(label, isStretchy, isShifty, base):
            out.kind = .accent(label: label, isStretchy: isStretchy, isShifty: isShifty, base: mark(base, context))
        case let .accentUnder(label, isStretchy, isShifty, base):
            out.kind = .accentUnder(
                label: label, isStretchy: isStretchy, isShifty: isShifty, base: mark(base, context))
        case let .op(limits, alwaysHandleSupSub, suppressBaseShift, parentIsSupSub, symbol, name, body):
            out.kind = .op(
                limits: limits, alwaysHandleSupSub: alwaysHandleSupSub, suppressBaseShift: suppressBaseShift,
                parentIsSupSub: parentIsSupSub, symbol: symbol, name: name, body: body.map { mark($0, context) })
        case let .operatorName(body, alwaysHandleSupSub, limits, parentIsSupSub):
            out.kind = .operatorName(
                body: mark(body, context), alwaysHandleSupSub: alwaysHandleSupSub, limits: limits,
                parentIsSupSub: parentIsSupSub)
        case let .font(font, body):
            var inner = outer
            inner.font = .font(font)
            out.kind = .font(font: font, body: mark(body, inner))
        case let .text(body, font):
            var inner = outer
            inner.font = .text(font)
            out.kind = .text(body: mark(body, inner), font: font)
        case let .color(color, body):
            out.kind = .color(color: color, body: mark(body, context))
        case let .styling(style, body):
            out.kind = .styling(style: style, body: mark(body, context))
        case let .sizing(size, body):
            out.kind = .sizing(size: size, body: mark(body, context))
        case let .leftRight(body, left, right, rightColor):
            out.kind = .leftRight(body: mark(body, context), left: left, right: right, rightColor: rightColor)
        case let .overline(body):
            out.kind = .overline(body: mark(body, context))
        case let .underline(body):
            out.kind = .underline(body: mark(body, context))
        case let .smash(body, smashHeight, smashDepth):
            out.kind = .smash(body: mark(body, context), smashHeight: smashHeight, smashDepth: smashDepth)
        case let .mclass(mclass, body, isCharacterBox):
            out.kind = .mclass(mclass: mclass, body: mark(body, context), isCharacterBox: isCharacterBox)
        case var .array(info):
            info.body = info.body.map { mark($0, context) }
            out.kind = .array(info)
        case let .href(href, body):
            out.kind = .href(href: href, body: mark(body, context))
        case let .hbox(body):
            out.kind = .hbox(body: mark(body, context))
        case let .horizBrace(label, isOver, base):
            out.kind = .horizBrace(label: label, isOver: isOver, base: mark(base, context))
        case let .enclose(label, backgroundColor, borderColor, body):
            out.kind = .enclose(
                label: label, backgroundColor: backgroundColor, borderColor: borderColor, body: mark(body, context))
        case let .lap(alignment, body):
            out.kind = .lap(alignment: alignment, body: mark(body, context))
        case let .mathChoice(display, text, script, scriptscript):
            out.kind = .mathChoice(
                display: mark(display, context), text: mark(text, context), script: mark(script, context),
                scriptscript: mark(scriptscript, context))
        case let .raiseBox(dy, body):
            out.kind = .raiseBox(dy: dy, body: mark(body, context))
        case let .vcenter(body):
            out.kind = .vcenter(body: mark(body, context))
        case let .xArrow(label, body, below):
            out.kind = .xArrow(label: label, body: mark(body, context), below: mark(below, context))
        case let .pmb(mclass, body):
            out.kind = .pmb(mclass: mclass, body: mark(body, context))
        case let .tag(body, tag):
            out.kind = .tag(body: mark(body, context), tag: mark(tag, context))
        case let .html(attributes, body):
            out.kind = .html(attributes: attributes, body: mark(body, context))
        case let .htmlMathML(html, mathml):
            out.kind = .htmlMathML(html: mark(html, context), mathml: mathml)
        case let .cdLabel(side, label):
            out.kind = .cdLabel(side: side, label: mark(label, context))
        case let .cdLabelParent(fragment):
            out.kind = .cdLabelParent(fragment: mark(fragment, context))
        case let .cdArrow(direction, labelAbove, labelBelow):
            out.kind = .cdArrow(
                direction: direction, labelAbove: mark(labelAbove, context), labelBelow: mark(labelBelow, context))
        case let .proofTree(tree):
            out.kind = .proofTree(tree: mark(tree, context))
        }
        return out
    }

    private mutating func mark(_ branch: ProofBranch, _ context: Context) -> ProofBranch {
        var out = branch
        out.conclusion = mark(branch.conclusion, context)
        out.premises = branch.premises.map { mark($0, context) }
        out.leftLabel = branch.leftLabel.map { mark($0, context) }
        out.rightLabel = branch.rightLabel.map { mark($0, context) }
        return out
    }

    /// `{\vphantom{X}}` as mhchem writes it, matching the web's `.mord.rlap` "X" check: the base is the phantom
    /// itself or a group holding it as a direct child.
    private static func isChargeAnchor(_ base: ParseNode?) -> Bool {
        guard let base else { return false }
        if isPhantomX(base) { return true }
        if case let .ordGroup(body, _) = base.kind { return body.contains(where: isPhantomX) }
        return false
    }

    private static func isPhantomX(_ node: ParseNode) -> Bool {
        guard case let .vphantom(body) = node.kind else { return false }
        return text(of: body) == "X"
    }

    private static func text(of node: ParseNode) -> String? {
        switch node.kind {
        case let .mathOrd(text), let .textOrd(text):
            text
        case let .ordGroup(body, _) where body.count == 1:
            text(of: body[0])
        default:
            nil
        }
    }
}

/// One bold charge sign, drawn from its outline instead of by CoreText: filled and stroked along the same path so the
/// stroke is centred on the glyph as drawn (CoreText snaps glyph origins to the pixel grid, the outline does not),
/// in the glyph's colour, `max(0.03 em, 0.5 pt)` thick where em is the sign's own font size
/// (`-webkit-text-stroke: max(0.03em, 0.5px) currentColor` on the web).
struct ChargeSignGlyph {
    /// Index of the `.glyphPath` item in the display list that this glyph replaces.
    let item: Int
    /// Glyph outline in formula points, origin at the top-left of the rendered box, y down.
    let outline: CGPath
    let strokeWidth: CGFloat
    let color: CGColor

    /// Geometric glyph box grown by half the stroke on each side: everything the sign can paint (P2-D-97).
    var inkBounds: CGRect {
        outline.boundingBoxOfPath.insetBy(dx: -strokeWidth / 2, dy: -strokeWidth / 2)
    }
}

extension ChargeSignLayout {
    func boldGlyphs(options: RenderOptions) -> [ChargeSignGlyph] {
        chargeSigns.sorted().compactMap { index in
            guard case let .glyphPath(x, y, scale, font, charCode, color) = list.items[index] else { return nil }
            let fontId = FontId(rawValue: font) ?? .mainRegular
            let glyphSize = CGFloat(scale) * options.fontSize
            let ctFont = KaTeXFontProvider.shared.font(for: fontId, size: glyphSize)
            var units = Array(String(Character(fontId.ttfGlyphScalar(forDisplayCharCode: charCode))).utf16)
            var glyphs = [CGGlyph](repeating: 0, count: units.count)
            guard CTFontGetGlyphsForCharacters(ctFont, &units, &glyphs, units.count),
                  let glyphOutline = CTFontCreatePathForGlyph(ctFont, glyphs[0], nil)
            else { return nil }
            var placement = CGAffineTransform(
                translationX: CGFloat(x) * options.fontSize + options.padding,
                y: CGFloat(y) * options.fontSize + options.padding
            ).scaledBy(x: 1, y: -1)
            guard let outline = glyphOutline.copy(using: &placement) else { return nil }
            return ChargeSignGlyph(
                item: index,
                outline: outline,
                strokeWidth: max(0.03 * glyphSize, 0.5),
                color: CGColor(
                    srgbRed: CGFloat(color.r), green: CGFloat(color.g), blue: CGFloat(color.b),
                    alpha: CGFloat(color.a)))
        }
    }
}
