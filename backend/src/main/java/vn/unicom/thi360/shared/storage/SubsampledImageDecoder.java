package vn.unicom.thi360.shared.storage;

import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Objects;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * Decodes JPEG, PNG and static WEBP images using subsampling so large inputs never allocate a full-resolution raster
 * when the target size is smaller (SPEC-A §7, AC-36, B1.5).
 *
 * <p>The WEBP decoding branch is isolated behind {@link WebpDecoder} so it can be swapped independently once Q-6 is
 * resolved. Until then, WEBP keeps the legacy pixel ceiling ({@link ImageLimits#WEBP_SAFE_MAX_PIXELS}).
 */
public final class SubsampledImageDecoder {

    public record DecodedImage(
            BufferedImage image,
            int sourceWidth,
            int sourceHeight,
            int xSubsampling,
            int ySubsampling) {

        public long rasterBytes() {
            DataBuffer buffer = image.getRaster().getDataBuffer();
            int bytesPerElement = DataBuffer.getDataTypeSize(buffer.getDataType()) / 8;
            return (long) buffer.getSize() * buffer.getNumBanks() * bytesPerElement;
        }
    }

    /** Pluggable WEBP decoding hook (isolated for Q-6 follow-up). */
    @FunctionalInterface
    public interface WebpDecoder {
        DecodedImage decode(ImageInputStream input, int sourceWidth, int sourceHeight, int xStep, int yStep)
                throws IOException;
    }

    public static final WebpDecoder TWELVEMONKEYS_WEBP_DECODER = (input, sourceWidth, sourceHeight, xStep, yStep) -> {
        Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
        if (!readers.hasNext()) {
            throw new IOException("No ImageReader available for WEBP");
        }
        ImageReader reader = readers.next();
        try {
            reader.setInput(input, true, true);
            ImageReadParam param = reader.getDefaultReadParam();
            if (xStep > 1 || yStep > 1) {
                param.setSourceSubsampling(xStep, yStep, 0, 0);
            }
            BufferedImage img = reader.read(0, param);
            if (img == null) {
                throw new IOException("WEBP decoder returned null image");
            }
            return new DecodedImage(img, sourceWidth, sourceHeight, xStep, yStep);
        } finally {
            reader.dispose();
        }
    };

    private SubsampledImageDecoder() { }

    public static int computeSubsampling(int sourceWidth, int sourceHeight, int maxShortEdge, int maxLongEdge) {
        int longEdge = Math.max(sourceWidth, sourceHeight);
        int shortEdge = Math.min(sourceWidth, sourceHeight);
        double scale = 1.0;
        if (maxLongEdge > 0 && longEdge > maxLongEdge) {
            scale = Math.min(scale, (double) maxLongEdge / longEdge);
        }
        if (maxShortEdge > 0 && shortEdge > maxShortEdge) {
            scale = Math.min(scale, (double) maxShortEdge / shortEdge);
        }
        if (scale >= 1.0) {
            return 1;
        }
        return Math.max(1, (int) Math.floor(1.0 / scale));
    }

    public static DecodedImage decodeForLongEdge(byte[] content, String contentType, int maxLongEdge)
            throws IOException {
        return decodeForBounds(content, contentType, 0, maxLongEdge, TWELVEMONKEYS_WEBP_DECODER);
    }

    public static DecodedImage decodeForBounds(byte[] content, String contentType, int maxShortEdge, int maxLongEdge)
            throws IOException {
        return decodeForBounds(content, contentType, maxShortEdge, maxLongEdge, TWELVEMONKEYS_WEBP_DECODER);
    }

    public static DecodedImage decodeForBounds(
            byte[] content,
            String contentType,
            int maxShortEdge,
            int maxLongEdge,
            WebpDecoder webpDecoder)
            throws IOException {
        try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {
            return decode(input, contentType, maxShortEdge, maxLongEdge, webpDecoder);
        }
    }

    public static DecodedImage decode(ImageInputStream input, String contentType, int maxLongEdge) throws IOException {
        return decode(input, contentType, 0, maxLongEdge, TWELVEMONKEYS_WEBP_DECODER);
    }

    public static DecodedImage decode(
            ImageInputStream input,
            String contentType,
            int maxShortEdge,
            int maxLongEdge,
            WebpDecoder webpDecoder)
            throws IOException {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(webpDecoder, "webpDecoder");

        if ("image/webp".equals(contentType)) {
            input.mark();
            int width;
            int height;
            Iterator<ImageReader> probeReaders = ImageIO.getImageReaders(input);
            if (!probeReaders.hasNext()) {
                throw new IOException("No ImageReader available for WEBP");
            }
            ImageReader probeReader = probeReaders.next();
            try {
                probeReader.setInput(input, true, true);
                width = probeReader.getWidth(0);
                height = probeReader.getHeight(0);
            } finally {
                probeReader.dispose();
            }
            if (width <= 0 || height <= 0) {
                throw new IOException("Invalid WEBP dimensions");
            }
            if ((long) width * (long) height > ImageLimits.WEBP_SAFE_MAX_PIXELS) {
                throw new IOException("WEBP exceeds temporary safe pixel ceiling");
            }
            input.reset();
            int step = computeSubsampling(width, height, maxShortEdge, maxLongEdge);
            int xStep = Math.min(step, width);
            int yStep = Math.min(step, height);
            return webpDecoder.decode(input, width, height, xStep, yStep);
        }

        Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
        if (!readers.hasNext()) {
            throw new IOException("No ImageReader available for " + contentType);
        }
        ImageReader reader = readers.next();
        String[] warningMessage = {null};
        try {
            reader.setInput(input, true, true);
            if ("image/jpeg".equals(contentType)) {
                reader.addIIOReadWarningListener((source, warning) -> {
                    if (warningMessage[0] == null) {
                        warningMessage[0] = warning;
                    }
                });
            }
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            if (width <= 0 || height <= 0) {
                throw new IOException("Invalid image dimensions");
            }
            int step = computeSubsampling(width, height, maxShortEdge, maxLongEdge);
            int xStep = Math.min(step, width);
            int yStep = Math.min(step, height);
            ImageReadParam param = reader.getDefaultReadParam();
            if (xStep > 1 || yStep > 1) {
                param.setSourceSubsampling(xStep, yStep, 0, 0);
            }
            BufferedImage image = reader.read(0, param);
            if (image == null) {
                throw new IOException("ImageReader returned null image");
            }
            if (warningMessage[0] != null) {
                throw new IOException("Corrupt JPEG stream: " + warningMessage[0]);
            }
            return new DecodedImage(image, width, height, xStep, yStep);
        } finally {
            reader.dispose();
        }
    }
}
