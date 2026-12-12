import SwiftUI
import UIKit

enum RichDynamicTypeFont {
    static let maxScaleFactor: CGFloat = 2.0

    static func scaledBodyPointSize(
        baseSize: CGFloat = 17,
        traitCollection: UITraitCollection
    ) -> CGFloat {
        let metrics = UIFontMetrics(forTextStyle: .body)
        let scaled = metrics.scaledValue(for: baseSize, compatibleWith: traitCollection)
        return min(scaled, baseSize * maxScaleFactor)
    }

    static func scaledFont(
        baseSize: CGFloat = 17,
        style: RichTextStyle = [],
        textStyle: UIFont.TextStyle = .body,
        monospaced: Bool = false,
        tabularDigits: Bool = false,
        traitCollection: UITraitCollection
    ) -> UIFont {
        let metrics = UIFontMetrics(forTextStyle: textStyle)
        let scaledSize = min(
            metrics.scaledValue(for: baseSize, compatibleWith: traitCollection),
            baseSize * maxScaleFactor
        )
        let effectiveSize = (style.contains(.subscript) || style.contains(.superscript))
            ? max(scaledSize * 0.72, 9)
            : scaledSize

        var font: UIFont
        if monospaced {
            let weight: UIFont.Weight = style.contains(.bold) ? .semibold : .regular
            font = UIFont.monospacedSystemFont(ofSize: effectiveSize, weight: weight)
        } else {
            let weight: UIFont.Weight = style.contains(.bold) ? .semibold : .regular
            font = UIFont.systemFont(ofSize: effectiveSize, weight: weight)
        }

        var traits: UIFontDescriptor.SymbolicTraits = []
        if style.contains(.bold) { traits.insert(.traitBold) }
        if style.contains(.italic) { traits.insert(.traitItalic) }
        if !traits.isEmpty, let descriptor = font.fontDescriptor.withSymbolicTraits(traits) {
            font = UIFont(descriptor: descriptor, size: effectiveSize)
        }

        if tabularDigits {
            let featureSettings: [[UIFontDescriptor.FeatureKey: Int]] = [
                [
                    .type: kNumberSpacingType,
                    .selector: kMonospacedNumbersSelector
                ]
            ]
            let descriptor = font.fontDescriptor.addingAttributes([.featureSettings: featureSettings])
            font = UIFont(descriptor: descriptor, size: effectiveSize)
        }

        return font
    }
}

final class FormulaTextAttachment: NSTextAttachment {
    let formulaSource: String
    let formulaAscent: CGFloat
    let formulaDescent: CGFloat

    init(
        image: UIImage,
        width: CGFloat,
        ascent: CGFloat,
        descent: CGFloat,
        delimitedSource: String
    ) {
        self.formulaSource = delimitedSource
        self.formulaAscent = ascent
        self.formulaDescent = descent
        super.init(data: nil, ofType: nil)
        self.image = image
        self.bounds = CGRect(x: 0, y: -descent, width: width, height: ascent + descent)
        self.accessibilityLabel = delimitedSource
    }

    required init?(coder: NSCoder) {
        nil
    }
}

enum InlineImageAttachmentState: Equatable, Sendable {
    case loading
    case loaded
    case failed
}

enum InlineImageResolvedState: Equatable, @unchecked Sendable {
    case loading
    case loaded(UIImage, ImageInkTone?)
    case failed

    static func == (lhs: InlineImageResolvedState, rhs: InlineImageResolvedState) -> Bool {
        switch (lhs, rhs) {
        case (.loading, .loading), (.failed, .failed):
            return true
        case let (.loaded(lImg, lTone), .loaded(rImg, rTone)):
            return lImg === rImg && lTone == rTone
        default:
            return false
        }
    }
}

final class InlineImageTextAttachment: NSTextAttachment {
    let imageData: RichImageData
    let displaySize: CGSize
    let loadState: InlineImageAttachmentState
    let plateColor: UIColor?
    let errorMessage: String?
    let onRetry: (@MainActor () -> Void)?

    var isRetryable: Bool {
        onRetry != nil
    }

    init(
        imageData: RichImageData,
        renderedImage: UIImage,
        displaySize: CGSize,
        baseFont: UIFont,
        loadState: InlineImageAttachmentState,
        plateColor: UIColor? = nil,
        errorMessage: String? = nil,
        onRetry: (@MainActor () -> Void)? = nil
    ) {
        let retryable: Bool = {
            if case .blocked = imageData.ref {
                return false
            }
            return loadState == .failed && onRetry != nil
        }()
        self.imageData = imageData
        self.displaySize = displaySize
        self.loadState = loadState
        self.plateColor = plateColor
        self.errorMessage = errorMessage
        self.onRetry = retryable ? onRetry : nil
        super.init(data: nil, ofType: nil)
        self.allowsTextAttachmentView = false
        self.image = renderedImage
        let yOffset = -((displaySize.height - baseFont.capHeight) / 2)
        self.bounds = CGRect(x: 0, y: yOffset, width: displaySize.width, height: displaySize.height)
        let trimmedAlt = imageData.alt.trimmingCharacters(in: .whitespacesAndNewlines)
        switch loadState {
        case .loading, .loaded:
            self.accessibilityLabel = trimmedAlt
        case .failed:
            if let errorMessage, !errorMessage.isEmpty {
                self.accessibilityLabel = trimmedAlt.isEmpty ? errorMessage : "\(trimmedAlt). \(errorMessage)"
            } else {
                self.accessibilityLabel = trimmedAlt
            }
        }
    }

    required init?(coder: NSCoder) {
        nil
    }
}

/// Transparent retry target laid over a failed inline image; the attachment itself draws the error badge.
/// RichTextKitTextView positions it from the attachment frame because on iOS 26 the non-editable
/// UITextView never mounted an NSTextAttachmentViewProvider view for this attachment (UNI-3250).
/// It claims touches only inside its own frame; RichTextKitTextView.hitTest grants the 44 pt minimum target
/// where no text, slot or other image competes for the touch.
@MainActor
final class InlineImageRetryButton: UIButton {
    let attachment: InlineImageTextAttachment

    init(attachment: InlineImageTextAttachment) {
        self.attachment = attachment
        super.init(frame: CGRect(origin: .zero, size: attachment.displaySize))
        backgroundColor = .clear
        layer.cornerRadius = 6
        isAccessibilityElement = true
        accessibilityTraits = .button
        accessibilityIdentifier = "richContent.image.error"
        accessibilityLabel = attachment.accessibilityLabel
        addTarget(self, action: #selector(handleTap), for: .touchUpInside)
    }

    required init?(coder: NSCoder) {
        nil
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? UIColor.label.withAlphaComponent(0.12) : .clear
        }
    }

    @objc private func handleTap() {
        attachment.onRetry?()
    }

    override func accessibilityActivate() -> Bool {
        attachment.onRetry?()
        return true
    }
}

final class SlotTextAttachment: NSTextAttachment {
    static let utiType = "vn.unicom.thi360.richcontent.slot"

    private static let registerOnce: Void = {
        NSTextAttachment.registerViewProviderClass(
            SlotTextAttachmentViewProvider.self,
            forFileType: SlotTextAttachment.utiType
        )
    }()

