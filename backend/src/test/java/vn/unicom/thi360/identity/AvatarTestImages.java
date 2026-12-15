package vn.unicom.thi360.identity;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;

public final class AvatarTestImages {

    private static final String TINY_WEBP_BASE64 = "UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==";

    private AvatarTestImages() {
    }

    public static byte[] png(int width, int height) {
        return encode(new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY), "png");
    }

    public static byte[] jpeg(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                image.setRGB(x, y, (x * 255 / Math.max(1, width)) << 16 | (y * 255 / Math.max(1, height)) << 8);
            }
        }
        return encode(image, "jpg");
    }

    public static byte[] webp() {
        return Base64.getDecoder().decode(TINY_WEBP_BASE64);
    }

    public static byte[] animatedWebp() {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes("WEBP".getBytes(StandardCharsets.US_ASCII));
        body.writeBytes("VP8X".getBytes(StandardCharsets.US_ASCII));
        body.writeBytes(le32(10));
        body.write(0x02);
        body.writeBytes(new byte[3]);
        body.writeBytes(le24(63));
        body.writeBytes(le24(63));
        body.writeBytes("ANIM".getBytes(StandardCharsets.US_ASCII));
        body.writeBytes(le32(6));
        body.writeBytes(new byte[6]);

        byte[] payload = body.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("RIFF".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(le32(payload.length));
        out.writeBytes(payload);
        return out.toByteArray();
    }

    public static byte[] horizontalStripes3(
            int width, int height, int topRgb, int midRgb, int bottomRgb, String format) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        int third = height / 3;
        for (int y = 0; y < height; y++) {
            int color = y < third ? topRgb : (y < 2 * third ? midRgb : bottomRgb);
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, color);
            }
        }
        return encode(image, format);
    }

    public static byte[] verticalStripes3(
            int width, int height, int leftRgb, int midRgb, int rightRgb, String format) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        int third = width / 3;
        for (int x = 0; x < width; x++) {
            int color = x < third ? leftRgb : (x < 2 * third ? midRgb : rightRgb);
            for (int y = 0; y < height; y++) {
                image.setRGB(x, y, color);
            }
        }
        return encode(image, format);
    }

    /** 8:1 strip with distinct left (red), center (green), and right (blue) regions (SPEC-A AC-34). */
    public static byte[] strip8to1(int height) {
        int width = height * 8;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        int centerStart = (width - height) / 2;
        int centerEnd = centerStart + height;
        int rightStart = width - height;
        for (int x = 0; x < width; x++) {
            int color;
            if (x < height) {
                color = 0xE02020;
            } else if (x >= centerStart && x < centerEnd) {
                color = 0x20C020;
            } else if (x >= rightStart) {
                color = 0x2040E0;
            } else {
                color = 0x808080;
            }
            for (int y = 0; y < height; y++) {
                image.setRGB(x, y, color);
            }
        }
        return encode(image, "png");
    }

    /** Builds a JPEG with EXIF orientation and dummy GPS marker bytes after SOI so orientation and stripping are testable. */
    public static byte[] jpegWithExifOrientation(
            int rawWidth, int rawHeight, int orientation, int leftHalfRgb, int rightHalfRgb) {
        BufferedImage image = new BufferedImage(rawWidth, rawHeight, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < rawWidth; x++) {
            int color = x < rawWidth / 2 ? leftHalfRgb : rightHalfRgb;
            for (int y = 0; y < rawHeight; y++) {
                image.setRGB(x, y, color);
            }
        }
        byte[] rawJpeg = encode(image, "jpg");
        byte[] app1 = buildExifApp1Segment(orientation);
        ByteArrayOutputStream out = new ByteArrayOutputStream(rawJpeg.length + app1.length);
        out.write(rawJpeg, 0, 2);
        out.writeBytes(app1);
        out.write(rawJpeg, 2, rawJpeg.length - 2);
        return out.toByteArray();
    }

    public static byte[] truncatedJpeg(int width, int height) {
        byte[] full = jpeg(width, height);
        return Arrays.copyOf(full, Math.max(24, full.length / 2));
    }

    public static byte[] pngHeaderOnly(int width, int height) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        byte[] ihdr = ByteBuffer.allocate(13)
                .putInt(width)
                .putInt(height)
                .put((byte) 8)
                .put((byte) 0)
                .put((byte) 0)
                .put((byte) 0)
                .put((byte) 0)
                .array();
        writeChunk(out, "IHDR", ihdr);
        return out.toByteArray();
    }

    public static byte[] padded(byte[] image, int totalBytes) {
        if (image.length > totalBytes) {
            throw new IllegalArgumentException("image is larger than " + totalBytes);
        }
        return Arrays.copyOf(image, totalBytes);
    }

    public static byte[] text() {
        return "đây không phải ảnh, chỉ là văn bản đặt tên avatar.jpg".getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] buildExifApp1Segment(int orientation) {
        ByteBuffer tiff = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN);
        tiff.put((byte) 'I').put((byte) 'I');
        tiff.putShort((short) 42);
        tiff.putInt(8);
        tiff.putShort((short) 2);
        tiff.putShort((short) 0x0112);
        tiff.putShort((short) 3);
        tiff.putInt(1);
        tiff.putShort((short) orientation);
        tiff.putShort((short) 0);
        tiff.putShort((short) 0x8825);
        tiff.putShort((short) 4);
        tiff.putInt(1);
        tiff.putInt(38);
        tiff.putInt(0);
        byte[] gpsTag = "GPS_TEST".getBytes(StandardCharsets.US_ASCII);

        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        payload.writeBytes(new byte[] {'E', 'x', 'i', 'f', 0, 0});
        payload.writeBytes(tiff.array());
        payload.writeBytes(gpsTag);
        byte[] app1Data = payload.toByteArray();

        ByteArrayOutputStream seg = new ByteArrayOutputStream();
        seg.write(0xFF);
        seg.write(0xE1);
        int segLen = app1Data.length + 2;
        seg.write((segLen >> 8) & 0xFF);
        seg.write(segLen & 0xFF);
        seg.writeBytes(app1Data);
        return seg.toByteArray();
    }

    private static byte[] le24(int v) {
        return new byte[] {(byte) (v & 0xFF), (byte) ((v >> 8) & 0xFF), (byte) ((v >> 16) & 0xFF)};
    }

    private static byte[] le32(int v) {
        return new byte[] {
            (byte) (v & 0xFF), (byte) ((v >> 8) & 0xFF), (byte) ((v >> 16) & 0xFF), (byte) ((v >> 24) & 0xFF)
        };
    }

    private static byte[] encode(BufferedImage image, String format) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(image, format, out)) {
                throw new IllegalStateException("No writer for " + format);
            }
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static void writeChunk(ByteArrayOutputStream out, String type, byte[] data) {
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        out.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        out.writeBytes(typeBytes);
        out.writeBytes(data);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }
}
