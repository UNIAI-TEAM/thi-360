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
import java.util.Arrays;
import java.util.Iterator;
import java.util.Objects;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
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
    private static final int PNG_VERIFY_BUF_SIZE = 65_536;
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final int[][] ADAM7_PASSES = {
            {0, 8, 0, 8},
            {4, 8, 0, 8},
            {0, 4, 4, 8},
            {2, 4, 0, 4},
            {0, 2, 2, 4},
            {1, 2, 0, 2},
            {0, 1, 1, 2}
    };

    private record BandPlan(int dstBand, int maxBuf, int pad) { }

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
        if ("image/png".equals(contentType)) {
            verifyPngIntegrity(input);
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

            long stripPixelCap = Math.min(MAX_STRIP_PIXELS, Math.max(1L, ((long) subW * subH) / 2L));
            BandPlan hPlan = planBands(subH, subW, target.height(), stripPixelCap, 1);
            BandPlan vPlan = planBands(subW, subH, target.width(), stripPixelCap, 1);
            boolean hReduces = hPlan.maxBuf() < subH;
            boolean vReduces = vPlan.maxBuf() < subW;
            long hPixels = (long) subW * hPlan.maxBuf();
            long vPixels = (long) vPlan.maxBuf() * subH;

            if (hReduces && (!vReduces || hPixels <= MAX_STRIP_PIXELS || hPixels <= vPixels)) {
                decodeHorizontalBands(
                        reader, g, stripType, sourceW, sourceH, target, xStep, yStep, subW, subH, hPlan, observer);
            } else if (vReduces) {
                decodeVerticalBands(
                        reader, g, stripType, sourceW, sourceH, target, xStep, yStep, subW, subH, vPlan, observer);
            } else {
                BandPlan hZeroPad = planBands(subH, subW, target.height(), stripPixelCap, 0);
                BandPlan vZeroPad = planBands(subW, subH, target.width(), stripPixelCap, 0);
                if (hZeroPad.maxBuf() < subH) {
                    decodeHorizontalBands(
                            reader, g, stripType, sourceW, sourceH, target, xStep, yStep, subW, subH, hZeroPad, observer);
                } else {
                    decodeVerticalBands(
                            reader, g, stripType, sourceW, sourceH, target, xStep, yStep, subW, subH, vZeroPad, observer);
                }
            }
        } finally {
            g.dispose();
        }
        return dst;
    }

    private static BandPlan planBands(int subDim, int otherSubDim, int targetDim, long stripPixelCap, int pad) {
        if (subDim <= 1 || targetDim <= 1) {
            return new BandPlan(Math.max(1, targetDim), subDim, 0);
        }
        int maxSubStrip = Math.max(1, (int) (stripPixelCap / Math.max(1, otherSubDim)));
        int dstBand = Math.max(1, (int) Math.floor((double) Math.max(1, maxSubStrip - 2 * pad) * targetDim / subDim));
        dstBand = Math.min(dstBand, Math.max(1, targetDim / 2));
        int maxBuf = computeMaxBandBuffer(subDim, targetDim, dstBand, pad);
        while (maxBuf >= subDim && dstBand > 1) {
            dstBand = Math.max(1, dstBand / 2);
            maxBuf = computeMaxBandBuffer(subDim, targetDim, dstBand, pad);
        }
        return new BandPlan(dstBand, maxBuf, pad);
    }

    private static int computeMaxBandBuffer(int subDim, int targetDim, int dstBand, int pad) {
        int maxBuf = 1;
        for (int dst0 = 0; dst0 < targetDim; dst0 += dstBand) {
            int dst1 = Math.min(targetDim, dst0 + dstBand);
            int sub0 = Math.max(0, (int) Math.floor(dst0 * (double) subDim / targetDim) - pad);
            int sub1 = Math.min(subDim, (int) Math.ceil(dst1 * (double) subDim / targetDim) + pad);
            maxBuf = Math.max(maxBuf, sub1 - sub0);
        }
        return maxBuf;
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
            BandPlan plan,
            BufferObserver observer)
            throws IOException {
        int dstBandH = plan.dstBand();
        int pad = plan.pad();
        BufferedImage reusableBuf = stripType != null ? stripType.createBufferedImage(subW, plan.maxBuf()) : null;
        recordBuffer(observer, reusableBuf);
        double scaleX = (double) target.width() / subW;
        double scaleY = (double) target.height() / subH;

        for (int dstY0 = 0; dstY0 < target.height(); dstY0 += dstBandH) {
            int dstY1 = Math.min(target.height(), dstY0 + dstBandH);
            int subY0 = Math.max(0, (int) Math.floor(dstY0 * (double) subH / target.height()) - pad);
            int subY1 = Math.min(subH, (int) Math.ceil(dstY1 * (double) subH / target.height()) + pad);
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
            BandPlan plan,
            BufferObserver observer)
            throws IOException {
        int dstBandW = plan.dstBand();
        int pad = plan.pad();
        BufferedImage reusableBuf = stripType != null ? stripType.createBufferedImage(plan.maxBuf(), subH) : null;
        recordBuffer(observer, reusableBuf);
        double scaleX = (double) target.width() / subW;
        double scaleY = (double) target.height() / subH;

        for (int dstX0 = 0; dstX0 < target.width(); dstX0 += dstBandW) {
            int dstX1 = Math.min(target.width(), dstX0 + dstBandW);
            int subX0 = Math.max(0, (int) Math.floor(dstX0 * (double) subW / target.width()) - pad);
            int subX1 = Math.min(subW, (int) Math.ceil(dstX1 * (double) subW / target.width()) + pad);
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

    /**
     * Validates PNG chunk structure, every chunk CRC through IEND, and complete zlib decompression (including Adler-32
     * trailer and exact expected scanline byte count) using fixed scratch buffers because OpenJDK's PNGImageReader
     * stops reading as soon as the final pixel row is produced.
     */
    private static void verifyPngIntegrity(ImageInputStream input) throws IOException {
        long startPos = input.getStreamPosition();
        byte[] sig = new byte[PNG_SIGNATURE.length];
        readFully(input, sig, sig.length);
        if (!Arrays.equals(sig, PNG_SIGNATURE)) {
            throw new IOException("Invalid PNG signature");
        }

        boolean seenIhdr = false;
        boolean seenIdat = false;
        boolean idatClosed = false;
        boolean seenIend = false;
        long expectedUncompressed = -1L;
        long totalUncompressed = 0L;

        CRC32 crc = new CRC32();
        Inflater inflater = new Inflater();
        byte[] header = new byte[8];
        byte[] crcBytes = new byte[4];
        byte[] ioBuf = new byte[PNG_VERIFY_BUF_SIZE];
        byte[] inflateBuf = new byte[PNG_VERIFY_BUF_SIZE];

        try {
            while (!seenIend) {
                readFully(input, header, 8);
                int chunkLen = be32(header, 0);
                if (chunkLen < 0) {
                    throw new IOException("Invalid PNG chunk length");
                }
                for (int i = 4; i < 8; i++) {
                    int b = header[i] & 0xFF;
                    if (!((b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z'))) {
                        throw new IOException("Invalid PNG chunk type");
                    }
                }
                boolean isIhdr = matchesFourCc(header, 4, 'I', 'H', 'D', 'R');
                boolean isIdat = matchesFourCc(header, 4, 'I', 'D', 'A', 'T');
                boolean isIend = matchesFourCc(header, 4, 'I', 'E', 'N', 'D');

                if (!seenIhdr) {
                    if (!isIhdr || chunkLen != 13) {
                        throw new IOException("PNG missing valid IHDR");
                    }
                } else if (isIhdr) {
                    throw new IOException("Duplicate PNG IHDR");
                }
                if (isIdat) {
                    if (idatClosed) {
                        throw new IOException("Non-consecutive PNG IDAT chunks");
                    }
                    seenIdat = true;
                } else if (seenIdat) {
                    idatClosed = true;
                }
                if (isIend) {
                    if (chunkLen != 0) {
                        throw new IOException("Invalid PNG IEND length");
                    }
                    if (!seenIdat) {
                        throw new IOException("PNG missing IDAT before IEND");
                    }
                }

                crc.reset();
                crc.update(header, 4, 4);

                if (isIhdr) {
                    byte[] ihdr = new byte[13];
                    readFully(input, ihdr, 13);
                    crc.update(ihdr);
                    int w = be32(ihdr, 0);
                    int h = be32(ihdr, 4);
                    int bitDepth = ihdr[8] & 0xFF;
                    int colorType = ihdr[9] & 0xFF;
                    int compression = ihdr[10] & 0xFF;
                    int filter = ihdr[11] & 0xFF;
                    int interlace = ihdr[12] & 0xFF;
                    if (w <= 0 || h <= 0 || compression != 0 || filter != 0 || (interlace != 0 && interlace != 1)) {
                        throw new IOException("Invalid PNG IHDR parameters");
                    }
                    expectedUncompressed = expectedPngUncompressedBytes(w, h, colorType, bitDepth, interlace);
                    seenIhdr = true;
                } else if (chunkLen > 0) {
                    int remaining = chunkLen;
                    while (remaining > 0) {
                        int toRead = Math.min(remaining, ioBuf.length);
                        readFully(input, ioBuf, toRead);
                        crc.update(ioBuf, 0, toRead);
                        if (isIdat && !inflater.finished()) {
                            inflater.setInput(ioBuf, 0, toRead);
                            while (!inflater.finished() && !inflater.needsInput()) {
                                int n = inflater.inflate(inflateBuf);
                                totalUncompressed = Math.addExact(totalUncompressed, n);
                                if (totalUncompressed > expectedUncompressed) {
                                    throw new IOException("PNG IDAT exceeds expected image size");
                                }
                                if (n == 0) {
                                    if (inflater.needsDictionary()) {
                                        throw new IOException("PNG zlib stream requires preset dictionary");
                                    }
                                    if (inflater.finished() || inflater.needsInput()) {
                                        break;
                                    }
                                    throw new IOException("Corrupt PNG zlib stream");
                                }
                            }
                        }
                        remaining -= toRead;
                    }
                }

                readFully(input, crcBytes, 4);
                if (be32(crcBytes, 0) != (int) crc.getValue()) {
                    throw new IOException("Corrupt PNG chunk CRC");
                }
                if (isIend) {
                    seenIend = true;
                }
            }

            if (!inflater.finished()) {
                throw new IOException("Truncated PNG zlib stream");
            }
            if (totalUncompressed != expectedUncompressed) {
                throw new IOException("Incomplete PNG image data");
            }
        } catch (DataFormatException | ArithmeticException e) {
            throw new IOException("Corrupt PNG stream", e);
        } finally {
            inflater.end();
        }
        input.seek(startPos);
    }

    private static long expectedPngUncompressedBytes(int width, int height, int colorType, int bitDepth, int interlace)
            throws IOException {
        int channels = switch (colorType) {
            case 0 -> {
                if (bitDepth != 1 && bitDepth != 2 && bitDepth != 4 && bitDepth != 8 && bitDepth != 16) {
                    throw new IOException("Invalid PNG grayscale bit depth");
                }
                yield 1;
            }
            case 2 -> {
                if (bitDepth != 8 && bitDepth != 16) {
                    throw new IOException("Invalid PNG RGB bit depth");
                }
                yield 3;
            }
            case 3 -> {
                if (bitDepth != 1 && bitDepth != 2 && bitDepth != 4 && bitDepth != 8) {
                    throw new IOException("Invalid PNG palette bit depth");
                }
                yield 1;
            }
            case 4 -> {
                if (bitDepth != 8 && bitDepth != 16) {
                    throw new IOException("Invalid PNG gray-alpha bit depth");
                }
                yield 2;
            }
            case 6 -> {
                if (bitDepth != 8 && bitDepth != 16) {
                    throw new IOException("Invalid PNG RGBA bit depth");
                }
                yield 4;
            }
            default -> throw new IOException("Invalid PNG color type: " + colorType);
        };
        long bitsPerPixel = (long) channels * bitDepth;
        if (interlace == 0) {
            long rowBytes = (Math.multiplyExact((long) width, bitsPerPixel) + 7L) / 8L;
            return Math.multiplyExact((long) height, Math.addExact(1L, rowBytes));
        }
        long total = 0L;
        for (int[] pass : ADAM7_PASSES) {
            if (width <= pass[0] || height <= pass[2]) {
                continue;
            }
            long pw = ((long) (width - pass[0]) + pass[1] - 1L) / pass[1];
            long ph = ((long) (height - pass[2]) + pass[3] - 1L) / pass[3];
            long rowBytes = (Math.multiplyExact(pw, bitsPerPixel) + 7L) / 8L;
            total = Math.addExact(total, Math.multiplyExact(ph, Math.addExact(1L, rowBytes)));
        }
        return total;
    }

    private static void readFully(ImageInputStream input, byte[] dst, int len) throws IOException {
        int offset = 0;
        while (offset < len) {
            int n = input.read(dst, offset, len - offset);
            if (n < 0) {
                throw new IOException("Unexpected end of PNG stream");
            }
            offset += n;
        }
    }

    private static int be32(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24)
                | ((b[o + 1] & 0xFF) << 16)
                | ((b[o + 2] & 0xFF) << 8)
                | (b[o + 3] & 0xFF);
    }

    private static boolean matchesFourCc(byte[] b, int o, char c0, char c1, char c2, char c3) {
        return b[o] == (byte) c0 && b[o + 1] == (byte) c1 && b[o + 2] == (byte) c2 && b[o + 3] == (byte) c3;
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