    let slotID: String
    let referenceFont: UIFont
    weak var slotHostPool: RichSlotHostPool?

    init(slotID: String, referenceFont: UIFont, slotHostPool: RichSlotHostPool) {
        _ = Self.registerOnce
        self.slotID = slotID
        self.referenceFont = referenceFont
        self.slotHostPool = slotHostPool
        super.init(data: Data(slotID.utf8), ofType: Self.utiType)
        self.allowsTextAttachmentView = true
    }

    required init?(coder: NSCoder) {
        nil
    }

    override func viewProvider(
        for parentView: UIView?,
        location: any NSTextLocation,
        textContainer: NSTextContainer?
    ) -> NSTextAttachmentViewProvider? {
        SlotTextAttachmentViewProvider(
            textAttachment: self,
            parentView: parentView,
            textLayoutManager: textContainer?.textLayoutManager,
            location: location
        )
    }
}

final class SlotTextAttachmentViewProvider: NSTextAttachmentViewProvider {
    override init(
        textAttachment: NSTextAttachment,
        parentView: UIView?,
        textLayoutManager: NSTextLayoutManager?,
        location: any NSTextLocation
    ) {
        super.init(
            textAttachment: textAttachment,
            parentView: parentView,
            textLayoutManager: textLayoutManager,
            location: location
        )
        tracksTextAttachmentViewBounds = true
    }

    override func loadView() {
        guard let attachment = textAttachment as? SlotTextAttachment,
              let pool = attachment.slotHostPool
        else {
            view = UIView(frame: CGRect(x: 0, y: 0, width: 64, height: 28))
            return
        }
        let hosted = MainActor.assumeIsolated {
            pool.hostedView(for: attachment.slotID)
        }
        view = hosted
    }

    override func attachmentBounds(
        for attributes: [NSAttributedString.Key: Any],
        location: any NSTextLocation,
        textContainer: NSTextContainer?,
        proposedLineFragment: CGRect,
        position: CGPoint
    ) -> CGRect {
        guard let attachment = textAttachment as? SlotTextAttachment,
              let pool = attachment.slotHostPool
        else {
            return CGRect(x: 0, y: -4, width: 64, height: 28)
        }
        let maxW = max((textContainer?.size.width ?? 320) - 4, 60)
        let size = MainActor.assumeIsolated {
            pool.measure(slotID: attachment.slotID, maxWidth: maxW)
        }
        let font = attachment.referenceFont
        let yOffset = -((size.height - font.capHeight) / 2)
        return CGRect(x: 0, y: yOffset, width: size.width, height: size.height)
    }
}

@MainActor
private final class SlotHostBox: ObservableObject {
    @Published var content: AnyView
    init(content: AnyView) {
        self.content = content
    }
}

private struct SlotHostRootView: View {
    @ObservedObject var box: SlotHostBox
    var body: some View {
        box.content
    }
}

@MainActor
final class RichSlotHostPool {
    private struct Entry {
        let box: SlotHostBox
        let controller: UIHostingController<SlotHostRootView>
    }

    private var factories: [String: () -> AnyView] = [:]
    private var entries: [String: Entry] = [:]
    private var cachedSizes: [String: (widthHalfPt: Int, size: CGSize)] = [:]

    func updateFactories(
        _ newFactories: [String: () -> AnyView],
        forceUpdateFocusedSlots: Bool = false
    ) {
        self.factories = newFactories
        if forceUpdateFocusedSlots {
            cachedSizes.removeAll()
        }
        for (id, entry) in entries {
            if let factory = newFactories[id] {
                if forceUpdateFocusedSlots || !Self.containsFirstResponder(entry.controller.view) {
                    entry.box.content = factory()
                    cachedSizes.removeValue(forKey: id)
                }
            }
        }
        for id in Array(entries.keys) where newFactories[id] == nil {
            entries.removeValue(forKey: id)
            cachedSizes.removeValue(forKey: id)
        }
    }

    func hostedView(for slotID: String) -> UIView {
        if let existing = entries[slotID] {
            return existing.controller.view
        }
        let box = SlotHostBox(content: factories[slotID]?() ?? AnyView(EmptyView()))
        let controller = UIHostingController(rootView: SlotHostRootView(box: box))
        controller.view.backgroundColor = .clear
        entries[slotID] = Entry(box: box, controller: controller)
        return controller.view
    }

    func mountedView(for slotID: String) -> UIView? {
        entries[slotID]?.controller.view
    }

    func measure(slotID: String, maxWidth: CGFloat) -> CGSize {
        let widthKey = Int((maxWidth * 2).rounded())
        if let cached = cachedSizes[slotID], cached.widthHalfPt == widthKey {
            return cached.size
        }
        let hostView = hostedView(for: slotID)
        let target = CGSize(width: maxWidth, height: UIView.layoutFittingCompressedSize.height)
        let measured = hostView.systemLayoutSizeFitting(
            target,
            withHorizontalFittingPriority: .fittingSizeLevel,
            verticalFittingPriority: .fittingSizeLevel
        )
        let size = CGSize(
            width: min(max(measured.width, 44), maxWidth),
            height: max(measured.height, 28)
        )
        cachedSizes[slotID] = (widthKey, size)
        return size
    }

    private static func containsFirstResponder(_ view: UIView) -> Bool {
        if view.isFirstResponder { return true }
        for subview in view.subviews where containsFirstResponder(subview) {
            return true
        }
        return false
    }
}

final class RichTextKitTextView: UITextView {
    var hasInteractiveSlots = false {
        didSet {
            isAccessibilityElement = !hasInteractiveAttachments
        }
    }
    var hasRetryableInlineImages = false {
        didSet {
            isAccessibilityElement = !hasInteractiveAttachments
        }
    }
    private var hasInteractiveAttachments: Bool {
        hasInteractiveSlots || hasRetryableInlineImages
    }
    var customAccessibilityDescription: String = ""
    weak var slotHostPool: RichSlotHostPool?
    private(set) var attributedTextRebuildCount: Int = 0
    private var lastViewportBounds: CGSize = .zero

    /// Derived from `subviews` rather than stored: UIKit builds this view through `init(usingTextLayoutManager:)`,
    /// which skips Swift stored-property initializers, so a stored array would be uninitialized memory.
    private var inlineImageRetryButtons: [InlineImageRetryButton] {
        subviews.compactMap { $0 as? InlineImageRetryButton }
    }

    func recordAttributedTextRebuild() {
        attributedTextRebuildCount += 1
        lastViewportBounds = .zero
    }

    convenience init() {
        self.init(usingTextLayoutManager: true)
        isEditable = false
        isSelectable = false
        isScrollEnabled = false
        dataDetectorTypes = []
        backgroundColor = .clear
        textContainerInset = .zero
        textContainer.lineFragmentPadding = 0
        textContainer.lineBreakMode = .byWordWrapping
        adjustsFontForContentSizeCategory = false
        setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        setContentHuggingPriority(.required, for: .vertical)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        if hasInteractiveSlots && lastViewportBounds != bounds.size && bounds.width > 0 && bounds.height > 0 {
            lastViewportBounds = bounds.size
            textLayoutManager?.textViewportLayoutController.layoutViewport()
        }
        layoutInlineImageRetryButtons()
    }

