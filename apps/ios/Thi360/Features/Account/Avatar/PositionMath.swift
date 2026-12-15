import CoreGraphics
import Foundation

struct AvatarFocusPoint: Codable, Equatable, Hashable, Sendable {
    let x: Double
    let y: Double

    static let center = AvatarFocusPoint(x: 0.5, y: 0.5)

    init(x: Double, y: Double) {
        self.x = Self.clamp(x)
        self.y = Self.clamp(y)
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let rawX = try container.decode(Double.self, forKey: .x)
        let rawY = try container.decode(Double.self, forKey: .y)
        self.init(x: rawX, y: rawY)
    }

    var milliX: Int {
        Int((x * 1_000).rounded())
    }

    var milliY: Int {
        Int((y * 1_000).rounded())
    }

    func roundedTo3Decimals() -> AvatarFocusPoint {
        AvatarFocusPoint(
            x: Double(milliX) / 1_000.0,
            y: Double(milliY) / 1_000.0
        )
    }

    func matches(_ other: AvatarFocusPoint) -> Bool {
        milliX == other.milliX && milliY == other.milliY
    }

    var percentX: Int {
        Int((x * 100).rounded())
    }

    var percentY: Int {
        Int((y * 100).rounded())
    }

    static func clamp(_ value: Double) -> Double {
        guard value.isFinite else { return 0.5 }
        return min(1.0, max(0.0, value))
    }

    private enum CodingKeys: String, CodingKey {
        case x
        case y
    }
}

enum AvatarNudgeDirection: CaseIterable, Equatable, Sendable {
    case up
    case down
    case left
    case right
}

struct AvatarCoverGeometry: Equatable, Sendable {
    static let overflowEpsilon: CGFloat = 1.0
    static let defaultNudgeStep: Double = 0.05

    let imageSize: CGSize
    let frameSize: CGSize
    let scaledSize: CGSize
    let overflowX: CGFloat
    let overflowY: CGFloat

    init(imageSize: CGSize, frameSize: CGSize) {
        self.imageSize = imageSize
        self.frameSize = frameSize
        guard imageSize.width > 0, imageSize.height > 0,
              frameSize.width > 0, frameSize.height > 0
        else {
            self.scaledSize = .zero
            self.overflowX = 0
            self.overflowY = 0
            return
        }
        let scale = max(frameSize.width / imageSize.width, frameSize.height / imageSize.height)
        let scaledW = imageSize.width * scale
        let scaledH = imageSize.height * scale
        self.scaledSize = CGSize(width: scaledW, height: scaledH)
        let rawX = scaledW - frameSize.width
        let rawY = scaledH - frameSize.height
        self.overflowX = rawX < Self.overflowEpsilon ? 0 : rawX
        self.overflowY = rawY < Self.overflowEpsilon ? 0 : rawY
    }

    var canPanX: Bool { overflowX > 0 }
    var canPanY: Bool { overflowY > 0 }
    var canPan: Bool { canPanX || canPanY }

    func centerOffset(for focus: AvatarFocusPoint) -> CGSize {
        CGSize(
            width: canPanX ? (0.5 - focus.x) * overflowX : 0,
            height: canPanY ? (0.5 - focus.y) * overflowY : 0
        )
    }

    func focusByPanning(from start: AvatarFocusPoint, delta: CGSize) -> AvatarFocusPoint {
        let nextX = canPanX ? AvatarFocusPoint.clamp(start.x - Double(delta.width / overflowX)) : start.x
        let nextY = canPanY ? AvatarFocusPoint.clamp(start.y - Double(delta.height / overflowY)) : start.y
        return AvatarFocusPoint(x: nextX, y: nextY)
    }

    func focusByNudging(
        from current: AvatarFocusPoint,
        direction: AvatarNudgeDirection,
        step: Double = AvatarCoverGeometry.defaultNudgeStep
    ) -> AvatarFocusPoint {
        switch direction {
        case .up:
            guard canPanY else { return current }
            return AvatarFocusPoint(x: current.x, y: current.y + step)
        case .down:
            guard canPanY else { return current }
            return AvatarFocusPoint(x: current.x, y: current.y - step)
        case .left:
            guard canPanX else { return current }
            return AvatarFocusPoint(x: current.x + step, y: current.y)
        case .right:
            guard canPanX else { return current }
            return AvatarFocusPoint(x: current.x - step, y: current.y)
        }
    }

    var availableNudgeDirections: [AvatarNudgeDirection] {
        var directions: [AvatarNudgeDirection] = []
        if canPanY {
            directions.append(contentsOf: [.up, .down])
        }
        if canPanX {
            directions.append(contentsOf: [.left, .right])
        }
        return directions
    }
}
