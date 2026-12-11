import SwiftUI
import UIKit

enum RichImageSizing: Equatable, Hashable, Sendable {
    case figure(FigureImageWidth)
    case intrinsic
}

enum RichImageLoadState {
    case loading
    case loaded(UIImage)
    case failed
}

private struct RichLoadedUIImageView: UIViewRepresentable {
    let image: UIImage
    let alt: String
    let targetSize: CGSize
    let exposesAccessibilityElement: Bool
    let plateColor: UIColor?

    func makeUIView(context: Context) -> UIImageView {
        let imageView = UIImageView(image: image)
        imageView.contentMode = .scaleAspectFit
        imageView.clipsToBounds = true
        imageView.isUserInteractionEnabled = false
        imageView.overrideUserInterfaceStyle = .light
        imageView.backgroundColor = plateColor ?? .clear
        imageView.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        imageView.setContentCompressionResistancePriority(.defaultLow, for: .vertical)
        imageView.setContentHuggingPriority(.defaultLow, for: .horizontal)
        imageView.setContentHuggingPriority(.defaultLow, for: .vertical)
        imageView.isAccessibilityElement = exposesAccessibilityElement
        imageView.accessibilityElementsHidden = !exposesAccessibilityElement
        imageView.accessibilityLabel = exposesAccessibilityElement ? alt : nil
        imageView.accessibilityTraits = .image
        return imageView
    }

    func updateUIView(_ uiView: UIImageView, context: Context) {
        uiView.image = image
        uiView.backgroundColor = plateColor ?? .clear
        uiView.isAccessibilityElement = exposesAccessibilityElement
        uiView.accessibilityElementsHidden = !exposesAccessibilityElement
        uiView.accessibilityLabel = exposesAccessibilityElement ? alt : nil
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: UIImageView, context: Context) -> CGSize? {
        CGSize(
            width: proposal.width ?? targetSize.width,
            height: proposal.height ?? targetSize.height
        )
    }
}

private struct RichImageErrorButton: UIViewRepresentable {
    let alt: String
    let errorMessage: String
    let tokens: RichContentTokens
    let targetWidth: CGFloat
    let onRetry: () -> Void

    final class Coordinator: NSObject {
        var onRetry: () -> Void

        init(onRetry: @escaping () -> Void) {
            self.onRetry = onRetry
        }

        @objc func handleTap() {
            onRetry()
        }
    }

    final class ErrorCardButton: UIButton {
        let iconView = UIImageView(image: UIImage(systemName: "photo.badge.exclamationmark"))
        let altLabel = UILabel()
        let messageLabel = UILabel()
        private let stack = UIStackView()

        override init(frame: CGRect) {
            super.init(frame: frame)
            layer.cornerRadius = 10
            layer.borderWidth = 1
            clipsToBounds = true

            iconView.contentMode = .scaleAspectFit
            iconView.preferredSymbolConfiguration = UIImage.SymbolConfiguration(textStyle: .title2)
            iconView.isAccessibilityElement = false

            altLabel.font = .preferredFont(forTextStyle: .footnote)
            altLabel.adjustsFontForContentSizeCategory = true
            altLabel.textAlignment = .center
            altLabel.numberOfLines = 0
            altLabel.isAccessibilityElement = false

            messageLabel.font = .preferredFont(forTextStyle: .footnote)
            messageLabel.adjustsFontForContentSizeCategory = true
            messageLabel.textAlignment = .center
            messageLabel.numberOfLines = 0
            messageLabel.isAccessibilityElement = false

            stack.axis = .vertical
            stack.alignment = .center
            stack.spacing = 8
            stack.isUserInteractionEnabled = false
            stack.translatesAutoresizingMaskIntoConstraints = false
            stack.addArrangedSubview(iconView)
            stack.addArrangedSubview(altLabel)
            stack.addArrangedSubview(messageLabel)

            addSubview(stack)
            NSLayoutConstraint.activate([
                stack.topAnchor.constraint(equalTo: topAnchor, constant: 14),
                stack.bottomAnchor.constraint(equalTo: bottomAnchor, constant: -14),
                stack.leadingAnchor.constraint(equalTo: leadingAnchor, constant: 14),
                stack.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -14),
                heightAnchor.constraint(greaterThanOrEqualToConstant: 88)
            ])