    override func hitTest(_ point: CGPoint, with event: UIEvent?) -> UIView? {
        guard hasInteractiveAttachments, bounds.contains(point) else { return nil }
        let retryButtons = retryButtonsInContentOrder()
        if let direct = retryButtons.first(where: { $0.frame.contains(point) }) {
            return direct
        }
        if let extended = extendedRetryTarget(at: point, among: retryButtons) {
            return extended
        }
        guard hasInteractiveSlots else { return nil }
        let hit = super.hitTest(point, with: event)
        return hit === self ? nil : hit
    }

    override var isAccessibilityElement: Bool {
        get { !hasInteractiveAttachments }
        set { super.isAccessibilityElement = newValue }
    }

    override var accessibilityLabel: String? {
        get { customAccessibilityDescription.isEmpty ? super.accessibilityLabel : customAccessibilityDescription }
        set { customAccessibilityDescription = newValue ?? "" }
    }

    override var accessibilityElements: [Any]? {
        get {
            guard hasInteractiveAttachments else { return nil }
            var elements: [Any] = []
            if !customAccessibilityDescription.isEmpty {
                let textElement = UIAccessibilityElement(accessibilityContainer: self)
                textElement.accessibilityLabel = customAccessibilityDescription
                textElement.accessibilityFrameInContainerSpace = bounds
                textElement.accessibilityTraits = .staticText
                elements.append(textElement)
            }
            let retryButtons = retryButtonsByAttachment()
            for item in interactiveAttachmentsInContentOrder() {
                switch item {
                case let .slot(slotID):
                    if let slotView = slotHostPool?.mountedView(for: slotID) {
                        elements.append(contentsOf: Self.collectAccessibleElements(from: slotView))
                    }
                case let .retryImage(attachment):
                    if let button = retryButtons[ObjectIdentifier(attachment)] {
                        elements.append(button)
                    }
                }
            }
            return elements
        }
        set {
            super.accessibilityElements = newValue
        }
    }

    private enum InteractiveAttachment {
        case slot(String)
        case retryImage(InlineImageTextAttachment)
    }

    private static let minimumRetryTargetSide: CGFloat = 44

    private func layoutInlineImageRetryButtons() {
        var reusable = retryButtonsByAttachment()
        for (attachment, frame) in retryableInlineImageFrames() {
            let button = reusable.removeValue(forKey: ObjectIdentifier(attachment))
                ?? InlineImageRetryButton(attachment: attachment)
            button.frame = frame
            if button.superview !== self {
                addSubview(button)
            }
        }
        for stale in reusable.values {
            stale.removeFromSuperview()
        }
    }

    private func retryButtonsByAttachment() -> [ObjectIdentifier: InlineImageRetryButton] {
        var buttons: [ObjectIdentifier: InlineImageRetryButton] = [:]
        for button in inlineImageRetryButtons {
            buttons[ObjectIdentifier(button.attachment)] = button
        }
        return buttons
    }

    private func interactiveAttachmentsInContentOrder() -> [InteractiveAttachment] {
        guard textStorage.length > 0 else { return [] }
        var items: [InteractiveAttachment] = []
        textStorage.enumerateAttribute(.attachment, in: NSRange(location: 0, length: textStorage.length)) { value, _, _ in
            if let slot = value as? SlotTextAttachment {
                items.append(.slot(slot.slotID))
            } else if let image = value as? InlineImageTextAttachment, image.isRetryable {
                items.append(.retryImage(image))
            }
        }
        return items
    }

    private func retryButtonsInContentOrder() -> [InlineImageRetryButton] {
        guard hasRetryableInlineImages else { return [] }
        let buttons = retryButtonsByAttachment()
        return interactiveAttachmentsInContentOrder().compactMap { item in
            guard case let .retryImage(attachment) = item else { return nil }
            return buttons[ObjectIdentifier(attachment)]
        }
    }

    /// The 44 pt minimum target only covers space no laid-out line occupies, so neighbouring glyphs and slots keep
    /// their own touches. Where several targets overlap, the nearest badge wins, then the earlier one in the text.
    private func extendedRetryTarget(at point: CGPoint, among buttons: [InlineImageRetryButton]) -> InlineImageRetryButton? {
        let candidates = buttons.filter { Self.minimumRetryTarget(around: $0.frame).contains(point) }
        guard !candidates.isEmpty, !isOnLaidOutLine(point) else { return nil }
        return candidates.min { Self.distance(from: point, to: $0.frame) < Self.distance(from: point, to: $1.frame) }
    }

    private func isOnLaidOutLine(_ point: CGPoint) -> Bool {
        guard let layoutManager = textLayoutManager else { return false }
        let containerPoint = CGPoint(x: point.x - textContainerInset.left, y: point.y - textContainerInset.top)
        var onLine = false
        layoutManager.enumerateTextLayoutFragments(from: layoutManager.documentRange.location, options: [.ensuresLayout]) { fragment in
            let origin = fragment.layoutFragmentFrame.origin
            onLine = fragment.textLineFragments.contains {
                $0.typographicBounds.offsetBy(dx: origin.x, dy: origin.y).contains(containerPoint)
            }
            return !onLine
        }
        return onLine
    }

    private static func minimumRetryTarget(around frame: CGRect) -> CGRect {
        frame.insetBy(
            dx: -max((minimumRetryTargetSide - frame.width) / 2, 0),
            dy: -max((minimumRetryTargetSide - frame.height) / 2, 0)
        )
    }

    private static func distance(from point: CGPoint, to rect: CGRect) -> CGFloat {
        hypot(max(rect.minX - point.x, 0, point.x - rect.maxX), max(rect.minY - point.y, 0, point.y - rect.maxY))
    }

    private func retryableInlineImageFrames() -> [(InlineImageTextAttachment, CGRect)] {
        guard hasRetryableInlineImages, let layoutManager = textLayoutManager, textStorage.length > 0 else { return [] }
        var frames: [(InlineImageTextAttachment, CGRect)] = []
        let documentStart = layoutManager.documentRange.location
        textStorage.enumerateAttribute(.attachment, in: NSRange(location: 0, length: textStorage.length)) { value, range, _ in
            guard let attachment = value as? InlineImageTextAttachment,
                  attachment.isRetryable,
                  let location = layoutManager.location(documentStart, offsetBy: range.location)
            else { return }
            layoutManager.ensureLayout(for: NSTextRange(location: location))
            guard let fragment = layoutManager.textLayoutFragment(for: location) else { return }
            let frame = fragment.frameForTextAttachment(at: location)
            guard frame.width > 0, frame.height > 0 else { return }
            let origin = fragment.layoutFragmentFrame.origin
            frames.append((attachment, frame.offsetBy(dx: origin.x + textContainerInset.left, dy: origin.y + textContainerInset.top)))
        }
        return frames
    }

    private static func collectAccessibleElements(from view: UIView) -> [Any] {
        guard !view.isHidden, view.alpha > 0.01 else { return [] }
        if view.isAccessibilityElement {
            return [view]
        }
        if let explicit = view.accessibilityElements, !explicit.isEmpty {
            return explicit
        }
        var found: [Any] = []
        for subview in view.subviews {
            found.append(contentsOf: collectAccessibleElements(from: subview))
        }
        return found.isEmpty ? [view] : found
    }
}

