package vn.unicom.thi360.shared.storage;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * Validates and normalizes cover images (SPEC-A §7, AC-30..AC-33): jpg, png or static webp by magic bytes, up to
 * {@link ImageLimits#MAX_BYTES} and {@link ImageLimits#MAX_PIXELS} (with {@link ImageLimits#WEBP_SAFE_MAX_PIXELS} for
 * WEBP while Q-6 is pending), no minimum dimension. Rotates by EXIF, strips metadata, scales long edge to at most
 * {@link ImageLimits#COVER_MAX_LONG_EDGE}, and encodes to PNG when transparency is present or JPEG 0.85 otherwise.
 */
public final class CoverImages {
    public static final long MAX_BYTES = ImageLimits.MAX_BYTES;
    public static final long MAX_PIXELS = ImageLimits.MAX_PIXELS;

    private CoverImages() { }

    public record Probe(String contentType, int width, int height) { }

    public record StoredCover(byte[] bytes, String contentType, int width, int height) { }

    public static final class RejectedException extends RuntimeException {
        private final String code;
        private final String messageKey;

        public RejectedException(String code, String messageKey) {
            super(code);
            this.code = code;
            this.messageKey = messageKey;
        }

        public String code() {
            return code;
        }

        public String messageKey() {
            return messageKey;
        }
    }

    /** Content type of a jpg, png or webp by signature; empty for anything else. */
    public static Optional<String> contentType(byte[] head) {
        if (head == null) return Optional.empty();
        if (head.length >= 8 && (head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G'
                && head[4] == 0x0D && head[5] == 0x0A && head[6] == 0x1A && head[7] == 0x0A) {
            return Optional.of("image/png");
        }
        if (head.length >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) {
            return Optional.of("image/jpeg");
        }
        if (head.length >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') {
            return Optional.of("image/webp");
        }
        return Optional.empty();
    }

    /** Signature and size; empty when the header cannot be read. Reads the header only. */
    public static Optional<Probe> probe(byte[] content) {
        Optional<String> type = contentType(content);
        if (type.isEmpty()) return Optional.empty();
        return probeDimensions(content, type.get());
    }

    /**
     * Validates in exact AC-33 order (empty -> >20 MiB -> bad signature -> >50 MP -> animated -> corrupt/undecodable)
     * and normalizes the image for storage.
     */
    public static StoredCover normalize(byte[] content) {
        if (content == null || content.length == 0) {
            throw new RejectedException("EMPTY", "EXAM_COVER_EMPTY");
        }
        if (content.length > ImageLimits.MAX_BYTES) {
            throw new RejectedException("TOO_LARGE", "EXAM_COVER_TOO_LARGE");
        }
        String type = contentType(content)
                .orElseThrow(() -> new RejectedException("UNSUPPORTED_TYPE", "EXAM_COVER_UNSUPPORTED_TYPE"));
        Probe probe = probeDimensions(content, type)
                .orElseThrow(() -> new RejectedException("CORRUPT", "EXAM_COVER_CORRUPT"));
        if (probe.width() <= 0 || probe.height() <= 0) {
            throw new RejectedException("CORRUPT", "EXAM_COVER_CORRUPT");
        }
        long pixels = (long) probe.width() * (long) probe.height();
        long maxPixels = "image/webp".equals(type) ? ImageLimits.WEBP_SAFE_MAX_PIXELS : ImageLimits.MAX_PIXELS;
        if (pixels > maxPixels) {
            throw new RejectedException("DIMENSIONS_TOO_LARGE", "EXAM_COVER_DIMENSIONS_TOO_LARGE");
        }
        if ("image/webp".equals(type) && ImageNormalizer.isAnimatedWebp(content)) {
            throw new RejectedException("UNSUPPORTED_TYPE", "EXAM_COVER_UNSUPPORTED_TYPE");
        }
        try {
            ImageNormalizer.NormalizedImage normalized =
                    ImageNormalizer.normalizeCover(content, type, probe.width(), probe.height());
            return new StoredCover(normalized.bytes(), normalized.contentType(), normalized.width(), normalized.height());
        } catch (IOException | RuntimeException e) {
            throw new RejectedException("CORRUPT", "EXAM_COVER_CORRUPT");
        }
    }

    private static Optional<Probe> probeDimensions(byte[] content, String contentType) {
        if ("image/webp".equals(contentType)) {
            return ImageNormalizer.readWebpDimensions(content)
                    .map(d -> new Probe(contentType, d.width(), d.height()));
        }
        try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return Optional.empty();
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                return Optional.of(new Probe(contentType, reader.getWidth(0), reader.getHeight(0)));
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }
}
