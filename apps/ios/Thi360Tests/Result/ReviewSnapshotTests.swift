import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class ReviewSnapshotTests: XCTestCase {
    private struct Viewport {
        let name: String
        let size: CGSize
        let sizeClass: UIUserInterfaceSizeClass
        let shellWidth: ShellWidth
    }

    private let viewports: [Viewport] = [
        Viewport(name: "iphone-390x844", size: CGSize(width: 390, height: 844), sizeClass: .compact, shellWidth: .narrow),
        Viewport(name: "ipad-landscape-1180x820", size: CGSize(width: 1180, height: 820), sizeClass: .regular, shellWidth: .twoColumn),
        Viewport(name: "ipad-portrait-820x1180", size: CGSize(width: 820, height: 1180), sizeClass: .regular, shellWidth: .twoColumn),
        Viewport(name: "duo-folded-466x678", size: CGSize(width: 466, height: 678), sizeClass: .compact, shellWidth: .narrow),
        Viewport(name: "duo-unfolded-669x951", size: CGSize(width: 669, height: 951), sizeClass: .regular, shellWidth: .twoColumn)
    ]

    private func makeViewModel(model: ReviewModel, selectedPartIndex: Int = 0) throws -> ReviewViewModel {
        let (_, _, transport, preferences) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        )
        let tokenStore = InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens())
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { await MainActor.run { preferences.locale } }
        )
        let repo = ResultRepository(
            api: OpenAPIResultAPI(apiClient: apiClient),
            catalogOptionsCache: CatalogOptionsCache(apiClient: apiClient)
        )
        let vm = ReviewViewModel(
            attemptId: model.attemptId,
            repository: repo,
            assetSource: ResultViewTestHelper.makeOfflineAssetSource(attemptId: model.attemptId)
        )
        vm.setModelForTesting(model, selectedPartIndex: selectedPartIndex)
        return vm
    }

    func testReviewSnapshotMatrixLightAndDark() throws {
        let scoredResult = try ResultTestFixtures.decodeResult(variant: "scored")
        let pendingResult = try ResultTestFixtures.decodeResult(variant: "pending-review")

        let fullSolution = ReviewMapper.map(
            try ResultTestFixtures.decodeReviewPayload(variant: "full-solution"),
            resultSummary: scoredResult
        )
        let pendingReview = ReviewMapper.map(
            try ResultTestFixtures.decodeReviewPayload(variant: "pending-review"),
            resultSummary: pendingResult
        )

        let states: [(String, ReviewModel, Int)] = [
            ("full-solution", fullSolution, 0),
            ("pending-review", pendingReview, 1)
        ]

        for (stateName, model, partIndex) in states {
            let vm = try makeViewModel(model: model, selectedPartIndex: partIndex)
            for viewport in viewports {
                let prefix = "review-\(stateName)-\(viewport.name)"
                let lightPNG = try captureSnapshot(
                    name: "\(prefix)-light",
                    viewport: viewport,
                    style: .light,
                    palette: .defaultLight,
                    statusPalette: .light,
                    viewModel: vm
                )
                let darkPNG = try captureSnapshot(
                    name: "\(prefix)-dark",
                    viewport: viewport,
                    style: .dark,
                    palette: .defaultDark,
                    statusPalette: .dark,
                    viewModel: vm
                )
                XCTAssertNotEqual(lightPNG, darkPNG, "Light and dark snapshots for \(prefix) must differ")
            }
        }
    }

    func testReviewTransparentFormulaImagesLightAndDark() async throws {
        let attemptId = "88888888-8888-4888-8888-888888888888"
        let assetId = "06f5d04d-c604-46b3-889a-dbba64d30b14"
        let bundle = Bundle(for: ReviewSnapshotTests.self)
        let fixtureURL = try XCTUnwrap(bundle.url(forResource: assetId, withExtension: "png"))
        let fixtureData = try Data(contentsOf: fixtureURL)

        RecordingAssetURLProtocol.reset()
        RecordingAssetURLProtocol.handler = { req in
            let response = HTTPURLResponse(
                url: req.url!,
                statusCode: 200,
                httpVersion: "HTTP/1.1",
                headerFields: ["Content-Type": "image/png"]
            )!
            return (response, fixtureData)
        }
        defer { RecordingAssetURLProtocol.reset() }

        let (_, _, transport, preferences) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        )
        let tokenStore = InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens())
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { await MainActor.run { preferences.locale } }
        )
        let assetSource = AttemptAssetSource(
            attemptId: attemptId,
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            refresher: apiClient.refresher,
            session: AttemptAssetSource.makeNoDiskCacheSession(protocolClasses: [RecordingAssetURLProtocol.self])
        )
        defer { assetSource.purgeAll() }
        _ = try await assetSource.load(.attempt(assetId: assetId))

        let item = QuestionItem.singleChoice(
            id: "review-transparent-q1",
            displayNo: 1,
            points: 1,
            stem: #"<p>Giá trị biểu thức <img src="" alt="review-formula" data-asset-id="\#(assetId)"></p>"#,
            optionOrder: ["o1"],
            options: [ChoiceOption(id: "o1", content: "<p>A</p>", correct: true)]
        )
        let review = ItemReview(
            outcome: .correct,
            earned: 1,
            max: 1,
            solutionHtml: #"<p>Lời giải: <img src="" alt="review-solution" data-asset-id="\#(assetId)"></p>"#
        )
        let part = ReviewPartItem(
            id: "part-1",
            partId: "part-1",
            partCode: "P1",
            partName: "Phần 1",
            ord: 1,
            state: "FINISHED",
            pendingReview: false,
            score: 1,
            maxScore: 1
        )
        let model = ReviewModel(
            attemptId: attemptId,
            state: .scored,
            selectedPartCode: "P1",
            parts: [part],
            groups: [
                ReviewGroup(
                    id: item.id,
                    partId: part.partId,
                    partCode: part.partCode,
                    displayNo: 1,
                    rangeFrom: nil,
                    rangeTo: nil,
                    outcome: .correct,
                    item: item,
                    studentAnswer: AnswerValues.singleChoice(item: item, optionId: "o1"),
                    childAnswers: [:],
                    mode: .review(review),
                    essayCriteria: []
                )
            ],
            resultSummary: nil
        )
        let repo = ResultRepository(
            api: OpenAPIResultAPI(apiClient: apiClient),
            catalogOptionsCache: CatalogOptionsCache(apiClient: apiClient)
        )
        let vm = ReviewViewModel(attemptId: attemptId, repository: repo, assetSource: assetSource)
        vm.setModelForTesting(model, selectedPartIndex: 0)

        let viewport = viewports[0]
        for (mode, style, palette, status) in [
            (ThemeMode.light, UIUserInterfaceStyle.light, BrandPalette.defaultLight, StatusPalette.light),
            (ThemeMode.dark, UIUserInterfaceStyle.dark, BrandPalette.defaultDark, StatusPalette.dark)
        ] {
            let content = ReviewView(
                viewModel: vm,
                locale: .vi,
                onBackToResult: {},
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            )
            .environment(\.brandPalette, palette)
            .environment(\.statusPalette, status)
            .environment(\.shellWidth, viewport.shellWidth)
            .environment(\.colorScheme, mode == .dark ? .dark : .light)

            let (window, controller) = HostedViewInspector.host(
                content,
                size: viewport.size,
                style: style,
                sizeClass: viewport.sizeClass,
                settleSeconds: 0.12
            )
            defer { window.isHidden = true }

            try await Task.sleep(nanoseconds: 250_000_000)
            window.layoutIfNeeded()

            var formulaAttachment: InlineImageTextAttachment?
            for tv in RecoveryViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: controller.view) {
                guard let attr = tv.attributedText else { continue }
                attr.enumerateAttribute(.attachment, in: NSRange(location: 0, length: attr.length)) { value, _, _ in
                    if let att = value as? InlineImageTextAttachment, att.accessibilityLabel == "review-formula" {
                        formulaAttachment = att
                    }
                }
            }
            let resolvedAttachment = try XCTUnwrap(formulaAttachment, "Expected inline review-formula attachment")
            var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
            let hasRGBA = resolvedAttachment.plateColor?.getRed(&r, green: &g, blue: &b, alpha: &a) ?? false
            if mode == .dark {
                XCTAssertTrue(hasRGBA && a > 0.95 && r > 0.95 && g > 0.95 && b > 0.95, "Review dark mode must show white plate for transparent dark-ink formula")
            } else {
                XCTAssertTrue(!hasRGBA || a < 0.05, "Review light mode must keep clear background for transparent dark-ink formula")
            }
        }
    }

    private func captureSnapshot(
        name: String,
        viewport: Viewport,
        style: UIUserInterfaceStyle,
        palette: BrandPalette,
        statusPalette: StatusPalette,
        viewModel: ReviewViewModel
    ) throws -> Data {
        let content = ReviewView(
            viewModel: viewModel,
            locale: .vi,
            onBackToResult: {},
            onGoMyExams: {},
            onGoHistory: {},
            autoLoadOnAppear: false
        )
        .environment(\.brandPalette, palette)
        .environment(\.statusPalette, statusPalette)
        .environment(\.shellWidth, viewport.shellWidth)

        let (window, controller) = HostedViewInspector.host(
            content,
            size: viewport.size,
            style: style,
            sizeClass: viewport.sizeClass,
            settleSeconds: 0.1
        )
        defer { window.isHidden = true }

        let scrollViews = RecoveryViewTestHelper.findViews(ofType: UIScrollView.self, in: controller.view)
        for scrollView in scrollViews where scrollView.contentSize.width > 0 && scrollView.bounds.width > 0 {
            let isHorizontalStrip = scrollView.contentSize.height <= scrollView.bounds.height + 2.0
                && scrollView.bounds.height < 120
            if !isHorizontalStrip {
                XCTAssertLessThanOrEqual(
                    scrollView.contentSize.width,
                    scrollView.bounds.width + 1.5,
                    "\(name) vertical UIScrollView contentSize.width (\(scrollView.contentSize.width)) overflows bounds (\(scrollView.bounds.width))"
                )
            }
        }

        let (image, png) = try HostedViewInspector.renderPNG(window: window, size: viewport.size)
        XCTAssertGreaterThan(png.count, 2048, "Snapshot \(name) unexpectedly empty")

        let attachment = XCTAttachment(image: image)
        attachment.name = "\(name).png"
        attachment.lifetime = .keepAlways
        add(attachment)

        writeSnapshotIfConfigured(png: png, name: name)
        return png
    }

    private func writeSnapshotIfConfigured(png: Data, name: String) {
        let env = ProcessInfo.processInfo.environment
        let outputDir = [env["TEST_RUNNER_THI360_SNAPSHOT_DIR"], env["THI360_SNAPSHOT_DIR"]]
            .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .first(where: { !$0.isEmpty })
        guard let outputDir else { return }
        let dirURL = URL(fileURLWithPath: outputDir, isDirectory: true)
        try? FileManager.default.createDirectory(at: dirURL, withIntermediateDirectories: true)
        try? png.write(to: dirURL.appendingPathComponent("\(name).png"))
    }
}
