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
        // The host window already has the checked size. No fixed `.frame` around the ScrollView: on a display
        // with a side safe area (iPhone Duo cover screen) a fixed frame re-centres the scroll view 42 pt to the
        // left, which the app never does.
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

    func testMatchingRichFitsHorizontallyWithTheImageInASlotOrInTheTray() async throws {
        let sample = try QuestionTestFixtures.sample(key: "matchingRich")
        let inset: CGFloat = 16
        for (answer, imageLocation) in [(sample.submittedAnswer, "slot.mr-l2"), (nil, "tray.mr-r2")] {
            let (window, _) = QuestionViewTestHelper.host(
                GeometryReader { proxy in
                    ScrollView {
                        QuestionView(item: sample.item, answer: answer, fixedWidth: proxy.size.width - 2 * inset)
                            .padding(inset)
                    }
                },
                contentSizeCategory: .accessibilityExtraExtraExtraLarge
            )
            defer { window.isHidden = true }
            let prefix = "question.\(sample.item.id).match."
            let ready = await HostedViewInspector.waitUntil {
                window.layoutIfNeeded()
                let liveCards = QuestionViewTestHelper.findViews(ofType: MatchingCardButton.self, in: window)
                    .filter { $0.window === window }
                let hasImageCard = liveCards.contains { $0.accessibilityIdentifier == prefix + imageLocation }
                let hasLast = liveCards.contains { $0.accessibilityIdentifier == prefix + "slot.mr-l6" }
                let hasMedia = QuestionViewTestHelper.findViews(ofType: UIControl.self, in: window)
                    .contains { $0.window === window && $0.accessibilityIdentifier == "richContent.image.error" }
                return hasImageCard && hasLast && hasMedia
            }
            XCTAssertTrue(ready, "\(imageLocation): timed out waiting for matching rich layout")
            let cards = QuestionViewTestHelper.findViews(ofType: MatchingCardButton.self, in: window)
                .filter { $0.window === window }
            let imageCard = try XCTUnwrap(cards.first { $0.accessibilityIdentifier == prefix + imageLocation })
            let last = try XCTUnwrap(cards.first { $0.accessibilityIdentifier == prefix + "slot.mr-l6" })
            let scroll = try XCTUnwrap(sequence(first: last as UIView, next: { $0.superview }).lazy.compactMap { $0 as? UIScrollView }.first)
            for card in cards {
                let frame = card.convert(card.bounds, to: window)
                XCTAssertGreaterThanOrEqual(frame.minX, inset, card.accessibilityIdentifier ?? "")
                XCTAssertLessThanOrEqual(frame.maxX, window.bounds.maxX - inset, card.accessibilityIdentifier ?? "")
            }
            let media = try XCTUnwrap(QuestionViewTestHelper.findViews(ofType: UIControl.self, in: window)
                .first { $0.window === window && $0.accessibilityIdentifier == "richContent.image.error" })
            let mediaFrame = media.convert(media.bounds, to: imageCard)
            XCTAssertTrue(imageCard.bounds.contains(mediaFrame), "\(imageLocation): image \(mediaFrame) outside card \(imageCard.bounds)")

            let initial = last.convert(last.bounds, to: window)
            XCTAssertGreaterThan(initial.minY, window.bounds.maxY)
            scroll.scrollRectToVisible(last.convert(last.bounds, to: scroll), animated: false)
            QuestionViewTestHelper.pumpRunLoop()
            XCTAssertTrue(window.bounds.intersects(last.convert(last.bounds, to: window)))
        }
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
        let longChoiceText = "Natri hiđrocacbonat · sodium bicarbonate"
        let rich = #"<p><span class="math-inline">\(\ce{H2SO4}\)</span></p><figure class="image" data-width="small" data-zoom="false"><img src="/api/v1/me/attempts/matching-layout/assets/chart" alt="Chart"></figure>"#
        let item = QuestionItem.matching(id: "layout", displayNo: 1, points: 1, stem: nil, optionOrder: nil,
                                         left: [.init(id: "l1", content: "<p>Axit sunfuric</p>")],
                                         right: [.init(id: "r1", content: rich), .init(id: "r2", content: "<p>\(longChoiceText)</p>")],
                                         reuseRight: false, pairs: nil)

        for (theme, locale) in [(ThemeMode.light, AppLocale.vi), (.dark, .en)] {
            let answer = Answer()
            let (window, _) = QuestionViewTestHelper.host(
                Surface(item: item, answer: answer, source: source, locale: locale),
                size: size, sizeClass: wide ? .regular : .compact, themeMode: theme, contentSizeCategory: .accessibilityExtraExtraExtraLarge
            )
            defer { window.isHidden = true }

            let emptySlotText = locale == .vi ? "Kéo lựa chọn vào đây" : "Drag a choice here"
            let clearActionName = QuestionStrings.matchClear(leftNo: 1, locale: locale)

            func findLiveControl(_ location: String) -> MatchingCardButton? {
                QuestionViewTestHelper.findViews(ofType: MatchingCardButton.self, in: window)
                    .first { $0.accessibilityIdentifier == "question.layout.match." + location && $0.window === window }
            }

            func liveControl(_ location: String) async throws -> MatchingCardButton {
                let appeared = await HostedViewInspector.waitUntil {
                    window.layoutIfNeeded()
                    return findLiveControl(location) != nil
                }
                XCTAssertTrue(appeared, "Timed out waiting for control \(location)")
                return try XCTUnwrap(findLiveControl(location))
            }

            func findLiveLongParagraphs() -> [RichTextKitTextView] {
                QuestionViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: window)
                    .filter { $0.window === window && $0.text == longChoiceText }
            }

            let initialReady = await HostedViewInspector.waitUntil {
                window.layoutIfNeeded()
                guard let card = findLiveControl("tray.r1"),
                      let second = findLiveControl("tray.r2"),
                      let slot = findLiveControl("slot.l1") else { return false }
                let trayFrame = card.convert(card.bounds, to: window)
                let slotFrame = slot.convert(slot.bounds, to: window)
                let positioned = wide ? trayFrame.minX > slotFrame.maxX : slotFrame.minY > trayFrame.maxY
                return positioned
                    && card.bounds.width > 0 && second.bounds.width > 0 && slot.bounds.width > 0
                    && card.accessibilityLabel?.contains("Chart") == true
                    && slot.accessibilityLabel?.contains(emptySlotText) == true
            }
            XCTAssertTrue(initialReady, "Timed out waiting for initial matching board layout")

            let buttons = QuestionViewTestHelper.findViews(ofType: MatchingCardButton.self, in: window)
                .filter { $0.window === window }
            let card = try await liveControl("tray.r1")
            let slot = try await liveControl("slot.l1")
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
            XCTAssertTrue(slot.accessibilityLabel?.contains(emptySlotText) == true)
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
            func checkLongChoice(_ location: String, phase: String) async throws {
                let initialControl = try await liveControl(location)
                reveal(initialControl)
                let ready = await HostedViewInspector.waitUntil {
                    window.layoutIfNeeded()
                    guard let control = findLiveControl(location),
                          control.bounds.width > 0, control.bounds.height > 0 else { return false }
                    let paragraphs = findLiveLongParagraphs()
                    guard paragraphs.count == 1, let paragraph = paragraphs.first else { return false }
                    return paragraph.bounds.width > 0 && paragraph.bounds.height > 0
                }
                XCTAssertTrue(ready, "\(phase): timed out waiting for live \(location) and long choice text")
                let control = try await liveControl(location)
                let paragraph = try XCTUnwrap(findLiveLongParagraphs().first)
                let layout = try XCTUnwrap(paragraph.textLayoutManager)
                var lines = [CGRect]()
                layout.enumerateTextLayoutFragments(from: layout.documentRange.location, options: .ensuresLayout) { fragment in
                    for line in fragment.textLineFragments where line.characterRange.length > 0 {
                        let rect = line.typographicBounds.offsetBy(dx: fragment.layoutFragmentFrame.minX + paragraph.textContainerInset.left,
                                                                  dy: fragment.layoutFragmentFrame.minY + paragraph.textContainerInset.top)
                        lines.append(paragraph.convert(rect, to: control))
                    }
                    return true
                }
                let bounds = control.bounds
                XCTAssertFalse(lines.isEmpty, phase)
                for line in lines {
                    XCTAssertTrue(bounds.contains(line), "\(phase): text line \(line) exceeds card \(bounds)")
                }
                try attach(phase)
            }
            reveal(card)
            let initialMediaRendered = await HostedViewInspector.waitUntil {
                window.layoutIfNeeded()
                let counts = self.rendered(in: window)
                return counts.images == 1 && counts.formulas == 1
            }
            XCTAssertTrue(initialMediaRendered, "Timed out waiting for tray image and formula to render")
            XCTAssertEqual(rendered(in: window).images, 1)
            XCTAssertEqual(rendered(in: window).formulas, 1)
            try attach("tray")
            let liveCardForDrag = try await liveControl("tray.r1")
            let point = liveCardForDrag.convert(CGPoint(x: liveCardForDrag.bounds.midX, y: liveCardForDrag.bounds.midY), to: window)
            let touch = UUID()
            XCTAssertTrue(liveCardForDrag.input?.drag?(touch, .began, point) == true)
            let previewRendered = await HostedViewInspector.waitUntil {
                window.layoutIfNeeded()
                let counts = self.rendered(in: window)
                return counts.images == 2 && counts.formulas == 2
            }
            XCTAssertTrue(previewRendered, "Timed out waiting for drag preview image and formula to render")
            XCTAssertEqual(rendered(in: window).images, 2, "The preview must render the actual image as well as the source")
            XCTAssertEqual(rendered(in: window).formulas, 2, "The preview must render a second native formula")
            try attach("drag")
            _ = liveCardForDrag.input?.drag?(touch, .cancelled, point)
            let previewDismissed = await HostedViewInspector.waitUntil {
                window.layoutIfNeeded()
                let counts = self.rendered(in: window)
                return counts.images == 1 && counts.formulas == 1 && findLiveControl("tray.r1")?.isSelected == false
            }
            XCTAssertTrue(previewDismissed, "Timed out waiting for drag preview to dismiss")
            let cardToActivate = try await liveControl("tray.r1")
            XCTAssertTrue(cardToActivate.accessibilityActivate())
            let cardSelected = await HostedViewInspector.waitUntil {
                window.layoutIfNeeded()
                return findLiveControl("tray.r1")?.isSelected == true
            }
            XCTAssertTrue(cardSelected, "Timed out waiting for tray.r1 selection")
            let slotToReveal = try await liveControl("slot.l1")
            reveal(slotToReveal)
            let slotToActivate = try await liveControl("slot.l1")
            XCTAssertTrue(slotToActivate.accessibilityActivate())
            XCTAssertEqual(answer.value?.matchingPairs, ["l1": "r1"])
            let firstMatchSettled = await HostedViewInspector.waitUntil {
                window.layoutIfNeeded()
                let counts = self.rendered(in: window)
                guard findLiveControl("tray.r1") == nil,
                      let liveSlot = findLiveControl("slot.l1") else { return false }
                return liveSlot.accessibilityLabel?.contains("Chart") == true
                    && liveSlot.accessibilityCustomActions?.contains { $0.name == clearActionName } == true
                    && counts.images == 1 && counts.formulas == 1
            }
            XCTAssertTrue(firstMatchSettled, "Timed out waiting for r1 to settle in slot.l1")
            let matchedSlot = try await liveControl("slot.l1")
            XCTAssertEqual(rendered(in: window).images, 1)
            XCTAssertEqual(rendered(in: window).formulas, 1)
            XCTAssertTrue(matchedSlot.accessibilityLabel?.contains("Chart") == true)
            reveal(matchedSlot)
            try attach("slot")
            try await checkLongChoice("tray.r2", phase: "remaining-after-match")

            let slotBeforeUnpair = try await liveControl("slot.l1")
            let unpair = try XCTUnwrap(slotBeforeUnpair.accessibilityCustomActions?.first {
                $0.name == clearActionName
            })
            XCTAssertTrue(unpair.actionHandler?(unpair) == true)
            XCTAssertEqual(answer.value?.matchingPairs, [:])
            let unpairSettled = await HostedViewInspector.waitUntil {
                window.layoutIfNeeded()
                guard findLiveControl("tray.r1") != nil,
                      findLiveControl("tray.r2") != nil,
                      let liveSlot = findLiveControl("slot.l1") else { return false }
                return liveSlot.accessibilityLabel?.contains(emptySlotText) == true
                    && liveSlot.accessibilityCustomActions?.contains { $0.name == clearActionName } != true
            }
            XCTAssertTrue(unpairSettled, "Timed out waiting for unpair to restore tray.r1 and clear slot.l1")
            try await checkLongChoice("tray.r2", phase: "remaining-after-unpair")

            func place(_ option: String, expectedSlotText: String, restoredTrayOption: String? = nil) async throws {
                let button = try await liveControl("tray." + option)
                XCTAssertTrue(button.accessibilityActivate())
                let selected = await HostedViewInspector.waitUntil {
                    window.layoutIfNeeded()
                    return findLiveControl("tray." + option)?.isSelected == true
                }
                XCTAssertTrue(selected, "Timed out waiting for tray.\(option) to become selected")
                let selectedButton = try await liveControl("tray." + option)
                XCTAssertTrue(selectedButton.isSelected)
                let targetSlot = try await liveControl("slot.l1")
                XCTAssertTrue(targetSlot.accessibilityActivate())
                let placed = await HostedViewInspector.waitUntil {
                    window.layoutIfNeeded()
                    guard findLiveControl("tray." + option) == nil,
                          let liveSlot = findLiveControl("slot.l1") else { return false }
                    if let restoredTrayOption, findLiveControl("tray." + restoredTrayOption) == nil {
                        return false
                    }
                    return !liveSlot.isSelected
                        && liveSlot.accessibilityLabel?.contains(expectedSlotText) == true
                        && liveSlot.accessibilityCustomActions?.contains { $0.name == clearActionName } == true
                }
                XCTAssertTrue(placed, "Timed out waiting for \(option) to settle in slot.l1")
            }
            try await place("r2", expectedSlotText: longChoiceText)
            XCTAssertEqual(answer.value?.matchingPairs, ["l1": "r2"])
            try await checkLongChoice("slot.l1", phase: "long-choice-in-slot")
            try await place("r1", expectedSlotText: "Chart", restoredTrayOption: "r2")
            XCTAssertEqual(answer.value?.matchingPairs, ["l1": "r1"])
            try await checkLongChoice("tray.r2", phase: "remaining-after-replacement")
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
