import CoreText
import SwaTex
import SwaTexRender
import UIKit
import XCTest
@testable import Thi360

/// AC-14: each bold charge sign carries more ink than the unbolded render, is centred on its glyph, and every pixel
/// outside the signs' boxes is identical, in light and dark, at the default and the largest Dynamic Type size, at
/// 2x and 3x. A sign's box follows P2-D-97: the glyph's bounding box from the font at the display-list pen position,
/// grown by half the stroke width, then by 1 px.
final class ChargeSignRenderTests: XCTestCase {
    private static let displayScales: [CGFloat] = [2, 3]
    private static let themes: [(name: String, color: UIColor)] = [
        ("light", UIColor(hex: BrandPalette.defaultLight.text)),
        ("dark", UIColor(hex: BrandPalette.defaultDark.text)),
    ]
    private static let pointSizes: [CGFloat] = [
        17,
        UIFontMetrics(forTextStyle: .body).scaledValue(
            for: 17,
            compatibleWith: UITraitCollection(preferredContentSizeCategory: .accessibilityExtraExtraExtraLarge)),
    ]

    func testChargeSignsGainInkStayCentredAndNothingElseChanges() throws {
        let cases = try ChargeSignCase.loadAll().filter { $0.id.hasPrefix("R1-") && $0.signs.contains(where: \.bold) }
        XCTAssertGreaterThanOrEqual(cases.count, 10)
        XCTAssertGreaterThan(Self.pointSizes[1], 40)
        for item in cases {
            for theme in Self.themes {
                for pointSize in Self.pointSizes {
                    for displayScale in Self.displayScales {
                        try assertBoldRender(
                            item, color: theme.color, pointSize: pointSize, displayScale: displayScale,
                            label: theme.name)
                    }
                }
            }
        }
    }

    func testFormulaWithoutChargeSignRendersExactlyAsSwaTex() throws {
        for displayScale in Self.displayScales {
            let engine = SwaTexFormulaEngine(timeoutSeconds: 0, displayScale: displayScale, useCache: false)
            for source in [
                #"\pu{10^-3 mol}"#, #"\ce{2H2 + O2 -> 2H2O}"#, #"x^{-1} + \frac{a}{b}"#, #"\ce{\overset{+2}{Fe}}"#,
            ] {
                let list = try SwaTexEngine.displayList(for: source, style: .text, color: .black)
                let options = RenderOptions(fontSize: 17, padding: 0, backgroundColor: nil)
                let expected = try XCTUnwrap(
                    ImageRenderer.image(for: list, options: options, displayScale: displayScale))
                guard case let .rendered(image, _, _, descent) = engine.render(
                    Formula(source: source, display: .inline), pointSize: 17, color: .black)
                else { return XCTFail("\(source) must render") }
                let actual = try XCTUnwrap(image.cgImage)
                XCTAssertEqual(actual.width, expected.width, source)
                XCTAssertEqual(actual.height, expected.height, source)
                XCTAssertEqual(Self.rgba(actual), Self.rgba(expected), source)
                let metrics = DisplayListRenderer.metrics(for: list, options: options)
                XCTAssertEqual(descent, metrics.height - metrics.baseline, accuracy: 1e-9, source)
            }
        }
    }

