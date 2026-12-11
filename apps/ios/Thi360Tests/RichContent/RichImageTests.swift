import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class RichImageTests: XCTestCase {
    private let attemptId = "33333333-3333-4333-8333-333333333333"
    private let assetId = "9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b8f"

    override func tearDown() {
        RecordingAssetURLProtocol.reset()
        super.tearDown()
    }

    private func samplePNGData() -> Data {
        let bundle = Bundle(for: RichImageTests.self)
        if let url = bundle.url(forResource: "sample-chart", withExtension: "png"),
           let data = try? Data(contentsOf: url)
        {
            return data
        }
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: 240, height: 160))
        return renderer.image { ctx in
            UIColor(red: 0.05, green: 0.59, blue: 0.41, alpha: 1).setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 240, height: 160))
        }.pngData()!
    }

    private func makeAssetSource() -> AttemptAssetSource {
        let tokenStore = InMemoryTokenStore(
            initialTokens: SessionTokens(
                accessToken: "img-token",
                refreshToken: "img-refresh",
                accessExpiresIn: 3600,
                refreshExpiresIn: 86_400,
                mustChangePassword: false,
                username: "student1",
                accountId: "acc-img"
            )
        )
        let refresher = TokenRefresher(
            tokenStore: tokenStore,
            refreshExecutor: { _ in throw MobileApiError.unexpectedResponse(statusCode: 401) }
        )
        let session = AttemptAssetSource.makeNoDiskCacheSession(
            protocolClasses: [RecordingAssetURLProtocol.self]
        )
        return AttemptAssetSource(
            attemptId: attemptId,
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            refresher: refresher,
            session: session
        )
    }

    func testResolvedDisplaySizeForInlineAndFigureImages() throws {
        // Small inline image (23×41) in 350pt column keeps intrinsic pixel size (1 px = 1 pt)
        let smallInline = RichImageView.resolvedDisplaySize(
            sizing: .intrinsic,
            availableWidth: 350,
            intrinsicPixelSize: CGSize(width: 23, height: 41)
        )
        XCTAssertEqual(smallInline.width, 23, accuracy: 0.01)
        XCTAssertEqual(smallInline.height, 41, accuracy: 0.01)

        // Oversized inline image (800×400) in 350pt column clamps to column width preserving aspect ratio
        let wideInline = RichImageView.resolvedDisplaySize(
            sizing: .intrinsic,
            availableWidth: 350,
            intrinsicPixelSize: CGSize(width: 800, height: 400)
        )
        XCTAssertEqual(wideInline.width, 350, accuracy: 0.01)
        XCTAssertEqual(wideInline.height, 175, accuracy: 0.01)

        // HTML width/height attributes take precedence for inline images and still clamp to column width
        let attrInline = RichImageView.resolvedDisplaySize(
            sizing: .intrinsic,
            availableWidth: 350,
            attributeWidth: 64,
            attributeHeight: 32,
            intrinsicPixelSize: CGSize(width: 128, height: 64)
        )
        XCTAssertEqual(attrInline.width, 64, accuracy: 0.01)
        XCTAssertEqual(attrInline.height, 32, accuracy: 0.01)

        let wideAttrInline = RichImageView.resolvedDisplaySize(
            sizing: .intrinsic,
            availableWidth: 350,
            attributeWidth: 700,
            attributeHeight: 350,
            intrinsicPixelSize: CGSize(width: 700, height: 350)
        )
        XCTAssertEqual(wideAttrInline.width, 350, accuracy: 0.01)
        XCTAssertEqual(wideAttrInline.height, 175, accuracy: 0.01)

        // Width-only attribute derives height from loaded image aspect ratio
        let widthOnlyAttr = RichImageView.resolvedDisplaySize(
            sizing: .intrinsic,
            availableWidth: 350,
            attributeWidth: 100,
            attributeHeight: nil,
            intrinsicPixelSize: CGSize(width: 400, height: 200)
        )
        XCTAssertEqual(widthOnlyAttr.width, 100, accuracy: 0.01)
        XCTAssertEqual(widthOnlyAttr.height, 50, accuracy: 0.01)

        // Loading placeholder for inline image without attributes stays compact (not full column width)
        let inlineLoading = RichImageView.resolvedDisplaySize(
            sizing: .intrinsic,
            availableWidth: 350,
            attributeWidth: nil,
            attributeHeight: nil,
            intrinsicPixelSize: nil
        )
        XCTAssertEqual(inlineLoading.width, RichImageView.inlinePlaceholderWidth, accuracy: 0.01)
        XCTAssertEqual(inlineLoading.height, RichImageView.inlinePlaceholderHeight, accuracy: 0.01)
        XCTAssertLessThan(inlineLoading.width, 100)

        // Figure full still fills column width even for a small image
        let figureFull = RichImageView.resolvedDisplaySize(
            sizing: .figure(.full),
            availableWidth: 350,
            intrinsicPixelSize: CGSize(width: 23, height: 41)
        )
        XCTAssertEqual(figureFull.width, 350, accuracy: 0.01)
        XCTAssertEqual(figureFull.height, 624, accuracy: 0.01)

        // Figure medium and small keep their column fractions rounded to nearest point (matching web/Android)
        let figureMedium = RichImageView.resolvedDisplaySize(
            sizing: .figure(.medium),
            availableWidth: 350,
            intrinsicPixelSize: CGSize(width: 160, height: 100)
        )
        XCTAssertEqual(figureMedium.width, 245, accuracy: 0.01)
        XCTAssertEqual(figureMedium.height, 153, accuracy: 0.01)

        let figureSmall = RichImageView.resolvedDisplaySize(
            sizing: .figure(.small),
            availableWidth: 350,
            intrinsicPixelSize: CGSize(width: 160, height: 100)
        )
        XCTAssertEqual(figureSmall.width, 140, accuracy: 0.01)
        XCTAssertEqual(figureSmall.height, 88, accuracy: 0.01)

        // Non-integer available width never overflows the column after rounding
        let fractionalFull = RichImageView.resolvedDisplaySize(
            sizing: .figure(.full),
            availableWidth: 350.6,
            intrinsicPixelSize: CGSize(width: 200, height: 100)
        )
        XCTAssertEqual(fractionalFull.width, 350.6, accuracy: 0.01)
        XCTAssertEqual(fractionalFull.height, 175, accuracy: 0.01)

        // pixelSize reads real CGImage pixels rather than scale-divided UIImage.size
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        let baseImage = UIGraphicsImageRenderer(size: CGSize(width: 23, height: 41), format: format).image { ctx in
            UIColor.black.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 23, height: 41))
        }
        let cgImage = try XCTUnwrap(baseImage.cgImage)
        let scaledImage = UIImage(cgImage: cgImage, scale: 3.0, orientation: .up)
        XCTAssertEqual(RichImageView.pixelSize(of: scaledImage), CGSize(width: 23, height: 41))

        let rotatedImage = UIImage(cgImage: cgImage, scale: 2.0, orientation: .right)
        XCTAssertEqual(RichImageView.pixelSize(of: rotatedImage), CGSize(width: 41, height: 23))
    }

    func testInlineSmallImageRendersAtIntrinsicPixelSizeNotFullWidth() async throws {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        let tinyFormulaPNG = UIGraphicsImageRenderer(size: CGSize(width: 23, height: 41), format: format).image { ctx in
            UIColor.black.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 23, height: 41))
        }.pngData()!

        RecordingAssetURLProtocol.reset()
        RecordingAssetURLProtocol.handler = { req in
            let response = HTTPURLResponse(
                url: req.url!,
                statusCode: 200,
                httpVersion: "HTTP/1.1",
                headerFields: ["Content-Type": "image/png"]
            )!
            return (response, tinyFormulaPNG)
        }

        let source = makeAssetSource()
        defer { source.purgeAll() }
        _ = try await source.load(.attempt(assetId: assetId))

        let html = #"<p><img src="/api/v1/admin/question-assets/\#(assetId)" alt="Công thức nhỏ" data-asset-id="\#(assetId)"></p>"#
        let doc = RichHTMLParser.parse(html)
        let view = RichContentView(document: doc, assets: source, fixedWidth: 350)
            .padding(16)
            .background(BrandPalette.defaultLight.bgSurfaceColor)
            .environment(\.brandPalette, .defaultLight)
            .environment(\.statusPalette, .light)

        let (window, controller) = RecoveryViewTestHelper.host(
            view,
            size: CGSize(width: 382, height: 200),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { window.isHidden = true }

        try await Task.sleep(nanoseconds: 150_000_000)
        window.layoutIfNeeded()

        let textViews = RecoveryViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: controller.view)
        XCTAssertEqual(textViews.count, 1, "Inline image must render inside RichTextKitTextView, not a separate segment")
        let tv = try XCTUnwrap(textViews.first)
        let attachment = try XCTUnwrap(
            findInlineImageAttachments(in: tv).first { $0.accessibilityLabel == "Công thức nhỏ" },
            "Expected loaded InlineImageTextAttachment"
        )
        XCTAssertEqual(attachment.loadState, .loaded)
        XCTAssertEqual(attachment.bounds.width, 23, accuracy: 0.5, "Inline 23×41 image must render at 23pt width")
        XCTAssertEqual(attachment.bounds.height, 41, accuracy: 0.5, "Inline 23×41 image must render at 41pt height")
    }

    func testInlineImageStaysInFlowWithSurroundingTextAndClampsWideImage() async throws {
        let smallId = "9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b01"
        let wideId = "9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b02"

        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        let smallPNG = UIGraphicsImageRenderer(size: CGSize(width: 23, height: 41), format: format).image { ctx in
            UIColor.black.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 23, height: 41))
        }.pngData()!
        let widePNG = UIGraphicsImageRenderer(size: CGSize(width: 800, height: 400), format: format).image { ctx in
            UIColor.systemBlue.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 800, height: 400))
        }.pngData()!

        RecordingAssetURLProtocol.reset()
        RecordingAssetURLProtocol.handler = { req in
            let path = req.url?.path ?? ""
            let payload = path.hasSuffix("/\(wideId)") ? widePNG : smallPNG
            let response = HTTPURLResponse(
                url: req.url!,
                statusCode: 200,
                httpVersion: "HTTP/1.1",
                headerFields: ["Content-Type": "image/png"]
            )!
            return (response, payload)
        }

        let source = makeAssetSource()
        defer { source.purgeAll() }
        _ = try await source.load(.attempt(assetId: smallId))
        _ = try await source.load(.attempt(assetId: wideId))

        let smallHtml = #"<p>x = <img src="/api/v1/admin/question-assets/\#(smallId)" alt="phân số" data-asset-id="\#(smallId)"> .</p>"#
        let smallDoc = RichHTMLParser.parse(smallHtml)
        guard case let .paragraph(smallInlines) = smallDoc.blocks.first else {
            return XCTFail("Expected single paragraph block")
        }

        // Inline image must NOT split into separate paragraph segments.
        let segments = RichInlineBuilder.segmentInlines(
            smallInlines,
            availableWidth: 350,
            pointSize: 17,
            textColor: .label,
            formulaEngine: SwaTexFormulaEngine.shared
        )
        XCTAssertEqual(segments.count, 1, "Paragraph 'x = [img] .' must stay a single textRun segment")

        let tokens = RichContentTokens(brand: .defaultLight, status: .light, colorScheme: .light)
        let traits = UITraitCollection(traitsFrom: [
            UITraitCollection(preferredContentSizeCategory: .large),
            UITraitCollection(displayScale: 2.0)
        ])
        let slotPool = RichSlotHostPool()
        let builtSmall = RichInlineBuilder.buildAttributedString(
            from: smallInlines,
            baseSize: 17,
            textStyle: .body,
            textColor: tokens.textUIColor,
            alignment: .left,
            lineSpacing: 4,
            tabularDigits: false,
            blankNumbers: [],
            tokens: tokens,
            traitCollection: traits,
            formulaEngine: SwaTexFormulaEngine.shared,
            slotHostPool: slotPool,
            maxAttachmentWidth: 350,
            assets: source,
            locale: .vi
        )

        XCTAssertEqual(builtSmall.attributed.string, "x = \u{FFFC} .", "Attachment must sit inline between 'x = ' and ' .'")
        XCTAssertEqual(builtSmall.accessibilityText, "x = phân số .", "Accessibility text must include alt inline")

        let smallAttachment = try XCTUnwrap(
            builtSmall.attributed.attribute(.attachment, at: 4, effectiveRange: nil) as? InlineImageTextAttachment,
            "Expected InlineImageTextAttachment at index 4"
        )
        XCTAssertEqual(smallAttachment.loadState, .loaded)
        XCTAssertEqual(smallAttachment.bounds.width, 23, accuracy: 0.01)
        XCTAssertEqual(smallAttachment.bounds.height, 41, accuracy: 0.01)
        let baseFont = RichDynamicTypeFont.scaledFont(baseSize: 17, style: [], textStyle: .body, traitCollection: traits)
        XCTAssertEqual(
            smallAttachment.bounds.origin.y,
            -((41 - baseFont.capHeight) / 2),
            accuracy: 0.5,
            "Inline image must be vertically centered with surrounding text"
        )

        // Wide 800×400 inline image inside a 350pt column clamps to 350×175 while staying inline in the attributed string.
        let wideHtml = #"<p>x = <img src="/api/v1/admin/question-assets/\#(wideId)" alt="hình rộng" data-asset-id="\#(wideId)"> .</p>"#
        let wideDoc = RichHTMLParser.parse(wideHtml)
        guard case let .paragraph(wideInlines) = wideDoc.blocks.first else {
            return XCTFail("Expected single paragraph block for wide image")
        }
        let builtWide = RichInlineBuilder.buildAttributedString(
            from: wideInlines,
            baseSize: 17,
            textStyle: .body,
            textColor: tokens.textUIColor,
            alignment: .left,
            lineSpacing: 4,
            tabularDigits: false,
            blankNumbers: [],
            tokens: tokens,
            traitCollection: traits,
            formulaEngine: SwaTexFormulaEngine.shared,
            slotHostPool: slotPool,
            maxAttachmentWidth: 350,
            assets: source,
            locale: .vi
        )
        XCTAssertEqual(builtWide.attributed.string, "x = \u{FFFC} .")
        let wideAttachment = try XCTUnwrap(
            builtWide.attributed.attribute(.attachment, at: 4, effectiveRange: nil) as? InlineImageTextAttachment
        )
        XCTAssertEqual(wideAttachment.bounds.width, 350, accuracy: 0.01)
        XCTAssertEqual(wideAttachment.bounds.height, 175, accuracy: 0.01)

        // Failed / blocked inline image renders compact error attachment with alt text.
        let blockedHtml = #"<p>x = <img src="https://evil.example/a.png" alt="ảnh lỗi"> .</p>"#
        let blockedDoc = RichHTMLParser.parse(blockedHtml)
        guard case let .paragraph(blockedInlines) = blockedDoc.blocks.first else {
            return XCTFail("Expected single paragraph block for blocked image")
        }
        let builtBlocked = RichInlineBuilder.buildAttributedString(
            from: blockedInlines,
            baseSize: 17,
            textStyle: .body,
            textColor: tokens.textUIColor,
            alignment: .left,
            lineSpacing: 4,
            tabularDigits: false,
            blankNumbers: [],
            tokens: tokens,
            traitCollection: traits,
            formulaEngine: SwaTexFormulaEngine.shared,
            slotHostPool: slotPool,
            maxAttachmentWidth: 350,
            assets: source,
            locale: .vi
        )
        XCTAssertEqual(builtBlocked.attributed.string, "x = \u{FFFC} .")
        let failedAttachment = try XCTUnwrap(
            builtBlocked.attributed.attribute(.attachment, at: 4, effectiveRange: nil) as? InlineImageTextAttachment
        )
        XCTAssertEqual(failedAttachment.loadState, .failed)
        XCTAssertTrue(failedAttachment.accessibilityLabel?.contains("ảnh lỗi") == true)
        XCTAssertLessThan(failedAttachment.bounds.width, 350)
    }

    func testInlineImageHttp500ThenTapRetriesAndDeduplicatesDoubleTap() async throws {
        let retryAssetId = "9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b55"
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        let tinyPNG = UIGraphicsImageRenderer(size: CGSize(width: 23, height: 41), format: format).image { ctx in
            UIColor.black.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 23, height: 41))
        }.pngData()!

        let lock = NSLock()
        var attempts = 0
        RecordingAssetURLProtocol.reset()
        RecordingAssetURLProtocol.handler = { req in
            lock.lock()
            attempts += 1
            let current = attempts
            lock.unlock()

            if current == 1 {
                let resp = HTTPURLResponse(
                    url: req.url!,
                    statusCode: 500,
                    httpVersion: "HTTP/1.1",
                    headerFields: ["Content-Type": "application/json"]
                )!
                return (resp, Data())
            }
            Thread.sleep(forTimeInterval: 0.08)
            let resp = HTTPURLResponse(
                url: req.url!,
                statusCode: 200,
                httpVersion: "HTTP/1.1",
                headerFields: ["Content-Type": "image/png"]
            )!
            return (resp, tinyPNG)
        }

        let source = makeAssetSource()
        defer { source.purgeAll() }

        let html = #"<p>x = <img src="/api/v1/admin/question-assets/\#(retryAssetId)" alt="phân số" data-asset-id="\#(retryAssetId)"> .</p>"#
        let doc = RichHTMLParser.parse(html)
        let view = RichContentView(document: doc, assets: source, locale: .vi, fixedWidth: 350)
            .padding(16)
            .environment(\.brandPalette, .defaultLight)
            .environment(\.statusPalette, .light)

        let (window, controller) = RecoveryViewTestHelper.host(
            view,
            size: CGSize(width: 382, height: 220),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { window.isHidden = true }

        let errorButton = try await waitForErrorButton(in: controller.view, timeout: 3.0)
        XCTAssertEqual(RecordingAssetURLProtocol.snapshotRequests().count, 1)

        let tv = try XCTUnwrap(RecoveryViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: controller.view).first)
        XCTAssertTrue(tv.hasRetryableInlineImages, "Failed inline image must enable retry interaction")
        XCTAssertTrue(tv.isUserInteractionEnabled, "RichTextKitTextView must accept touches for failed inline image retry")
        XCTAssertFalse(tv.isAccessibilityElement, "Container must expose VoiceOver child elements when retry button is mounted")
        XCTAssertEqual(
            errorButton.accessibilityLabel,
            "phân số. \(RichContentStrings.imageLoadError(locale: .vi))"
        )
        XCTAssertTrue(errorButton.accessibilityTraits.contains(.button))
        XCTAssertTrue(
            tv.accessibilityElements?.contains { ($0 as AnyObject) === errorButton } == true,
            "VoiceOver accessibilityElements must include inline image retry button"
        )

        let buttonCenterInTV = errorButton.convert(
            CGPoint(x: errorButton.bounds.midX, y: errorButton.bounds.midY),
            to: tv
        )
        XCTAssertTrue(
            tv.hitTest(buttonCenterInTV, with: nil) === errorButton,
            "Tapping failed inline image attachment must hit retry button"
        )

        // Rapid double-tap must dispatch strictly one retry request while in flight.
        errorButton.sendActions(for: .touchUpInside)
        errorButton.sendActions(for: .touchUpInside)

        let loadedAttachment = try await waitForLoadedInlineAttachment(
            in: controller.view,
            alt: "phân số",
            timeout: 3.0
        )
        XCTAssertEqual(loadedAttachment.loadState, .loaded)
        XCTAssertEqual(loadedAttachment.bounds.width, 23, accuracy: 0.5)
        XCTAssertEqual(loadedAttachment.bounds.height, 41, accuracy: 0.5)
        XCTAssertNil(findErrorButton(in: controller.view), "Inline retry button must unmount once retry succeeds")
        XCTAssertFalse(tv.hasRetryableInlineImages)
        XCTAssertFalse(tv.isUserInteractionEnabled)

        let requests = RecordingAssetURLProtocol.snapshotRequests()
        XCTAssertEqual(requests.count, 2, "Rapid double-tap on failed inline image must send strictly 1 retry request")
        XCTAssertEqual(requests[0].url?.path, requests[1].url?.path)
    }

    func testInlineImageVoiceOverActivateRetriesFromFailedState() async throws {
        let retryAssetId = "9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b66"
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        let tinyPNG = UIGraphicsImageRenderer(size: CGSize(width: 27, height: 41), format: format).image { ctx in
            UIColor.black.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 27, height: 41))
        }.pngData()!

        let lock = NSLock()
        var attempts = 0
        RecordingAssetURLProtocol.reset()
        RecordingAssetURLProtocol.handler = { req in
            lock.lock()
            attempts += 1
            let current = attempts
            lock.unlock()

            if current == 1 {
                let resp = HTTPURLResponse(
                    url: req.url!,
                    statusCode: 500,
                    httpVersion: "HTTP/1.1",
                    headerFields: ["Content-Type": "application/json"]
                )!
                return (resp, Data())
            }
            let resp = HTTPURLResponse(
                url: req.url!,
                statusCode: 200,
                httpVersion: "HTTP/1.1",
                headerFields: ["Content-Type": "image/png"]
            )!
            return (resp, tinyPNG)
        }

        let source = makeAssetSource()
        defer { source.purgeAll() }

        let html = #"<p>y = <img src="/api/v1/admin/question-assets/\#(retryAssetId)" alt="radical" data-asset-id="\#(retryAssetId)"> .</p>"#
        let doc = RichHTMLParser.parse(html)
        let view = RichContentView(document: doc, assets: source, locale: .en, fixedWidth: 350)
            .padding(16)
            .environment(\.brandPalette, .defaultLight)
            .environment(\.statusPalette, .light)

        let (window, controller) = RecoveryViewTestHelper.host(
            view,
            size: CGSize(width: 382, height: 220),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { window.isHidden = true }

        let errorButton = try await waitForErrorButton(in: controller.view, timeout: 3.0)
        XCTAssertEqual(
            errorButton.accessibilityLabel,
            "radical. \(RichContentStrings.imageLoadError(locale: .en))"
        )
        XCTAssertTrue(errorButton.accessibilityActivate(), "VoiceOver activation must trigger inline image retry")

        let loadedAttachment = try await waitForLoadedInlineAttachment(
            in: controller.view,
            alt: "radical",
            timeout: 3.0
        )
        XCTAssertEqual(loadedAttachment.loadState, .loaded)
        XCTAssertEqual(loadedAttachment.bounds.width, 27, accuracy: 0.5)
        XCTAssertEqual(loadedAttachment.bounds.height, 41, accuracy: 0.5)
        XCTAssertNil(findErrorButton(in: controller.view))
        XCTAssertEqual(RecordingAssetURLProtocol.snapshotRequests().count, 2)
    }

    func testInlineRetryTargetYieldsToAdjacentSlotAndNeighbouringText() async throws {
        let imageId = "9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b71"
        RecordingAssetURLProtocol.reset()
        RecordingAssetURLProtocol.handler = { req in
            (HTTPURLResponse(url: req.url!, statusCode: 500, httpVersion: "HTTP/1.1", headerFields: nil)!, Data())
        }
        let source = makeAssetSource()
        defer { source.purgeAll() }

        let html = #"<p>a<img src="/api/v1/admin/question-assets/\#(imageId)" alt="x" data-asset-id="\#(imageId)">[[s1]] tiếp theo là một câu thật dài để dòng kế tiếp có chữ nằm ngay bên dưới huy hiệu ảnh lỗi.</p>"#
        let (window, tv) = try await hostRetryParagraph(html, source: source, slots: ["s1": Self.slotField("s1")])
        defer { window.isHidden = true }
        let button = try await waitForRetryButtons(count: 1, in: tv)[0]
        let badge = button.frame
        let target = Self.minimumTarget(around: badge)
        let field = try XCTUnwrap(RecoveryViewTestHelper.findViews(ofType: UITextField.self, in: tv).first)
        let slotFrame = field.convert(field.bounds, to: tv)

        XCTAssertTrue(tv.hitTest(CGPoint(x: badge.midX, y: badge.midY), with: nil) === button, "Tapping the badge must retry")

        let slotEdge = CGPoint(x: slotFrame.minX + 1, y: slotFrame.midY)
        XCTAssertTrue(target.contains(slotEdge), "Geometry: slot edge \(slotEdge) must sit inside the 44 pt target \(target) of badge \(badge)")
        let slotHit = try XCTUnwrap(tv.hitTest(slotEdge, with: nil), "Slot edge must stay hittable")
        XCTAssertTrue(slotHit === field || slotHit.isDescendant(of: field), "Slot edge must reach the slot, got \(slotHit)")

        let glyphBefore = CGPoint(x: badge.minX - 2, y: badge.midY)
        XCTAssertTrue(target.contains(glyphBefore), "Geometry: glyph point \(glyphBefore) must sit inside target \(target)")
        XCTAssertFalse(tv.hitTest(glyphBefore, with: nil) is InlineImageRetryButton, "The glyph before the badge must not retry")

        let lines = Self.lineRects(in: tv)
        let nextLine = try XCTUnwrap(lines.first { $0.minY >= badge.midY }, "Expected a wrapped line below the badge, lines \(lines)")
        let below = CGPoint(x: badge.midX, y: nextLine.minY + 1)
        XCTAssertTrue(target.contains(below), "Geometry: next-line point \(below) must sit inside target \(target), lines \(lines)")
        XCTAssertFalse(tv.hitTest(below, with: nil) is InlineImageRetryButton, "Text on the next line must not retry")
    }

    func testAdjacentInlineRetryTargetsPickTheBadgeUnderTheTouch() async throws {
        let firstId = "9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b72"
        let secondId = "9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b73"
        RecordingAssetURLProtocol.reset()
        RecordingAssetURLProtocol.handler = { req in
            (HTTPURLResponse(url: req.url!, statusCode: 500, httpVersion: "HTTP/1.1", headerFields: nil)!, Data())
        }
        let source = makeAssetSource()
        defer { source.purgeAll() }

        let html = #"<p><img src="/api/v1/admin/question-assets/\#(firstId)" alt="a" data-asset-id="\#(firstId)"><img src="/api/v1/admin/question-assets/\#(secondId)" alt="b" data-asset-id="\#(secondId)"></p>"#
        let (window, tv) = try await hostRetryParagraph(html, source: source)
        defer { window.isHidden = true }
        let buttons = try await waitForRetryButtons(count: 2, in: tv)
        let first = try XCTUnwrap(buttons.first { $0.attachment.imageData.alt == "a" })
        let second = try XCTUnwrap(buttons.first { $0.attachment.imageData.alt == "b" })
        XCTAssertLessThan(first.frame.minX, second.frame.minX)

        let firstRightEdge = CGPoint(x: first.frame.maxX - 1, y: first.frame.midY)
        XCTAssertTrue(Self.minimumTarget(around: second.frame).contains(firstRightEdge), "Geometry: targets must overlap")
        XCTAssertTrue(tv.hitTest(firstRightEdge, with: nil) === first, "Inside badge a must hit a, not the later badge")
        XCTAssertTrue(tv.hitTest(CGPoint(x: second.frame.minX + 1, y: second.frame.midY), with: nil) === second)

        let afterLineEnd = CGPoint(x: second.frame.maxX + 2, y: second.frame.midY)
        XCTAssertTrue(Self.minimumTarget(around: second.frame).contains(afterLineEnd), "Geometry: badge b must be narrower than 40 pt")
        XCTAssertTrue(tv.hitTest(afterLineEnd, with: nil) === second, "Empty space after the line keeps the 44 pt target")
    }

    func testInlineRetryAndSlotAccessibilityFollowContentOrder() async throws {
        let idA = "9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b74"
        let idB = "9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b75"
        let idC = "9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b76"
        let png = samplePNGData()
        let lock = NSLock()
        var requestsForB = 0
        RecordingAssetURLProtocol.reset()
        RecordingAssetURLProtocol.handler = { req in
            let path = req.url!.path
            var succeed = path.contains(idC)
            if path.contains(idB) {
                lock.lock()
                requestsForB += 1
                succeed = requestsForB > 1
                lock.unlock()
            }
            let status = succeed ? 200 : 500
            let headers = succeed ? ["Content-Type": "image/png"] : [:]
            return (HTTPURLResponse(url: req.url!, statusCode: status, httpVersion: "HTTP/1.1", headerFields: headers)!, succeed ? png : Data())
        }
        let source = makeAssetSource()
        defer { source.purgeAll() }

        func img(_ id: String, _ alt: String) -> String {
            #"<img src="/api/v1/admin/question-assets/\#(id)" alt="\#(alt)" data-asset-id="\#(id)" width="24" height="24">"#
        }
        let html = "<p>Mở \(img(idA, "A")) rồi [[zeta]] tiếp \(img(idB, "B")) và \(img(idC, "C")) sau đó [[alpha]] hết.</p>"
        let (window, tv) = try await hostRetryParagraph(
            html,
            source: source,
            slots: ["zeta": Self.slotField("zeta"), "alpha": Self.slotField("alpha")]
        )
        defer { window.isHidden = true }

        let buttons = try await waitForRetryButtons(count: 2, in: tv)
        XCTAssertEqual(Self.controlOrder(in: tv), ["image:A", "slot:zeta", "image:B", "slot:alpha"])

        try XCTUnwrap(buttons.first { $0.attachment.imageData.alt == "B" }).sendActions(for: .touchUpInside)
        _ = try await waitForRetryButtons(count: 1, in: tv)
        XCTAssertEqual(Self.controlOrder(in: tv), ["image:A", "slot:zeta", "slot:alpha"])
    }

    private func hostRetryParagraph(
        _ html: String,
        source: AttemptAssetSource,
        slots: [String: () -> AnyView] = [:]
    ) async throws -> (UIWindow, RichTextKitTextView) {
        let doc = RichHTMLParser.parse(html, options: RichParseOptions(slotMarkers: true))
        let view = RichContentView(document: doc, assets: source, slots: slots, locale: .vi, fixedWidth: 350)
            .padding(16)
            .environment(\.brandPalette, .defaultLight)
            .environment(\.statusPalette, .light)
        let (window, controller) = RecoveryViewTestHelper.host(
            view,
            size: CGSize(width: 382, height: 320),
            sizeClass: .compact,
            themeMode: .light
        )
        let tv = try XCTUnwrap(RecoveryViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: controller.view).first)
        return (window, tv)
    }

    private func waitForRetryButtons(count: Int, in tv: RichTextKitTextView, timeout: TimeInterval = 3.0) async throws -> [InlineImageRetryButton] {
        let deadline = Date().addingTimeInterval(timeout)
        var buttons: [InlineImageRetryButton] = []
        while Date() < deadline {
            tv.window?.layoutIfNeeded()
            buttons = RecoveryViewTestHelper.findViews(ofType: InlineImageRetryButton.self, in: tv)
            if buttons.count == count {
                return buttons
            }
            try await Task.sleep(nanoseconds: 40_000_000)
        }
        XCTFail("Expected \(count) inline retry buttons, found \(buttons.count)")
        return buttons
    }

    private static func slotField(_ id: String) -> () -> AnyView {
        {
            AnyView(
                TextField("Ô \(id)", text: .constant(""))
                    .frame(width: 80, height: 24)
                    .accessibilityIdentifier("richContent.slot.\(id)")
            )
        }
    }

    private static func minimumTarget(around frame: CGRect) -> CGRect {
        frame.insetBy(dx: -max((44 - frame.width) / 2, 0), dy: -max((44 - frame.height) / 2, 0))
    }

    private static func lineRects(in tv: RichTextKitTextView) -> [CGRect] {
        guard let layoutManager = tv.textLayoutManager else { return [] }
        var rects: [CGRect] = []
        layoutManager.enumerateTextLayoutFragments(from: layoutManager.documentRange.location, options: [.ensuresLayout]) { fragment in
            let origin = fragment.layoutFragmentFrame.origin
            rects.append(contentsOf: fragment.textLineFragments.map { $0.typographicBounds.offsetBy(dx: origin.x, dy: origin.y) })
            return true
        }
        return rects
    }

    /// Controls after the paragraph text element, in order. A slot can expose several SwiftUI elements; they are
    /// attributed to the slot whose text field shares their owning view and collapsed into one entry.
    private static func controlOrder(in tv: RichTextKitTextView) -> [String] {
        let fields = RecoveryViewTestHelper.findViews(ofType: UITextField.self, in: tv)
        func owningView(of element: Any) -> UIView? {
            var current: Any? = element
            while let node = current {
                if let view = node as? UIView { return view }
                if let accessibilityElement = node as? UIAccessibilityElement {
                    current = accessibilityElement.accessibilityContainer
                } else if let object = node as? NSObject, object.responds(to: NSSelectorFromString("accessibilityContainer")) {
                    current = object.value(forKey: "accessibilityContainer")
                } else {
                    current = nil
                }
            }
            return nil
        }
        var order: [String] = []
        for element in (tv.accessibilityElements ?? []).dropFirst() {
            let entry: String
            if let button = element as? InlineImageRetryButton {
                entry = "image:\(button.attachment.imageData.alt)"
            } else if let owner = owningView(of: element), owner !== tv,
                      let field = fields.first(where: { $0 === owner || $0.isDescendant(of: owner) || owner.isDescendant(of: $0) }),
                      let placeholder = field.placeholder
            {
                entry = "slot:\(placeholder.replacingOccurrences(of: "Ô ", with: ""))"
            } else {
                entry = "other:\(type(of: element))"
            }
            if order.last != entry || !entry.hasPrefix("slot:") {
                order.append(entry)
            }
        }
        return order
    }

    private func waitForLoadedInlineAttachment(
        in root: UIView,
        alt: String,
        timeout: TimeInterval
    ) async throws -> InlineImageTextAttachment {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            root.layoutIfNeeded()
            for tv in RecoveryViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: root) {
                if let match = findInlineImageAttachments(in: tv).first(where: {
                    $0.loadState == .loaded && $0.accessibilityLabel == alt
                }) {
                    return match
                }
            }
            try await Task.sleep(nanoseconds: 40_000_000)
        }
        return try XCTUnwrap(nil, "Expected loaded InlineImageTextAttachment for '\(alt)' after retry")
    }

    private func findInlineImageAttachments(in textView: RichTextKitTextView) -> [InlineImageTextAttachment] {
        guard let attr = textView.attributedText else { return [] }
        var found: [InlineImageTextAttachment] = []
        attr.enumerateAttribute(.attachment, in: NSRange(location: 0, length: attr.length)) { value, _, _ in
            if let attachment = value as? InlineImageTextAttachment {
                found.append(attachment)
            }
        }
        return found
    }

    func testMediumIs70PercentCentered() async throws {
        let png = samplePNGData()
        RecordingAssetURLProtocol.reset()
        RecordingAssetURLProtocol.handler = { req in
            let response = HTTPURLResponse(
                url: req.url!,
                statusCode: 200,
                httpVersion: "HTTP/1.1",
                headerFields: ["Content-Type": "image/png"]
            )!
            return (response, png)
        }

        let source = makeAssetSource()
        defer { source.purgeAll() }
        _ = try await source.load(.attempt(assetId: assetId))

        let html = """
        <figure class="image" data-width="medium" data-zoom="true">
          <img src="/api/v1/admin/question-assets/\(assetId)" alt="Biểu đồ số lượng lợn 2015 - 2021" data-asset-id="\(assetId)">
          <figcaption>Biểu đồ số lượng lợn và sản lượng thịt lợn</figcaption>
          <p class="figure-source">Nguồn: Số liệu theo https://www.gso.gov.vn</p>
        </figure>
        """
        let doc = RichHTMLParser.parse(html)
        let columnWidth: CGFloat = 358
        let view = RichContentView(document: doc, assets: source, fixedWidth: columnWidth)
            .padding(16)
            .background(BrandPalette.defaultLight.bgSurfaceColor)
            .environment(\.brandPalette, .defaultLight)
            .environment(\.statusPalette, .light)

        let (window, controller) = RecoveryViewTestHelper.host(
            view,
            size: CGSize(width: 390, height: 480),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { window.isHidden = true }

        try await Task.sleep(nanoseconds: 150_000_000)
        window.layoutIfNeeded()

        let expectedInnerWidth = columnWidth - 24
        let expectedMediumWidth = (expectedInnerWidth * 0.7).rounded()

        let imageViews = RecoveryViewTestHelper.findViews(ofType: UIImageView.self, in: controller.view)
            .filter { $0.bounds.width > 50 }
        let chartView = try XCTUnwrap(imageViews.first, "Expected loaded UIImageView for figure.image")
        let chartFrame = chartView.convert(chartView.bounds, to: window)
        XCTAssertEqual(chartFrame.width, expectedMediumWidth, accuracy: 4.0, "medium image must be ~70% of figure inner column width")

        let centerDelta = abs(chartFrame.midX - window.bounds.midX)
        XCTAssertLessThanOrEqual(centerDelta, 4.0, "medium image must be horizontally centered")

        let textViews = RecoveryViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: controller.view)
        let captionTV = try XCTUnwrap(textViews.first { $0.customAccessibilityDescription.contains("Biểu đồ số lượng lợn") })
        let captionFrame = captionTV.convert(captionTV.bounds, to: window)
        XCTAssertGreaterThanOrEqual(captionFrame.minY, chartFrame.maxY - 2, "Caption must appear below the image")
    }

    func testErrorThenTapRetries() async throws {
        let indexEntries = try ContractFakeTransport.loadIndex()
        let notFoundEntry = try XCTUnwrap(
            indexEntries.first { $0.operationId == "downloadAttemptAsset" && $0.status == 404 }
        )
        let notFoundData = try ContractFixtureLoader.loadData(relativePath: notFoundEntry.file)
        let png = samplePNGData()

        let lock = NSLock()
        var attempts = 0
        RecordingAssetURLProtocol.reset()
        RecordingAssetURLProtocol.handler = { req in
            lock.lock()
            attempts += 1
            let current = attempts
            lock.unlock()

            if current == 1 {
                let resp = HTTPURLResponse(
                    url: req.url!,
                    statusCode: 404,
                    httpVersion: "HTTP/1.1",
                    headerFields: ["Content-Type": "application/json"]
                )!
                return (resp, notFoundData)
            }
            Thread.sleep(forTimeInterval: 0.08)
            let resp = HTTPURLResponse(
                url: req.url!,
                statusCode: 200,
                httpVersion: "HTTP/1.1",
                headerFields: ["Content-Type": "image/png"]
            )!
            return (resp, png)
        }

        let source = makeAssetSource()
        defer { source.purgeAll() }

        let html = """
        <p>Nội dung đề vẫn giữ nguyên</p>
        <figure class="image" data-width="medium" data-zoom="false">
          <img src="/api/v1/admin/question-assets/\(assetId)" alt="Hình minh họa" data-asset-id="\(assetId)">
        </figure>
        """
        let doc = RichHTMLParser.parse(html)
        let view = RichContentView(document: doc, assets: source, locale: .vi, fixedWidth: 358)
            .padding(16)
            .environment(\.brandPalette, .defaultLight)
            .environment(\.statusPalette, .light)

        let (window, controller) = RecoveryViewTestHelper.host(
            view,
            size: CGSize(width: 390, height: 420),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { window.isHidden = true }

        let errorButton = try await waitForErrorButton(in: controller.view, timeout: 3.0)
        XCTAssertEqual(RecordingAssetURLProtocol.snapshotRequests().count, 1)

        let errorLabels = RecoveryViewTestHelper.findViews(ofType: UILabel.self, in: errorButton)
            .compactMap(\.text)
        XCTAssertTrue(errorLabels.contains("Hình minh họa"), "Error frame must display image alt text")
        XCTAssertTrue(
            errorLabels.contains(RichContentStrings.imageLoadError(locale: .vi)),
            "Error frame must display localized retry prompt"
        )
        let errorIcons = RecoveryViewTestHelper.findViews(ofType: UIImageView.self, in: errorButton)
        XCTAssertFalse(errorIcons.isEmpty, "Error frame must display broken-image icon")
        XCTAssertEqual(
            errorButton.accessibilityLabel,
            "Hình minh họa. \(RichContentStrings.imageLoadError(locale: .vi))"
        )

        let loadedBeforeRetry = RecoveryViewTestHelper.findViews(ofType: UIImageView.self, in: controller.view)
            .filter { $0.bounds.width > 50 && !$0.isDescendant(of: errorButton) }
        XCTAssertTrue(loadedBeforeRetry.isEmpty, "No loaded chart UIImageView should mount while in failed state")

        let preservedTextBefore = RecoveryViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: controller.view)
        XCTAssertTrue(preservedTextBefore.contains { $0.customAccessibilityDescription.contains("Nội dung đề vẫn giữ nguyên") })

        errorButton.sendActions(for: .touchUpInside)
        errorButton.sendActions(for: .touchUpInside)

        let loadedAfterRetry = try await waitForLoadedImageView(in: controller.view, timeout: 3.0)
        XCTAssertEqual(loadedAfterRetry.accessibilityLabel, "Hình minh họa")
        XCTAssertNil(findErrorButton(in: controller.view), "Error frame must clear once retry succeeds")

        let requests = RecordingAssetURLProtocol.snapshotRequests()
        XCTAssertEqual(requests.count, 2, "Rapid double-tap on retry button must dispatch only one retry request")
        XCTAssertEqual(requests[0].url?.path, requests[1].url?.path, "Retry must call the exact same attempt asset path")

        let preservedTextAfter = RecoveryViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: controller.view)
        XCTAssertTrue(preservedTextAfter.contains { $0.customAccessibilityDescription.contains("Nội dung đề vẫn giữ nguyên") })
    }

    func testOfflineErrorThenTapRetries() async throws {
        let png = samplePNGData()
        let lock = NSLock()
        var attempts = 0
        RecordingAssetURLProtocol.reset()
        RecordingAssetURLProtocol.handler = { req in
            lock.lock()
            attempts += 1
            let current = attempts
            lock.unlock()

            if current == 1 {
                throw URLError(.notConnectedToInternet)
            }
            let resp = HTTPURLResponse(
                url: req.url!,
                statusCode: 200,
                httpVersion: "HTTP/1.1",
                headerFields: ["Content-Type": "image/png"]
            )!
            return (resp, png)
        }

        let source = makeAssetSource()
        defer { source.purgeAll() }

        let html = """
        <p>Surrounding content stays intact</p>
        <figure class="image" data-width="medium" data-zoom="false">
          <img src="" alt="Offline diagram" data-asset-id="\(assetId)">
        </figure>
        """
        let doc = RichHTMLParser.parse(html)
        let view = RichContentView(document: doc, assets: source, locale: .en, fixedWidth: 358)
            .padding(16)
            .environment(\.brandPalette, .defaultLight)
            .environment(\.statusPalette, .light)

        let (window, controller) = RecoveryViewTestHelper.host(
            view,
            size: CGSize(width: 390, height: 420),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { window.isHidden = true }

        let errorButton = try await waitForErrorButton(in: controller.view, timeout: 3.0)
        let errorLabels = RecoveryViewTestHelper.findViews(ofType: UILabel.self, in: errorButton)
            .compactMap(\.text)
        XCTAssertTrue(errorLabels.contains("Offline diagram"))
        XCTAssertTrue(errorLabels.contains(RichContentStrings.imageLoadError(locale: .en)))

        errorButton.sendActions(for: .touchUpInside)

        let loadedImage = try await waitForLoadedImageView(in: controller.view, timeout: 3.0)
        XCTAssertEqual(loadedImage.accessibilityLabel, "Offline diagram")
        XCTAssertNil(findErrorButton(in: controller.view))

        let requests = RecordingAssetURLProtocol.snapshotRequests()
        XCTAssertEqual(requests.count, 2)
        XCTAssertEqual(requests[0].url?.path, requests[1].url?.path)
        let preserved = RecoveryViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: controller.view)
        XCTAssertTrue(preserved.contains { $0.customAccessibilityDescription.contains("Surrounding content stays intact") })
    }

    private func findErrorButton(in root: UIView) -> UIButton? {
        RecoveryViewTestHelper.findViews(ofType: UIButton.self, in: root)
            .first { $0.accessibilityIdentifier == "richContent.image.error" }
    }

    private func waitForErrorButton(in root: UIView, timeout: TimeInterval) async throws -> UIButton {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            root.layoutIfNeeded()
            if let button = findErrorButton(in: root) {
                return button
            }
            try await Task.sleep(nanoseconds: 40_000_000)
        }
        return try XCTUnwrap(findErrorButton(in: root), "Expected richContent.image.error UIButton to appear")
    }

    private func waitForLoadedImageView(in root: UIView, timeout: TimeInterval) async throws -> UIImageView {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            root.layoutIfNeeded()
            let errorBtn = findErrorButton(in: root)
            let loaded = RecoveryViewTestHelper.findViews(ofType: UIImageView.self, in: root)
                .first { view in
                    view.bounds.width > 50 && (errorBtn == nil || !view.isDescendant(of: errorBtn!))
                }
            if let loaded {
                return loaded
            }
            try await Task.sleep(nanoseconds: 40_000_000)
        }
        return try XCTUnwrap(nil, "Expected loaded chart UIImageView after tapping retry")
    }
}
