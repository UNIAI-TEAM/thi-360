package vn.unicom.thi360.shared.storage;

import com.luciad.imageio.webp.WebPImageReaderSpi;
import com.luciad.imageio.webp.WebPReadParam;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.io.IOException;
import java.util.Iterator;
import java.util.Objects;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageInputStreamImpl;

/**
 * Decodes JPEG, PNG and static WEBP images within target raster budget: uses native libwebp scaling for WEBP (D-13),
 * single-shot subsampling when an integer step fits the budget, and banded region decoding directly into the target
 * raster otherwise so inputs larger than the storage size never allocate a full-resolution raster (SPEC-A §7, AC-36).
 */
public final class SubsampledImageDecoder {

    private static final WebPImageReaderSpi WEBP_READER_SPI = new WebPImageReaderSpi();
    private static final long MAX_STRIP_PIXELS = 1_048_576L;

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

    @FunctionalInterface
    interface BufferObserver {
        void onBufferAllocated(int width, int height);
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
        return decodeForBounds(content, contentType, maxShortEdge, maxLongEdge, null);
    }

    static DecodedImage decodeForBounds(
            byte[] content, String contentType, int maxShortEdge, int maxLongEdge, BufferObserver observer)
            throws IOException {
        Objects.requireNonNull(content, "content");
        try (ImageInputStream input = new FixedByteArrayImageInputStream(content)) {
            return decode(input, contentType, maxShortEdge, maxLongEdge, observer);
        }
    }

    public static DecodedImage decode(ImageInputStream input, String contentType, int maxLongEdge) throws IOException {
        return decode(input, contentType, 0, maxLongEdge, null);
    }

    public static DecodedImage decode(ImageInputStream input, String contentType, int maxShortEdge, int maxLongEdge)
            throws IOException {
        return decode(input, contentType, maxShortEdge, maxLongEdge, null);
    }

    static DecodedImage decode(
            ImageInputStream input, String contentType, int maxShortEdge, int maxLongEdge, BufferObserver observer)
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
            ImageNormalizer.Dimensions target =
                    ImageNormalizer.targetDimensions(width, height, maxShortEdge, maxLongEdge);
            int step = computeSubsampling(width, height, maxShortEdge, maxLongEdge);
            int xStep = Math.min(step, width);
            int yStep = Math.min(step, height);

            BufferedImage image;
            if (target.width() >= width && target.height() >= height) {
                image = reader.read(0, reader.getDefaultReadParam());
                recordBuffer(observer, image);
            } else {
                int subW = (width + xStep - 1) / xStep;
                int subH = (height + yStep - 1) / yStep;
                long budget = (long) target.width() * target.height() * 6L;
                if ((xStep > 1 || yStep > 1)
                        && (subW < width || subH < height)
                        && (long) subW * subH * 4L <= budget) {
                    ImageReadParam param = reader.getDefaultReadParam();
                    param.setSourceSubsampling(xStep, yStep, 0, 0);
                    image = reader.read(0, param);
                    recordBuffer(observer, image);
                } else {
                    image = decodeBanded(reader, width, height, target, xStep, yStep, subW, subH, observer);
                }
            }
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

    private static BufferedImage decodeBanded(
            ImageReader reader,
            int sourceW,
            int sourceH,
            ImageNormalizer.Dimensions target,
            int xStep,
            int yStep,
            int subW,
            int subH,
            BufferObserver observer)
            throws IOException {
        ImageTypeSpecifier stripType = resolveStripImageType(reader);
        boolean hasAlpha = stripType != null && stripType.getColorModel().hasAlpha();
        BufferedImage dst = new BufferedImage(
                target.width(),
                target.height(),
                hasAlpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_3BYTE_BGR);
        recordBuffer(observer, dst);

        Graphics2D g = dst.createGraphics();
        try {
            g.setComposite(AlphaComposite.Src);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

            if (target.height() > 1 && subH >= 2) {
                decodeHorizontalBands(
                        reader, g, stripType, sourceW, sourceH, target, xStep, yStep, subW, subH, observer);
            } else {
                decodeVerticalBands(
                        reader, g, stripType, sourceW, sourceH, target, xStep, yStep, subW, subH, observer);
            }
        } finally {
            g.dispose();
        }
        return dst;
    }

