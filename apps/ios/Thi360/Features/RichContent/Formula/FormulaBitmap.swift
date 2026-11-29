import CoreGraphics
import SwaTex
import SwaTexRender

/// Rasterises a display list like `SwaTexRender.ImageRenderer.image`, then strokes the bold charge signs on top.
enum FormulaBitmap {
    /// Canvas in formula points (origin at the top-left of the formula box, y down): the formula box, grown by whole
    /// pixels wherever a stroke overhangs it so the stroke is not clipped and the glyphs keep their pixel phase.
    static func canvas(metrics: RenderMetrics, strokes: [ChargeSignStroke], displayScale: CGFloat) -> CGRect {
        let ink = strokes.reduce(CGRect(x: 0, y: 0, width: metrics.width, height: metrics.height)) {
            $0.union($1.inkBounds)
        }
        let minX = min(0, (ink.minX * displayScale).rounded(.down) / displayScale)
        let minY = min(0, (ink.minY * displayScale).rounded(.down) / displayScale)
        let maxY = metrics.height + max(0, ((ink.maxY - metrics.height) * displayScale).rounded(.up) / displayScale)
        return CGRect(x: minX, y: minY, width: ink.maxX - minX, height: maxY - minY)
    }

    static func image(
        _ list: DisplayList,
        options: RenderOptions,
        strokes: [ChargeSignStroke],
        canvas: CGRect,
        displayScale: CGFloat
    ) -> CGImage? {
        let metrics = DisplayListRenderer.metrics(for: list, options: options)
        guard
            let ctx = CGContext(
                data: nil,
                width: max(Int((canvas.width * displayScale).rounded(.up)), 1),
                height: max(Int((canvas.height * displayScale).rounded(.up)), 1),
                bitsPerComponent: 8,
                bytesPerRow: 0,
                space: CGColorSpace(name: CGColorSpace.sRGB)!,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        else { return nil }

        ctx.scaleBy(x: displayScale, y: displayScale)
        ctx.setAllowsAntialiasing(true)
        ctx.setShouldAntialias(true)
        ctx.interpolationQuality = .high
        // The renderer flips around metrics.height and bottom-aligns the formula; shift so formula point
        // (x, canvas.maxY) lands on the bottom edge and canvas.minX on the left edge.
        ctx.translateBy(x: -canvas.minX, y: canvas.maxY - metrics.height)
        DisplayListRenderer.draw(list, in: ctx, options: options)

        ctx.translateBy(x: 0, y: metrics.height)
        ctx.scaleBy(x: 1, y: -1)
        for stroke in strokes {
            ctx.addPath(stroke.outline)
            ctx.setStrokeColor(stroke.color)
            ctx.setLineWidth(stroke.lineWidth)
            ctx.strokePath()
        }
        return ctx.makeImage()
    }
}
