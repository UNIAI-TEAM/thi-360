package vn.unicom.thi360.identity.application;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.identity.application.AvatarRejectedException.Reason;
import vn.unicom.thi360.shared.storage.CoverImages;
import vn.unicom.thi360.shared.storage.FocusPoint;
import vn.unicom.thi360.shared.storage.ImageLimits;
import vn.unicom.thi360.shared.storage.ImageNormalizer;

@Component
public class AvatarImageProcessor {

    public static final long MAX_BYTES = ImageLimits.MAX_BYTES;
    public static final long MAX_PIXELS = ImageLimits.MAX_PIXELS;
    public static final int SOURCE_MAX_SHORT_EDGE = ImageLimits.AVATAR_MAX_SHORT_EDGE;
    public static final int SOURCE_MAX_LONG_EDGE = ImageLimits.AVATAR_MAX_LONG_EDGE;
    public static final int OUTPUT_SIDE_PX = ImageLimits.AVATAR_RENDER;
    public static final String OUTPUT_CONTENT_TYPE = "image/png";

    public record SourceImage(byte[] png, int width, int height) {
    }

    public SourceImage prepareSource(byte[] content) {
        if (content == null || content.length == 0) {
            throw rejected(Reason.INVALID_IMAGE, "empty file");
        }
        if (content.length > MAX_BYTES) {
            throw rejected(Reason.TOO_LARGE, "file exceeds " + MAX_BYTES + " bytes");
        }
        CoverImages.Probe probe = CoverImages.probe(content)
                .orElseThrow(() -> rejected(Reason.INVALID_IMAGE, "unrecognised or unreadable image header"));
        if (probe.width() <= 0 || probe.height() <= 0) {
            throw rejected(Reason.INVALID_IMAGE, "image has no pixels");
        }
        long pixels = (long) probe.width() * (long) probe.height();
        if (pixels > MAX_PIXELS) {
            throw rejected(Reason.DIMENSIONS_EXCEEDED, "image pixels exceed " + MAX_PIXELS);
        }
        if (ImageNormalizer.isAnimated(content, probe.contentType())) {
            throw rejected(Reason.INVALID_IMAGE, "animated image is not supported");
        }
        try {
            ImageNormalizer.NormalizedImage normalized = ImageNormalizer.normalizeForBounds(
                    content,
                    probe.contentType(),
                    probe.width(),
                    probe.height(),
                    SOURCE_MAX_SHORT_EDGE,
                    SOURCE_MAX_LONG_EDGE,
                    true);
            return new SourceImage(normalized.bytes(), normalized.width(), normalized.height());
        } catch (IOException | RuntimeException ex) {
            AvatarRejectedException rejected = rejected(Reason.INVALID_IMAGE, "image cannot be decoded");
            rejected.initCause(ex);
            throw rejected;
        }
    }

    public byte[] render(SourceImage source, FocusPoint focus) {
        return render(source.png(), focus);
    }

    public byte[] render(byte[] sourcePng, FocusPoint focus) {
        if (sourcePng == null || sourcePng.length == 0) {
            throw rejected(Reason.INVALID_IMAGE, "source image is empty");
        }
        double fx = focus == null ? 0.5 : focus.x().doubleValue();
        double fy = focus == null ? 0.5 : focus.y().doubleValue();
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(sourcePng));
            if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) {
                throw rejected(Reason.INVALID_IMAGE, "source image cannot be decoded");
            }
            int w = image.getWidth();
            int h = image.getHeight();
            int side = Math.min(w, h);
            int maxX = w - side;
            int maxY = h - side;
            int cropX = Math.max(0, Math.min(maxX, (int) Math.round(maxX * fx)));
            int cropY = Math.max(0, Math.min(maxY, (int) Math.round(maxY * fy)));
            BufferedImage cropped = image.getSubimage(cropX, cropY, side, side);
            BufferedImage output = resizeToArgb(cropped, OUTPUT_SIDE_PX, OUTPUT_SIDE_PX);
            return encodePng(output);
        } catch (AvatarRejectedException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            AvatarRejectedException rejected = rejected(Reason.INVALID_IMAGE, "source image cannot be rendered");
            rejected.initCause(ex);
            throw rejected;
        }
    }

    public byte[] process(byte[] content) {
        return render(prepareSource(content), null);
    }

    private static BufferedImage resizeToArgb(BufferedImage src, int targetW, int targetH) {
        if (src.getWidth() == targetW && src.getHeight() == targetH && src.getType() == BufferedImage.TYPE_INT_ARGB) {
            return src;
        }
        BufferedImage out = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setComposite(AlphaComposite.Src);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, 0, 0, targetW, targetH, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    private static byte[] encodePng(BufferedImage image) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", out)) {
            throw new IOException("No PNG ImageWriter available");
        }
        return out.toByteArray();
    }

    private static AvatarRejectedException rejected(Reason reason, String detail) {
        return new AvatarRejectedException(reason, detail);
    }
}