struct RichParagraphSegment: Equatable {
    enum Kind: Equatable {
        case textRun([RichInline])
        case overflowFormula(Formula)
    }
    let kind: Kind
}

enum RichInlineBuilder {
    static func segmentInlines(
        _ inlines: [RichInline],
        availableWidth: CGFloat,
        pointSize: CGFloat,
        textColor: UIColor,
        formulaEngine: any FormulaEngine
    ) -> [RichParagraphSegment] {
        var segments: [RichParagraphSegment] = []
        var buffer: [RichInline] = []

        func flush() {
            if !buffer.isEmpty {
                segments.append(RichParagraphSegment(kind: .textRun(buffer)))
                buffer.removeAll(keepingCapacity: true)
            }
        }

        for inline in inlines {
            switch inline {
            case let .formula(formula):
                if formula.display == .block {
                    flush()
                    segments.append(RichParagraphSegment(kind: .overflowFormula(formula)))
                } else if availableWidth > 0 {
                    let rendered = formulaEngine.render(formula, pointSize: pointSize, color: textColor)
                    switch rendered {
                    case let .rendered(_, width, _, _):
                        if width > availableWidth {
                            flush()
                            segments.append(RichParagraphSegment(kind: .overflowFormula(formula)))
                        } else {
                            buffer.append(inline)
                        }
                    case let .unsupported(source):
                        let badgeWidth = measureFallbackBadgeWidth(source: source, pointSize: pointSize)
                        if badgeWidth > availableWidth {
                            flush()
                            segments.append(RichParagraphSegment(kind: .overflowFormula(formula)))
                        } else {
                            buffer.append(inline)
                        }
                    }
                } else {
                    buffer.append(inline)
                }

            default:
                buffer.append(inline)
            }
        }

        flush()
        return segments
    }

    @MainActor
    static func buildAttributedString(
        from inlines: [RichInline],
        baseSize: CGFloat,
        textStyle: UIFont.TextStyle,
        textColor: UIColor,
        alignment: NSTextAlignment,
        lineSpacing: CGFloat,
        tabularDigits: Bool,
        blankNumbers: [Int],
        tokens: RichContentTokens,
        traitCollection: UITraitCollection,
        formulaEngine: any FormulaEngine,
        slotHostPool: RichSlotHostPool,
        maxAttachmentWidth: CGFloat,
        assets: AttemptAssetSource? = nil,
        inlineImages: [AttemptAssetRef: InlineImageResolvedState] = [:],
        locale: AppLocale = .vi,
        onRetryImage: (@MainActor (AttemptAssetRef) -> Void)? = nil
    ) -> (attributed: NSAttributedString, accessibilityText: String, hasSlots: Bool, hasRetryableInlineImages: Bool) {
        let output = NSMutableAttributedString()
        var a11yParts: [String] = []
        var hasSlots = false
        var hasRetryableInlineImages = false

        let baseFont = RichDynamicTypeFont.scaledFont(
            baseSize: baseSize,
            style: [],
            textStyle: textStyle,
            tabularDigits: tabularDigits,
            traitCollection: traitCollection
        )
        let paragraphStyle = NSMutableParagraphStyle()
        paragraphStyle.alignment = alignment
        paragraphStyle.lineSpacing = lineSpacing
        paragraphStyle.lineBreakMode = .byWordWrapping

        for inline in inlines {
            switch inline {
            case let .text(string, style):
                let font = RichDynamicTypeFont.scaledFont(
                    baseSize: baseSize,
                    style: style,
                    textStyle: textStyle,
                    tabularDigits: tabularDigits,
                    traitCollection: traitCollection
                )
                var attrs: [NSAttributedString.Key: Any] = [
                    .font: font,
                    .foregroundColor: textColor,
                    .paragraphStyle: paragraphStyle
                ]
                if style.contains(.underline) {
                    attrs[.underlineStyle] = NSUnderlineStyle.single.rawValue
                }
                if style.contains(.strikethrough) {
                    attrs[.strikethroughStyle] = NSUnderlineStyle.single.rawValue
                }
                if style.contains(.subscript) {
                    attrs[.baselineOffset] = -(baseFont.pointSize * 0.22)
                } else if style.contains(.superscript) {
                    attrs[.baselineOffset] = baseFont.pointSize * 0.34
                }
                output.append(NSAttributedString(string: string, attributes: attrs))
                a11yParts.append(string)

            case .lineBreak:
                output.append(NSAttributedString(
                    string: "\n",
                    attributes: [.font: baseFont, .paragraphStyle: paragraphStyle]
                ))
                a11yParts.append("\n")

            case let .formula(formula):
                let rendered = formulaEngine.render(
                    formula,
                    pointSize: baseFont.pointSize,
                    color: textColor
                )
                switch rendered {
                case let .rendered(image, width, ascent, descent):
                    let attachment = FormulaTextAttachment(
                        image: image,
                        width: width,
                        ascent: ascent,
                        descent: descent,
                        delimitedSource: formula.delimitedSource
                    )
                    let attrStr = NSMutableAttributedString(attachment: attachment)
                    attrStr.addAttribute(.paragraphStyle, value: paragraphStyle, range: NSRange(location: 0, length: 1))
                    output.append(attrStr)
                case let .unsupported(source):
                    let attachment = makeFallbackAttachment(
                        source: source,
                        baseFont: baseFont,
                        tokens: tokens,
                        scale: max(traitCollection.displayScale, 2.0)
                    )
                    let attrStr = NSMutableAttributedString(attachment: attachment)
                    attrStr.addAttribute(.paragraphStyle, value: paragraphStyle, range: NSRange(location: 0, length: 1))
                    output.append(attrStr)
                }
                a11yParts.append(formula.delimitedSource)

            case let .labeledUnderline(label, children):
                let plainChildren = extractPlainText(children)
                let attachment = makeLabeledUnderlineAttachment(
                    text: plainChildren,
                    label: label,
                    baseFont: baseFont,
                    textColor: textColor,
                    accentColor: tokens.primaryTextUIColor,
                    maxWidth: max(maxAttachmentWidth, 80),
                    scale: max(traitCollection.displayScale, 2.0)
                )
                let attrStr = NSMutableAttributedString(attachment: attachment)
                attrStr.addAttribute(.paragraphStyle, value: paragraphStyle, range: NSRange(location: 0, length: 1))
                output.append(attrStr)
                a11yParts.append("\(plainChildren) (\(label))")

            case let .blank(ordinal):
                let displayNumber = resolveBlankNumber(ordinal: ordinal, blankNumbers: blankNumbers)
                let chipText = "(\(displayNumber)) ____"
                let attachment = makeBlankChipAttachment(
                    text: chipText,
                    baseFont: baseFont,
                    tokens: tokens,
                    scale: max(traitCollection.displayScale, 2.0)
                )
                let attrStr = NSMutableAttributedString(attachment: attachment)
                attrStr.addAttribute(.paragraphStyle, value: paragraphStyle, range: NSRange(location: 0, length: 1))
                output.append(attrStr)
                a11yParts.append(chipText)

            case let .slot(id):
                hasSlots = true
                let attachment = SlotTextAttachment(
                    slotID: id,
                    referenceFont: baseFont,
                    slotHostPool: slotHostPool
                )
                let attrStr = NSMutableAttributedString(attachment: attachment)
                attrStr.addAttribute(.paragraphStyle, value: paragraphStyle, range: NSRange(location: 0, length: 1))
                output.append(attrStr)
                a11yParts.append("[\(id)]")

            case let .image(imageData):
                let resolvedState: InlineImageResolvedState = {
                    if let explicit = inlineImages[imageData.ref] {
                        return explicit
                    }
                    if case .blocked = imageData.ref {
                        return .failed
                    }
                    if let assets,
                       let cached = assets.cachedData(for: imageData.ref),
                       let uiImage = UIImage(data: cached)
                    {
                        let key = RichImageView.makeToneCacheKey(attemptId: assets.attemptId, ref: imageData.ref)
                        return .loaded(uiImage, ImageInkToneCache.shared.cachedTone(forKey: key))
                    }
                    return assets == nil ? .failed : .loading
                }()

                let attachmentMaxWidth = max(floor(maxAttachmentWidth), 1)
                let scale = max(traitCollection.displayScale, 2.0)
                let attachment: InlineImageTextAttachment
                switch resolvedState {
                case .loading:
                    attachment = makeLoadingInlineImageAttachment(
                        imageData: imageData,
                        baseFont: baseFont,
                        tokens: tokens,
                        maxWidth: attachmentMaxWidth,
                        scale: scale
                    )
                case let .loaded(uiImage, inkTone):
                    attachment = makeLoadedInlineImageAttachment(
                        imageData: imageData,
                        image: uiImage,
                        inkTone: inkTone,
                        baseFont: baseFont,
                        tokens: tokens,
                        maxWidth: attachmentMaxWidth,
                        scale: scale
                    )
                case .failed:
                    let retryHandler: (@MainActor () -> Void)? = onRetryImage.map { handler in
                        let ref = imageData.ref
                        return { handler(ref) }
                    }
                    attachment = makeFailedInlineImageAttachment(
                        imageData: imageData,
                        baseFont: baseFont,
                        tokens: tokens,
                        locale: locale,
                        maxWidth: attachmentMaxWidth,
                        scale: scale,
                        onRetry: retryHandler
                    )
                    if attachment.isRetryable {
                        hasRetryableInlineImages = true
                    }
                }

                let attrStr = NSMutableAttributedString(attachment: attachment)
                attrStr.addAttributes(
                    [.font: baseFont, .paragraphStyle: paragraphStyle],
                    range: NSRange(location: 0, length: 1)
                )
                output.append(attrStr)
                if let label = attachment.accessibilityLabel, !label.isEmpty {
                    a11yParts.append(label)
                }
            }
        }

        return (output, a11yParts.joined(), hasSlots, hasRetryableInlineImages)
    }

