import SwaTex
import SwaTexRender
import UIKit
import XCTest
@testable import Thi360

/// AC-14: each bold charge sign carries more ink than the unstroked render, and every pixel outside the signs' boxes
/// (geometric glyph box grown by half the stroke, then 1 px; P2-D-97) is identical, in light and dark, at the default
/// and the largest Dynamic Type size.
final class ChargeSignRenderTests: XCTestCase {
    private static let displayScale: CGFloat = 3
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

    func testChargeSignsGainInkAndNothingElseChanges() throws {
        let cases = try ChargeSignCase.loadAll().filter { $0.id.hasPrefix("R1-") && $0.signs.contains(where: \.bold) }
        XCTAssertGreaterThanOrEqual(cases.count, 10)
        XCTAssertGreaterThan(Self.pointSizes[1], 40)
        for item in cases {
            for theme in Self.themes {
                for pointSize in Self.pointSizes {
                    try assertStrokedRender(item, color: theme.color, pointSize: pointSize, label: theme.name)
                }
            }
        }
    }

    func testFormulaWithoutChargeSignRendersExactlyAsSwaTex() throws {
        let engine = SwaTexFormulaEngine(timeoutSeconds: 0, displayScale: Self.displayScale, useCache: false)
        for source in [#"\pu{10^-3 mol}"#, #"\ce{2H2 + O2 -> 2H2O}"#, #"x^{-1} + \frac{a}{b}"#, #"\ce{\overset{+2}{Fe}}"#] {
            let list = try SwaTexEngine.displayList(for: source, style: .text, color: .black)
            let options = RenderOptions(fontSize: 17, padding: 0, backgroundColor: nil)
            let expected = try XCTUnwrap(ImageRenderer.image(for: list, options: options, displayScale: Self.displayScale))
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

    private func assertStrokedRender(_ item: ChargeSignCase, color: UIColor, pointSize: CGFloat, label: String) throws {
        let context = "\(item.id) \(item.latex) \(label) \(pointSize)pt"
        let swaColor = Self.swaTexColor(color)
        let layout = try selectChargeSigns(source: item.latex, style: item.style, color: swaColor)
        let strokes = layout.strokes(fontSize: pointSize)
        XCTAssertEqual(strokes.count, item.signs.filter(\.bold).count, context)
        for (index, stroke) in zip(layout.chargeSigns.sorted(), strokes) {
            guard case let .glyphPath(_, _, scale, _, _, _) = layout.list.items[index] else {
                return XCTFail(context)
            }
            XCTAssertEqual(stroke.lineWidth, max(0.03 * CGFloat(scale) * pointSize, 0.5), accuracy: 1e-9, context)
            XCTAssertEqual(
                stroke.color.components,
                [swaColor.r, swaColor.g, swaColor.b, swaColor.a].map { CGFloat($0) },
                context)
        }

        let options = RenderOptions(fontSize: pointSize, padding: 0, backgroundColor: nil)
        let metrics = DisplayListRenderer.metrics(for: layout.list, options: options)
        let canvas = FormulaBitmap.canvas(metrics: metrics, strokes: strokes, displayScale: Self.displayScale)
        let plain = try XCTUnwrap(FormulaBitmap.image(
            layout.list, options: options, strokes: [], canvas: canvas, displayScale: Self.displayScale))
        let bold = try XCTUnwrap(FormulaBitmap.image(
            layout.list, options: options, strokes: strokes, canvas: canvas, displayScale: Self.displayScale))

        let imageTop = canvas.maxY - CGFloat(plain.height) / Self.displayScale
        let boxes = strokes.map { stroke in
            CGRect(
                x: (stroke.inkBounds.minX - canvas.minX) * Self.displayScale,
                y: (stroke.inkBounds.minY - imageTop) * Self.displayScale,
                width: stroke.inkBounds.width * Self.displayScale,
                height: stroke.inkBounds.height * Self.displayScale
            ).insetBy(dx: -1, dy: -1)
        }
        let imageRect = CGRect(x: 0, y: 0, width: plain.width, height: plain.height)
        for box in boxes {
            XCTAssertTrue(imageRect.contains(box.insetBy(dx: 1, dy: 1)), "stroke clipped: \(context)")
        }

        let plainPixels = Self.rgba(plain)
        let boldPixels = Self.rgba(bold)
        var plainInk = [Int](repeating: 0, count: boxes.count)
        var boldInk = plainInk
        var changedOutside = 0
        for y in 0..<plain.height {
            for x in 0..<plain.width {
                let offset = (y * plain.width + x) * 4
                let pixel = CGRect(x: x, y: y, width: 1, height: 1)
                let inside = boxes.indices.filter { boxes[$0].intersects(pixel) }
                for box in inside {
                    plainInk[box] += Int(plainPixels[offset + 3])
                    boldInk[box] += Int(boldPixels[offset + 3])
                }
                if inside.isEmpty, plainPixels[offset..<offset + 4] != boldPixels[offset..<offset + 4] {
                    changedOutside += 1
                }
            }
        }
        XCTAssertEqual(changedOutside, 0, "pixels changed outside the charge signs: \(context)")
        for box in boxes.indices {
            XCTAssertGreaterThan(boldInk[box], plainInk[box], "sign \(box) not bolder: \(context)")
        }

        let engine = SwaTexFormulaEngine(timeoutSeconds: 0, displayScale: Self.displayScale, useCache: false)
        guard case let .rendered(image, width, ascent, descent) = engine.render(
            Formula(source: item.latex, display: item.display ? .block : .inline), pointSize: pointSize, color: color)
        else { return XCTFail("engine must render \(context)") }
        let engineImage = try XCTUnwrap(image.cgImage)
        XCTAssertEqual(Self.rgba(engineImage), boldPixels, "engine must draw the strokes: \(context)")
        XCTAssertEqual(width, CGFloat(bold.width) / Self.displayScale, accuracy: 1e-9, context)
        XCTAssertEqual(descent, canvas.maxY - metrics.baseline, accuracy: 1e-9, context)
        XCTAssertEqual(ascent + descent, CGFloat(bold.height) / Self.displayScale, accuracy: 1e-9, context)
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
