package vn.unicom.thi360.identity.application;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Iterator;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.identity.application.AvatarRejectedException.Reason;

@Component
public class AvatarImageProcessor {

    public static final long MAX_BYTES = 20_971_520L;
    public static final long MAX_PIXELS = 50_000_000L;
    public static final int SOURCE_MAX_SHORT_EDGE = 1024;
    public static final int SOURCE_MAX_LONG_EDGE = 4096;
    public static final int OUTPUT_SIDE_PX = 256;
    public static final String OUTPUT_CONTENT_TYPE = "image/png";

    private static final byte[] PNG_MAGIC = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    public record SourceImage(byte[] png, int width, int height) {
    }

    public record Dimensions(int width, int height) {
    }

    public SourceImage prepareSource(byte[] content) {
        if (content == null || content.length == 0) {
            throw rejected(Reason.INVALID_IMAGE, "empty file");
        }
        if (content.length > MAX_BYTES) {
            throw rejected(Reason.TOO_LARGE, "file exceeds " + MAX_BYTES + " bytes");
        }
        String contentType = detectContentType(content)
                .orElseThrow(() -> rejected(Reason.INVALID_IMAGE, "unrecognised image signature"));
        Dimensions dimensions = probe(content, contentType)
                .orElseThrow(() -> rejected(Reason.INVALID_IMAGE, "image header cannot be read"));
        if (dimensions.width() <= 0 || dimensions.height() <= 0) {
            throw rejected(Reason.INVALID_IMAGE, "image has no pixels");
        }
        long pixels = (long) dimensions.width() * (long) dimensions.height();
        if (pixels > MAX_PIXELS) {
            throw rejected(Reason.DIMENSIONS_EXCEEDED, "image pixels exceed " + MAX_PIXELS);
        }
        if ("image/webp".equals(contentType) && isAnimatedWebp(content)) {
            throw rejected(Reason.INVALID_IMAGE, "animated webp is not supported");
        }

        int orientation = exifOrientation(content, contentType);
        boolean swapsAxes = orientation >= 5 && orientation <= 8;
        int orientedW = swapsAxes ? dimensions.height() : dimensions.width();
        int orientedH = swapsAxes ? dimensions.width() : dimensions.height();
        Dimensions target = targetSourceDimensions(orientedW, orientedH);

        try {
            BufferedImage decoded = decodeSubsampled(content, contentType, dimensions.width(), dimensions.height());
            BufferedImage upright = applyExifOrientation(decoded, orientation);
            BufferedImage scaled = resizeToArgb(upright, target.width(), target.height());
            return new SourceImage(encodePng(scaled), target.width(), target.height());
        } catch (IOException | RuntimeException ex) {
            AvatarRejectedException rejected = rejected(Reason.INVALID_IMAGE, "image cannot be decoded");
            rejected.initCause(ex);
            throw rejected;
        }
    }

    public byte[] render(SourceImage source, BigDecimal focusX, BigDecimal focusY) {
        return render(source.png(), focusX, focusY);
    }

    public byte[] render(byte[] sourcePng, BigDecimal focusX, BigDecimal focusY) {
        if (sourcePng == null || sourcePng.length == 0) {
            throw rejected(Reason.INVALID_IMAGE, "source image is empty");
        }
        double fx = focusX == null ? 0.5 : focusX.doubleValue();
        double fy = focusY == null ? 0.5 : focusY.doubleValue();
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
        return render(prepareSource(content), null, null);
    }

    static Dimensions targetSourceDimensions(int width, int height) {
        int longEdge = Math.max(width, height);
        int shortEdge = Math.min(width, height);
        double scale = 1.0;
        if (longEdge > SOURCE_MAX_LONG_EDGE) {
            scale = Math.min(scale, (double) SOURCE_MAX_LONG_EDGE / longEdge);
        }
        if (shortEdge > SOURCE_MAX_SHORT_EDGE) {
            scale = Math.min(scale, (double) SOURCE_MAX_SHORT_EDGE / shortEdge);
        }
        if (scale >= 1.0) {
            return new Dimensions(width, height);
        }
        return new Dimensions(
                Math.max(1, (int) Math.round(width * scale)),
                Math.max(1, (int) Math.round(height * scale)));
    }

    private static int computeSubsampling(int width, int height) {
        int longEdge = Math.max(width, height);
        int shortEdge = Math.min(width, height);
        double scale = 1.0;
        if (longEdge > SOURCE_MAX_LONG_EDGE) {
            scale = Math.min(scale, (double) SOURCE_MAX_LONG_EDGE / longEdge);
        }
        if (shortEdge > SOURCE_MAX_SHORT_EDGE) {
            scale = Math.min(scale, (double) SOURCE_MAX_SHORT_EDGE / shortEdge);
        }
        if (scale >= 1.0) {
            return 1;
        }
        return Math.max(1, (int) Math.floor(1.0 / scale));
    }

