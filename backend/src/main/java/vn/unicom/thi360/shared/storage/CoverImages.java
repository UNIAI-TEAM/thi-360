package vn.unicom.thi360.shared.storage;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Recognises a cover image (jpg, png or webp) by its signature bytes — never by extension or Content-Type — and
 * verifies its dimensions and pixel payload decode completely (TM 6.2).
 */
public final class CoverImages {
    public static final long MAX_BYTES = 2L * 1024 * 1024;
    public static final int MAX_SIDE_PX = 4096;
    public static final int MIN_SHORT_SIDE_PX = 480;

    private static final int SUBSAMPLE_TARGET_PX = 512;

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

    public static StoredCover normalize(byte[] content) {
        if (content == null || content.length == 0) {
            throw new RejectedException("EMPTY", "EXAM_COVER_EMPTY");
        }
        if (content.length > MAX_BYTES) {
            throw new RejectedException("TOO_LARGE", "EXAM_COVER_TOO_LARGE");
        }
        Probe probe = probe(content)
                .orElseThrow(() -> new RejectedException("UNSUPPORTED_TYPE", "EXAM_COVER_UNSUPPORTED_TYPE"));
        if (probe.width() > MAX_SIDE_PX || probe.height() > MAX_SIDE_PX) {
            throw new RejectedException("DIMENSIONS_TOO_LARGE", "EXAM_COVER_DIMENSIONS_TOO_LARGE");
        }
        if (Math.min(probe.width(), probe.height()) < MIN_SHORT_SIDE_PX) {
            throw new RejectedException("DIMENSIONS_TOO_SMALL", "EXAM_COVER_DIMENSIONS_TOO_SMALL");
        }
        if (!decodes(content, probe)) {
            throw new RejectedException("CORRUPT", "EXAM_COVER_CORRUPT");
        }
        return new StoredCover(content, probe.contentType(), probe.width(), probe.height());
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

    /** Signature and size; empty when the bytes are not a readable jpg, png or webp. Reads the header only. */
    public static Optional<Probe> probe(byte[] content) {
        Optional<String> type = contentType(content);
        if (type.isEmpty()) return Optional.empty();
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return Optional.empty();
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                return Optional.of(new Probe(type.get(), reader.getWidth(0), reader.getHeight(0)));
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /**
     * Whether the whole pixel payload decodes. A header alone can carry a valid size over truncated or corrupt data
     * (a PNG cut after IHDR, a JPEG that ends early); the size must already be within the cover limits. PNG and JPEG
     * are read subsampled so the check does not hold the full bitmap; a JPEG that the decoder only warns about
     * (premature end of file, corrupt data) counts as corrupt, because the decoder then fills the rest with grey.
     */
    public static boolean decodes(byte[] content, Probe probe) {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return false;
            ImageReader reader = readers.next();
            boolean[] warned = {false};
            try {
                reader.setInput(input, true, true);
                if ("image/jpeg".equals(probe.contentType())) {
                    reader.addIIOReadWarningListener((source, warning) -> warned[0] = true);
                }
                ImageReadParam param = reader.getDefaultReadParam();
                if (!"image/webp".equals(probe.contentType())) {
                    int step = Math.max(1, Math.max(probe.width(), probe.height()) / SUBSAMPLE_TARGET_PX);
                    param.setSourceSubsampling(step, step, 0, 0);
                }
                return reader.read(0, param) != null && !warned[0];
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }
}
