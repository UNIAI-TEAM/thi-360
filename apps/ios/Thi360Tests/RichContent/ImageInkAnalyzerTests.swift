import CoreGraphics
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

final class ImageInkAnalyzerTests: XCTestCase {
    func testSyntheticDarkInkTransparentReturnsDarkInk() throws {
        let image = try makeRGBAImage(width: 20, height: 10) { pixels in
            fillRect(in: &pixels, width: 20, x: 2..<18, y: 3..<7, r: 10, g: 12, b: 15, a: 255)
        }
        XCTAssertEqual(ImageInkAnalyzer.analyze(image), .darkInk)
    }

    func testSyntheticLightInkTransparentReturnsLightInk() throws {
        let image = try makeRGBAImage(width: 20, height: 10) { pixels in
            fillRect(in: &pixels, width: 20, x: 2..<18, y: 3..<7, r: 250, g: 252, b: 255, a: 255)
        }
        XCTAssertEqual(ImageInkAnalyzer.analyze(image), .lightInk)
    }

    func testSemiTransparentLightInkDoesNotMisclassifyAsDark() throws {
        let image = try makeRGBAImage(width: 20, height: 10) { pixels in
            fillRect(in: &pixels, width: 20, x: 2..<18, y: 3..<7, r: 255, g: 255, b: 255, a: 32)
        }
        XCTAssertEqual(ImageInkAnalyzer.analyze(image), .lightInk)
    }

    func testSyntheticMixedInkTransparentReturnsMixedInk() throws {
        let image = try makeRGBAImage(width: 20, height: 10) { pixels in
            fillRect(in: &pixels, width: 20, x: 2..<10, y: 2..<8, r: 0, g: 0, b: 0, a: 255)
            fillRect(in: &pixels, width: 20, x: 10..<18, y: 2..<8, r: 255, g: 255, b: 255, a: 255)
        }
        XCTAssertEqual(ImageInkAnalyzer.analyze(image), .mixedInk)
    }

    func testBoundaryThresholds85And15Percent() throws {
        let eightyFiveDark = try makeRGBAImage(width: 100, height: 2) { pixels in
            fillRect(in: &pixels, width: 100, x: 0..<85, y: 0..<1, r: 0, g: 0, b: 0, a: 255)
            fillRect(in: &pixels, width: 100, x: 85..<100, y: 0..<1, r: 255, g: 255, b: 255, a: 255)
        }
        XCTAssertEqual(ImageInkAnalyzer.analyze(eightyFiveDark), .darkInk)

        let fifteenDark = try makeRGBAImage(width: 100, height: 2) { pixels in
            fillRect(in: &pixels, width: 100, x: 0..<15, y: 0..<1, r: 0, g: 0, b: 0, a: 255)
            fillRect(in: &pixels, width: 100, x: 15..<100, y: 0..<1, r: 255, g: 255, b: 255, a: 255)
        }
        XCTAssertEqual(ImageInkAnalyzer.analyze(fifteenDark), .lightInk)

        let fiftyDark = try makeRGBAImage(width: 100, height: 2) { pixels in
            fillRect(in: &pixels, width: 100, x: 0..<50, y: 0..<1, r: 0, g: 0, b: 0, a: 255)
            fillRect(in: &pixels, width: 100, x: 50..<100, y: 0..<1, r: 255, g: 255, b: 255, a: 255)
        }
        XCTAssertEqual(ImageInkAnalyzer.analyze(fiftyDark), .mixedInk)
    }

    func testEmptyTransparentAndSubThresholdAlphaReturnEmpty() throws {
        let fullyTransparent = try makeRGBAImage(width: 12, height: 12) { _ in }
        XCTAssertEqual(ImageInkAnalyzer.analyze(fullyTransparent), .empty)

        let subThreshold = try makeRGBAImage(width: 12, height: 12) { pixels in
            fillRect(in: &pixels, width: 12, x: 2..<10, y: 2..<10, r: 0, g: 0, b: 0, a: 25)
        }
        XCTAssertEqual(ImageInkAnalyzer.analyze(subThreshold), .empty)
    }

