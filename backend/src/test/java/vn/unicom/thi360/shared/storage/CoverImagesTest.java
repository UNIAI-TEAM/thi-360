package vn.unicom.thi360.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import com.luciad.imageio.webp.WebPImageReaderSpi;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

class CoverImagesTest {

    @Test
    void acceptsSmallImage479() throws IOException {
        byte[] png = CoverTestImages.rgbPng(479, 479);
        CoverImages.StoredCover stored = assertDoesNotThrow(() -> CoverImages.normalize(png));
        assertThat(stored.width()).isEqualTo(479);
        assertThat(stored.height()).isEqualTo(479);
        assertThat(stored.contentType()).isEqualTo("image/jpeg");
    }

    @Test
    void accepts640x360WithoutUpscalingAndPreservesExtremeAspectWithMin1Px() throws IOException {
        CoverImages.StoredCover small = CoverImages.normalize(CoverTestImages.rgbPng(640, 360));
        assertThat(small.width()).isEqualTo(640);
        assertThat(small.height()).isEqualTo(360);
        assertThat(small.contentType()).isEqualTo("image/jpeg");

        CoverImages.StoredCover strip = CoverImages.normalize(CoverTestImages.streamedRgbPng(10_000, 1));
        assertThat(strip.width()).isEqualTo(ImageLimits.COVER_MAX_LONG_EDGE);
        assertThat(strip.height()).isEqualTo(1);
        assertThat(strip.contentType()).isEqualTo("image/jpeg");
    }

