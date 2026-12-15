import CoreGraphics
import Foundation
import UIKit

enum ImageInkTone: Int, Equatable, Hashable, Sendable {
    case opaque = 0
    case empty = 1
    case darkInk = 2
    case lightInk = 3
    case mixedInk = 4
}

enum ImageInkAnalyzer {
    static let minAlpha: UInt8 = 26
    static let darkInkThreshold: Double = 0.85
    static let lightInkThreshold: Double = 0.15
    static let maxAnalysisDimension: Int = 1024

    static func analyze(_ image: UIImage) -> ImageInkTone {
        guard let cgImage = image.cgImage else { return .opaque }
        return analyze(cgImage)
    }

    static func analyze(_ cgImage: CGImage) -> ImageInkTone {
        let srcWidth = cgImage.width
        let srcHeight = cgImage.height
        guard srcWidth > 0, srcHeight > 0 else { return .opaque }

        switch cgImage.alphaInfo {
        case .none, .noneSkipFirst, .noneSkipLast:
            return .opaque
        default:
            break
        }

        let maxSide = max(srcWidth, srcHeight)
        let width: Int
        let height: Int
        if maxSide > maxAnalysisDimension {
            let scale = Double(maxAnalysisDimension) / Double(maxSide)
            width = max(1, Int((Double(srcWidth) * scale).rounded()))
            height = max(1, Int((Double(srcHeight) * scale).rounded()))
        } else {
            width = srcWidth
            height = srcHeight
        }

        let bytesPerRow = width * 4
        var pixels = [UInt8](repeating: 0, count: bytesPerRow * height)
        let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo.byteOrder32Big.rawValue | CGImageAlphaInfo.premultipliedLast.rawValue

        guard let context = CGContext(
            data: &pixels,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: bytesPerRow,
            space: colorSpace,
            bitmapInfo: bitmapInfo
        ) else {
            return .opaque
        }

        context.interpolationQuality = .none
        context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))

        var hasTransparentPixel = false
        var totalWeight: Double = 0
        var darkWeight: Double = 0

        let count = pixels.count
        var offset = 0
        while offset + 3 < count {
            let alphaByte = pixels[offset + 3]
            if alphaByte < 255 {
                hasTransparentPixel = true
            }
            if alphaByte >= minAlpha {
                let alpha = Double(alphaByte)
                // Un-premultiply RGBA8888 before sRGB luminance so semi-transparent light ink is not misclassified as dark.
                let r = min(1.0, Double(pixels[offset]) / alpha)
                let g = min(1.0, Double(pixels[offset + 1]) / alpha)
                let b = min(1.0, Double(pixels[offset + 2]) / alpha)
                let luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b
                totalWeight += alpha
                if luminance < 0.5 {
                    darkWeight += alpha
                }
            }
            offset += 4
        }

        guard hasTransparentPixel else { return .opaque }
        guard totalWeight > 0 else { return .empty }

        let darkRatio = darkWeight / totalWeight
        if darkRatio >= darkInkThreshold {
            return .darkInk
        }
        if darkRatio <= lightInkThreshold {
            return .lightInk
        }
        return .mixedInk
    }
}

final class ImageInkToneCache: @unchecked Sendable {
    static let shared = ImageInkToneCache()

    private let cache = NSCache<NSString, NSNumber>()
    private let lock = NSLock()
    private var inFlight: [String: Task<ImageInkTone, Never>] = [:]
    private let analyzer: @Sendable (CGImage) -> ImageInkTone

    init(
        countLimit: Int = 512,
        analyzer: @escaping @Sendable (CGImage) -> ImageInkTone = { ImageInkAnalyzer.analyze($0) }
    ) {
        self.analyzer = analyzer
        self.cache.countLimit = countLimit
    }

    func cachedTone(forKey key: String) -> ImageInkTone? {
        guard let boxed = cache.object(forKey: key as NSString) else { return nil }
        return ImageInkTone(rawValue: boxed.intValue)
    }

    func tone(for image: UIImage, cacheKey: String) async -> ImageInkTone {
        if let cached = cachedTone(forKey: cacheKey) {
            return cached
        }
        guard let cgImage = image.cgImage else {
            return .opaque
        }
        enum Lookup {
            case cached(ImageInkTone)
            case pending(Task<ImageInkTone, Never>)
        }
        let lookup: Lookup = lock.withLock {
            if let cached = cachedTone(forKey: cacheKey) {
                return .cached(cached)
            }
            if let existing = inFlight[cacheKey] {
                return .pending(existing)
            }
            let analyze = self.analyzer
            let created = Task.detached(priority: .userInitiated) {
                analyze(cgImage)
            }
            inFlight[cacheKey] = created
            return .pending(created)
        }
        let task: Task<ImageInkTone, Never>
        switch lookup {
        case let .cached(cached):
            return cached
        case let .pending(pendingTask):
            task = pendingTask
        }
        let result = await task.value
        lock.withLock {
            if inFlight[cacheKey] == task {
                cache.setObject(NSNumber(value: result.rawValue), forKey: cacheKey as NSString)
                inFlight.removeValue(forKey: cacheKey)
            }
        }
        return result
    }

    func removeAll() {
        let tasksToCancel: [Task<ImageInkTone, Never>] = lock.withLock {
            let tasks = Array(inFlight.values)
            inFlight.removeAll()
            cache.removeAllObjects()
            return tasks
        }
        tasksToCancel.forEach { $0.cancel() }
    }
}