            accessibilityIdentifier = "richContent.image.error"
            accessibilityTraits = .button
            isAccessibilityElement = true
        }

        required init?(coder: NSCoder) {
            nil
        }

        func configure(alt: String, errorMessage: String, tokens: RichContentTokens) {
            let trimmedAlt = alt.trimmingCharacters(in: .whitespacesAndNewlines)
            backgroundColor = UIColor(hex: tokens.brand.bgSubtle)
            layer.borderColor = UIColor(hex: tokens.brand.borderStrong).cgColor
            iconView.tintColor = tokens.textMutedUIColor
            altLabel.textColor = tokens.textSecondaryUIColor
            altLabel.text = trimmedAlt
            altLabel.isHidden = trimmedAlt.isEmpty
            messageLabel.textColor = tokens.textMutedUIColor
            messageLabel.text = errorMessage
            accessibilityLabel = trimmedAlt.isEmpty ? errorMessage : "\(trimmedAlt). \(errorMessage)"
        }
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(onRetry: onRetry)
    }

    func makeUIView(context: Context) -> ErrorCardButton {
        let button = ErrorCardButton()
        button.configure(alt: alt, errorMessage: errorMessage, tokens: tokens)
        button.addTarget(context.coordinator, action: #selector(Coordinator.handleTap), for: .touchUpInside)
        return button
    }

    func updateUIView(_ uiView: ErrorCardButton, context: Context) {
        context.coordinator.onRetry = onRetry
        uiView.configure(alt: alt, errorMessage: errorMessage, tokens: tokens)
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: ErrorCardButton, context: Context) -> CGSize? {
        let width = max(proposal.width ?? targetWidth, 1)
        let fitting = uiView.systemLayoutSizeFitting(
            CGSize(width: width, height: UIView.layoutFittingCompressedSize.height),
            withHorizontalFittingPriority: .required,
            verticalFittingPriority: .fittingSizeLevel
        )
        return CGSize(width: width, height: max(ceil(fitting.height), 88))
    }
}

struct RichImageView: View {
    static let inlinePlaceholderWidth: CGFloat = 48
    static let inlinePlaceholderHeight: CGFloat = 28
    static let figurePlaceholderHeight: CGFloat = 22
    static let figureMinHeight: CGFloat = 24

    let imageData: RichImageData
    let sizing: RichImageSizing
    let zoomable: Bool
    let captionText: String?
    let assets: AttemptAssetSource?
    let tokens: RichContentTokens
    let locale: AppLocale
    let availableWidth: CGFloat
    let horizontalAlignment: HorizontalAlignment

    @State private var loadState: RichImageLoadState
    @State private var inkTone: ImageInkTone?
    @State private var retryNonce: Int = 0
    @State private var isLoadingInFlight = false
    @State private var isRetryQueued = false
    @State private var isPresentingZoom = false

    init(
        imageData: RichImageData,
        sizing: RichImageSizing,
        zoomable: Bool,
        captionText: String?,
        assets: AttemptAssetSource?,
        tokens: RichContentTokens,
        locale: AppLocale,
        availableWidth: CGFloat,
        horizontalAlignment: HorizontalAlignment = .center
    ) {
        self.imageData = imageData
        self.sizing = sizing
        self.zoomable = zoomable
        self.captionText = captionText
        self.assets = assets
        self.tokens = tokens
        self.locale = locale
        self.availableWidth = availableWidth
        self.horizontalAlignment = horizontalAlignment

        if case .blocked = imageData.ref {
            _loadState = State(initialValue: .failed)
            _inkTone = State(initialValue: nil)
        } else if let assets,
                  let cached = assets.cachedData(for: imageData.ref),
                  let cachedImage = UIImage(data: cached)
        {
            _loadState = State(initialValue: .loaded(cachedImage))
            let key = Self.makeToneCacheKey(attemptId: assets.attemptId, ref: imageData.ref)
            _inkTone = State(initialValue: ImageInkToneCache.shared.cachedTone(forKey: key))
        } else {
            _loadState = State(initialValue: .loading)
            _inkTone = State(initialValue: nil)
        }
    }

