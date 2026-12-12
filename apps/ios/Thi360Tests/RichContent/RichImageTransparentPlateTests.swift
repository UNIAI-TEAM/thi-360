import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class RichImageTransparentPlateTests: XCTestCase {
    private let attemptId = "77777777-7777-4777-8777-777777777777"
    private let fixtureIds = [
        "06f5d04d-c604-46b3-889a-dbba64d30b14",
        "301f18f3-2e25-4376-a414-cd4c33c6d2a0",
        "90499290-a10d-4ea1-a0df-e99a88706745"
    ]
    private let lightInkAssetId = "11111111-2222-4333-8444-555555555501"
    private let mixedInkAssetId = "11111111-2222-4333-8444-555555555502"
    private let opaqueAssetId = "11111111-2222-4333-8444-555555555503"

    override func tearDown() {
        RecordingAssetURLProtocol.reset()
        super.tearDown()
    }

    func testTransparentDarkInkGetsWhitePlateInDarkModeOnly() async throws {
        let darkFormulaData = try loadFixturePNG(named: fixtureIds[0])
        let source = makeAssetSource(payloads: [fixtureIds[0]: darkFormulaData])
        defer { source.purgeAll() }
        _ = try await source.load(.attempt(assetId: fixtureIds[0]))

        let html = #"<p>Công thức: <img src="" alt="cong-thuc-den" data-asset-id="\#(fixtureIds[0])"></p>"#
        let doc = RichHTMLParser.parse(html)

        let darkBg = try await hostRichContentAndReadImageBackground(document: doc, assets: source, mode: .dark)
        assertIsWhitePlate(darkBg, message: "Transparent dark-ink image must have white plate in dark mode")

        let lightBg = try await hostRichContentAndReadImageBackground(document: doc, assets: source, mode: .light)
        assertIsClearPlate(lightBg, message: "Transparent dark-ink image must keep clear background in light mode")
    }

    func testTransparentLightInkGetsDarkPlateInLightModeOnly() async throws {
        let whiteInkPNG = makePNG(width: 120, height: 60, opaque: false) { ctx in
            UIColor.white.setFill()
            ctx.fill(CGRect(x: 20, y: 18, width: 80, height: 24))
        }
        let source = makeAssetSource(payloads: [lightInkAssetId: whiteInkPNG])
        defer { source.purgeAll() }
        _ = try await source.load(.attempt(assetId: lightInkAssetId))

        let html = #"<p>Công thức sáng: <img src="" alt="cong-thuc-trang" data-asset-id="\#(lightInkAssetId)"></p>"#
        let doc = RichHTMLParser.parse(html)

        let lightBg = try await hostRichContentAndReadImageBackground(document: doc, assets: source, mode: .light)
        assertIsDarkPlate(lightBg, message: "Transparent light-ink image must have dark plate in light mode")

        let darkBg = try await hostRichContentAndReadImageBackground(document: doc, assets: source, mode: .dark)
        assertIsClearPlate(darkBg, message: "Transparent light-ink image must keep clear background in dark mode")
    }

    func testTransparentMixedInkGetsWhitePlateInDarkModeOnly() async throws {
        let mixedInkPNG = makePNG(width: 120, height: 60, opaque: false) { ctx in
            UIColor.black.setFill()
            ctx.fill(CGRect(x: 10, y: 15, width: 45, height: 30))
            UIColor.white.setFill()
            ctx.fill(CGRect(x: 65, y: 15, width: 45, height: 30))
        }
        let source = makeAssetSource(payloads: [mixedInkAssetId: mixedInkPNG])
        defer { source.purgeAll() }
        _ = try await source.load(.attempt(assetId: mixedInkAssetId))

        let html = #"<p>Ảnh trộn: <img src="" alt="anh-tron" data-asset-id="\#(mixedInkAssetId)"></p>"#
        let doc = RichHTMLParser.parse(html)

        let darkBg = try await hostRichContentAndReadImageBackground(document: doc, assets: source, mode: .dark)
        assertIsWhitePlate(darkBg, message: "Transparent mixed-ink image must have white plate in dark mode")

        let lightBg = try await hostRichContentAndReadImageBackground(document: doc, assets: source, mode: .light)
        assertIsClearPlate(lightBg, message: "Transparent mixed-ink image must keep clear background in light mode")
    }

    func testOpaqueImageHasNoPlateInLightOrDark() async throws {
        let opaquePNG = makePNG(width: 120, height: 60, opaque: true) { ctx in
            UIColor.black.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 120, height: 60))
        }
        let source = makeAssetSource(payloads: [opaqueAssetId: opaquePNG])
        defer { source.purgeAll() }
        _ = try await source.load(.attempt(assetId: opaqueAssetId))

        let html = #"<figure class="image" data-width="medium" data-zoom="false"><img src="" alt="anh-duc" data-asset-id="\#(opaqueAssetId)"></figure>"#
        let doc = RichHTMLParser.parse(html)

        let darkBg = try await hostRichContentAndReadImageBackground(document: doc, assets: source, mode: .dark)
        assertIsClearPlate(darkBg, message: "Opaque image must not receive a plate in dark mode")

        let lightBg = try await hostRichContentAndReadImageBackground(document: doc, assets: source, mode: .light)
        assertIsClearPlate(lightBg, message: "Opaque image must not receive a plate in light mode")
    }

    func testZoomViewerAppliesSameContrastPlate() async throws {
        let darkFormulaData = try loadFixturePNG(named: fixtureIds[0])
        let darkFormulaImage = try XCTUnwrap(UIImage(data: darkFormulaData))
        let darkTokens = RichContentTokens(brand: .defaultDark, status: .dark, colorScheme: .dark)
        let lightTokens = RichContentTokens(brand: .defaultLight, status: .light, colorScheme: .light)

        let darkPlate = darkTokens.imagePlateUIColor(for: ImageInkAnalyzer.analyze(darkFormulaImage))
        let darkZoomView = ImageZoomViewer(
            image: darkFormulaImage,
            alt: "zoom-dark-ink",
            caption: nil,
            plateColor: darkPlate,
            tokens: darkTokens,
            locale: .vi,
            onClose: {}
        )
        let (darkWin, darkCtrl) = HostedViewInspector.host(
            darkZoomView,
            size: CGSize(width: 390, height: 600),
            style: .dark,
            sizeClass: .compact,
            settleSeconds: 0.08
        )
        defer { darkWin.isHidden = true }
        let darkZoomImageView = try XCTUnwrap(
            RecoveryViewTestHelper.findViews(ofType: UIImageView.self, in: darkCtrl.view)
                .first { $0.accessibilityIdentifier == "richContent.imageZoom.imageView" }
        )
        assertIsWhitePlate(darkZoomImageView.backgroundColor, message: "Zoom viewer must apply white plate for dark-ink transparent PNG in dark mode")

        let whiteInkPNG = makePNG(width: 120, height: 60, opaque: false) { ctx in
            UIColor.white.setFill()
            ctx.fill(CGRect(x: 20, y: 18, width: 80, height: 24))
        }
        let whiteInkImage = try XCTUnwrap(UIImage(data: whiteInkPNG))
        let lightPlate = lightTokens.imagePlateUIColor(for: ImageInkAnalyzer.analyze(whiteInkImage))
        let lightZoomView = ImageZoomViewer(
            image: whiteInkImage,
            alt: "zoom-light-ink",
            caption: nil,
            plateColor: lightPlate,
            tokens: lightTokens,
            locale: .en,
            onClose: {}
        )
        let (lightWin, lightCtrl) = HostedViewInspector.host(
            lightZoomView,
            size: CGSize(width: 390, height: 600),
            style: .light,
            sizeClass: .compact,
            settleSeconds: 0.08
        )
        defer { lightWin.isHidden = true }
        let lightZoomImageView = try XCTUnwrap(
            RecoveryViewTestHelper.findViews(ofType: UIImageView.self, in: lightCtrl.view)
                .first { $0.accessibilityIdentifier == "richContent.imageZoom.imageView" }
        )
        assertIsDarkPlate(lightZoomImageView.backgroundColor, message: "Zoom viewer must apply dark plate for light-ink transparent PNG in light mode")
    }

    func testSampleTransparentFormulasInQuestionReviewLightDarkViEn() async throws {
        var payloads: [String: Data] = [:]
        for id in fixtureIds {
            payloads[id] = try loadFixturePNG(named: id)
        }
        payloads[lightInkAssetId] = makePNG(width: 140, height: 50, opaque: false) { ctx in
            let attrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.boldSystemFont(ofSize: 22),
                .foregroundColor: UIColor.white
            ]
            ("a + b = 1" as NSString).draw(at: CGPoint(x: 16, y: 12), withAttributes: attrs)
        }

        let source = makeAssetSource(payloads: payloads)
        defer { source.purgeAll() }
        for id in payloads.keys {
            _ = try await source.load(.attempt(assetId: id))
        }

        let item = QuestionItem.singleChoice(
            id: "q-transparent-demo",
            displayNo: 1,
            points: 1.0,
            stem: """
            <p>Cho biểu thức:</p>
            <p><img src="" alt="formula-1" data-asset-id="\(fixtureIds[0])"></p>
            """,
            optionOrder: ["opt-a", "opt-b", "opt-c"],
            options: [
                ChoiceOption(
                    id: "opt-a",
                    content: #"<p><img src="" alt="formula-2" data-asset-id="\#(fixtureIds[1])"></p>"#,
                    correct: true
                ),
                ChoiceOption(
                    id: "opt-b",
                    content: #"<p><img src="" alt="formula-3" data-asset-id="\#(fixtureIds[2])"></p>"#,
                    correct: false
                ),
                ChoiceOption(
                    id: "opt-c",
                    content: #"<p><img src="" alt="formula-white" data-asset-id="\#(lightInkAssetId)"></p>"#,
                    correct: false
                )
            ]
        )
        let review = ItemReview(
            outcome: .correct,
            earned: 1.0,
            max: 1.0,
            solutionHtml: #"<p>Rút gọn từ biểu thức đề cho ta thu được:</p><p><img src="" alt="solution-formula" data-asset-id="\#(fixtureIds[1])"></p>"#
        )
        let picked = AnswerValues.singleChoice(item: item, optionId: "opt-a")

        let combos: [(ThemeMode, AppLocale)] = [
            (.light, .vi),
            (.dark, .vi),
            (.light, .en),
            (.dark, .en)
        ]

        let size = CGSize(width: 390, height: 844)
        for (mode, locale) in combos {
            let palette = BrandPaletteSet.defaultThi360Green.palette(for: mode)
            let statusPalette = StatusPalette.forMode(mode)
            let view = ScrollView {
                QuestionView(
                    item: item,
                    answer: picked,
                    mode: .review(review),
                    onAnswer: { _ in },
                    assets: source,
                    locale: locale,
                    fixedWidth: 358
                )
                .padding(16)
            }
            .background(palette.bgPageColor)
            .environment(\.brandPalette, palette)
            .environment(\.statusPalette, statusPalette)
            .environment(\.colorScheme, mode == .dark ? .dark : .light)

            let (window, controller) = HostedViewInspector.host(
                view,
                size: size,
                style: mode == .dark ? .dark : .light,
                sizeClass: .compact,
                settleSeconds: 0.12
            )
            defer { window.isHidden = true }

            try await Task.sleep(nanoseconds: 250_000_000)
            window.layoutIfNeeded()
            HostedViewInspector.settle(window: window, seconds: 0.08)

            let (image, png) = try HostedViewInspector.renderPNG(window: window, size: size)
            let shotName = "\(shotsPrefix())-review-\(mode.rawValue)-\(locale.rawValue)"
            let attachment = XCTAttachment(image: image)
            attachment.name = "\(shotName).png"
            attachment.lifetime = .keepAlways
            add(attachment)
            writeShotIfConfigured(png: png, name: shotName)

            let loadedAttachments = findInlineImageAttachments(in: controller.view)
                .filter { $0.loadState == .loaded }

            let darkFormulaAttachments = loadedAttachments.filter {
                ["formula-1", "formula-2", "formula-3", "solution-formula"].contains($0.accessibilityLabel ?? "")
            }
            XCTAssertGreaterThanOrEqual(
                darkFormulaAttachments.count,
                3,
                "Expected sample dark-ink formula InlineImageTextAttachments to be mounted for \(mode.rawValue)-\(locale.rawValue)"
            )
            for attachment in darkFormulaAttachments {
                if mode == .dark {
                    assertIsWhitePlate(attachment.plateColor, message: "Dark mode must show white plate for \(attachment.accessibilityLabel ?? "")")
                } else {
                    assertIsClearPlate(attachment.plateColor, message: "Light mode must keep clear background for \(attachment.accessibilityLabel ?? "")")
                }
            }

            if let whiteFormulaAttachment = loadedAttachments.first(where: { $0.accessibilityLabel == "formula-white" }) {
                if mode == .light {
                    assertIsDarkPlate(whiteFormulaAttachment.plateColor, message: "Light mode must show dark plate for white-ink formula")
                } else {
                    assertIsClearPlate(whiteFormulaAttachment.plateColor, message: "Dark mode must keep clear background for white-ink formula")
                }
            }
        }
    }

    private func hostRichContentAndReadImageBackground(
        document: RichDocument,
        assets: AttemptAssetSource,
        mode: ThemeMode
    ) async throws -> UIColor? {
        let palette = BrandPaletteSet.defaultThi360Green.palette(for: mode)
        let view = RichContentView(document: document, assets: assets, fixedWidth: 358)
            .padding(16)
            .background(palette.bgSurfaceColor)
            .environment(\.brandPalette, palette)
            .environment(\.statusPalette, StatusPalette.forMode(mode))
            .environment(\.colorScheme, mode == .dark ? .dark : .light)

        let (window, controller) = RecoveryViewTestHelper.host(
            view,
            size: CGSize(width: 390, height: 320),
            sizeClass: .compact,
            themeMode: mode
        )
        defer { window.isHidden = true }

        try await Task.sleep(nanoseconds: 250_000_000)
        window.layoutIfNeeded()

        if let attachment = findInlineImageAttachments(in: controller.view).first(where: { $0.loadState == .loaded }) {
            return attachment.plateColor
        }
        let imageView = try XCTUnwrap(
            RecoveryViewTestHelper.findViews(ofType: UIImageView.self, in: controller.view)
                .first { $0.bounds.width > 40 },
            "Expected loaded UIImageView or InlineImageTextAttachment in RichContentView"
        )
        return imageView.backgroundColor
    }

    private func findInlineImageAttachments(in root: UIView) -> [InlineImageTextAttachment] {
        var found: [InlineImageTextAttachment] = []
        for tv in RecoveryViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: root) {
            guard let attr = tv.attributedText else { continue }
            attr.enumerateAttribute(.attachment, in: NSRange(location: 0, length: attr.length)) { value, _, _ in
                if let attachment = value as? InlineImageTextAttachment {
                    found.append(attachment)
                }
            }
        }
        return found
    }

    private func loadFixturePNG(named resourceName: String) throws -> Data {
        let bundle = Bundle(for: RichImageTransparentPlateTests.self)
        let url = try XCTUnwrap(
            bundle.url(forResource: resourceName, withExtension: "png"),
            "Missing fixture \(resourceName).png in Thi360Tests bundle"
        )
        return try Data(contentsOf: url)
    }

    private func makePNG(width: Int, height: Int, opaque: Bool, draw: (UIGraphicsImageRendererContext) -> Void) -> Data {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = opaque
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format)
        return renderer.image(actions: draw).pngData()!
    }

    private func makeAssetSource(payloads: [String: Data]) -> AttemptAssetSource {
        RecordingAssetURLProtocol.reset()
        RecordingAssetURLProtocol.handler = { req in
            let path = req.url?.path ?? ""
            for (assetId, data) in payloads where path.hasSuffix("/\(assetId)") {
                let response = HTTPURLResponse(
                    url: req.url!,
                    statusCode: 200,
                    httpVersion: "HTTP/1.1",
                    headerFields: ["Content-Type": "image/png"]
                )!
                return (response, data)
            }
            let response = HTTPURLResponse(
                url: req.url!,
                statusCode: 404,
                httpVersion: "HTTP/1.1",
                headerFields: ["Content-Type": "application/json"]
            )!
            return (response, Data("{}".utf8))
        }

        let tokenStore = InMemoryTokenStore(
            initialTokens: SessionTokens(
                accessToken: "plate-token",
                refreshToken: "plate-refresh",
                accessExpiresIn: 3600,
                refreshExpiresIn: 86_400,
                mustChangePassword: false,
                username: "student1",
                accountId: "acc-plate"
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

    private func rgba(_ color: UIColor?) -> (r: CGFloat, g: CGFloat, b: CGFloat, a: CGFloat) {
        guard let color else { return (0, 0, 0, 0) }
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        if color.getRed(&r, green: &g, blue: &b, alpha: &a) {
            return (r, g, b, a)
        }
        var white: CGFloat = 0
        if color.getWhite(&white, alpha: &a) {
            return (white, white, white, a)
        }
        return (0, 0, 0, 0)
    }

    private func assertIsWhitePlate(_ color: UIColor?, message: String, file: StaticString = #filePath, line: UInt = #line) {
        let c = rgba(color)
        XCTAssertGreaterThan(c.a, 0.95, message, file: file, line: line)
        XCTAssertGreaterThan(c.r, 0.95, message, file: file, line: line)
        XCTAssertGreaterThan(c.g, 0.95, message, file: file, line: line)
        XCTAssertGreaterThan(c.b, 0.95, message, file: file, line: line)
    }

    private func assertIsDarkPlate(_ color: UIColor?, message: String, file: StaticString = #filePath, line: UInt = #line) {
        let c = rgba(color)
        XCTAssertGreaterThan(c.a, 0.95, message, file: file, line: line)
        XCTAssertEqual(c.r, CGFloat(0x1F) / 255.0, accuracy: 0.03, message, file: file, line: line)
        XCTAssertEqual(c.g, CGFloat(0x23) / 255.0, accuracy: 0.03, message, file: file, line: line)
        XCTAssertEqual(c.b, CGFloat(0x28) / 255.0, accuracy: 0.03, message, file: file, line: line)
    }

    private func assertIsClearPlate(_ color: UIColor?, message: String, file: StaticString = #filePath, line: UInt = #line) {
        let c = rgba(color)
        XCTAssertLessThan(c.a, 0.05, message, file: file, line: line)
    }

    private func shotsPrefix() -> String {
        let env = ProcessInfo.processInfo.environment
        return [env["TEST_RUNNER_THI360_IMG_SHOTS_PREFIX"], env["THI360_IMG_SHOTS_PREFIX"]]
            .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .first(where: { !$0.isEmpty }) ?? "shot"
    }

    private func writeShotIfConfigured(png: Data, name: String) {
        let env = ProcessInfo.processInfo.environment
        let outputDir = [env["TEST_RUNNER_THI360_IMG_SHOTS_DIR"], env["THI360_IMG_SHOTS_DIR"]]
            .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .first(where: { !$0.isEmpty })
        guard let outputDir else { return }
        let dirURL = URL(fileURLWithPath: outputDir, isDirectory: true)
        try? FileManager.default.createDirectory(at: dirURL, withIntermediateDirectories: true)
        try? png.write(to: dirURL.appendingPathComponent("\(name).png"))
    }
}