    private func assertBoldRender(
        _ item: ChargeSignCase, color: UIColor, pointSize: CGFloat, displayScale: CGFloat, label: String
    ) throws {
        let context = "\(item.id) \(item.latex) \(label) \(pointSize)pt @\(displayScale)x"
        let swaColor = Self.swaTexColor(color)
        let layout = try selectChargeSigns(source: item.latex, style: item.style, color: swaColor)
        let options = RenderOptions(fontSize: pointSize, padding: 0, backgroundColor: nil)
        let boldGlyphs = layout.boldGlyphs(options: options)
        XCTAssertEqual(boldGlyphs.count, item.signs.filter(\.bold).count, context)
        XCTAssertEqual(boldGlyphs.map(\.item), layout.chargeSigns.sorted(), context)

        var glyphBoxes: [CGRect] = []
        for glyph in boldGlyphs {
            let expected = try Self.fontGlyphBox(layout.list.items[glyph.item], pointSize: pointSize)
            XCTAssertEqual(glyph.strokeWidth, expected.strokeWidth, accuracy: 1e-9, context)
            XCTAssertTrue(
                Self.isClose(glyph.outline.boundingBoxOfPath, expected.box, tolerance: 0.01),
                "outline \(glyph.outline.boundingBoxOfPath) vs font box \(expected.box): \(context)")
            XCTAssertEqual(
                glyph.color.components, [swaColor.r, swaColor.g, swaColor.b, swaColor.a].map { CGFloat($0) }, context)
            glyphBoxes.append(expected.box.insetBy(dx: -expected.strokeWidth / 2, dy: -expected.strokeWidth / 2))
        }

        let metrics = DisplayListRenderer.metrics(for: layout.list, options: options)
        let canvas = FormulaBitmap.canvas(metrics: metrics, boldGlyphs: boldGlyphs, displayScale: displayScale)
        let plain = try XCTUnwrap(FormulaBitmap.image(
            layout.list, options: options, boldGlyphs: [], canvas: canvas, displayScale: displayScale))
        let bold = try XCTUnwrap(FormulaBitmap.image(
            layout.list, options: options, boldGlyphs: boldGlyphs, canvas: canvas, displayScale: displayScale))
        var others = layout.list
        others.items = layout.list.items.indices.filter { !layout.chargeSigns.contains($0) }.map { layout.list.items[$0] }
        let othersOnly = try XCTUnwrap(FormulaBitmap.image(
            others, options: options, boldGlyphs: [], canvas: canvas, displayScale: displayScale))
        // The same outlines over the list that never had the sign glyphs: equal bytes prove CoreText no longer draws
        // the signs (indices past the list keep `others` intact).
        let outlinesOverOthers = boldGlyphs.enumerated().map { offset, glyph in
            ChargeSignGlyph(
                item: layout.list.items.count + offset, outline: glyph.outline, strokeWidth: glyph.strokeWidth,
                color: glyph.color)
        }
        let boldOverOthers = try XCTUnwrap(FormulaBitmap.image(
            others, options: options, boldGlyphs: outlinesOverOthers, canvas: canvas, displayScale: displayScale))

        let imageTop = canvas.maxY - CGFloat(plain.height) / displayScale
        let pixelBoxes = glyphBoxes.map { box in
            CGRect(
                x: (box.minX - canvas.minX) * displayScale, y: (box.minY - imageTop) * displayScale,
                width: box.width * displayScale, height: box.height * displayScale)
        }
        let boxes = pixelBoxes.map { $0.insetBy(dx: -1, dy: -1) }
        let imageRect = CGRect(x: 0, y: 0, width: plain.width, height: plain.height)
        for box in pixelBoxes {
            XCTAssertTrue(imageRect.contains(box), "sign clipped: \(context)")
        }

        let plainPixels = Self.rgba(plain)
        let boldPixels = Self.rgba(bold)
        let othersPixels = Self.rgba(othersOnly)
        XCTAssertEqual(Self.rgba(boldOverOthers), boldPixels, "CoreText still draws a bold sign: \(context)")
        let fullInk = 0.9 * 255 * color.cgColor.alpha
        var plainInk = [Int](repeating: 0, count: boxes.count)
        var boldInk = plainInk
        var signInk = [CGFloat](repeating: 0, count: boxes.count)
        var signMomentX = signInk
        var signMomentY = signInk
        var changedOutside = 0
        var changedOutsideTightBoxes = 0
        var unfilled = 0
        for y in 0..<plain.height {
            for x in 0..<plain.width {
                let offset = (y * plain.width + x) * 4
                let pixel = CGRect(x: x, y: y, width: 1, height: 1)
                let inside = boxes.indices.filter { boxes[$0].intersects(pixel) }
                for box in inside {
                    plainInk[box] += Int(plainPixels[offset + 3])
                    boldInk[box] += Int(boldPixels[offset + 3])
                    let ink = CGFloat(max(0, Int(boldPixels[offset + 3]) - Int(othersPixels[offset + 3])))
                    signInk[box] += ink
                    signMomentX[box] += ink * (CGFloat(x) + 0.5)
                    signMomentY[box] += ink * (CGFloat(y) + 0.5)
                }
                if inside.isEmpty, plainPixels[offset..<offset + 4] != boldPixels[offset..<offset + 4] {
                    changedOutside += 1
                }
                if !pixelBoxes.contains(where: { $0.intersects(pixel) }),
                   othersPixels[offset..<offset + 4] != boldPixels[offset..<offset + 4]
                {
                    changedOutsideTightBoxes += 1
                }
                let centre = CGPoint(
                    x: canvas.minX + (CGFloat(x) + 0.5) / displayScale, y: imageTop + (CGFloat(y) + 0.5) / displayScale)
                if boldGlyphs.contains(where: { $0.outline.contains(centre) }), CGFloat(boldPixels[offset + 3]) < fullInk {
                    unfilled += 1
                }
            }
        }
        XCTAssertEqual(changedOutside, 0, "pixels changed outside the charge signs: \(context)")
        XCTAssertEqual(changedOutsideTightBoxes, 0, "bold sign paints beyond glyph box + half stroke: \(context)")
        XCTAssertEqual(unfilled, 0, "bold sign not filled inside its outline: \(context)")
        for box in boxes.indices {
            XCTAssertGreaterThan(boldInk[box], plainInk[box], "sign \(box) not bolder: \(context)")
            let centroid = CGPoint(x: signMomentX[box] / signInk[box], y: signMomentY[box] / signInk[box])
            XCTAssertEqual(centroid.x, pixelBoxes[box].midX, accuracy: 0.2, "sign \(box) off-centre: \(context)")
            XCTAssertEqual(centroid.y, pixelBoxes[box].midY, accuracy: 0.2, "sign \(box) off-centre: \(context)")
        }

        let engine = SwaTexFormulaEngine(timeoutSeconds: 0, displayScale: displayScale, useCache: false)
        guard case let .rendered(image, width, ascent, descent) = engine.render(
            Formula(source: item.latex, display: item.display ? .block : .inline), pointSize: pointSize, color: color)
        else { return XCTFail("engine must render \(context)") }
        XCTAssertEqual(Self.rgba(try XCTUnwrap(image.cgImage)), boldPixels, "engine must draw the bold signs: \(context)")
        XCTAssertEqual(width, CGFloat(bold.width) / displayScale, accuracy: 1e-9, context)

        // The unbolded SwaTex image must sit unshifted horizontally and whole pixels down inside the grown canvas,
        // and the engine's metrics must move the baseline by exactly those pixels.
        let swaTexImage = try XCTUnwrap(
            ImageRenderer.image(for: layout.list, options: options, displayScale: displayScale))
        let topRows = try XCTUnwrap(
            Self.rowOffset(of: swaTexImage, in: plain), "SwaTex render not found in the canvas: \(context)")
        let swaTexDescent = metrics.height - metrics.baseline
        let swaTexAscent = CGFloat(swaTexImage.height) / displayScale - swaTexDescent
        let bottomRows = plain.height - swaTexImage.height - topRows
        XCTAssertEqual(ascent, swaTexAscent + CGFloat(topRows) / displayScale, accuracy: 1e-9, context)
        XCTAssertEqual(descent, swaTexDescent + CGFloat(bottomRows) / displayScale, accuracy: 1e-9, context)
    }