    static func measureFallbackBadgeWidth(source: String, pointSize: CGFloat) -> CGFloat {
        let monoFont = UIFont.monospacedSystemFont(ofSize: max(pointSize * 0.8125, 11), weight: .regular)
        let textSize = (source as NSString).size(withAttributes: [.font: monoFont])
        return ceil(textSize.width) + 14
    }

    private static func makeFallbackAttachment(
        source: String,
        baseFont: UIFont,
        tokens: RichContentTokens,
        scale: CGFloat
    ) -> NSTextAttachment {
        let monoFont = UIFont.monospacedSystemFont(ofSize: max(baseFont.pointSize * 0.8125, 11), weight: .regular)
        let attrs: [NSAttributedString.Key: Any] = [
            .font: monoFont,
            .foregroundColor: tokens.warningUIColor
        ]
        let textSize = (source as NSString).size(withAttributes: attrs)
        let padX: CGFloat = 6
        let padY: CGFloat = 2
        let size = CGSize(width: ceil(textSize.width) + padX * 2, height: ceil(textSize.height) + padY * 2)

        let format = UIGraphicsImageRendererFormat()
        format.scale = scale
        format.opaque = false
        let image = UIGraphicsImageRenderer(size: size, format: format).image { ctx in
            let rect = CGRect(origin: .zero, size: size).insetBy(dx: 0.5, dy: 0.5)
            let path = UIBezierPath(roundedRect: rect, cornerRadius: 4)
            tokens.warningBgUIColor.setFill()
            path.fill()
            tokens.warningUIColor.setStroke()
            path.lineWidth = 1
            path.stroke()
            (source as NSString).draw(at: CGPoint(x: padX, y: padY), withAttributes: attrs)
        }

        let attachment = NSTextAttachment()
        attachment.image = image
        let descent = max(-monoFont.descender + padY, 2)
        attachment.bounds = CGRect(x: 0, y: -descent, width: size.width, height: size.height)
        attachment.accessibilityLabel = source
        return attachment
    }

    private static func makeBlankChipAttachment(
        text: String,
        baseFont: UIFont,
        tokens: RichContentTokens,
        scale: CGFloat
    ) -> NSTextAttachment {
        let chipFont = UIFont.systemFont(ofSize: max(baseFont.pointSize * 0.8125, 12), weight: .semibold)
        let attrs: [NSAttributedString.Key: Any] = [
            .font: chipFont,
            .foregroundColor: tokens.infoUIColor
        ]
        let textSize = (text as NSString).size(withAttributes: attrs)
        let padX: CGFloat = 8
        let padY: CGFloat = 2
        let size = CGSize(
            width: ceil(textSize.width) + padX * 2,
            height: max(ceil(textSize.height) + padY * 2, 22)
        )

        let format = UIGraphicsImageRendererFormat()
        format.scale = scale
        format.opaque = false
        let image = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            let rect = CGRect(origin: .zero, size: size).insetBy(dx: 0.5, dy: 0.5)
            let path = UIBezierPath(roundedRect: rect, cornerRadius: 6)
            tokens.infoBgUIColor.setFill()
            path.fill()
            tokens.infoUIColor.setStroke()
            path.lineWidth = 1
            let pattern: [CGFloat] = [4, 2]
            path.setLineDash(pattern, count: pattern.count, phase: 0)
            path.stroke()

            let drawY = (size.height - textSize.height) / 2
            (text as NSString).draw(at: CGPoint(x: padX, y: drawY), withAttributes: attrs)
        }