    static func pixelSize(of image: UIImage) -> CGSize? {
        if let cgImage = image.cgImage, cgImage.width > 0, cgImage.height > 0 {
            switch image.imageOrientation {
            case .left, .leftMirrored, .right, .rightMirrored:
                return CGSize(width: CGFloat(cgImage.height), height: CGFloat(cgImage.width))
            default:
                return CGSize(width: CGFloat(cgImage.width), height: CGFloat(cgImage.height))
            }
        }
        let width = image.size.width * image.scale
        let height = image.size.height * image.scale
        guard width > 0, height > 0 else { return nil }
        return CGSize(width: width, height: height)
    }

    static func resolvedDisplaySize(
        sizing: RichImageSizing,
        availableWidth: CGFloat,
        attributeWidth: Int? = nil,
        attributeHeight: Int? = nil,
        intrinsicPixelSize: CGSize? = nil
    ) -> CGSize {
        let clampedAvailable = max(availableWidth, 1)
        let attrW = attributeWidth.flatMap { $0 > 0 ? CGFloat($0) : nil }
        let attrH = attributeHeight.flatMap { $0 > 0 ? CGFloat($0) : nil }
        let natSize = intrinsicPixelSize.flatMap { ($0.width > 0 && $0.height > 0) ? $0 : nil }

        switch sizing {
        case let .figure(widthSpec):
            let targetWidth = max(floor(clampedAvailable * widthSpec.columnFraction), 1)
            if let nat = natSize {
                let ratio = nat.width / nat.height
                return CGSize(width: targetWidth, height: max(floor(targetWidth / ratio), figureMinHeight))
            }
            if let w = attrW, let h = attrH {
                let ratio = w / h
                return CGSize(width: targetWidth, height: max(floor(targetWidth / ratio), figureMinHeight))
            }
            return CGSize(width: targetWidth, height: figurePlaceholderHeight)

        case .intrinsic:
            let rawW: CGFloat
            let rawH: CGFloat
            var preserveAspectOnClamp = true

            if let w = attrW, let h = attrH {
                rawW = w
                rawH = h
            } else if let w = attrW {
                rawW = w
                if let nat = natSize {
                    rawH = w * (nat.height / nat.width)
                } else {
                    rawH = inlinePlaceholderHeight
                    preserveAspectOnClamp = false
                }
            } else if let h = attrH {
                rawH = h
                if let nat = natSize {
                    rawW = h * (nat.width / nat.height)
                } else {
                    rawW = inlinePlaceholderWidth
                    preserveAspectOnClamp = false
                }
            } else if let nat = natSize {
                rawW = nat.width
                rawH = nat.height
            } else {
                rawW = inlinePlaceholderWidth
                rawH = inlinePlaceholderHeight
                preserveAspectOnClamp = false
            }

            if rawW > clampedAvailable {
                let clampedH = preserveAspectOnClamp && rawW > 0
                    ? max(rawH * (clampedAvailable / rawW), 1)
                    : max(rawH, 1)
                return CGSize(width: clampedAvailable, height: clampedH)
            }
            return CGSize(width: max(rawW, 1), height: max(rawH, 1))
        }
    }

    private var errorWidth: CGFloat {
        let clampedAvailable = max(availableWidth, 1)
        switch sizing {
        case let .figure(widthSpec):
            return max(floor(clampedAvailable * widthSpec.columnFraction), 1)
        case .intrinsic:
            return max(floor(clampedAvailable), 1)
        }
    }

    private var containerAlignment: Alignment {
        switch sizing {
        case .figure:
            return .center
        case .intrinsic:
            return Alignment(horizontal: horizontalAlignment, vertical: .center)
        }
    }

    private var loadedCornerRadius: CGFloat {
        switch sizing {
        case .figure:
            return 8
        case .intrinsic:
            return plateColor != nil ? 4 : 0
        }
    }

