import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class MatchingLayoutTests: XCTestCase {
    @Observable fileprivate final class Answer {
        var value: AnswerValue?
    }

    private struct Surface: View {
        let item: QuestionItem
        let answer: Answer
        let source: AttemptAssetSource
        let locale: AppLocale
        var body: some View {
            ScrollView {
                QuestionView(item: item, answer: answer.value, mode: .answering, onAnswer: { answer.value = $0 },
                             assets: source, locale: locale)
                    .padding(8)
            }
        }
    }

    func test320PointQuestionAtAccessibility5InLightAndDark() async throws {
        try await checkLayout(CGSize(width: 320, height: 568), wide: false)
    }

    func testWideQuestionAtAccessibility5InLightAndDark() async throws {
        try await checkLayout(CGSize(width: 1180, height: 820), wide: true)
    }

    func testDeviceViewportAtAccessibility5InLightAndDark() async throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let size = scene.coordinateSpace.bounds.size
        try await checkLayout(size, wide: size.width - 16 >= 600)
    }

    private func checkLayout(_ size: CGSize, wide: Bool) async throws {
        let url = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "sample-chart", withExtension: "png"))
        let png = try Data(contentsOf: url)
        let tokenStore = InMemoryTokenStore(initialTokens: SessionTokens(accessToken: "test", refreshToken: "test",
                                                                        accessExpiresIn: 3600, refreshExpiresIn: 3600, mustChangePassword: false))
        let source = AttemptAssetSource(attemptId: "matching-layout", serverURL: URL(string: "https://api.thi360.test")!,
                                        tokenStore: tokenStore, refresher: TokenRefresher(tokenStore: tokenStore) { _ in
                                            throw MobileApiError.unexpectedResponse(statusCode: 401)
                                        }, transport: MockClientTransport { _ in
                                            (.init(status: .ok, headerFields: [.contentType: "image/png"]), .init(png))
                                        })
        _ = try await source.load(.attempt(assetId: "chart"))
        let rich = #"<p><span class="math-inline">\(\ce{H2SO4}\)</span></p><figure class="image" data-width="small" data-zoom="false"><img src="/api/v1/me/attempts/matching-layout/assets/chart" alt="Chart"></figure>"#
        let item = QuestionItem.matching(id: "layout", displayNo: 1, points: 1, stem: nil, optionOrder: nil,
                                         left: [.init(id: "l1", content: "<p>Axit sunfuric</p>")],
                                         right: [.init(id: "r1", content: rich), .init(id: "r2", content: "<p>Natri hiđrocacbonat · sodium bicarbonate</p>")],
                                         reuseRight: false, pairs: nil)

        for (theme, locale) in [(ThemeMode.light, AppLocale.vi), (.dark, .en)] {
            let answer = Answer()
            let (window, _) = QuestionViewTestHelper.host(
                Surface(item: item, answer: answer, source: source, locale: locale)
                    .frame(width: size.width, height: size.height),
                size: size, sizeClass: wide ? .regular : .compact, themeMode: theme, contentSizeCategory: .accessibilityExtraExtraExtraLarge
            )
            defer { window.isHidden = true }
            let buttons = QuestionViewTestHelper.findViews(ofType: MatchingCardButton.self, in: window)
            let card = try XCTUnwrap(buttons.first { $0.accessibilityIdentifier == "question.layout.match.tray.r1" })
            let slot = try XCTUnwrap(buttons.first { $0.accessibilityIdentifier == "question.layout.match.slot.l1" })
            let trayFrame = card.convert(card.bounds, to: window), slotFrame = slot.convert(slot.bounds, to: window)
            if wide { XCTAssertGreaterThan(trayFrame.minX, slotFrame.maxX) }
            else { XCTAssertGreaterThan(slotFrame.minY, trayFrame.maxY) }
            for button in buttons {
                let rect = button.convert(button.bounds, to: window)
                XCTAssertGreaterThanOrEqual(rect.minX, 0)
                XCTAssertLessThanOrEqual(rect.maxX, size.width)
                XCTAssertGreaterThanOrEqual(rect.width, 44)
                XCTAssertGreaterThanOrEqual(rect.height, 44)
                for delta in [-21.5, 21.5] {
                    let point = CGPoint(x: button.bounds.midX + delta, y: button.bounds.midY + delta)
                    XCTAssertTrue(button.point(inside: point, with: nil))
                }
            }
            XCTAssertTrue(card.accessibilityLabel?.contains("Chart") == true)
            XCTAssertTrue(slot.accessibilityLabel?.contains(locale == .vi ? "Kéo lựa chọn vào đây" : "Drag a choice here") == true)
            let scroll = try XCTUnwrap(sequence(first: card as UIView, next: { $0.superview }).lazy.compactMap { $0 as? UIScrollView }.first)
            func reveal(_ button: UIView) {
                scroll.scrollRectToVisible(button.convert(button.bounds, to: scroll), animated: false)
                QuestionViewTestHelper.pumpRunLoop(0.15)
            }
            func attach(_ phase: String) throws {
                let (image, _) = try XCTUnwrap(QuestionViewTestHelper.snapshotPNG(window: window, size: size))
                let attachment = XCTAttachment(image: image)
                attachment.name = "\(Int(size.width))x\(Int(size.height))-\(theme.rawValue)-\(locale.rawValue)-AX5-\(phase)"
                attachment.lifetime = .keepAlways
                add(attachment)
            }
            reveal(card)
            XCTAssertEqual(rendered(in: window).images, 1)
            XCTAssertEqual(rendered(in: window).formulas, 1)
            try attach("tray")
            let point = card.convert(CGPoint(x: card.bounds.midX, y: card.bounds.midY), to: window)
            let touch = UUID()
            XCTAssertTrue(card.input?.drag?(touch, .began, point) == true)
            QuestionViewTestHelper.pumpRunLoop()
            XCTAssertEqual(rendered(in: window).images, 2, "The preview must render the actual image as well as the source")
            XCTAssertEqual(rendered(in: window).formulas, 2, "The preview must render a second native formula")
            try attach("drag")
            _ = card.input?.drag?(touch, .cancelled, point)
            QuestionViewTestHelper.pumpRunLoop()
            XCTAssertTrue(card.accessibilityActivate())
            QuestionViewTestHelper.pumpRunLoop()
            reveal(slot)
            XCTAssertTrue(slot.accessibilityActivate())
            QuestionViewTestHelper.pumpRunLoop()
            XCTAssertEqual(answer.value?.matchingPairs, ["l1": "r1"])
            XCTAssertEqual(rendered(in: window).images, 1)
            XCTAssertEqual(rendered(in: window).formulas, 1)
            XCTAssertTrue(slot.accessibilityLabel?.contains("Chart") == true)
            reveal(slot)
            try attach("slot")
        }
    }

    private func rendered(in window: UIWindow) -> (images: Int, formulas: Int) {
        let images = QuestionViewTestHelper.findViews(ofType: UIImageView.self, in: window)
            .filter { $0.accessibilityLabel == "Chart" && $0.image?.cgImage != nil && $0.bounds.width > 0 }
        var formulas = 0
        for view in QuestionViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: window) {
            view.textStorage.enumerateAttribute(.attachment, in: NSRange(location: 0, length: view.textStorage.length)) { value, _, _ in
                if let attachment = value as? FormulaTextAttachment, attachment.image != nil,
                   attachment.formulaSource.contains(#"\ce{H2SO4}"#) { formulas += 1 }
            }
        }
        return (images.count, formulas)
    }
}
