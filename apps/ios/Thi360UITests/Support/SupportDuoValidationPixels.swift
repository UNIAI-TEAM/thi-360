import CryptoKit
import UIKit
import XCTest

@MainActor
enum SupportDuoValidationPixels {
    // The verified six-line English message on the 466 × 678 pt Duo cover,
    // AX XXXL, en/light. This region contains *all* its ink, independently
    // inspected on three native screenshots. Coordinates use top-left pixels.
    private static let ink = CGRect(x: 50, y: 76, width: 987, height: 1044)
    private static let reference = "ea579db54f3fd39f0676860cfe0a01218904d8d8407fa36bb096176d30c56ff8"
    private static let english = "Enter up to 8,000 characters and wait for files to be ready, or remove them."

    static func isReferenceProfile(_ app: XCUIApplication) -> Bool {
        let env = ProcessInfo.processInfo.environment
        func setting(_ key: String) -> String? { env[key] ?? env["TEST_RUNNER_" + key] }
        return app.frame == CGRect(x: 0, y: 0, width: 466, height: 678)
            && setting("HT_UI_LOCALE") == "en" && setting("HT_UI_THEME") == "light"
            && app.toolbars["Toolbar"].buttons.matching(identifier: "BackButton").count == 1
    }

    static func visible(_ error: XCUIElement, above keyboard: XCUIElement, in app: XCUIApplication) -> Bool {
        guard keyboard.exists, !keyboard.frame.isEmpty, error.exists, error.label == english,
              app.frame.contains(error.frame), error.frame.maxY <= keyboard.frame.minY + 1,
              error.frame.insetBy(dx: -1, dy: -1).contains(ink.applying(CGAffineTransform(scaleX: 1/3.0, y: 1/3.0)))
        else { return false }
        // Check the composited screen rather than the accessibility element's own image:
        // a header or keyboard over the text must alter the captured pixels.
        return matchesReference(app.screenshot().image)
    }

    static func matchesReference(_ image: UIImage) -> Bool {
        guard image.imageOrientation == .up, let screen = image.cgImage,
              screen.width == 1398, screen.height == 2034,
              let crop = screen.cropping(to: ink),
              let srgb = CGColorSpace(name: CGColorSpace.sRGB) else { return false }
        var bytes = [UInt8](repeating: 0, count: crop.width * crop.height * 4)
        let drawn = bytes.withUnsafeMutableBytes { storage -> Bool in
            guard let ctx = CGContext(data: storage.baseAddress, width: crop.width, height: crop.height,
                bitsPerComponent: 8, bytesPerRow: crop.width * 4, space: srgb,
                bitmapInfo: CGBitmapInfo.byteOrder32Big.rawValue | CGImageAlphaInfo.premultipliedLast.rawValue)
            else { return false }
            ctx.setBlendMode(.copy)
            ctx.interpolationQuality = .none
            ctx.draw(crop, in: CGRect(x: 0, y: 0, width: crop.width, height: crop.height))
            return true
        }
        guard drawn else { return false }
        return SHA256.hash(data: Data(bytes)).map { String(format: "%02x", $0) }.joined() == reference
    }
}