    private var toneCacheKey: String {
        Self.makeToneCacheKey(attemptId: assets?.attemptId, ref: imageData.ref)
    }

    private var plateColor: UIColor? {
        inkTone.flatMap { tokens.imagePlateUIColor(for: $0) }
    }

    private static func makeToneCacheKey(attemptId: String?, ref: AttemptAssetRef) -> String {
        let scope = attemptId ?? "standalone"
        switch ref {
        case let .attempt(assetId):
            return "\(scope)|attempt|\(assetId)"
        case let .solution(assetId):
            return "\(scope)|solution|\(assetId)"
        case .blocked:
            return "\(scope)|blocked"
        }
    }

    var body: some View {
        contentBody
            .frame(maxWidth: availableWidth, alignment: containerAlignment)
            .task(id: "\(imageData.ref.hashValue)-\(retryNonce)") {
                await performLoad()
            }
            .fullScreenCover(isPresented: $isPresentingZoom) {
                if case let .loaded(uiImage) = loadState {
                    ImageZoomViewer(
                        image: uiImage,
                        alt: imageData.alt,
                        caption: captionText,
                        plateColor: plateColor,
                        tokens: tokens,
                        locale: locale,
                        onClose: { isPresentingZoom = false }
                    )
                }
            }
    }

    @ViewBuilder
    private var contentBody: some View {
        switch loadState {
        case .loading:
            loadingPlaceholder
                .accessibilityLabel(imageData.alt)
                .accessibilityIdentifier("richContent.image.loading")

        case let .loaded(uiImage):
            let displaySize = Self.resolvedDisplaySize(
                sizing: sizing,
                availableWidth: availableWidth,
                attributeWidth: imageData.width,
                attributeHeight: imageData.height,
                intrinsicPixelSize: Self.pixelSize(of: uiImage)
            )

            if zoomable {
                Button {
                    isPresentingZoom = true
                } label: {
                    ZStack(alignment: .bottomTrailing) {
                        RichLoadedUIImageView(
                            image: uiImage,
                            alt: imageData.alt,
                            targetSize: displaySize,
                            exposesAccessibilityElement: false,
                            plateColor: plateColor
                        )
                        .allowsHitTesting(false)
                        .frame(width: displaySize.width, height: displaySize.height)
                        .clipShape(RoundedRectangle(cornerRadius: loadedCornerRadius, style: .continuous))

                        Image(systemName: "arrow.up.left.and.arrow.down.right")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(tokens.brand.textColor)
                            .frame(width: 30, height: 30)
                            .background(.ultraThinMaterial, in: Circle())
                            .padding(8)
                            .accessibilityHidden(true)
                    }
                    .frame(width: displaySize.width, height: displaySize.height)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityElement(children: .ignore)
                .accessibilityAddTraits(.isButton)
                .accessibilityLabel(imageData.alt.isEmpty ? RichContentStrings.imageZoomButton(locale: locale) : imageData.alt)
                .accessibilityHint(RichContentStrings.imageZoomButton(locale: locale))
                .accessibilityIdentifier("richContent.image.zoomable")
            } else {
                RichLoadedUIImageView(
                    image: uiImage,
                    alt: imageData.alt,
                    targetSize: displaySize,
                    exposesAccessibilityElement: true,
                    plateColor: plateColor
                )
                .frame(width: displaySize.width, height: displaySize.height)
                .clipShape(RoundedRectangle(cornerRadius: loadedCornerRadius, style: .continuous))
                .accessibilityIdentifier("richContent.image.static")
            }

        case .failed:
            RichImageErrorButton(
                alt: imageData.alt,
                errorMessage: RichContentStrings.imageLoadError(locale: locale),
                tokens: tokens,
                targetWidth: errorWidth,
                onRetry: {
                    guard !isLoadingInFlight, !isRetryQueued else { return }
                    isRetryQueued = true
                    retryNonce += 1
                }
            )
            .frame(width: errorWidth)
        }
    }

    @ViewBuilder
    private var loadingPlaceholder: some View {
        let placeholderSize = Self.resolvedDisplaySize(
            sizing: sizing,
            availableWidth: availableWidth,
            attributeWidth: imageData.width,
            attributeHeight: imageData.height,
            intrinsicPixelSize: nil
        )
        let cornerRadius: CGFloat = sizing == .intrinsic ? 6 : 8

        RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
            .fill(tokens.brand.bgSubtleColor)
            .frame(width: placeholderSize.width, height: placeholderSize.height)
            .overlay {
                ProgressView()
                    .scaleEffect(min(placeholderSize.width, placeholderSize.height) < 24 ? 0.65 : 1.0)
                    .tint(tokens.brand.textMutedColor)
            }
    }

    @MainActor
    private func performLoad() async {
        isRetryQueued = false
        guard !isLoadingInFlight else { return }
        if case .blocked = imageData.ref {
            loadState = .failed
            inkTone = nil
            return
        }
        guard let assets else {
            loadState = .failed
            inkTone = nil
            return
        }

        if let cached = assets.cachedData(for: imageData.ref),
           let image = UIImage(data: cached)
        {
            loadState = .loaded(image)
            await resolveInkToneIfNeeded(for: image)
            return
        }

        isLoadingInFlight = true
        loadState = .loading
        inkTone = nil
        defer { isLoadingInFlight = false }

        do {
            let data = try await assets.load(imageData.ref)
            if let image = UIImage(data: data) {
                loadState = .loaded(image)
                await resolveInkToneIfNeeded(for: image)
            } else {
                loadState = .failed
            }
        } catch {
            loadState = .failed
        }
    }

    @MainActor
    private func resolveInkToneIfNeeded(for image: UIImage) async {
        let key = toneCacheKey
        if let cached = ImageInkToneCache.shared.cachedTone(forKey: key) {
            inkTone = cached
            return
        }
        inkTone = nil
        let resolved = await ImageInkToneCache.shared.tone(for: image, cacheKey: key)
        if !Task.isCancelled, toneCacheKey == key {
            inkTone = resolved
        }
    }
}

struct ImageZoomViewer: View {
    let image: UIImage
    let alt: String
    let caption: String?
    var plateColor: UIColor? = nil
    let tokens: RichContentTokens
    let locale: AppLocale
    let onClose: () -> Void

