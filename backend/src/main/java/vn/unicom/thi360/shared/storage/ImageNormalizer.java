package vn.unicom.thi360.shared.storage;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Optional;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/**
 * Normalizes decoded images: reads EXIF orientation and header transparency flags without decoding pixels, applies
 * EXIF rotation/flip, scales to target bounds (at least 1 px per edge, never upscaling), strips metadata, and encodes
 * to PNG (when transparency is present or forced) or JPEG 0.85 (SPEC-A §7, AC-30, AC-31).
 */
public final class ImageNormalizer {

    public record Dimensions(int width, int height) { }

    public record NormalizedImage(byte[] bytes, String contentType, int width, int height) { }

    private ImageNormalizer() { }

    public static NormalizedImage normalizeCover(byte[] content, String contentType, int rawWidth, int rawHeight)
            throws IOException {
        return normalizeForBounds(content, contentType, rawWidth, rawHeight, 0, ImageLimits.COVER_MAX_LONG_EDGE, false);
    }

    public static NormalizedImage normalizeForBounds(
            byte[] content,
            String contentType,
            int rawWidth,
            int rawHeight,
            int maxShortEdge,
            int maxLongEdge,
            boolean forcePng)
            throws IOException {
        int orientation = exifOrientation(content, contentType);
        boolean outputPng = forcePng || hasTransparency(content, contentType);

        boolean swapsAxes = orientation >= 5 && orientation <= 8;
        int origOrientedW = swapsAxes ? rawHeight : rawWidth;
        int origOrientedH = swapsAxes ? rawWidth : rawHeight;

        Dimensions target = targetDimensions(origOrientedW, origOrientedH, maxShortEdge, maxLongEdge);
        SubsampledImageDecoder.DecodedImage decoded =
                SubsampledImageDecoder.decodeForBounds(content, contentType, maxShortEdge, maxLongEdge);

        BufferedImage oriented = applyExifOrientation(decoded.image(), orientation, outputPng);
        BufferedImage prepared = resizeAndConvert(oriented, target.width(), target.height(), outputPng);

        byte[] encoded = outputPng ? encodePng(prepared) : encodeJpeg(prepared, ImageLimits.JPEG_QUALITY);
        String mime = outputPng ? "image/png" : "image/jpeg";
        return new NormalizedImage(encoded, mime, target.width(), target.height());
    }

    public static Dimensions targetDimensions(int width, int height, int maxShortEdge, int maxLongEdge) {
        int longEdge = Math.max(width, height);
        int shortEdge = Math.min(width, height);
        double scale = 1.0;
        if (maxLongEdge > 0 && longEdge > maxLongEdge) {
            scale = Math.min(scale, (double) maxLongEdge / longEdge);
        }
        if (maxShortEdge > 0 && shortEdge > maxShortEdge) {
            scale = Math.min(scale, (double) maxShortEdge / shortEdge);
        }
        if (scale >= 1.0) {
            return new Dimensions(width, height);
        }
        int targetW = Math.max(1, (int) Math.round(width * scale));
        int targetH = Math.max(1, (int) Math.round(height * scale));
        return new Dimensions(targetW, targetH);
    }

    /** Detects transparency strictly from the container header (PNG color type / tRNS, WEBP alpha flag/chunk). */
    public static boolean hasTransparency(byte[] content, String contentType) {
        if (content == null || contentType == null) {
            return false;
        }
        return switch (contentType) {
            case "image/png" -> pngHasTransparency(content);
            case "image/webp" -> webpHasTransparency(content);
            default -> false;
        };
    }

    /** Returns true when a WEBP (VP8X ANIM flag or ANIM chunk) or PNG (acTL chunk before first IDAT) is animated. */
    public static boolean isAnimated(byte[] content, String contentType) {
        if (content == null || contentType == null) {
            return false;
        }
        return switch (contentType) {
            case "image/webp" -> isAnimatedWebp(content);
            case "image/png" -> hasPngChunkBeforeIdat(content, 'a', 'c', 'T', 'L');
            default -> false;
        };
    }

