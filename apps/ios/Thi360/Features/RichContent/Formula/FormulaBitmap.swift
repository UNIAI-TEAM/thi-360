import CoreGraphics
import SwaTex
import SwaTexRender

/// Rasterises a display list like `SwaTexRender.ImageRenderer.image`, with the bold charge signs drawn from their
/// outlines instead of by CoreText.
enum FormulaBitmap {
    /// Canvas in formula points (origin at the top-left of the formula box, y down): the formula box, grown by whole
    /// pixels wherever a bold sign overhangs it so it is not clipped and the other glyphs keep their pixel phase.
    static func canvas(metrics: RenderMetrics, boldGlyphs: [ChargeSignGlyph], displayScale: CGFloat) -> CGRect {
        let ink = boldGlyphs.reduce(CGRect(x: 0, y: 0, width: metrics.width, height: metrics.height)) {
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
        boldGlyphs: [ChargeSignGlyph],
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
        var unbolded = list
        if !boldGlyphs.isEmpty {
            let replaced = Set(boldGlyphs.map(\.item))
            unbolded.items = list.items.indices.filter { !replaced.contains($0) }.map { list.items[$0] }
        }
        DisplayListRenderer.draw(unbolded, in: ctx, options: options)

        ctx.translateBy(x: 0, y: metrics.height)
        ctx.scaleBy(x: 1, y: -1)
        for glyph in boldGlyphs {
            ctx.addPath(glyph.outline)
            ctx.setFillColor(glyph.color)
            ctx.setStrokeColor(glyph.color)
            ctx.setLineWidth(glyph.strokeWidth)
            ctx.drawPath(using: .fillStroke)
        }
        return ctx.makeImage()
    }
}