    private static func fontGlyphBox(_ item: DisplayItem, pointSize: CGFloat) throws -> (box: CGRect, strokeWidth: CGFloat) {
        guard case let .glyphPath(x, y, scale, font, charCode, _) = item else {
            throw NotAGlyph()
        }
        let fontId = try XCTUnwrap(FontId(rawValue: font))
        let size = CGFloat(scale) * pointSize
        let ctFont = KaTeXFontProvider.shared.font(for: fontId, size: size)
        var units = Array(String(Character(fontId.ttfGlyphScalar(forDisplayCharCode: charCode))).utf16)
        var glyph = [CGGlyph](repeating: 0, count: units.count)
        XCTAssertTrue(CTFontGetGlyphsForCharacters(ctFont, &units, &glyph, units.count))
        var bounds = CGRect.zero
        CTFontGetBoundingRectsForGlyphs(ctFont, .default, &glyph, &bounds, 1)
        let box = CGRect(
            x: CGFloat(x) * pointSize + bounds.minX, y: CGFloat(y) * pointSize - bounds.maxY,
            width: bounds.width, height: bounds.height)
        return (box, max(0.03 * size, 0.5))
    }

    private struct NotAGlyph: Error {}

    private static func isClose(_ a: CGRect, _ b: CGRect, tolerance: CGFloat) -> Bool {
        abs(a.minX - b.minX) <= tolerance && abs(a.minY - b.minY) <= tolerance
            && abs(a.maxX - b.maxX) <= tolerance && abs(a.maxY - b.maxY) <= tolerance
    }

    /// Rows `inner` sits below the top of `outer` when its pixels appear unchanged at x = 0.
    private static func rowOffset(of inner: CGImage, in outer: CGImage) -> Int? {
        guard inner.width == outer.width, inner.height <= outer.height else { return nil }
        let innerPixels = rgba(inner)
        let outerPixels = rgba(outer)
        let rowBytes = inner.width * 4
        return (0...(outer.height - inner.height)).first { top in
            outerPixels[(top * rowBytes)..<((top + inner.height) * rowBytes)].elementsEqual(innerPixels)
        }
    }

    private static func swaTexColor(_ color: UIColor) -> SwaTex.Color {
        var r: CGFloat = 0
        var g: CGFloat = 0
        var b: CGFloat = 0
        var a: CGFloat = 0
        XCTAssertTrue(color.getRed(&r, green: &g, blue: &b, alpha: &a))
        return SwaTex.Color(r: Float(r), g: Float(g), b: Float(b), a: Float(a))
    }

    private static func rgba(_ image: CGImage) -> [UInt8] {
        var pixels = [UInt8](repeating: 0, count: image.width * image.height * 4)
        let context = CGContext(
            data: &pixels, width: image.width, height: image.height, bitsPerComponent: 8,
            bytesPerRow: image.width * 4, space: CGColorSpace(name: CGColorSpace.sRGB)!,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        context.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
        return pixels
    }
}