    @State private var currentZoomScale: CGFloat = 1.0
    @State private var dragDismissOffset: CGFloat = 0

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Button(action: onClose) {
                    HStack(spacing: 6) {
                        Image(systemName: "xmark")
                            .font(.body.weight(.semibold))
                        Text(RichContentStrings.closeLabel(locale: locale))
                            .font(.body.weight(.semibold))
                    }
                    .foregroundStyle(tokens.brand.textColor)
                    .padding(.horizontal, 14)
                    .frame(minWidth: 44, minHeight: 44)
                    .background(
                        Capsule(style: .continuous)
                            .fill(tokens.brand.bgSubtleColor)
                    )
                }
                .buttonStyle(.plain)
                .accessibilityLabel(RichContentStrings.closeLabel(locale: locale))
                .accessibilityIdentifier("richContent.imageZoom.closeButton")

                Spacer()

                Text(String(format: "%.1fx", currentZoomScale))
                    .font(.footnote.monospacedDigit())
                    .foregroundStyle(tokens.brand.textMutedColor)
                    .accessibilityIdentifier("richContent.imageZoom.scaleLabel")
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)

            ZoomableImageScrollView(
                image: image,
                alt: alt,
                plateColor: plateColor,
                maxZoomScale: 4.0,
                onZoomScaleChanged: { scale in
                    currentZoomScale = scale
                }
            )
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .offset(y: dragDismissOffset)
            .simultaneousGesture(
                DragGesture(minimumDistance: 36)
                    .onChanged { value in
                        guard currentZoomScale <= 1.01, value.translation.height > 0 else { return }
                        dragDismissOffset = value.translation.height
                    }
                    .onEnded { value in
                        guard currentZoomScale <= 1.01 else {
                            dragDismissOffset = 0
                            return
                        }
                        if value.translation.height > 100 {
                            onClose()
                        } else {
                            dragDismissOffset = 0
                        }
                    }
            )