    private static BufferedImage decodeSubsampled(byte[] content, String contentType, int rawW, int rawH)
            throws IOException {
        try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IOException("No ImageReader available for " + contentType);
            }
            ImageReader reader = readers.next();
            String[] warning = {null};
            try {
                reader.setInput(input, true, true);
                if ("image/jpeg".equals(contentType)) {
                    reader.addIIOReadWarningListener((source, message) -> {
                        if (warning[0] == null) {
                            warning[0] = message;
                        }
                    });
                }
                ImageReadParam param = reader.getDefaultReadParam();
                if (!"image/webp".equals(contentType)) {
                    int step = computeSubsampling(rawW, rawH);
                    int xStep = Math.min(step, rawW);
                    int yStep = Math.min(step, rawH);
                    if (xStep > 1 || yStep > 1) {
                        param.setSourceSubsampling(xStep, yStep, 0, 0);
                    }
                }
                BufferedImage img = reader.read(0, param);
                if (img == null) {
                    throw new IOException("ImageReader returned null");
                }
                if (warning[0] != null) {
                    throw new IOException("Corrupt JPEG stream: " + warning[0]);
                }
                return img;
            } finally {
                reader.dispose();
            }
        }
    }

    private Optional<Dimensions> probe(byte[] content, String contentType) {
        if ("image/webp".equals(contentType)) {
            return readWebpDimensions(content);
        }
        try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return Optional.empty();
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                return Optional.of(new Dimensions(reader.getWidth(0), reader.getHeight(0)));
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException ex) {
            return Optional.empty();
        }
    }

    private static Optional<String> detectContentType(byte[] head) {
        if (startsWith(head, PNG_MAGIC)) {
            return Optional.of("image/png");
        }
        if (head.length >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) {
            return Optional.of("image/jpeg");
        }
        if (head.length >= 12
                && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') {
            return Optional.of("image/webp");
        }
        return Optional.empty();
    }

    private static boolean startsWith(byte[] content, byte[] prefix) {
        if (content.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (content[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAnimatedWebp(byte[] content) {
        if (content.length < 20) {
            return false;
        }
        int pos = 12;
        while (pos + 8 <= content.length) {
            int chunkLen = readLe32(content, pos + 4);
            if (chunkLen < 0) {
                return false;
            }
            if (matchesFourCc(content, pos, 'V', 'P', '8', 'X') && pos + 9 <= content.length) {
                if ((content[pos + 8] & 0x02) != 0) {
                    return true;
                }
            }
            if (matchesFourCc(content, pos, 'A', 'N', 'I', 'M')) {
                return true;
            }
            long next = (long) pos + 8L + chunkLen + (chunkLen & 1);
            if (next <= pos || next > content.length) {
                break;
            }
            pos = (int) next;
        }
        return false;
    }

    private static Optional<Dimensions> readWebpDimensions(byte[] content) {
        if (content.length < 30) {
            return Optional.empty();
        }
        if (matchesFourCc(content, 12, 'V', 'P', '8', 'X')) {
            int w = readLe24(content, 24) + 1;
            int h = readLe24(content, 27) + 1;
            return (w > 0 && h > 0) ? Optional.of(new Dimensions(w, h)) : Optional.empty();
        }
        if (matchesFourCc(content, 12, 'V', 'P', '8', 'L')) {
            if ((content[20] & 0xFF) != 0x2F) {
                return Optional.empty();
            }
            int bits = readLe32(content, 21);
            int w = (bits & 0x3FFF) + 1;
            int h = ((bits >>> 14) & 0x3FFF) + 1;
            return (w > 0 && h > 0) ? Optional.of(new Dimensions(w, h)) : Optional.empty();
        }
        if (matchesFourCc(content, 12, 'V', 'P', '8', ' ')) {
            if ((content[23] & 0xFF) != 0x9D || (content[24] & 0xFF) != 0x01 || (content[25] & 0xFF) != 0x2A) {
                return Optional.empty();
            }
            int w = ((content[26] & 0xFF) | ((content[27] & 0xFF) << 8)) & 0x3FFF;
            int h = ((content[28] & 0xFF) | ((content[29] & 0xFF) << 8)) & 0x3FFF;
            return (w > 0 && h > 0) ? Optional.of(new Dimensions(w, h)) : Optional.empty();
        }
        return Optional.empty();
    }

    private static int exifOrientation(byte[] content, String contentType) {
        return switch (contentType) {
            case "image/jpeg" -> jpegExifOrientation(content);
            case "image/png" -> pngExifOrientation(content);
            case "image/webp" -> webpExifOrientation(content);
            default -> 1;
        };
    }

    private static int jpegExifOrientation(byte[] content) {
        if (content.length < 4 || (content[0] & 0xFF) != 0xFF || (content[1] & 0xFF) != 0xD8) {
            return 1;
        }
        int pos = 2;
        while (pos + 4 <= content.length) {
            while (pos < content.length && (content[pos] & 0xFF) == 0xFF) {
                pos++;
            }
            if (pos >= content.length) {
                break;
            }
            int marker = content[pos++] & 0xFF;
            if (marker == 0xDA || marker == 0xD9) {
                break;
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                continue;
            }
            if (pos + 2 > content.length) {
                break;
            }
            int segLen = readBe16(content, pos);
            if (segLen < 2 || pos + segLen > content.length) {
                break;
            }
            if (marker == 0xE1 && segLen >= 8
                    && content[pos + 2] == 'E' && content[pos + 3] == 'x'
                    && content[pos + 4] == 'i' && content[pos + 5] == 'f'
                    && content[pos + 6] == 0 && content[pos + 7] == 0) {
                int orientation = parseTiffOrientation(content, pos + 8, pos + segLen);
                if (orientation >= 1 && orientation <= 8) {
                    return orientation;
                }
            }
            pos += segLen;
        }
        return 1;
    }

    private static int pngExifOrientation(byte[] content) {
        int pos = 8;
        while (pos + 12 <= content.length) {
            int chunkLen = readBe32(content, pos);
            if (chunkLen < 0) {
                return 1;
            }
            long next = (long) pos + 12L + chunkLen;
            if (next <= pos || next > content.length) {
                break;
            }
            if (matchesFourCc(content, pos + 4, 'e', 'X', 'I', 'f')) {
                return parseTiffOrientation(content, pos + 8, pos + 8 + chunkLen);
            }
            pos = (int) next;
        }
        return 1;
    }

    private static int webpExifOrientation(byte[] content) {
        int pos = 12;
        while (pos + 8 <= content.length) {
            int chunkLen = readLe32(content, pos + 4);
            if (chunkLen < 0) {
                return 1;
            }
            long dataEnd = (long) pos + 8L + chunkLen;
            if (dataEnd > content.length) {
                break;
            }
            if (matchesFourCc(content, pos, 'E', 'X', 'I', 'F')) {
                int start = pos + 8;
                if (chunkLen >= 6 && content[start] == 'E' && content[start + 1] == 'x'
                        && content[start + 2] == 'i' && content[start + 3] == 'f'
                        && content[start + 4] == 0 && content[start + 5] == 0) {
                    start += 6;
                }
                return parseTiffOrientation(content, start, (int) dataEnd);
            }
            long next = dataEnd + (chunkLen & 1);
            if (next <= pos || next > content.length) {
                break;
            }
            pos = (int) next;
        }
        return 1;
    }

    private static int parseTiffOrientation(byte[] data, int tiffStart, int limit) {
        if (tiffStart + 8 > limit) {
            return 1;
        }
        boolean littleEndian;
        if (data[tiffStart] == 'I' && data[tiffStart + 1] == 'I') {
            littleEndian = true;
        } else if (data[tiffStart] == 'M' && data[tiffStart + 1] == 'M') {
            littleEndian = false;
        } else {
            return 1;
        }
        if (readU16(data, tiffStart + 2, littleEndian) != 42) {
            return 1;
        }
        int ifdOffset = read32(data, tiffStart + 4, littleEndian);
        if (ifdOffset < 8 || (long) tiffStart + ifdOffset + 2 > limit) {
            return 1;
        }
        int ifdPos = tiffStart + ifdOffset;
        int entryCount = readU16(data, ifdPos, littleEndian);
        int cursor = ifdPos + 2;
        for (int i = 0; i < entryCount && cursor + 12 <= limit; i++, cursor += 12) {
            if (readU16(data, cursor, littleEndian) == 0x0112) {
                int value = readU16(data, cursor + 8, littleEndian);
                return (value >= 1 && value <= 8) ? value : 1;
            }
        }
        return 1;
    }

    private static BufferedImage applyExifOrientation(BufferedImage src, int orientation) {
        if (orientation <= 1 || orientation > 8) {
            return src;
        }
        int w = src.getWidth();
        int h = src.getHeight();
        boolean swaps = orientation >= 5;
        int dstW = swaps ? h : w;
        int dstH = swaps ? w : h;
        AffineTransform tx = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
            default -> new AffineTransform();
        };
        BufferedImage out = new BufferedImage(dstW, dstH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setComposite(AlphaComposite.Src);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(src, tx, null);
        } finally {
            g.dispose();
        }
        return out;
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

    private static boolean matchesFourCc(byte[] b, int offset, char c0, char c1, char c2, char c3) {
        return offset + 4 <= b.length
                && b[offset] == (byte) c0 && b[offset + 1] == (byte) c1
                && b[offset + 2] == (byte) c2 && b[offset + 3] == (byte) c3;
    }

    private static int readBe16(byte[] b, int o) {
        return ((b[o] & 0xFF) << 8) | (b[o + 1] & 0xFF);
    }

    private static int readBe32(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    private static int readLe24(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16);
    }

    private static int readLe32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    private static int readU16(byte[] b, int o, boolean littleEndian) {
        return littleEndian
                ? (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8)
                : ((b[o] & 0xFF) << 8) | (b[o + 1] & 0xFF);
    }

    private static int read32(byte[] b, int o, boolean littleEndian) {
        return littleEndian ? readLe32(b, o) : readBe32(b, o);
    }

    private static AvatarRejectedException rejected(Reason reason, String detail) {
        return new AvatarRejectedException(reason, detail);
    }
}
