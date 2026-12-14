package vn.unicom.thi360.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.imageio.ImageIO;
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
        // Place distinct colored quadrants so we can also prove EXIF 6 (90 deg CW) really rotated the pixels.
        BufferedImage raw = new BufferedImage(4032, 3024, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D g = raw.createGraphics();
        try {
            g.setColor(Color.RED);
            g.fillRect(0, 0, 2016, 1512); // top-left in raw -> top-right after 90 CW
            g.setColor(Color.GREEN);
            g.fillRect(2016, 0, 2016, 1512);
            g.setColor(Color.BLUE);
            g.fillRect(0, 1512, 2016, 1512); // bottom-left in raw -> top-left after 90 CW
            g.setColor(Color.YELLOW);
            g.fillRect(2016, 1512, 2016, 1512);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream jpegOut = new ByteArrayOutputStream();
        assertThat(ImageIO.write(raw, "jpeg", jpegOut)).isTrue();
        byte[] jpeg12Mb = CoverTestImages.jpegWithExifAndMinSize(jpegOut.toByteArray(), 6, 12 * 1024 * 1024);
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

        // 4. 50 MP boundary: 10000 x 5000 = 50,000,000 accepted; 50,000,001 rejected
        byte[] exact50Mp = CoverTestImages.streamedRgbPng(10_000, 5_000);
        CoverImages.StoredCover stored50Mp = CoverImages.normalize(exact50Mp);
        assertThat(stored50Mp.width()).isEqualTo(2560);
        assertThat(stored50Mp.height()).isEqualTo(1280);

        // Static WEBP up to 50 MP is also accepted under D-13 (e.g. 5000 x 4000 = 20 MP > legacy 16 MP)
        CoverImages.StoredCover largeWebp = CoverImages.normalize(CoverTestImages.rgbWebp(5000, 4000, false));
        assertThat(largeWebp.contentType()).isEqualTo("image/jpeg");
        assertThat(largeWebp.width()).isEqualTo(2560);
        assertThat(largeWebp.height()).isEqualTo(2048);

        // 50,000,001 x 1 = 50,000,001 rejected
        assertRejected(CoverTestImages.pngHeaderOnly(50_000_001, 1), "DIMENSIONS_TOO_LARGE");

        // Precedence: animated WEBP that ALSO exceeds 50 MP must fail with DIMENSIONS_TOO_LARGE first (AC-33)
        assertRejected(CoverTestImages.animatedWebp(8000, 7000), "DIMENSIONS_TOO_LARGE");

        // 5. Animated WEBP within dimension cap -> UNSUPPORTED_TYPE
        assertRejected(CoverTestImages.animatedWebp(600, 400), "UNSUPPORTED_TYPE");

        // 6. Corrupt / truncated payload -> CORRUPT
        byte[] png = CoverTestImages.rgbPng(600, 600);
        assertRejected(Arrays.copyOf(png, 60), "CORRUPT");
        assertRejected(Arrays.copyOf(smallJpeg, smallJpeg.length - 16), "CORRUPT");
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