        let attachment = NSTextAttachment()
        attachment.image = image
        let yOffset = -((size.height - baseFont.capHeight) / 2)
        attachment.bounds = CGRect(x: 0, y: yOffset, width: size.width, height: size.height)
        attachment.accessibilityLabel = text
        return attachment
    }

    private static func makeLabeledUnderlineAttachment(
        text: String,
        label: String,
        baseFont: UIFont,
        textColor: UIColor,
        accentColor: UIColor,
        maxWidth: CGFloat,
        scale: CGFloat
    ) -> NSTextAttachment {
        let textAttrs: [NSAttributedString.Key: Any] = [
            .font: baseFont,
            .foregroundColor: textColor
        ]
        let labelFont = UIFont.systemFont(ofSize: max(baseFont.pointSize * 0.65, 11), weight: .bold)
        let labelAttrs: [NSAttributedString.Key: Any] = [
            .font: labelFont,
            .foregroundColor: accentColor
        ]

        let rawTextSize = (text as NSString).boundingRect(
            with: CGSize(width: maxWidth, height: .greatestFiniteMagnitude),
            options: [.usesLineFragmentOrigin, .usesFontLeading],
            attributes: textAttrs,
            context: nil
        ).size
        let labelSize = (label as NSString).size(withAttributes: labelAttrs)

        let width = ceil(min(max(rawTextSize.width, labelSize.width) + 2, maxWidth))
        let textHeight = ceil(max(rawTextSize.height, baseFont.lineHeight))
        let underlineGap: CGFloat = 1.5
        let labelHeight = ceil(labelSize.height)
        let bottomPad: CGFloat = 2
        let totalHeight = textHeight + underlineGap + labelHeight + bottomPad

        let format = UIGraphicsImageRendererFormat()
        format.scale = scale
        format.opaque = false
        let image = UIGraphicsImageRenderer(size: CGSize(width: width, height: totalHeight), format: format).image { ctx in
            let textRect = CGRect(x: 0, y: 0, width: width, height: textHeight)
            (text as NSString).draw(
                with: textRect,
                options: [.usesLineFragmentOrigin, .usesFontLeading],
                attributes: textAttrs,
                context: nil
            )

            let underlineY = textHeight - 0.5
            ctx.cgContext.setStrokeColor(accentColor.cgColor)
            ctx.cgContext.setLineWidth(1.5)
            ctx.cgContext.move(to: CGPoint(x: 0, y: underlineY))
            ctx.cgContext.addLine(to: CGPoint(x: width, y: underlineY))
            ctx.cgContext.strokePath()

            let labelX = max((width - labelSize.width) / 2, 0)
            let labelY = textHeight + underlineGap
            (label as NSString).draw(at: CGPoint(x: labelX, y: labelY), withAttributes: labelAttrs)
        }

        let attachment = NSTextAttachment()
        attachment.image = image
        // Align the top text's baseline with surrounding text while extending descent below to reserve room for the label.
        let baselineFromTop = baseFont.ascender
        let descentBelowBaseline = max(totalHeight - baselineFromTop, 0)
        attachment.bounds = CGRect(x: 0, y: -descentBelowBaseline, width: width, height: totalHeight)
        attachment.accessibilityLabel = "\(text) (\(label))"
        return attachment
    }

    private static func makeLoadedInlineImageAttachment(
        imageData: RichImageData,
        image: UIImage,
        inkTone: ImageInkTone?,
        baseFont: UIFont,
        tokens: RichContentTokens,
        maxWidth: CGFloat,
        scale: CGFloat
    ) -> InlineImageTextAttachment {
        let displaySize = RichImageView.resolvedDisplaySize(
            sizing: .intrinsic,
            availableWidth: maxWidth,
            attributeWidth: imageData.width,
            attributeHeight: imageData.height,
            intrinsicPixelSize: RichImageView.pixelSize(of: image)
        )
        let plateColor = inkTone.flatMap { tokens.imagePlateUIColor(for: $0) }
        let renderedImage: UIImage
        if let plateColor {
            let format = UIGraphicsImageRendererFormat()
            format.scale = scale
            format.opaque = false
            renderedImage = UIGraphicsImageRenderer(size: displaySize, format: format).image { _ in
                let rect = CGRect(origin: .zero, size: displaySize)
                let path = UIBezierPath(roundedRect: rect, cornerRadius: 4)
                plateColor.setFill()
                path.fill()
                image.draw(in: rect)
            }
        } else {
            renderedImage = image
        }
        return InlineImageTextAttachment(
            imageData: imageData,
            renderedImage: renderedImage,
            displaySize: displaySize,
            baseFont: baseFont,
            loadState: .loaded,
            plateColor: plateColor
        )
    }

    private static func makeLoadingInlineImageAttachment(
        imageData: RichImageData,
        baseFont: UIFont,
        tokens: RichContentTokens,
        maxWidth: CGFloat,
        scale: CGFloat
    ) -> InlineImageTextAttachment {
        let size = RichImageView.resolvedDisplaySize(
            sizing: .intrinsic,
            availableWidth: maxWidth,
            attributeWidth: imageData.width,
            attributeHeight: imageData.height,
            intrinsicPixelSize: nil
        )
        let format = UIGraphicsImageRendererFormat()
        format.scale = scale
        format.opaque = false
        let image = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            let rect = CGRect(origin: .zero, size: size).insetBy(dx: 0.5, dy: 0.5)
            let path = UIBezierPath(roundedRect: rect, cornerRadius: 6)
            tokens.subtleUIColor.setFill()
            path.fill()
            tokens.borderUIColor.setStroke()
            path.lineWidth = 1
            path.stroke()
        }
        return InlineImageTextAttachment(
            imageData: imageData,
            renderedImage: image,
            displaySize: size,
            baseFont: baseFont,
            loadState: .loading
        )
    }

    private static func makeFailedInlineImageAttachment(
        imageData: RichImageData,
        baseFont: UIFont,
        tokens: RichContentTokens,
        locale: AppLocale,
        maxWidth: CGFloat,
        scale: CGFloat,
        onRetry: (@MainActor () -> Void)? = nil
    ) -> InlineImageTextAttachment {
        let errorMessage = RichContentStrings.imageLoadError(locale: locale)
        let trimmedAlt = imageData.alt.trimmingCharacters(in: .whitespacesAndNewlines)
        let displayText = trimmedAlt.isEmpty ? errorMessage : trimmedAlt

        let badgeFont = UIFont.systemFont(ofSize: max(baseFont.pointSize * 0.78, 12), weight: .regular)
        let textAttrs: [NSAttributedString.Key: Any] = [
            .font: badgeFont,
            .foregroundColor: tokens.textSecondaryUIColor
        ]
        let iconSide: CGFloat = 14
        let padX: CGFloat = 6
        let padY: CGFloat = 4
        let iconGap: CGFloat = 4
        let maxTextWidth = max(maxWidth - padX * 2 - iconSide - iconGap, 24)
        let rawTextSize = (displayText as NSString).size(withAttributes: textAttrs)
        let textWidth = min(ceil(rawTextSize.width), maxTextWidth)
        let textHeight = ceil(rawTextSize.height)
        let width = min(max(padX * 2 + iconSide + iconGap + textWidth, 32), max(maxWidth, 32))
        let height = max(max(textHeight, iconSide) + padY * 2, 24)
        let size = CGSize(width: width, height: height)

        let format = UIGraphicsImageRendererFormat()
        format.scale = scale
        format.opaque = false
        let image = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            let rect = CGRect(origin: .zero, size: size).insetBy(dx: 0.5, dy: 0.5)
            let path = UIBezierPath(roundedRect: rect, cornerRadius: 6)
            tokens.subtleUIColor.setFill()
            path.fill()
            tokens.borderStrongUIColor.setStroke()
            path.lineWidth = 1
            path.stroke()

            let iconRect = CGRect(
                x: padX,
                y: (size.height - iconSide) / 2,
                width: iconSide,
                height: iconSide
            )
            if let symbol = UIImage(systemName: "photo.badge.exclamationmark")?
                .withTintColor(tokens.textMutedUIColor, renderingMode: .alwaysOriginal)
            {
                symbol.draw(in: iconRect)
            }

            let textRect = CGRect(
                x: padX + iconSide + iconGap,
                y: (size.height - textHeight) / 2,
                width: max(size.width - (padX * 2 + iconSide + iconGap), 1),
                height: textHeight
            )
            let para = NSMutableParagraphStyle()
            para.lineBreakMode = .byTruncatingTail
            var drawAttrs = textAttrs
            drawAttrs[.paragraphStyle] = para
            (displayText as NSString).draw(in: textRect, withAttributes: drawAttrs)
        }

        return InlineImageTextAttachment(
            imageData: imageData,
            renderedImage: image,
            displaySize: size,
            baseFont: baseFont,
            loadState: .failed,
            errorMessage: errorMessage,
            onRetry: onRetry
        )
    }

    private static func extractPlainText(_ inlines: [RichInline]) -> String {
        inlines.map { item in
            switch item {
            case let .text(s, _): s
            case .lineBreak: " "
            case let .formula(f): f.delimitedSource
            case let .labeledUnderline(_, children): extractPlainText(children)
            case let .blank(ordinal): "(\(ordinal)) ____"
            case let .image(img): img.alt
            case let .slot(id): "[[\(id)]]"
            }
        }.joined()
    }
}

