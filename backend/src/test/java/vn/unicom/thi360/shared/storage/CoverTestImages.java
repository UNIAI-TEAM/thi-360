package vn.unicom.thi360.shared.storage;

import com.luciad.imageio.webp.WebPImageWriterSpi;
import com.luciad.imageio.webp.WebPWriteParam;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/**
 * Synthesizes test images on the fly in memory so no multi-megabyte binary fixtures need to be committed.
 */
public final class CoverTestImages {

    private CoverTestImages() { }

    public static byte[] rgbPng(int width, int height) throws IOException {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(new Color(40, 120, 200));
            g.fillRect(0, 0, width, height);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(img, "png", out)) {
            throw new IOException("PNG writer unavailable");
        }
        return out.toByteArray();
    }

    public static byte[] rgbJpeg(int width, int height) throws IOException {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(new Color(40, 120, 200));
            g.fillRect(0, 0, width, height);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(img, "jpeg", out)) {
            throw new IOException("JPEG writer unavailable");
        }
        return out.toByteArray();
    }

    /** Encodes a static opaque WEBP (VP8 lossy or VP8L lossless) via {@code com.github.usefulness:webp-imageio}. */
    public static byte[] rgbWebp(int width, int height, boolean lossless) throws IOException {
        return rgbWebp(width, height, lossless, new Color(40, 120, 200));
    }

    private static byte[] rgbWebp(int width, int height, boolean lossless, Color baseColor) throws IOException {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(baseColor);
            g.fillRect(0, 0, width, height);
            for (int x = 0; x < width; x += 256) {
                g.setColor(new Color((x * 7) & 0xFF, (x * 13) & 0xFF, (x * 29) & 0xFF));
                g.fillRect(x, 0, Math.min(64, width - x), height);
            }
        } finally {
            g.dispose();
        }
        ImageWriter writer = new WebPImageWriterSpi().createWriterInstance(null);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(ios);
            WebPWriteParam param = new WebPWriteParam(Locale.ROOT);
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionType(param.getCompressionTypes()[
                    lossless ? WebPWriteParam.LOSSLESS_COMPRESSION : WebPWriteParam.LOSSY_COMPRESSION]);
            if (!lossless) {
                param.setCompressionQuality(0.75f);
            }
            writer.write(null, new IIOImage(img, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    /**
     * Streams a valid RGB PNG of arbitrary dimensions one scanline at a time so 48 MP / >50 MP images cost minimal RAM.
     */
    public static byte[] streamedRgbPng(int width, int height) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});

        ByteBuffer ihdr = ByteBuffer.allocate(13);
        ihdr.putInt(width);
        ihdr.putInt(height);
        ihdr.put((byte) 8); // bit depth
        ihdr.put((byte) 2); // color type: RGB
        ihdr.put((byte) 0); // compression
        ihdr.put((byte) 0); // filter
        ihdr.put((byte) 0); // interlace
        writePngChunk(out, "IHDR", ihdr.array());

        ByteArrayOutputStream idat = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try (DeflaterOutputStream dos = new DeflaterOutputStream(idat, deflater)) {
            byte[] row = new byte[1 + width * 3];
            row[0] = 0; // filter None
            for (int x = 0; x < width; x++) {
                row[1 + x * 3] = 40;
                row[2 + x * 3] = 120;
                row[3 + x * 3] = (byte) 200;
            }
            for (int y = 0; y < height; y++) {
                dos.write(row);
            }
        } finally {
            deflater.end();
        }
        writePngChunk(out, "IDAT", idat.toByteArray());
        writePngChunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    public static byte[] animatedPng(int width, int height) throws IOException {
        return animatedPng(width, height, null);
    }

    public static byte[] animatedPng(int width, int height, byte[] preActlTextData) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});

        ByteBuffer ihdr = ByteBuffer.allocate(13);
        ihdr.putInt(width).putInt(height).put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
        writePngChunk(out, "IHDR", ihdr.array());
        if (preActlTextData != null) {
            writePngChunk(out, "tEXt", preActlTextData);
        }

        writePngChunk(out, "acTL", ByteBuffer.allocate(8).putInt(2).putInt(0).array());
        writePngChunk(out, "fcTL", apngFctlPayload(0, width, height));
        writePngChunk(out, "IDAT", deflateUniformRgbRows(width, height, (byte) 40, (byte) 120, (byte) 200));
        writePngChunk(out, "fcTL", apngFctlPayload(1, width, height));

        byte[] frame2Zlib = deflateUniformRgbRows(width, height, (byte) 240, (byte) 240, (byte) 240);
        ByteArrayOutputStream fdat = new ByteArrayOutputStream(4 + frame2Zlib.length);
        fdat.write(ByteBuffer.allocate(4).putInt(2).array());
        fdat.write(frame2Zlib);
        writePngChunk(out, "fdAT", fdat.toByteArray());
        writePngChunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    public static byte[] staticPngWithNonHeaderActl(
            int width,
            int height,
            boolean inPreIdatText,
            boolean inIdatData,
            boolean chunkAfterIdat,
            boolean chunkAfterIend)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});

        ByteBuffer ihdr = ByteBuffer.allocate(13);
        ihdr.putInt(width).putInt(height).put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
        writePngChunk(out, "IHDR", ihdr.array());
        if (inPreIdatText) {
            writePngChunk(out, "tEXt", "Comment\0acTL".getBytes(StandardCharsets.US_ASCII));
        }

        ByteArrayOutputStream idat = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(inIdatData ? Deflater.NO_COMPRESSION : Deflater.BEST_SPEED);
        try (DeflaterOutputStream dos = new DeflaterOutputStream(idat, deflater)) {
            byte[] row = new byte[1 + width * 3];
            row[0] = 0;
            for (int x = 0; x < width; x++) {
                row[1 + x * 3] = 40;
                row[2 + x * 3] = 120;
                row[3 + x * 3] = (byte) 200;
            }
            if (inIdatData && row.length >= 5) {
                row[1] = 'a';
                row[2] = 'c';
                row[3] = 'T';
                row[4] = 'L';
            }
            for (int y = 0; y < height; y++) {
                dos.write(row);
            }
        } finally {
            deflater.end();
        }
        writePngChunk(out, "IDAT", idat.toByteArray());
        if (chunkAfterIdat) {
            writePngChunk(out, "acTL", ByteBuffer.allocate(8).putInt(2).putInt(0).array());
        }
        writePngChunk(out, "IEND", new byte[0]);
        if (chunkAfterIend) {
            writePngChunk(out, "acTL", ByteBuffer.allocate(8).putInt(2).putInt(0).array());
        }
        return out.toByteArray();
    }

    private static byte[] apngFctlPayload(int sequenceNumber, int width, int height) {
        return ByteBuffer.allocate(26)
                .putInt(sequenceNumber)
                .putInt(width)
                .putInt(height)
                .putInt(0)
                .putInt(0)
                .putShort((short) 1)
                .putShort((short) 10)
                .put((byte) 0)
                .put((byte) 0)
                .array();
    }

    private static byte[] deflateUniformRgbRows(int width, int height, byte r, byte g, byte b) throws IOException {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try (DeflaterOutputStream dos = new DeflaterOutputStream(compressed, deflater)) {
            byte[] row = new byte[1 + width * 3];
            row[0] = 0;
            for (int x = 0; x < width; x++) {
                row[1 + x * 3] = r;
                row[2 + x * 3] = g;
                row[3 + x * 3] = b;
            }
            for (int y = 0; y < height; y++) {
                dos.write(row);
            }
        } finally {
            deflater.end();
        }
        return compressed.toByteArray();
    }

    /**
     * Streams a valid, completely decodable RGB PNG with exactly 50,000,001 pixels (14,041 x 3,561 = 3 * 19 * 739 *
     * 1187) and a complete zlib-compressed IDAT stream so tests violate ONLY the 50 MP cap (SPEC-A AC-33).
     */
    public static byte[] validOver50MpPng() throws IOException {
        return streamedRgbPng(14_041, 3_561);
    }

    /**
     * Builds a PNG with valid IHDR dimensions and no IDAT, solely for testing validation precedence (dimensions check
     * runs before full decode).
     */
    public static byte[] pngHeaderOnly(int width, int height) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        ByteBuffer ihdr = ByteBuffer.allocate(13);
        ihdr.putInt(width).putInt(height).put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
        writePngChunk(out, "IHDR", ihdr.array());
        writePngChunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    /**
     * Streams a valid RGBA PNG with a completely transparent {@code transparentBox x transparentBox} square at top-left
     * and opaque pixels elsewhere (SPEC-A AC-31).
     */
    public static byte[] streamedRgbaPngWithTransparentCorner(int width, int height, int transparentBox)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        ByteBuffer ihdr = ByteBuffer.allocate(13);
        ihdr.putInt(width).putInt(height).put((byte) 8).put((byte) 6).put((byte) 0).put((byte) 0).put((byte) 0);
        writePngChunk(out, "IHDR", ihdr.array());

        byte[] topRow = new byte[1 + width * 4];
        byte[] bottomRow = new byte[1 + width * 4];
        for (int x = 0; x < width; x++) {
            int o = 1 + x * 4;
            bottomRow[o] = 40;
            bottomRow[o + 1] = 120;
            bottomRow[o + 2] = (byte) 200;
            bottomRow[o + 3] = (byte) 255;
            if (x >= transparentBox) {
                topRow[o] = 40;
                topRow[o + 1] = 120;
                topRow[o + 2] = (byte) 200;
                topRow[o + 3] = (byte) 255;
            }
        }
        ByteArrayOutputStream idat = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try (DeflaterOutputStream dos = new DeflaterOutputStream(idat, deflater)) {
            for (int y = 0; y < height; y++) {
                dos.write(y < transparentBox ? topRow : bottomRow);
            }
        } finally {
            deflater.end();
        }
        writePngChunk(out, "IDAT", idat.toByteArray());
        writePngChunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    /**
     * Builds a palette PNG (colorType=3) with a {@code tRNS} chunk where index 0 is transparent ({@code alpha=0}) in
     * the top-left {@code transparentBox x transparentBox} square and index 1 is opaque elsewhere (SPEC-A AC-31).
     */
    public static byte[] paletteTrnsPngWithTransparentCorner(int width, int height, int transparentBox)
            throws IOException {
        byte[] reds = new byte[] {0, 40};
        byte[] greens = new byte[] {0, 120};
        byte[] blues = new byte[] {0, (byte) 200};
        IndexColorModel model = new IndexColorModel(8, 2, reds, greens, blues, 0);
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_INDEXED, model);
        byte[] opaqueRow = new byte[width];
        Arrays.fill(opaqueRow, (byte) 1);
        byte[] cornerRow = new byte[width];
        Arrays.fill(cornerRow, transparentBox, width, (byte) 1);
        for (int y = 0; y < height; y++) {
            img.getRaster().setDataElements(0, y, width, 1, y < transparentBox ? cornerRow : opaqueRow);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(img, "png", out)) {
            throw new IOException("PNG writer unavailable");
        }
        return out.toByteArray();
    }

    /**
     * Builds a valid RFC 9649 VP8L lossless WEBP with VP8X alpha flag and transparent top-left corner, using simple
     * prefix codes (no LZ77 backward references) so TwelveMonkeys {@code WebPImageReader} decodes it deterministically.
     */
    public static byte[] webpAlphaWithTransparentCorner(int width, int height, int transparentBox) {
        BitWriter bw = new BitWriter();
        bw.writeBits(0x2F, 8);
        bw.writeBits(width - 1, 14);
        bw.writeBits(height - 1, 14);
        bw.writeBits(1, 1); // alpha_is_used = true
        bw.writeBits(0, 3); // version = 0
        bw.writeBits(0, 1); // no transform
        bw.writeBits(0, 1); // no color cache
        bw.writeBits(0, 1); // no meta prefix codes

        // Green: 1 symbol (120) -> 0 bits per pixel
        bw.writeBits(1, 1);
        bw.writeBits(0, 1);
        bw.writeBits(1, 1);
        bw.writeBits(120, 8);
        // Red: 1 symbol (40) -> 0 bits per pixel
        bw.writeBits(1, 1);
        bw.writeBits(0, 1);
        bw.writeBits(1, 1);
        bw.writeBits(40, 8);
        // Blue: 1 symbol (200) -> 0 bits per pixel
        bw.writeBits(1, 1);
        bw.writeBits(0, 1);
        bw.writeBits(1, 1);
        bw.writeBits(200, 8);
        // Alpha: 2 symbols (0 and 255) -> 1 bit per pixel (0 = transparent, 1 = opaque)
        bw.writeBits(1, 1);
        bw.writeBits(1, 1);
        bw.writeBits(0, 1);
        bw.writeBits(0, 1);
        bw.writeBits(255, 8);
        // Distance: 1 symbol (0)
        bw.writeBits(1, 1);
        bw.writeBits(0, 1);
        bw.writeBits(0, 1);
        bw.writeBits(0, 1);

        for (int y = 0; y < height; y++) {
            boolean inTop = y < transparentBox;
            for (int x = 0; x < width; x++) {
                bw.writeBits(inTop && x < transparentBox ? 0 : 1, 1);
            }
        }
        byte[] vp8lPayload = bw.toByteArray();

        ByteArrayOutputStream chunks = new ByteArrayOutputStream();
        byte[] vp8xPayload = new byte[10];
        vp8xPayload[0] = 0x10; // alpha flag
        writeLe24(vp8xPayload, 4, width - 1);
        writeLe24(vp8xPayload, 7, height - 1);
        writeRiffChunk(chunks, "VP8X", vp8xPayload);
        writeRiffChunk(chunks, "VP8L", vp8lPayload);
        return wrapRiffWebp(chunks.toByteArray());
    }

    /**
     * Builds a valid RFC 9649 animated WEBP container with {@code VP8X} (ANIM flag), {@code ANIM}, and two real
     * {@code ANMF} frames containing libwebp-encoded {@code VP8L} bitstreams so the sample violates ONLY the
     * static-image rule (SPEC-A AC-33).
     */
    public static byte[] animatedWebp(int width, int height) throws IOException {
        int frameW = Math.min(width, 1024);
        int frameH = Math.min(height, 1024);
        byte[] frame1Chunk = extractBitstreamChunk(rgbWebp(frameW, frameH, true, new Color(40, 120, 200)));
        byte[] frame2Chunk = extractBitstreamChunk(rgbWebp(frameW, frameH, true, new Color(40, 180, 90)));

        ByteArrayOutputStream chunks = new ByteArrayOutputStream();
        byte[] vp8xPayload = new byte[10];
        vp8xPayload[0] = 0x02; // animation flag
        writeLe24(vp8xPayload, 4, width - 1);
        writeLe24(vp8xPayload, 7, height - 1);
        writeRiffChunk(chunks, "VP8X", vp8xPayload);
        writeRiffChunk(chunks, "ANIM", new byte[] {0, 0, 0, (byte) 0xFF, 0, 0});
        writeRiffChunk(chunks, "ANMF", buildAnmfPayload(frameW, frameH, 100, frame1Chunk));
        writeRiffChunk(chunks, "ANMF", buildAnmfPayload(frameW, frameH, 100, frame2Chunk));
        return wrapRiffWebp(chunks.toByteArray());
    }

    /**
     * Builds a 4032x3024 colored-quadrant JPEG padded to at least 12 MiB with EXIF orientation 6 (90 deg CW) and a GPS
     * IFD pointer (SPEC-A AC-30): raw top-left is RED (-> top-right after rotation) and raw bottom-left is BLUE (->
     * top-left after rotation).
     */
    public static byte[] exif6Gps12MbJpeg() throws IOException {
        BufferedImage raw = new BufferedImage(4032, 3024, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D g = raw.createGraphics();
        try {
            g.setColor(Color.RED);
            g.fillRect(0, 0, 2016, 1512);
            g.setColor(Color.GREEN);
            g.fillRect(2016, 0, 2016, 1512);
            g.setColor(Color.BLUE);
            g.fillRect(0, 1512, 2016, 1512);
            g.setColor(Color.YELLOW);
            g.fillRect(2016, 1512, 2016, 1512);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream jpegOut = new ByteArrayOutputStream();
        if (!ImageIO.write(raw, "jpeg", jpegOut)) {
            throw new IOException("JPEG writer unavailable");
        }
        return jpegWithExifAndMinSize(jpegOut.toByteArray(), 6, 12 * 1024 * 1024);
    }

    private static byte[] buildAnmfPayload(int frameW, int frameH, int durationMs, byte[] bitstreamChunk) {
        ByteArrayOutputStream anmf = new ByteArrayOutputStream(16 + bitstreamChunk.length);
        byte[] header = new byte[16];
        writeLe24(header, 0, 0); // Frame X / 2
        writeLe24(header, 3, 0); // Frame Y / 2
        writeLe24(header, 6, frameW - 1);
        writeLe24(header, 9, frameH - 1);
        writeLe24(header, 12, durationMs);
        header[15] = 0; // blending=alpha, disposal=none
        anmf.write(header, 0, header.length);
        anmf.write(bitstreamChunk, 0, bitstreamChunk.length);
        return anmf.toByteArray();
    }

    private static byte[] extractBitstreamChunk(byte[] staticWebp) throws IOException {
        int pos = 12;
        while (pos + 8 <= staticWebp.length) {
            int len = (staticWebp[pos + 4] & 0xFF)
                    | ((staticWebp[pos + 5] & 0xFF) << 8)
                    | ((staticWebp[pos + 6] & 0xFF) << 16)
                    | ((staticWebp[pos + 7] & 0xFF) << 24);
            int total = 8 + len + (len & 1);
            if (len < 0 || pos + total > staticWebp.length) {
                break;
            }
            if (staticWebp[pos] == 'V' && staticWebp[pos + 1] == 'P' && staticWebp[pos + 2] == '8'
                    && (staticWebp[pos + 3] == 'L' || staticWebp[pos + 3] == ' ')) {
                return Arrays.copyOfRange(staticWebp, pos, pos + total);
            }
            pos += total;
        }
        throw new IOException("No VP8/VP8L chunk found in encoded static WEBP");
    }

    /**
     * Injects an EXIF APP1 segment (with orientation tag + GPS IFD pointer) and optional padding COM segments into a
     * JPEG so tests can exercise EXIF orientation, GPS stripping, and exact target byte sizes (e.g. 12 MiB or 20 MiB).
     */
    public static byte[] jpegWithExifAndMinSize(byte[] jpeg, int orientation, int minBytes) throws IOException {
        if (jpeg.length < 2 || (jpeg[0] & 0xFF) != 0xFF || (jpeg[1] & 0xFF) != 0xD8) {
            throw new IllegalArgumentException("Not a JPEG");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0xFF);
        out.write(0xD8);

        byte[] app1Payload = buildExifPayloadWithGps(orientation);
        out.write(0xFF);
        out.write(0xE1);
        int app1Len = app1Payload.length + 2;
        out.write((app1Len >>> 8) & 0xFF);
        out.write(app1Len & 0xFF);
        out.write(app1Payload);

        int remainingPad = Math.max(0, minBytes - (out.size() + jpeg.length - 2));
        while (remainingPad > 0) {
            int segData = Math.min(remainingPad - 4, 60_000);
            if (segData < 0) {
                break;
            }
            out.write(0xFF);
            out.write(0xFE); // COM segment
            int segLen = segData + 2;
            out.write((segLen >>> 8) & 0xFF);
            out.write(segLen & 0xFF);
            out.write(new byte[segData]);
            remainingPad -= (segData + 4);
        }

        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    /** Pads a valid JPEG with COM segments to an exact byte size (must be >= jpeg.length + 4). */
    public static byte[] jpegOfExactSize(byte[] jpeg, int exactBytes) throws IOException {
        if (exactBytes == jpeg.length) {
            return jpeg;
        }
        if (exactBytes < jpeg.length + 4) {
            throw new IllegalArgumentException("Target size too small for COM padding");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(exactBytes);
        out.write(0xFF);
        out.write(0xD8);
        int need = exactBytes - jpeg.length;
        while (need > 0) {
            int chunk;
            if (need <= 65_535) {
                chunk = need - 4;
            } else {
                chunk = Math.min(60_000, need - 8);
            }
            out.write(0xFF);
            out.write(0xFE);
            int segLen = chunk + 2;
            out.write((segLen >>> 8) & 0xFF);
            out.write(segLen & 0xFF);
            out.write(new byte[chunk]);
            need -= (chunk + 4);
        }
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    private static byte[] buildExifPayloadWithGps(int orientation) {
        // Exif\0\0 + little-endian TIFF header + IFD0 with Orientation (0x0112) & GPSInfoIFDPointer (0x8825) + GPS IFD
        ByteBuffer buf = ByteBuffer.allocate(6 + 8 + 2 + 24 + 4 + 2 + 12 + 4).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("Exif\0\0".getBytes(StandardCharsets.US_ASCII));
        // TIFF header (offset 0)
        buf.put((byte) 'I').put((byte) 'I');
        buf.putShort((short) 42);
        buf.putInt(8); // IFD0 offset
        // IFD0 at offset 8: 2 entries
        buf.putShort((short) 2);
        // Tag 0x0112 Orientation (SHORT, count 1)
        buf.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation).putShort((short) 0);
        // Tag 0x8825 GPSInfoIFDPointer (LONG, count 1, offset 38)
        buf.putShort((short) 0x8825).putShort((short) 4).putInt(1).putInt(38);
        buf.putInt(0); // next IFD
        // GPS IFD at offset 38: 1 entry (GPSLatitudeRef = 'N')
        buf.putShort((short) 1);
        buf.putShort((short) 0x0001).putShort((short) 2).putInt(2).put((byte) 'N').put((byte) 0).putShort((short) 0);
        buf.putInt(0);
        return buf.array();
    }

    private static void writePngChunk(ByteArrayOutputStream out, String type, byte[] data) throws IOException {
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        ByteBuffer len = ByteBuffer.allocate(4).putInt(data.length);
        out.write(len.array());
        out.write(typeBytes);
        out.write(data);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        ByteBuffer crcBuf = ByteBuffer.allocate(4).putInt((int) crc.getValue());
        out.write(crcBuf.array());
    }

    private static void writeRiffChunk(ByteArrayOutputStream out, String fourCc, byte[] payload) {
        out.write(fourCc.getBytes(StandardCharsets.US_ASCII), 0, 4);
        out.write(payload.length & 0xFF);
        out.write((payload.length >>> 8) & 0xFF);
        out.write((payload.length >>> 16) & 0xFF);
        out.write((payload.length >>> 24) & 0xFF);
        out.write(payload, 0, payload.length);
        if ((payload.length & 1) != 0) {
            out.write(0);
        }
    }

    private static byte[] wrapRiffWebp(byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(12 + body.length);
        out.write("RIFF".getBytes(StandardCharsets.US_ASCII), 0, 4);
        int riffSize = 4 + body.length;
        out.write(riffSize & 0xFF);
        out.write((riffSize >>> 8) & 0xFF);
        out.write((riffSize >>> 16) & 0xFF);
        out.write((riffSize >>> 24) & 0xFF);
        out.write("WEBP".getBytes(StandardCharsets.US_ASCII), 0, 4);
        out.write(body, 0, body.length);
        return out.toByteArray();
    }

    private static void writeLe24(byte[] dst, int offset, int value) {
        dst[offset] = (byte) (value & 0xFF);
        dst[offset + 1] = (byte) ((value >>> 8) & 0xFF);
        dst[offset + 2] = (byte) ((value >>> 16) & 0xFF);
    }

    private static final class BitWriter {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private int currentByte;
        private int bitsFilled;

        void writeBits(int value, int count) {
            for (int i = 0; i < count; i++) {
                currentByte |= ((value >>> i) & 1) << bitsFilled;
                bitsFilled++;
                if (bitsFilled == 8) {
                    out.write(currentByte);
                    currentByte = 0;
                    bitsFilled = 0;
                }
            }
        }

        byte[] toByteArray() {
            if (bitsFilled > 0) {
                out.write(currentByte);
            }
            return out.toByteArray();
        }
    }
}