    private static boolean isAnimatedWebp(byte[] content) {
        if (content == null || content.length < 20) {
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

    /** Parses WEBP canvas dimensions from the RIFF header without decoding pixels. */
    public static Optional<Dimensions> readWebpDimensions(byte[] content) {
        if (content == null || content.length < 30) {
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

    /** Extracts EXIF orientation (1..8) from JPEG APP1, PNG eXIf, or WEBP EXIF chunk; defaults to 1. */
    public static int exifOrientation(byte[] content, String contentType) {
        if (content == null || contentType == null) {
            return 1;
        }
        return switch (contentType) {
            case "image/jpeg" -> jpegExifOrientation(content);
            case "image/png" -> pngExifOrientation(content);
            case "image/webp" -> webpExifOrientation(content);
            default -> 1;
        };
    }

    private static boolean pngHasTransparency(byte[] content) {
        if (content.length < 26 || !isPngSignature(content) || !matchesFourCc(content, 12, 'I', 'H', 'D', 'R')) {
            return false;
        }
        int colorType = content[25] & 0xFF;
        if (colorType == 4 || colorType == 6) {
            return true;
        }
        return hasPngChunkBeforeIdat(content, 't', 'R', 'N', 'S');
    }

    private static boolean hasPngChunkBeforeIdat(byte[] content, char c0, char c1, char c2, char c3) {
        if (content.length < 33
                || !isPngSignature(content)
                || readBe32(content, 8) != 13
                || !matchesFourCc(content, 12, 'I', 'H', 'D', 'R')) {
            return false;
        }
        int pos = 33;
        while (pos + 12 <= content.length) {
            int chunkLen = readBe32(content, pos);
            if (chunkLen < 0 || !isValidPngChunkType(content, pos + 4)) {
                return false;
            }
            long next = (long) pos + 12L + chunkLen;
            if (next <= pos || next > content.length) {
                return false;
            }
            if (matchesFourCc(content, pos + 4, c0, c1, c2, c3)) {
                return true;
            }
            if (matchesFourCc(content, pos + 4, 'I', 'D', 'A', 'T')
                    || matchesFourCc(content, pos + 4, 'I', 'E', 'N', 'D')) {
                return false;
            }
            pos = (int) next;
        }
        return false;
    }

    private static boolean isPngSignature(byte[] content) {
        return content.length >= 8
                && (content[0] & 0xFF) == 0x89
                && content[1] == 'P'
                && content[2] == 'N'
                && content[3] == 'G'
                && content[4] == 0x0D
                && content[5] == 0x0A
                && content[6] == 0x1A
                && content[7] == 0x0A;
    }

    private static boolean isValidPngChunkType(byte[] b, int o) {
        for (int i = 0; i < 4; i++) {
            int c = b[o + i] & 0xFF;
            if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z'))) {
                return false;
            }
        }
        return true;
    }

    private static boolean webpHasTransparency(byte[] content) {
        if (content.length < 25) {
            return false;
        }
        if (matchesFourCc(content, 12, 'V', 'P', '8', 'L')) {
            return (content[20] & 0xFF) == 0x2F && ((readLe32(content, 21) >>> 28) & 1) != 0;
        }
        int pos = 12;
        while (pos + 8 <= content.length) {
            int chunkLen = readLe32(content, pos + 4);
            if (chunkLen < 0) {
                return false;
            }
            if (matchesFourCc(content, pos, 'V', 'P', '8', 'X') && pos + 9 <= content.length) {
                if ((content[pos + 8] & 0x10) != 0) {
                    return true;
                }
            }
            if (matchesFourCc(content, pos, 'A', 'L', 'P', 'H')) {
                return true;
            }
            if (matchesFourCc(content, pos, 'V', 'P', '8', 'L') && pos + 13 <= content.length
                    && (content[pos + 8] & 0xFF) == 0x2F && ((readLe32(content, pos + 9) >>> 28) & 1) != 0) {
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
            int tag = readU16(data, cursor, littleEndian);
            if (tag == 0x0112) {
                int value = readU16(data, cursor + 8, littleEndian);
                return (value >= 1 && value <= 8) ? value : 1;
            }
        }
        return 1;
    }

    private static BufferedImage applyExifOrientation(BufferedImage src, int orientation, boolean preserveAlpha) {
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
        BufferedImage out = new BufferedImage(
                dstW, dstH, preserveAlpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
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

    private static BufferedImage resizeAndConvert(BufferedImage src, int targetW, int targetH, boolean preserveAlpha) {
        int desiredType = preserveAlpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        boolean typeMatches = preserveAlpha
                ? src.getType() == BufferedImage.TYPE_INT_ARGB
                : (src.getType() == BufferedImage.TYPE_INT_RGB || src.getType() == BufferedImage.TYPE_3BYTE_BGR);
        if (src.getWidth() == targetW && src.getHeight() == targetH && typeMatches) {
            return src;
        }
        BufferedImage out = new BufferedImage(targetW, targetH, desiredType);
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

    private static byte[] encodeJpeg(BufferedImage image, float quality) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            throw new IOException("No JPEG ImageWriter available");
        }
        ImageWriter writer = writers.next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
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
}
