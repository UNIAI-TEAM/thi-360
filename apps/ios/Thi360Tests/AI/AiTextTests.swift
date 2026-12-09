import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class AiTextTests: XCTestCase {
    func testParsesInlineAndBlockFormulasPreservingPlainTextVerbatim() {
        let input = #"Áp dụng \(\frac{n(n+1)}{2}\) rồi kiểm tra \[S_n = \frac{10 \cdot 11}{2} = 55\] xong."#
        let segments = AiTextParser.parseSegments(input)

        XCTAssertEqual(segments, [
            .text("Áp dụng "),
            .math(latex: #"\frac{n(n+1)}{2}"#, display: .inline, raw: #"\(\frac{n(n+1)}{2}\)"#),
            .text(" rồi kiểm tra "),
            .math(latex: #"S_n = \frac{10 \cdot 11}{2} = 55"#, display: .block, raw: #"\[S_n = \frac{10 \cdot 11}{2} = 55\]"#),
            .text(" xong.")
        ])
    }

    func testUnclosedDelimiterRemainsPlainText() {
        let input = #"Công thức chưa đóng \(\frac{1}{2} vẫn hiện chữ thường"#
        XCTAssertEqual(AiTextParser.parseSegments(input), [.text(input)])
    }

    func testFormulaFromContractFixtureRendersWithSwaTexAndNotFallback() throws {
        let formula = Formula(source: #"\frac{n(n+1)}{2}"#, display: .inline)
        let rendered = SwaTexFormulaEngine.shared.render(formula, pointSize: 15, color: .label)
        guard case let .rendered(image, width, ascent, descent) = rendered else {
            return XCTFail("Expected SwaTex to render \\frac{n(n+1)}{2}")
        }
        XCTAssertGreaterThan(width, 0)
        XCTAssertGreaterThan(ascent + descent, 0)
        XCTAssertGreaterThan(image.size.width, 0)

        let text = #"Áp dụng công thức \(\frac{n(n+1)}{2}\) với \(n = 10\), ta có 55."#
        let (window, controller) = HostedViewInspector.host(
            AiText(text: text, locale: .vi, fixedWidth: 320)
                .environment(\.brandPalette, .defaultLight)
                .environment(\.statusPalette, .light),
            size: CGSize(width: 360, height: 180),
            settleSeconds: 0.1
        )
        defer { window.isHidden = true }

        let textViews = RecoveryViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: controller.view)
        XCTAssertFalse(textViews.isEmpty, "Inline math AiText must render via RichTextKitTextView")
        let first = try XCTUnwrap(textViews.first)
        XCTAssertTrue(first.dataDetectorTypes.isEmpty, "Link detection must remain disabled")

        var foundFormulaAttachment = false
        first.attributedText.enumerateAttribute(
            .attachment,
            in: NSRange(location: 0, length: first.attributedText.length)
        ) { value, _, _ in
            if let attachment = value as? FormulaTextAttachment,
               attachment.formulaSource.contains(#"\frac{n(n+1)}{2}"#)
            {
                foundFormulaAttachment = true
            }
        }
        XCTAssertTrue(foundFormulaAttachment, "Expected rendered FormulaTextAttachment for \\frac{n(n+1)}{2}")
    }

    func testScriptTagsAndLinksRenderAsPlainTextWithLinkDetectionDisabled() throws {
        let malicious = #"<script>alert(1)</script> xem https://evil.example và javascript:alert(2) cùng \(x+1\)"#
        let segments = AiTextParser.parseSegments(malicious)
        XCTAssertEqual(segments.first, .text("<script>alert(1)</script> xem https://evil.example và javascript:alert(2) cùng "))

        let (window, controller) = HostedViewInspector.host(
            AiText(text: malicious, locale: .vi, fixedWidth: 320)
                .environment(\.brandPalette, .defaultLight)
                .environment(\.statusPalette, .light),
            size: CGSize(width: 360, height: 220),
            settleSeconds: 0.1
        )
        defer { window.isHidden = true }

        let textViews = RecoveryViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: controller.view)
        let textView = try XCTUnwrap(textViews.first)
        XCTAssertTrue(textView.dataDetectorTypes.isEmpty)
        XCTAssertFalse(textView.isSelectable)
        XCTAssertFalse(textView.isEditable)
        XCTAssertTrue(textView.attributedText.string.contains("<script>alert(1)</script>"))
        XCTAssertTrue(textView.attributedText.string.contains("https://evil.example"))
        XCTAssertTrue(textView.attributedText.string.contains("javascript:alert(2)"))

        var hasLinkAttribute = false
        textView.attributedText.enumerateAttribute(
            .link,
            in: NSRange(location: 0, length: textView.attributedText.length)
        ) { value, _, _ in
            if value != nil {
                hasLinkAttribute = true
            }
        }
        XCTAssertFalse(hasLinkAttribute, "Plain text links in AI output must never get clickable .link attributes")

        let plainOnly = #"<script>alert(1)</script> https://example.com"#
        let blocks = AiTextParser.buildBlocks(plainOnly)
        XCTAssertEqual(blocks, [.plainText(plainOnly)])
    }
}