            if let caption, !caption.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                Text(caption)
                    .font(.footnote)
                    .foregroundStyle(tokens.brand.textSecondaryColor)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
            }
        }
        .background(tokens.brand.bgSurfaceColor.ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("richContent.imageZoom.screen")
    }
}

fileprivate final class ZoomContainerScrollView: UIScrollView {
    let imageView = UIImageView()
    private var lastLaidOutBounds: CGSize = .zero

    override func layoutSubviews() {
        super.layoutSubviews()
        guard bounds.width > 0, bounds.height > 0 else { return }
        if zoomScale == 1.0 && (lastLaidOutBounds != bounds.size || imageView.frame.size == .zero) {
            lastLaidOutBounds = bounds.size
            let fitted = fittedImageSize(for: imageView.image?.size ?? .zero, in: bounds.size)
            imageView.frame = CGRect(origin: .zero, size: fitted)
            contentSize = fitted
            centerImageView()
        }
    }

    func centerImageView() {
        let insetX = max((bounds.width - contentSize.width) / 2, 0)
        let insetY = max((bounds.height - contentSize.height) / 2, 0)
        contentInset = UIEdgeInsets(top: insetY, left: insetX, bottom: insetY, right: insetX)
    }

    private func fittedImageSize(for imageSize: CGSize, in containerSize: CGSize) -> CGSize {
        guard imageSize.width > 0, imageSize.height > 0 else { return containerSize }
        let scale = min(containerSize.width / imageSize.width, containerSize.height / imageSize.height)
        return CGSize(width: floor(imageSize.width * scale), height: floor(imageSize.height * scale))
    }
}

struct ZoomableImageScrollView: UIViewRepresentable {
    let image: UIImage
    let alt: String
    var plateColor: UIColor? = nil
    let maxZoomScale: CGFloat
    let onZoomScaleChanged: (CGFloat) -> Void

    final class Coordinator: NSObject, UIScrollViewDelegate {
        fileprivate weak var scrollView: ZoomContainerScrollView?
        let onZoomScaleChanged: (CGFloat) -> Void

        init(onZoomScaleChanged: @escaping (CGFloat) -> Void) {
            self.onZoomScaleChanged = onZoomScaleChanged
        }

        func viewForZooming(in scrollView: UIScrollView) -> UIView? {
            (scrollView as? ZoomContainerScrollView)?.imageView
        }

        func scrollViewDidZoom(_ scrollView: UIScrollView) {
            (scrollView as? ZoomContainerScrollView)?.centerImageView()
            onZoomScaleChanged(scrollView.zoomScale)
        }
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(onZoomScaleChanged: onZoomScaleChanged)
    }

    func makeUIView(context: Context) -> UIScrollView {
        let scrollView = ZoomContainerScrollView()
        context.coordinator.scrollView = scrollView
        scrollView.delegate = context.coordinator
        scrollView.minimumZoomScale = 1.0
        scrollView.maximumZoomScale = maxZoomScale
        scrollView.bouncesZoom = true
        scrollView.showsHorizontalScrollIndicator = false
        scrollView.showsVerticalScrollIndicator = false
        scrollView.backgroundColor = .clear
        scrollView.accessibilityIdentifier = "richContent.imageZoom.scrollView"

        let imageView = scrollView.imageView
        imageView.image = image
        imageView.contentMode = .scaleAspectFit
        imageView.overrideUserInterfaceStyle = .light
        imageView.backgroundColor = plateColor ?? .clear
        imageView.isAccessibilityElement = true
        imageView.accessibilityLabel = alt
        imageView.accessibilityIdentifier = "richContent.imageZoom.imageView"
        scrollView.addSubview(imageView)

        return scrollView
    }

    func updateUIView(_ scrollView: UIScrollView, context: Context) {
        scrollView.maximumZoomScale = maxZoomScale
        guard let zoomScroll = scrollView as? ZoomContainerScrollView else { return }
        zoomScroll.imageView.image = image
        zoomScroll.imageView.backgroundColor = plateColor ?? .clear
        zoomScroll.imageView.accessibilityLabel = alt
        zoomScroll.setNeedsLayout()
    }
}
