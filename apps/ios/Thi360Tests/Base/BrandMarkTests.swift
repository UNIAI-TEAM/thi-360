import CoreGraphics
import Foundation
import ImageIO
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class BrandMarkTests: XCTestCase {
    func testNeverUpscaled() throws {
        XCTAssertEqual(BrandMark.maxMarkSize, 96)
        XCTAssertEqual(BrandMark(markSize: 28, locale: .vi).clampedMarkSize, 28)
        XCTAssertEqual(BrandMark(markSize: 96, locale: .vi).clampedMarkSize, 96)
        XCTAssertEqual(BrandMark(markSize: 140, locale: .vi).clampedMarkSize, 96)

        let imagesetURL = ContractFixtureLoader.repoRootURL
            .appendingPathComponent("apps/ios/Thi360/Resources/Assets.xcassets/BrandLogoFull.imageset", isDirectory: true)
        let contentsData = try Data(contentsOf: imagesetURL.appendingPathComponent("Contents.json"))
        let contentsJSON = try XCTUnwrap(JSONSerialization.jsonObject(with: contentsData) as? [String: Any])
        let properties = try XCTUnwrap(contentsJSON["properties"] as? [String: Any])
        XCTAssertEqual(properties["template-rendering-intent"] as? String, "original")
        XCTAssertEqual(properties["preserves-vector-representation"] as? Bool, true)
        let images = try XCTUnwrap(contentsJSON["images"] as? [[String: Any]])
        XCTAssertEqual(images.compactMap { $0["filename"] as? String }.sorted(), ["logo-full-dark.svg", "logo-full.svg"])
        let darkEntry = try XCTUnwrap(images.first { ($0["filename"] as? String) == "logo-full-dark.svg" })
        let appearances = try XCTUnwrap(darkEntry["appearances"] as? [[String: String]])
        XCTAssertEqual(appearances.first?["value"], "dark")
        let lightSVG = try String(contentsOf: imagesetURL.appendingPathComponent("logo-full.svg"), encoding: .utf8)
        let darkSVG = try String(contentsOf: imagesetURL.appendingPathComponent("logo-full-dark.svg"), encoding: .utf8)
        XCTAssertTrue(lightSVG.contains("#071940"), "Light logo draws 'thi' in ink #071940")
        XCTAssertTrue(darkSVG.contains("fill=\"white\"") && !darkSVG.contains("#071940"), "Dark logo draws 'thi' in white")

        let appRoot = ContractFixtureLoader.repoRootURL.appendingPathComponent("apps/ios/Thi360", isDirectory: true)
        let regex = try NSRegularExpression(pattern: #"BrandMark\([^)]*markSize:\s*([0-9]+(?:\.[0-9]+)?)"#)
        let enumerator = try XCTUnwrap(FileManager.default.enumerator(at: appRoot, includingPropertiesForKeys: nil))
        for case let fileURL as URL in enumerator where fileURL.pathExtension == "swift" {
            let content = try String(contentsOf: fileURL, encoding: .utf8)
            let range = NSRange(content.startIndex..., in: content)
            for match in regex.matches(in: content, range: range) {
                if let sizeRange = Range(match.range(at: 1), in: content),
                   let value = Double(content[sizeRange])
                {
                    XCTAssertLessThanOrEqual(value, 96, "\(fileURL.lastPathComponent) passes markSize \(value) > 96")
                }
            }
        }
    }

    func testMarkIgnoresBrandPalette() throws {
        let navyPalette = BrandPalette(
            primaryFill: "#1d4ed8",
            onPrimary: "#ffffff",
            primaryText: "#1d4ed8",
            primaryContainer: "#eff6ff",
            primaryContainerStrong: "#dbeafe",
            accent: "#ea580c",
            onAccent: "#ffffff",
            bgPage: "#f7f8f9",
            bgSurface: "#ffffff",
            bgSubtle: "#f1f2f4",
            text: "#1e3a8a",
            textSecondary: "#3a3a42",
            textMuted: "#6b6b72",
            border: "#e8e8ec",
            borderStrong: "#d4d4d8",
            dangerText: "#b91c1c",
            dangerBg: "#fef2f2"
        )

        let greenImage = try renderBrandMark(palette: .defaultLight)
        let navyImage = try renderBrandMark(palette: navyPalette)

        let greenPixels = try Self.rgbaBytes(of: greenImage)
        let navyPixels = try Self.rgbaBytes(of: navyImage)
        XCTAssertTrue(greenPixels.contains { $0 < 240 }, "Render must contain actual BrandMark pixels, not blank white")
        XCTAssertEqual(greenPixels, navyPixels, "BrandMark logo pixels must not change when BrandPalette changes")
    }

    private func renderBrandMark(palette: BrandPalette) throws -> CGImage {
        let size = CGSize(width: 240, height: 180)
        let view = ZStack(alignment: .leading) {
            Color.white.ignoresSafeArea()
            BrandMark(markSize: 48, locale: .vi)
                .padding(.leading, 10)
        }
        .frame(width: size.width, height: size.height)
        .ignoresSafeArea()
        .environment(\.brandPalette, palette)

        let (window, _) = RecoveryViewTestHelper.host(view, size: size, sizeClass: .compact, themeMode: .light)
        defer { window.isHidden = true }

        let format = UIGraphicsImageRendererFormat()
        format.scale = 2.0
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: size, format: format)
        let rendered = renderer.image { ctx in
            let drew = window.drawHierarchy(in: CGRect(origin: .zero, size: size), afterScreenUpdates: true)
            if !drew {
                window.layer.render(in: ctx.cgContext)
            }
        }
        return try XCTUnwrap(rendered.cgImage)
    }

    private static func rgbaBytes(of image: CGImage) throws -> [UInt8] {
        var bytes = [UInt8](repeating: 0, count: image.width * image.height * 4)
        let cs = CGColorSpace(name: CGColorSpace.sRGB)!
        let ctx = try XCTUnwrap(
            CGContext(
                data: &bytes,
                width: image.width,
                height: image.height,
                bitsPerComponent: 8,
                bytesPerRow: image.width * 4,
                space: cs,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            )
        )
        ctx.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
        return bytes
    }

}