    @Test
    void normalizesExifOrientation6Gps12MbJpegTo1920x2560WithoutExif() throws IOException {
        byte[] jpeg12Mb = CoverTestImages.exif6Gps12MbJpeg();
        assertThat(jpeg12Mb.length).isGreaterThanOrEqualTo(12 * 1024 * 1024);
        assertThat(ImageNormalizer.exifOrientation(jpeg12Mb, "image/jpeg")).isEqualTo(6);

        CoverImages.StoredCover stored = CoverImages.normalize(jpeg12Mb);
        assertThat(stored.contentType()).isEqualTo("image/jpeg");
        assertThat(stored.width()).isEqualTo(1920);
        assertThat(stored.height()).isEqualTo(2560);
        assertThat(ImageNormalizer.exifOrientation(stored.bytes(), "image/jpeg")).isEqualTo(1);
        assertThat(containsAscii(stored.bytes(), "Exif")).isFalse();

        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(stored.bytes()));
        assertThat(decoded.getWidth()).isEqualTo(1920);
        assertThat(decoded.getHeight()).isEqualTo(2560);
        // Raw top-left (RED) rotates 90 deg CW to top-right; raw bottom-left (BLUE) moves to top-left.
        Color topRight = new Color(decoded.getRGB(1600, 300));
        Color topLeft = new Color(decoded.getRGB(300, 300));
        assertThat(topRight.getRed()).isGreaterThan(200);
        assertThat(topRight.getBlue()).isLessThan(50);
        assertThat(topLeft.getBlue()).isGreaterThan(200);
        assertThat(topLeft.getRed()).isLessThan(50);
    }

    @Test
    void preservesTransparencyAsPngForRgbaPaletteTrnsAndWebpAlpha5120x2880() throws IOException {
        byte[] pngRgba = CoverTestImages.streamedRgbaPngWithTransparentCorner(5120, 2880, 256);
        byte[] pngTrns = CoverTestImages.paletteTrnsPngWithTransparentCorner(5120, 2880, 256);
        byte[] webpAlpha = CoverTestImages.webpAlphaWithTransparentCorner(5120, 2880, 256);

        assertThat(ImageNormalizer.hasTransparency(pngRgba, "image/png")).isTrue();
        assertThat(ImageNormalizer.hasTransparency(pngTrns, "image/png")).isTrue();
        assertThat(ImageNormalizer.hasTransparency(webpAlpha, "image/webp")).isTrue();

        for (byte[] sample : new byte[][] {pngRgba, pngTrns, webpAlpha}) {
            CoverImages.StoredCover stored = CoverImages.normalize(sample);
            assertThat(stored.contentType()).isEqualTo("image/png");
            assertThat(stored.width()).isEqualTo(2560);
            assertThat(stored.height()).isEqualTo(1440);

            BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(stored.bytes()));
            assertThat(decoded.getWidth()).isEqualTo(2560);
            assertThat(decoded.getHeight()).isEqualTo(1440);
            assertThat(decoded.getColorModel().hasAlpha()).isTrue();
            int cornerAlpha = (decoded.getRGB(64, 64) >>> 24) & 0xFF;
            int centerAlpha = (decoded.getRGB(1280, 720) >>> 24) & 0xFF;
            assertThat(cornerAlpha).isZero();
            assertThat(centerAlpha).isEqualTo(255);
        }
    }

    @Test
    void encodesOpaqueJpegPngAndWebpAsJpeg() throws IOException {
        byte[] opaqueJpeg = CoverTestImages.rgbJpeg(800, 600);
        byte[] opaquePng = CoverTestImages.rgbPng(800, 600);
        byte[] opaqueWebp = new ClassPathResource("exam/cover-600x500.webp").getContentAsByteArray();

        assertThat(CoverImages.normalize(opaqueJpeg).contentType()).isEqualTo("image/jpeg");
        assertThat(CoverImages.normalize(opaquePng).contentType()).isEqualTo("image/jpeg");
        CoverImages.StoredCover webpOut = CoverImages.normalize(opaqueWebp);
        assertThat(webpOut.contentType()).isEqualTo("image/jpeg");
        assertThat(webpOut.width()).isEqualTo(600);
        assertThat(webpOut.height()).isEqualTo(500);
    }

    @Test
    void enforcesValidationOrderAndExactBoundaries() throws IOException {
        // 1. Empty
        assertRejected(new byte[0], "EMPTY");

        // 2. 20 MiB boundary (exact accepted, +1 rejected even with valid header)
        byte[] smallJpeg = CoverTestImages.rgbJpeg(600, 400);
        byte[] exact20Mib = CoverTestImages.jpegOfExactSize(smallJpeg, (int) ImageLimits.MAX_BYTES);
        assertThat(exact20Mib.length).isEqualTo((int) ImageLimits.MAX_BYTES);
        assertThat(CoverImages.normalize(exact20Mib).width()).isEqualTo(600);

        byte[] over20Mib = new byte[(int) ImageLimits.MAX_BYTES + 1];
        System.arraycopy(smallJpeg, 0, over20Mib, 0, smallJpeg.length);
        assertRejected(over20Mib, "TOO_LARGE");

        // 3. Unsupported signature
        assertRejected("not an image".getBytes(StandardCharsets.UTF_8), "UNSUPPORTED_TYPE");
        BufferedImage gifImg = new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream gifOut = new ByteArrayOutputStream();
        ImageIO.write(gifImg, "gif", gifOut);
        assertRejected(gifOut.toByteArray(), "UNSUPPORTED_TYPE");

        // 4. 50 MP boundary: 10000 x 5000 = 50,000,000 accepted; valid 14,041 x 3,561 = 50,000,001 rejected
        byte[] exact50Mp = CoverTestImages.streamedRgbPng(10_000, 5_000);
        CoverImages.StoredCover stored50Mp = CoverImages.normalize(exact50Mp);
        assertThat(stored50Mp.width()).isEqualTo(2560);
        assertThat(stored50Mp.height()).isEqualTo(1280);

        // Static WEBP above legacy 16 MP (5000 x 4000 = 20 MP) is accepted under D-13
        CoverImages.StoredCover largeWebp = CoverImages.normalize(CoverTestImages.rgbWebp(5000, 4000, false));
        assertThat(largeWebp.contentType()).isEqualTo("image/jpeg");
        assertThat(largeWebp.width()).isEqualTo(2560);
        assertThat(largeWebp.height()).isEqualTo(2048);

        // Valid compressed PNG with full IDAT at 14,041 x 3,561 = 50,000,001 pixels -> violates ONLY >50 MP
        byte[] validOver50Mp = CoverTestImages.validOver50MpPng();
        assertThat(validOver50Mp.length).isLessThanOrEqualTo((int) ImageLimits.MAX_BYTES);
        assertValidDecodablePng(validOver50Mp, 14_041, 3_561);
        assertRejected(validOver50Mp, "DIMENSIONS_TOO_LARGE");

        // 5. Valid 2-frame animated WEBP with real ANMF/VP8L chunks -> violates ONLY static-image rule
        byte[] validAnimatedWebp = CoverTestImages.animatedWebp(600, 400);
        assertThat(validAnimatedWebp.length).isLessThanOrEqualTo((int) ImageLimits.MAX_BYTES);
        assertThat(containsAscii(validAnimatedWebp, "ANMF")).isTrue();
        assertThat(containsAscii(validAnimatedWebp, "VP8L")).isTrue();
        assertThat(ImageNormalizer.readWebpDimensions(validAnimatedWebp))
                .contains(new ImageNormalizer.Dimensions(600, 400));
        assertValidReadableAnimatedWebp(validAnimatedWebp, 600, 400);
        assertRejected(validAnimatedWebp, "UNSUPPORTED_TYPE");

        // Precedence checks (AC-33): >50 MP wins over animated WEBP and over missing-IDAT corrupt PNG
        assertRejected(CoverTestImages.animatedWebp(8000, 7000), "DIMENSIONS_TOO_LARGE");
        assertRejected(CoverTestImages.pngHeaderOnly(50_000_001, 1), "DIMENSIONS_TOO_LARGE");

        // 6. Corrupt / truncated payload -> CORRUPT
        byte[] png = CoverTestImages.rgbPng(600, 600);
        assertRejected(Arrays.copyOf(png, 60), "CORRUPT");
        assertRejected(Arrays.copyOf(smallJpeg, smallJpeg.length - 16), "CORRUPT");
    }

    @Test
    void rejectsTruncatedPngTailsOnBothDirectAndBandedPathsWhileAcceptingIntactPng() throws IOException {
        byte[] directPng = CoverTestImages.rgbPng(640, 1440);
        byte[] bandedPng = CoverTestImages.rgbPng(2561, 1440);

        CoverImages.StoredCover directStored = CoverImages.normalize(directPng);
        assertThat(directStored.width()).isEqualTo(640);
        assertThat(directStored.height()).isEqualTo(1440);

        CoverImages.StoredCover bandedStored = CoverImages.normalize(bandedPng);
        assertThat(bandedStored.width()).isEqualTo(2560);
        assertThat(bandedStored.height()).isEqualTo(1439);

        for (byte[] sample : new byte[][] {directPng, bandedPng}) {
            for (int cut : new int[] {1, 12, 20, 24}) {
                assertRejected(Arrays.copyOf(sample, sample.length - cut), "CORRUPT");
            }
        }
    }

    @Test
    void rejectsAnimatedPngByChunkHeaderWhilePreservingPrecedenceAndStaticPng() throws IOException {
        byte[] apng = CoverTestImages.animatedPng(640, 360);
        assertValidTwoFrameApng(apng, 640, 360);
        assertRejected(apng, "UNSUPPORTED_TYPE");

        byte[] apngAfterAncillary = CoverTestImages.animatedPng(
                640, 360, "Comment\0metadata".getBytes(StandardCharsets.US_ASCII));
        assertValidTwoFrameApng(apngAfterAncillary, 640, 360);
        assertRejected(apngAfterAncillary, "UNSUPPORTED_TYPE");

        byte[] over50MpApng = CoverTestImages.animatedPng(14_041, 3_561);
        assertRejected(over50MpApng, "DIMENSIONS_TOO_LARGE");

        byte[] textPayloadActl = CoverTestImages.staticPngWithNonHeaderActl(640, 360, true, false, false, false);
        assertThat(containsAscii(textPayloadActl, "acTL")).isTrue();
        CoverImages.StoredCover textStored = CoverImages.normalize(textPayloadActl);
        assertThat(textStored.contentType()).isEqualTo("image/jpeg");
        assertThat(textStored.width()).isEqualTo(640);
        assertThat(textStored.height()).isEqualTo(360);

        byte[] idatPayloadActl = CoverTestImages.staticPngWithNonHeaderActl(64, 32, false, true, false, false);
        assertThat(containsAscii(idatPayloadActl, "acTL")).isTrue();
        CoverImages.StoredCover idatStored = CoverImages.normalize(idatPayloadActl);
        assertThat(idatStored.contentType()).isEqualTo("image/jpeg");
        assertThat(idatStored.width()).isEqualTo(64);
        assertThat(idatStored.height()).isEqualTo(32);

        byte[] actlAfterIdat = CoverTestImages.staticPngWithNonHeaderActl(640, 360, false, false, true, false);
        CoverImages.StoredCover afterIdatStored = CoverImages.normalize(actlAfterIdat);
        assertThat(afterIdatStored.contentType()).isEqualTo("image/jpeg");

        byte[] actlAfterIend = CoverTestImages.staticPngWithNonHeaderActl(640, 360, false, false, false, true);
        CoverImages.StoredCover afterIendStored = CoverImages.normalize(actlAfterIend);
        assertThat(afterIendStored.contentType()).isEqualTo("image/jpeg");
    }

    private static void assertValidTwoFrameApng(byte[] pngBytes, int expectedW, int expectedH) {
        assertThat(pngBytes.length).isGreaterThan(33);
        int pos = 8;
        boolean seenActlBeforeIdat = false;
        boolean seenIdat = false;
        boolean seenFdat = false;
        boolean seenIend = false;
        int fctlCount = 0;
        while (pos + 12 <= pngBytes.length) {
            int len = ByteBuffer.wrap(pngBytes, pos, 4).getInt();
            assertThat(len).isGreaterThanOrEqualTo(0);
            int crcPos = pos + 8 + len;
            assertThat(crcPos + 4).isLessThanOrEqualTo(pngBytes.length);
            CRC32 crc = new CRC32();
            crc.update(pngBytes, pos + 4, 4 + len);
            assertThat(ByteBuffer.wrap(pngBytes, crcPos, 4).getInt()).isEqualTo((int) crc.getValue());

            String type = new String(pngBytes, pos + 4, 4, StandardCharsets.US_ASCII);
            if ("IHDR".equals(type)) {
                assertThat(ByteBuffer.wrap(pngBytes, pos + 8, 4).getInt()).isEqualTo(expectedW);
                assertThat(ByteBuffer.wrap(pngBytes, pos + 12, 4).getInt()).isEqualTo(expectedH);
            } else if ("acTL".equals(type)) {
                assertThat(seenIdat).isFalse();
                assertThat(len).isEqualTo(8);
                assertThat(ByteBuffer.wrap(pngBytes, pos + 8, 4).getInt()).isEqualTo(2);
                seenActlBeforeIdat = true;
            } else if ("fcTL".equals(type)) {
                assertThat(len).isEqualTo(26);
                fctlCount++;
            } else if ("IDAT".equals(type)) {
                seenIdat = true;
            } else if ("fdAT".equals(type)) {
                assertThat(seenIdat).isTrue();
                seenFdat = true;
            } else if ("IEND".equals(type)) {
                seenIend = true;
            }
            pos = crcPos + 4;
        }
        assertThat(pos).isEqualTo(pngBytes.length);
        assertThat(seenActlBeforeIdat).isTrue();
        assertThat(fctlCount).isEqualTo(2);
        assertThat(seenIdat).isTrue();
        assertThat(seenFdat).isTrue();
        assertThat(seenIend).isTrue();
    }

    private static void assertValidDecodablePng(byte[] pngBytes, int expectedW, int expectedH) throws IOException {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(pngBytes))) {
            ImageReader reader = ImageIO.getImageReaders(input).next();
            try {
                reader.setInput(input, true, true);
                assertThat(reader.getWidth(0)).isEqualTo(expectedW);
                assertThat(reader.getHeight(0)).isEqualTo(expectedH);
                ImageReadParam param = reader.getDefaultReadParam();
                param.setSourceSubsampling(16, 16, 0, 0);
                BufferedImage decoded = reader.read(0, param);
                assertThat(decoded).isNotNull();
                assertThat(decoded.getWidth()).isPositive();
                assertThat(decoded.getHeight()).isPositive();
            } finally {
                reader.dispose();
            }
        }
    }

    private static void assertValidReadableAnimatedWebp(byte[] webpBytes, int expectedW, int expectedH)
            throws IOException {
        assertThat(new String(webpBytes, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("RIFF");
        assertThat(new String(webpBytes, 8, 4, StandardCharsets.US_ASCII)).isEqualTo("WEBP");
        int pos = 12;
        boolean hasVp8xAnim = false;
        boolean hasAnim = false;
        int anmfFrames = 0;
        while (pos + 8 <= webpBytes.length) {
            String fourCc = new String(webpBytes, pos, 4, StandardCharsets.US_ASCII);
            int chunkLen = (webpBytes[pos + 4] & 0xFF)
                    | ((webpBytes[pos + 5] & 0xFF) << 8)
                    | ((webpBytes[pos + 6] & 0xFF) << 16)
                    | ((webpBytes[pos + 7] & 0xFF) << 24);
            assertThat(chunkLen).isGreaterThanOrEqualTo(0);
            int dataStart = pos + 8;
            int dataEnd = dataStart + chunkLen;
            assertThat(dataEnd).isLessThanOrEqualTo(webpBytes.length);

            if ("VP8X".equals(fourCc)) {
                assertThat(chunkLen).isEqualTo(10);
                hasVp8xAnim = (webpBytes[dataStart] & 0x02) != 0;
            } else if ("ANIM".equals(fourCc)) {
                assertThat(chunkLen).isEqualTo(6);
                hasAnim = true;
            } else if ("ANMF".equals(fourCc)) {
                assertThat(chunkLen).isGreaterThan(16);
                int frameW = ((webpBytes[dataStart + 6] & 0xFF)
                        | ((webpBytes[dataStart + 7] & 0xFF) << 8)
                        | ((webpBytes[dataStart + 8] & 0xFF) << 16)) + 1;
                int frameH = ((webpBytes[dataStart + 9] & 0xFF)
                        | ((webpBytes[dataStart + 10] & 0xFF) << 8)
                        | ((webpBytes[dataStart + 11] & 0xFF) << 16)) + 1;
                assertThat(frameW).isEqualTo(expectedW);
                assertThat(frameH).isEqualTo(expectedH);
                byte[] frameBitstream = Arrays.copyOfRange(webpBytes, dataStart + 16, dataEnd);
                byte[] singleFrameWebp = wrapAsStaticWebp(frameBitstream);
                ImageReader reader = new WebPImageReaderSpi().createReaderInstance(null);
                try (ImageInputStream input = new SubsampledImageDecoder.FixedByteArrayImageInputStream(singleFrameWebp)) {
                    reader.setInput(input, true, true);
                    BufferedImage decoded = reader.read(0);
                    assertThat(decoded.getWidth()).isEqualTo(expectedW);
                    assertThat(decoded.getHeight()).isEqualTo(expectedH);
                } finally {
                    reader.dispose();
                }
                anmfFrames++;
            }
            pos = dataEnd + (chunkLen & 1);
        }
        assertThat(pos).isEqualTo(webpBytes.length);
        assertThat(hasVp8xAnim).isTrue();
        assertThat(hasAnim).isTrue();
        assertThat(anmfFrames).isEqualTo(2);
    }

    private static byte[] wrapAsStaticWebp(byte[] chunk) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(12 + chunk.length);
        out.writeBytes("RIFF".getBytes(StandardCharsets.US_ASCII));
        int riffSize = 4 + chunk.length;
        out.write(riffSize & 0xFF);
        out.write((riffSize >>> 8) & 0xFF);
        out.write((riffSize >>> 16) & 0xFF);
        out.write((riffSize >>> 24) & 0xFF);
        out.writeBytes("WEBP".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(chunk);
        return out.toByteArray();
    }

    private static void assertRejected(byte[] bytes, String expectedCode) {
        assertThatThrownBy(() -> CoverImages.normalize(bytes))
                .isInstanceOf(CoverImages.RejectedException.class)
                .satisfies(ex -> assertThat(((CoverImages.RejectedException) ex).code()).isEqualTo(expectedCode));
    }

    private static boolean containsAscii(byte[] haystack, String needle) {
        byte[] target = needle.getBytes(StandardCharsets.US_ASCII);
        outer:
        for (int i = 0; i <= haystack.length - target.length; i++) {
            for (int j = 0; j < target.length; j++) {
                if (haystack[i + j] != target[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }
}