    func testOpaqueImagesReturnOpaque() throws {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = true
        let noAlphaImage = UIGraphicsImageRenderer(size: CGSize(width: 24, height: 24), format: format).image { ctx in
            UIColor.black.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 24, height: 24))
        }
        XCTAssertEqual(ImageInkAnalyzer.analyze(noAlphaImage), .opaque)

        let opaqueRGBA = try makeRGBAImage(width: 12, height: 12) { pixels in
            fillRect(in: &pixels, width: 12, x: 0..<12, y: 0..<12, r: 0, g: 0, b: 0, a: 255)
        }
        XCTAssertEqual(ImageInkAnalyzer.analyze(opaqueRGBA), .opaque)
    }

    func testEmptyUIImageReturnsOpaqueWithoutThrowing() {
        XCTAssertEqual(ImageInkAnalyzer.analyze(UIImage()), .opaque)
    }

    func testRealFormulaFixturesClassifyAsDarkInk() throws {
        let bundle = Bundle(for: ImageInkAnalyzerTests.self)
        let fixtureNames = [
            "06f5d04d-c604-46b3-889a-dbba64d30b14",
            "301f18f3-2e25-4376-a414-cd4c33c6d2a0",
            "90499290-a10d-4ea1-a0df-e99a88706745"
        ]
        for name in fixtureNames {
            let url = try XCTUnwrap(bundle.url(forResource: name, withExtension: "png"), "Missing fixture \(name).png")
            let data = try Data(contentsOf: url)
            let image = try XCTUnwrap(UIImage(data: data), "Failed to decode fixture \(name).png")
            XCTAssertEqual(ImageInkAnalyzer.analyze(image), .darkInk, "Fixture \(name).png must classify as darkInk")
        }
    }

    func testToneCacheAnalyzesOncePerKeyAcrossRepeatedAndConcurrentCalls() async throws {
        let image = try makeRGBAImage(width: 16, height: 16) { pixels in
            fillRect(in: &pixels, width: 16, x: 2..<14, y: 2..<14, r: 0, g: 0, b: 0, a: 255)
        }
        let lock = NSLock()
        var invocations = 0
        let cache = ImageInkToneCache { cgImage in
            lock.withLock { invocations += 1 }
            return ImageInkAnalyzer.analyze(cgImage)
        }

        async let first = cache.tone(for: image, cacheKey: "att-1|attempt|img-1")
        async let second = cache.tone(for: image, cacheKey: "att-1|attempt|img-1")
        let (r1, r2) = await (first, second)
        let r3 = await cache.tone(for: image, cacheKey: "att-1|attempt|img-1")

        XCTAssertEqual(r1, .darkInk)
        XCTAssertEqual(r2, .darkInk)
        XCTAssertEqual(r3, .darkInk)
        XCTAssertEqual(cache.cachedTone(forKey: "att-1|attempt|img-1"), .darkInk)
        XCTAssertEqual(lock.withLock { invocations }, 1, "CGImage must be analyzed only once per cache key")

        cache.removeAll()
        XCTAssertNil(cache.cachedTone(forKey: "att-1|attempt|img-1"))
    }

    func testToneCacheAnalyzesOncePerKeyUnderRepeatedConcurrentCalls() async throws {
        let image = try makeRGBAImage(width: 16, height: 16) { pixels in
            fillRect(in: &pixels, width: 16, x: 2..<14, y: 2..<14, r: 0, g: 0, b: 0, a: 255)
        }
        final class Counter: @unchecked Sendable {
            private let lock = NSLock()
            private var value = 0
            func increment() { lock.withLock { value += 1 } }
            func read() -> Int { lock.withLock { value } }
        }
        let counter = Counter()
        let cache = ImageInkToneCache { cgImage in
            counter.increment()
            return ImageInkAnalyzer.analyze(cgImage)
        }

        let rounds = 50
        for round in 0..<rounds {
            let key = "att-race|attempt|img-\(round)"
            await withTaskGroup(of: ImageInkTone.self) { group in
                for _ in 0..<4 {
                    group.addTask {
                        await cache.tone(for: image, cacheKey: key)
                    }
                }
                for await tone in group {
                    XCTAssertEqual(tone, .darkInk)
                }
            }
            XCTAssertEqual(cache.cachedTone(forKey: key), .darkInk)
        }

        XCTAssertEqual(
            counter.read(),
            rounds,
            "CGImage must be analyzed strictly once per unique cache key across repeated concurrent calls"
        )
    }

    func testTokensSelectPlateColorByToneAndColorScheme() {
        let lightTokens = RichContentTokens(brand: .defaultLight, status: .light, colorScheme: .light)
        let darkTokens = RichContentTokens(brand: .defaultDark, status: .dark, colorScheme: .dark)

        XCTAssertNil(lightTokens.imagePlateUIColor(for: .opaque))
        XCTAssertNil(darkTokens.imagePlateUIColor(for: .opaque))
        XCTAssertNil(lightTokens.imagePlateUIColor(for: .empty))
        XCTAssertNil(darkTokens.imagePlateUIColor(for: .empty))

        XCTAssertNil(lightTokens.imagePlateUIColor(for: .darkInk))
        XCTAssertNotNil(darkTokens.imagePlateUIColor(for: .darkInk))

        XCTAssertNotNil(lightTokens.imagePlateUIColor(for: .lightInk))
        XCTAssertNil(darkTokens.imagePlateUIColor(for: .lightInk))

        XCTAssertNil(lightTokens.imagePlateUIColor(for: .mixedInk))
        XCTAssertNotNil(darkTokens.imagePlateUIColor(for: .mixedInk))

        XCTAssertNotNil(UIColor(named: "RichImagePlateLight"), "RichImagePlateLight color asset must exist")
        XCTAssertNotNil(UIColor(named: "RichImagePlateDark"), "RichImagePlateDark color asset must exist")
    }

    private func makeRGBAImage(
        width: Int,
        height: Int,
        fill: (inout [UInt8]) -> Void
    ) throws -> UIImage {
        var pixels = [UInt8](repeating: 0, count: width * height * 4)
        fill(&pixels)

        let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo.byteOrder32Big.rawValue | CGImageAlphaInfo.premultipliedLast.rawValue
        let data = Data(pixels)
        let provider = try XCTUnwrap(CGDataProvider(data: data as CFData))
        let cgImage = try XCTUnwrap(
            CGImage(
                width: width,
                height: height,
                bitsPerComponent: 8,
                bitsPerPixel: 32,
                bytesPerRow: width * 4,
                space: colorSpace,
                bitmapInfo: CGBitmapInfo(rawValue: bitmapInfo),
                provider: provider,
                decode: nil,
                shouldInterpolate: false,
                intent: .defaultIntent
            )
        )
        return UIImage(cgImage: cgImage)
    }

    private func fillRect(
        in pixels: inout [UInt8],
        width: Int,
        x xRange: Range<Int>,
        y yRange: Range<Int>,
        r: UInt8,
        g: UInt8,
        b: UInt8,
        a: UInt8
    ) {
        let pr = UInt8((Int(r) * Int(a) + 127) / 255)
        let pg = UInt8((Int(g) * Int(a) + 127) / 255)
        let pb = UInt8((Int(b) * Int(a) + 127) / 255)
        for py in yRange {
            for px in xRange {
                let offset = (py * width + px) * 4
                pixels[offset] = pr
                pixels[offset + 1] = pg
                pixels[offset + 2] = pb
                pixels[offset + 3] = a
            }
        }
    }
}