struct RichInlineTextRunView: View {
    let inlines: [RichInline]
    let baseSize: CGFloat
    let textStyle: UIFont.TextStyle
    let textColor: UIColor
    let alignment: NSTextAlignment
    let lineSpacing: CGFloat
    let tabularDigits: Bool
    let blankNumbers: [Int]
    var mode: RichContentMode = .answering
    let tokens: RichContentTokens
    let assets: AttemptAssetSource?
    let formulaEngine: any FormulaEngine
    let slots: [String: () -> AnyView]
    let locale: AppLocale
    let availableWidth: CGFloat

    @State private var inlineImages: [AttemptAssetRef: InlineImageResolvedState] = [:]
    @State private var inFlightRefs: Set<AttemptAssetRef> = []
    @State private var retryTasks: [AttemptAssetRef: Task<Void, Never>] = [:]

    private struct LoadIdentity: Equatable {
        let refs: [AttemptAssetRef]
        let assetSourceId: ObjectIdentifier?
    }

    private var uniqueImageRefs: [AttemptAssetRef] {
        var seen = Set<AttemptAssetRef>()
        var ordered: [AttemptAssetRef] = []
        for inline in inlines {
            if case let .image(data) = inline, seen.insert(data.ref).inserted {
                ordered.append(data.ref)
            }
        }
        return ordered
    }

    var body: some View {
        let refs = uniqueImageRefs
        let loadId = LoadIdentity(refs: refs, assetSourceId: assets.map { ObjectIdentifier($0) })
        RichTextKitParagraphRepresentable(
            inlines: inlines,
            baseSize: baseSize,
            textStyle: textStyle,
            textColor: textColor,
            alignment: alignment,
            lineSpacing: lineSpacing,
            tabularDigits: tabularDigits,
            blankNumbers: blankNumbers,
            mode: mode,
            tokens: tokens,
            assets: assets,
            inlineImages: inlineImages,
            formulaEngine: formulaEngine,
            slots: slots,
            locale: locale,
            availableWidth: availableWidth,
            onRetryImage: { ref in
                retryInlineImage(ref)
            }
        )
        .task(id: loadId) {
            guard !refs.isEmpty else {
                cancelRetryTasks()
                inlineImages.removeAll()
                return
            }
            await loadInlineImages(refs)
        }
        .onDisappear {
            cancelRetryTasks()
        }
    }

    @MainActor
    private func cancelRetryTasks() {
        for (_, task) in retryTasks {
            task.cancel()
        }
        retryTasks.removeAll()
        inFlightRefs.removeAll()
    }

    private nonisolated static func fetchInlineImage(
        ref: AttemptAssetRef,
        source: AttemptAssetSource,
        toneKey: String
    ) async -> (AttemptAssetRef, InlineImageResolvedState) {
        do {
            let data = try await source.load(ref)
            guard let image = UIImage(data: data) else {
                return (ref, .failed)
            }
            let tone = await ImageInkToneCache.shared.tone(for: image, cacheKey: toneKey)
            return (ref, .loaded(image, tone))
        } catch {
            return (ref, .failed)
        }
    }

    @MainActor
    private func retryInlineImage(_ ref: AttemptAssetRef) {
        guard !inFlightRefs.contains(ref) else { return }
        guard inlineImages[ref] == .failed else { return }
        if case .blocked = ref { return }
        guard let source = assets else { return }

        let toneKey = RichImageView.makeToneCacheKey(attemptId: source.attemptId, ref: ref)
        if let cachedData = source.cachedData(for: ref),
           let cachedImage = UIImage(data: cachedData)
        {
            if let cachedTone = ImageInkToneCache.shared.cachedTone(forKey: toneKey) {
                inlineImages[ref] = .loaded(cachedImage, cachedTone)
                return
            }
            inlineImages[ref] = .loaded(cachedImage, nil)
            let task = Task { @MainActor in
                let tone = await ImageInkToneCache.shared.tone(for: cachedImage, cacheKey: toneKey)
                guard !Task.isCancelled else { return }
                retryTasks.removeValue(forKey: ref)
                inlineImages[ref] = .loaded(cachedImage, tone)
            }
            retryTasks[ref] = task
            return
        }

        inFlightRefs.insert(ref)
        inlineImages[ref] = .loading
        let task = Task { @MainActor in
            let (_, resolved) = await Self.fetchInlineImage(ref: ref, source: source, toneKey: toneKey)
            guard !Task.isCancelled else { return }
            inFlightRefs.remove(ref)
            retryTasks.removeValue(forKey: ref)
            inlineImages[ref] = resolved
        }
        retryTasks[ref] = task
    }

    @MainActor
    private func loadInlineImages(_ refs: [AttemptAssetRef]) async {
        cancelRetryTasks()
        let source = assets
        let activeRefSet = Set(refs)
        for key in Array(inlineImages.keys) where !activeRefSet.contains(key) {
            inlineImages.removeValue(forKey: key)
        }
        var startedRefs: [AttemptAssetRef] = []
        defer {
            for ref in startedRefs {
                inFlightRefs.remove(ref)
            }
        }
        await withTaskGroup(of: (AttemptAssetRef, InlineImageResolvedState).self) { group in
            for ref in refs {
                if case .blocked = ref {
                    inlineImages[ref] = .failed
                    continue
                }
                guard let source else {
                    inlineImages[ref] = .failed
                    continue
                }
                let toneKey = RichImageView.makeToneCacheKey(attemptId: source.attemptId, ref: ref)
                if let cachedData = source.cachedData(for: ref),
                   let cachedImage = UIImage(data: cachedData)
                {
                    if let cachedTone = ImageInkToneCache.shared.cachedTone(forKey: toneKey) {
                        inlineImages[ref] = .loaded(cachedImage, cachedTone)
                        continue
                    }
                    inlineImages[ref] = .loaded(cachedImage, nil)
                    group.addTask {
                        let tone = await ImageInkToneCache.shared.tone(for: cachedImage, cacheKey: toneKey)
                        return (ref, .loaded(cachedImage, tone))
                    }
                    continue
                }
                inFlightRefs.insert(ref)
                startedRefs.append(ref)
                inlineImages[ref] = .loading
                group.addTask {
                    await Self.fetchInlineImage(ref: ref, source: source, toneKey: toneKey)
                }
            }
            for await (ref, state) in group {
                inFlightRefs.remove(ref)
                guard !Task.isCancelled else { return }
                inlineImages[ref] = state
            }
        }
    }
}