    private static void decodeHorizontalBands(
            ImageReader reader,
            Graphics2D g,
            ImageTypeSpecifier stripType,
            int sourceW,
            int sourceH,
            ImageNormalizer.Dimensions target,
            int xStep,
            int yStep,
            int subW,
            int subH,
            BufferObserver observer)
            throws IOException {
        long stripPixelCap = Math.min(MAX_STRIP_PIXELS, Math.max(1L, ((long) subW * subH) / 2L));
        int maxSubStripH = Math.max(1, (int) (stripPixelCap / Math.max(1, subW)));
        int dstBandH = Math.max(1, (int) Math.floor((double) Math.max(1, maxSubStripH - 2) * target.height() / subH));
        dstBandH = Math.min(dstBandH, Math.max(1, target.height() / 2));

        int maxBufH = 1;
        for (int dstY0 = 0; dstY0 < target.height(); dstY0 += dstBandH) {
            int dstY1 = Math.min(target.height(), dstY0 + dstBandH);
            int subY0 = Math.max(0, (int) Math.floor(dstY0 * (double) subH / target.height()) - 1);
            int subY1 = Math.min(subH, (int) Math.ceil(dstY1 * (double) subH / target.height()) + 1);
            maxBufH = Math.max(maxBufH, subY1 - subY0);
        }

        // Reuse one strip buffer across all bands so total thread allocations stay well below the full source raster.
        BufferedImage reusableBuf = stripType != null ? stripType.createBufferedImage(subW, maxBufH) : null;
        recordBuffer(observer, reusableBuf);
        double scaleX = (double) target.width() / subW;
        double scaleY = (double) target.height() / subH;

        for (int dstY0 = 0; dstY0 < target.height(); dstY0 += dstBandH) {
            int dstY1 = Math.min(target.height(), dstY0 + dstBandH);
            int subY0 = Math.max(0, (int) Math.floor(dstY0 * (double) subH / target.height()) - 1);
            int subY1 = Math.min(subH, (int) Math.ceil(dstY1 * (double) subH / target.height()) + 1);
            int srcY0 = subY0 * yStep;
            int srcY1 = Math.min(sourceH, subY1 * yStep);

            ImageReadParam bandParam = reader.getDefaultReadParam();
            bandParam.setSourceRegion(new Rectangle(0, srcY0, sourceW, srcY1 - srcY0));
            if (xStep > 1 || yStep > 1) {
                bandParam.setSourceSubsampling(xStep, yStep, 0, 0);
            }
            if (reusableBuf != null) {
                bandParam.setDestination(reusableBuf);
            }
            BufferedImage strip = reader.read(0, bandParam);
            if (strip == null) {
                throw new IOException("ImageReader returned null strip");
            }
            if (strip != reusableBuf) {
                recordBuffer(observer, strip);
            }
            int actualW = Math.min(strip.getWidth(), subW);
            int actualH = Math.min(strip.getHeight(), (srcY1 - srcY0 + yStep - 1) / yStep);
            BufferedImage view = (actualW == strip.getWidth() && actualH == strip.getHeight())
                    ? strip
                    : strip.getSubimage(0, 0, actualW, actualH);

            g.setClip(0, dstY0, target.width(), dstY1 - dstY0);
            AffineTransform at = new AffineTransform();
            at.translate(0.0, subY0 * scaleY);
            at.scale(scaleX, scaleY);
            g.drawImage(view, at, null);
        }
        g.setClip(null);
    }

    private static void decodeVerticalBands(
            ImageReader reader,
            Graphics2D g,
            ImageTypeSpecifier stripType,
            int sourceW,
            int sourceH,
            ImageNormalizer.Dimensions target,
            int xStep,
            int yStep,
            int subW,
            int subH,
            BufferObserver observer)
            throws IOException {
        long stripPixelCap = Math.min(MAX_STRIP_PIXELS, Math.max(1L, ((long) subW * subH) / 2L));
        int maxSubStripW = Math.max(1, (int) (stripPixelCap / Math.max(1, subH)));
        int dstBandW = Math.max(1, (int) Math.floor((double) Math.max(1, maxSubStripW - 2) * target.width() / subW));
        dstBandW = Math.min(dstBandW, Math.max(1, target.width() / 2));

        int maxBufW = 1;
        for (int dstX0 = 0; dstX0 < target.width(); dstX0 += dstBandW) {
            int dstX1 = Math.min(target.width(), dstX0 + dstBandW);
            int subX0 = Math.max(0, (int) Math.floor(dstX0 * (double) subW / target.width()) - 1);
            int subX1 = Math.min(subW, (int) Math.ceil(dstX1 * (double) subW / target.width()) + 1);
            maxBufW = Math.max(maxBufW, subX1 - subX0);
        }

        BufferedImage reusableBuf = stripType != null ? stripType.createBufferedImage(maxBufW, subH) : null;
        recordBuffer(observer, reusableBuf);
        double scaleX = (double) target.width() / subW;
        double scaleY = (double) target.height() / subH;

        for (int dstX0 = 0; dstX0 < target.width(); dstX0 += dstBandW) {
            int dstX1 = Math.min(target.width(), dstX0 + dstBandW);
            int subX0 = Math.max(0, (int) Math.floor(dstX0 * (double) subW / target.width()) - 1);
            int subX1 = Math.min(subW, (int) Math.ceil(dstX1 * (double) subW / target.width()) + 1);
            int srcX0 = subX0 * xStep;
            int srcX1 = Math.min(sourceW, subX1 * xStep);

            ImageReadParam bandParam = reader.getDefaultReadParam();
            bandParam.setSourceRegion(new Rectangle(srcX0, 0, srcX1 - srcX0, sourceH));
            if (xStep > 1 || yStep > 1) {
                bandParam.setSourceSubsampling(xStep, yStep, 0, 0);
            }
            if (reusableBuf != null) {
                bandParam.setDestination(reusableBuf);
            }
            BufferedImage strip = reader.read(0, bandParam);
            if (strip == null) {
                throw new IOException("ImageReader returned null strip");
            }
            if (strip != reusableBuf) {
                recordBuffer(observer, strip);
            }
            int actualW = Math.min(strip.getWidth(), (srcX1 - srcX0 + xStep - 1) / xStep);
            int actualH = Math.min(strip.getHeight(), subH);
            BufferedImage view = (actualW == strip.getWidth() && actualH == strip.getHeight())
                    ? strip
                    : strip.getSubimage(0, 0, actualW, actualH);

            g.setClip(dstX0, 0, dstX1 - dstX0, target.height());
            AffineTransform at = new AffineTransform();
            at.translate(subX0 * scaleX, 0.0);
            at.scale(scaleX, scaleY);
            g.drawImage(view, at, null);
        }
        g.setClip(null);
    }

    private static void recordBuffer(BufferObserver observer, BufferedImage image) {
        if (observer != null && image != null) {
            observer.onBufferAllocated(image.getWidth(), image.getHeight());
        }
    }

    private static ImageTypeSpecifier resolveStripImageType(ImageReader reader) throws IOException {
        Iterator<ImageTypeSpecifier> types = reader.getImageTypes(0);
        if (types != null && types.hasNext()) {
            return types.next();
        }
        return reader.getRawImageType(0);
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
