package vn.unicom.thi360.shared.storage;

import com.luciad.imageio.webp.WebPImageReaderSpi;
import com.luciad.imageio.webp.WebPReadParam;
import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.io.IOException;
import java.util.Iterator;
import java.util.Objects;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageInputStreamImpl;

/**
 * Decodes JPEG, PNG and static WEBP images using subsampling / native libwebp scaling so large inputs (up to 50 MP)
 * never allocate a full-resolution raster when the target size is smaller (SPEC-A §7, AC-36, B1.5, D-13).
 */
public final class SubsampledImageDecoder {

    private static final WebPImageReaderSpi WEBP_READER_SPI = new WebPImageReaderSpi();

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
        return decodeForBounds(content, contentType, 0, maxLongEdge);
    }

    public static DecodedImage decodeForBounds(byte[] content, String contentType, int maxShortEdge, int maxLongEdge)
            throws IOException {
        Objects.requireNonNull(content, "content");
        try (ImageInputStream input = new FixedByteArrayImageInputStream(content)) {
            return decode(input, contentType, maxShortEdge, maxLongEdge);
        }
    }

    public static DecodedImage decode(ImageInputStream input, String contentType, int maxLongEdge) throws IOException {
        return decode(input, contentType, 0, maxLongEdge);
    }

    public static DecodedImage decode(ImageInputStream input, String contentType, int maxShortEdge, int maxLongEdge)
            throws IOException {
        Objects.requireNonNull(input, "input");
        if ("image/webp".equals(contentType)) {
            return decodeWebp(input, maxShortEdge, maxLongEdge);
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

    private static DecodedImage decodeWebp(ImageInputStream input, int maxShortEdge, int maxLongEdge)
            throws IOException {
        ImageReader reader = WEBP_READER_SPI.createReaderInstance(null);
        try {
            reader.setInput(input, true, true);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            if (width <= 0 || height <= 0) {
                throw new IOException("Invalid WEBP dimensions");
            }
            ImageNormalizer.Dimensions target =
                    ImageNormalizer.targetDimensions(width, height, maxShortEdge, maxLongEdge);
            int step = computeSubsampling(width, height, maxShortEdge, maxLongEdge);
            WebPReadParam param = new WebPReadParam();
            if (target.width() < width || target.height() < height) {
                param.setUseScaling(true);
                param.setScaledWidth(target.width());
                param.setScaledHeight(target.height());
            }
            BufferedImage image = reader.read(0, param);
            if (image == null) {
                throw new IOException("WEBP decoder returned null image");
            }
            return new DecodedImage(image, width, height, Math.min(step, width), Math.min(step, height));
        } finally {
            reader.dispose();
        }
    }

    /**
     * In-memory {@link ImageInputStream} exposing a known {@link #length()} so {@code WebPReader.readData()} allocates
     * a single exact-sized buffer instead of growing a {@code ByteArrayOutputStream} (D-13).
     */
    static final class FixedByteArrayImageInputStream extends ImageInputStreamImpl {
        private final byte[] data;

        FixedByteArrayImageInputStream(byte[] data) {
            this.data = data;
        }

        @Override
        public long length() {
            return data.length;
        }

        @Override
        public int read() throws IOException {
            checkClosed();
            if (streamPos >= data.length) {
                return -1;
            }
            bitOffset = 0;
            return data[(int) streamPos++] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            checkClosed();
            if (len == 0) {
                return 0;
            }
            if (streamPos >= data.length) {
                return -1;
            }
            bitOffset = 0;
            int count = (int) Math.min(len, data.length - streamPos);
            System.arraycopy(data, (int) streamPos, b, off, count);
            streamPos += count;
            return count;
        }
    }
}