struct RichTextKitParagraphRepresentable: UIViewRepresentable {
    let inlines: [RichInline]
    let baseSize: CGFloat
    let textStyle: UIFont.TextStyle
    let textColor: UIColor
    let alignment: NSTextAlignment
    let lineSpacing: CGFloat
    let tabularDigits: Bool
    let blankNumbers: [Int]
    var mode: RichContentMode = .answering
    let tokens: RichContentTokens
    var assets: AttemptAssetSource? = nil
    var inlineImages: [AttemptAssetRef: InlineImageResolvedState] = [:]
    let formulaEngine: any FormulaEngine
    let slots: [String: () -> AnyView]
    var locale: AppLocale = .vi
    let availableWidth: CGFloat
    var onRetryImage: (@MainActor (AttemptAssetRef) -> Void)? = nil

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    struct RenderSignature: Equatable {
        let inlines: [RichInline]
        let baseSize: CGFloat
        let textStyle: UIFont.TextStyle
        let textColorRGBA: [CGFloat]
        let alignment: NSTextAlignment
        let lineSpacing: CGFloat
        let tabularDigits: Bool
        let blankNumbers: [Int]
        let mode: RichContentMode
        let tokens: RichContentTokens
        let contentSizeCategory: UIContentSizeCategory
        let dynamicTypeSize: DynamicTypeSize
        let userInterfaceStyle: UIUserInterfaceStyle
        let displayScale: CGFloat
        let widthHalfPt: Int
        let slotKeys: [String]
        let formulaEngineType: String
        let formulaEngineObjectId: ObjectIdentifier?
        let assetSourceObjectId: ObjectIdentifier?
        let inlineImages: [AttemptAssetRef: InlineImageResolvedState]
        let locale: AppLocale
        let hasRetryHandler: Bool
    }

    @MainActor
    final class InlineImageRetryBox {
        var onRetryImage: (@MainActor (AttemptAssetRef) -> Void)?
    }

    final class Coordinator {
        @MainActor let slotPool = RichSlotHostPool()
        @MainActor let retryBox = InlineImageRetryBox()
        var lastSignature: RenderSignature?
        var lastMeasuredWidthHalfPt: Int = -1
        var lastMeasuredHeight: CGFloat = 0
    }

    func makeCoordinator() -> Coordinator {
        Coordinator()
    }

    func makeUIView(context: Context) -> RichTextKitTextView {
        RichTextKitTextView()
    }

    func updateUIView(_ uiView: RichTextKitTextView, context: Context) {
        let width = max(availableWidth, 60)
        let traits = uiView.traitCollection
        let coordinator = context.coordinator
        let retryBox = coordinator.retryBox
        retryBox.onRetryImage = onRetryImage
        let signature = makeSignature(width: width, traits: traits)
        let signatureChanged = coordinator.lastSignature != signature
        coordinator.slotPool.updateFactories(
            slots,
            forceUpdateFocusedSlots: signatureChanged
        )
        guard signatureChanged else { return }
        coordinator.lastSignature = signature
        coordinator.lastMeasuredWidthHalfPt = -1

        var retryForwarder: (@MainActor (AttemptAssetRef) -> Void)?
        if onRetryImage != nil {
            retryForwarder = { [weak retryBox] ref in
                retryBox?.onRetryImage?(ref)
            }
        }

        let built = RichInlineBuilder.buildAttributedString(
            from: inlines,
            baseSize: baseSize,
            textStyle: textStyle,
            textColor: textColor,
            alignment: alignment,
            lineSpacing: lineSpacing,
            tabularDigits: tabularDigits,
            blankNumbers: blankNumbers,
            tokens: tokens,
            traitCollection: traits,
            formulaEngine: formulaEngine,
            slotHostPool: coordinator.slotPool,
            maxAttachmentWidth: width,
            assets: assets,
            inlineImages: inlineImages,
            locale: locale,
            onRetryImage: retryForwarder
        )

        uiView.slotHostPool = coordinator.slotPool
        uiView.hasInteractiveSlots = built.hasSlots
        uiView.hasRetryableInlineImages = built.hasRetryableInlineImages
        uiView.isUserInteractionEnabled = built.hasSlots || built.hasRetryableInlineImages
        uiView.customAccessibilityDescription = built.accessibilityText
        uiView.attributedText = built.attributed
        uiView.recordAttributedTextRebuild()
        uiView.invalidateIntrinsicContentSize()
        uiView.setNeedsLayout()
        uiView.setNeedsDisplay()
    }

    private func makeSignature(width: CGFloat, traits: UITraitCollection) -> RenderSignature {
        let resolvedColor = textColor.resolvedColor(with: traits)
        var r: CGFloat = 0
        var g: CGFloat = 0
        var b: CGFloat = 0
        var a: CGFloat = 0
        resolvedColor.getRed(&r, green: &g, blue: &b, alpha: &a)

        let engineObjectId: ObjectIdentifier? = {
            if let swa = formulaEngine as? SwaTexFormulaEngine {
                return ObjectIdentifier(swa)
            }
            if let fault = formulaEngine as? FaultInjectingFormulaEngine {
                return ObjectIdentifier(fault)
            }
            return nil
        }()

        return RenderSignature(
            inlines: inlines,
            baseSize: baseSize,
            textStyle: textStyle,
            textColorRGBA: [r, g, b, a],
            alignment: alignment,
            lineSpacing: lineSpacing,
            tabularDigits: tabularDigits,
            blankNumbers: blankNumbers,
            mode: mode,
            tokens: tokens,
            contentSizeCategory: traits.preferredContentSizeCategory,
            dynamicTypeSize: dynamicTypeSize,
            userInterfaceStyle: traits.userInterfaceStyle,
            displayScale: traits.displayScale,
            widthHalfPt: Int((width * 2).rounded()),
            slotKeys: slots.keys.sorted(),
            formulaEngineType: String(reflecting: type(of: formulaEngine)),
            formulaEngineObjectId: engineObjectId,
            assetSourceObjectId: assets.map { ObjectIdentifier($0) },
            inlineImages: inlineImages,
            locale: locale,
            hasRetryHandler: onRetryImage != nil
        )
    }

    func sizeThatFits(
        _ proposal: ProposedViewSize,
        uiView: RichTextKitTextView,
        context: Context
    ) -> CGSize? {
        let targetWidth = proposal.width ?? max(availableWidth, 60)
        let clampedWidth = max(targetWidth, 1)
        let widthHalfPt = Int((clampedWidth * 2).rounded())
        if context.coordinator.lastMeasuredWidthHalfPt == widthHalfPt,
           context.coordinator.lastMeasuredHeight > 0
        {
            return CGSize(width: clampedWidth, height: context.coordinator.lastMeasuredHeight)
        }
        let measured = uiView.sizeThatFits(CGSize(width: clampedWidth, height: .greatestFiniteMagnitude))
        let height = max(ceil(measured.height), 1)
        context.coordinator.lastMeasuredWidthHalfPt = widthHalfPt
        context.coordinator.lastMeasuredHeight = height
        return CGSize(width: clampedWidth, height: height)
    }
}
