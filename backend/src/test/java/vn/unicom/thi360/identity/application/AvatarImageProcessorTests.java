package vn.unicom.thi360.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.AvatarTestImages;
import vn.unicom.thi360.identity.application.AvatarImageProcessor.SourceImage;
import vn.unicom.thi360.identity.application.AvatarRejectedException.Reason;
import vn.unicom.thi360.shared.storage.CoverTestImages;
import vn.unicom.thi360.shared.storage.FocusPoint;

class AvatarImageProcessorTests {

    private final AvatarImageProcessor processor = new AvatarImageProcessor();

    private static BufferedImage decode(byte[] png) throws IOException {
        assertThat(png).startsWith((byte) 0x89, (byte) 'P', (byte) 'N', (byte) 'G');
        return ImageIO.read(new ByteArrayInputStream(png));
    }

    private static Reason reasonOf(Throwable thrown) {
        assertThat(thrown).isInstanceOf(AvatarRejectedException.class);
        return ((AvatarRejectedException) thrown).reason();
    }

    @Test
    void rejectsFromHeaderWithoutDecoding() {
        byte[] header = AvatarTestImages.pngHeaderOnly(8000, 8000);
        assertThatThrownBy(() -> processor.prepareSource(header))
                .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.DIMENSIONS_EXCEEDED));

        byte[] small = AvatarTestImages.pngHeaderOnly(64, 64);
        assertThatThrownBy(() -> processor.prepareSource(small))
                .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_IMAGE));
    }

    @Test
    void accepts4097x4096AndEnforces50MegapixelCeiling() throws IOException {
        SourceImage overOldLimit = processor.prepareSource(AvatarTestImages.png(4097, 4096));
        assertThat(overOldLimit.width()).isEqualTo(1024);
        assertThat(overOldLimit.height()).isEqualTo(1024);
        BufferedImage rendered = decode(processor.render(overOldLimit, null));
        assertThat(rendered.getWidth()).isEqualTo(256);
        assertThat(rendered.getHeight()).isEqualTo(256);

        for (byte[] over50Mp : new byte[][] {
            AvatarTestImages.pngHeaderOnly(10000, 5001),
            AvatarTestImages.pngHeaderOnly(7072, 7071),
            AvatarTestImages.pngHeaderOnly(50_000_001, 1)
        }) {
            assertThatThrownBy(() -> processor.prepareSource(over50Mp))
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.DIMENSIONS_EXCEEDED));
        }
    }

    @Test
    void sourceSizingFollowsShort1024AndLong4096Rules() throws IOException {
        SourceImage wideWithinCap = processor.prepareSource(AvatarTestImages.png(4096, 512));
        assertThat(wideWithinCap.width()).isEqualTo(4096);
        assertThat(wideWithinCap.height()).isEqualTo(512);

        SourceImage shortEdgeCapped = processor.prepareSource(AvatarTestImages.png(3000, 2000));
        assertThat(shortEdgeCapped.width()).isEqualTo(1536);
        assertThat(shortEdgeCapped.height()).isEqualTo(1024);

        SourceImage longEdgeCapped = processor.prepareSource(AvatarTestImages.png(8192, 256));
        assertThat(longEdgeCapped.width()).isEqualTo(4096);
        assertThat(longEdgeCapped.height()).isEqualTo(128);
        BufferedImage upscaled = decode(processor.render(longEdgeCapped, null));
        assertThat(upscaled.getWidth()).isEqualTo(256);
        assertThat(upscaled.getHeight()).isEqualTo(256);

        SourceImage tinyHeight = processor.prepareSource(AvatarTestImages.png(10000, 1));
        assertThat(tinyHeight.width()).isEqualTo(4096);
        assertThat(tinyHeight.height()).isEqualTo(1);

        SourceImage small = processor.prepareSource(AvatarTestImages.png(200, 300));
        assertThat(small.width()).isEqualTo(200);
        assertThat(small.height()).isEqualTo(300);
    }

    @Test
    void appliesExifOrientationAndStripsMetadata() throws IOException {
        byte[] exifJpeg = AvatarTestImages.jpegWithExifOrientation(600, 300, 6, 0xE02020, 0x2040E0);

        SourceImage source = processor.prepareSource(exifJpeg);
        assertThat(source.width()).isEqualTo(300);
        assertThat(source.height()).isEqualTo(600);
        String rawLatin = new String(source.png(), StandardCharsets.ISO_8859_1);
        assertThat(rawLatin).doesNotContain("Exif").doesNotContain("GPS_TEST");

        BufferedImage decoded = decode(source.png());
        Color topCenter = new Color(decoded.getRGB(150, 50));
        Color bottomCenter = new Color(decoded.getRGB(150, 550));
        assertThat(topCenter.getRed()).isGreaterThan(180);
        assertThat(bottomCenter.getBlue()).isGreaterThan(180);
    }

    @Test
    void renders8to1StripAtLeftCenterAndRightFocus() throws IOException {
        SourceImage source = processor.prepareSource(AvatarTestImages.strip8to1(100));
        assertThat(source.width()).isEqualTo(800);
        assertThat(source.height()).isEqualTo(100);

        BufferedImage left = decode(processor.render(source, FocusPoint.of(0.0, 0.5)));
        BufferedImage center = decode(processor.render(source, FocusPoint.of(0.5, 0.5)));
        BufferedImage defaultCenter = decode(processor.render(source, null));
        BufferedImage right = decode(processor.render(source, FocusPoint.of(1.0, 0.5)));

        assertDominantChannel(new Color(left.getRGB(128, 128)), 'R');
        assertDominantChannel(new Color(center.getRGB(128, 128)), 'G');
        assertDominantChannel(new Color(defaultCenter.getRGB(128, 128)), 'G');
        assertDominantChannel(new Color(right.getRGB(128, 128)), 'B');
    }

    @Test
    void cropsSquareAndOutputs256PngForEveryAcceptedFormat() throws IOException {
        for (byte[] source : new byte[][] {
            AvatarTestImages.png(300, 200),
            AvatarTestImages.png(200, 300),
            AvatarTestImages.png(1000, 1000),
            AvatarTestImages.jpeg(640, 360),
            AvatarTestImages.png(10, 10),
            AvatarTestImages.webp(),
            CoverTestImages.rgbWebp(640, 360, false),
            CoverTestImages.rgbWebp(360, 640, true),
            CoverTestImages.webpAlphaWithTransparentCorner(256, 256, 64)
        }) {
            BufferedImage out = decode(processor.render(processor.prepareSource(source), null));
            assertThat(out.getWidth()).isEqualTo(256);
            assertThat(out.getHeight()).isEqualTo(256);
        }
    }

    @Test
    void sizeBoundaryAccepts6MbAnd20MbAndRejects20MbPlusOne() throws IOException {
        byte[] png = AvatarTestImages.png(64, 64);
        int sixMb = 6 * 1024 * 1024;
        int twentyMb = 20 * 1024 * 1024;

        assertThat(decode(processor.render(processor.prepareSource(AvatarTestImages.padded(png, sixMb)), null))
                        .getWidth())
                .isEqualTo(256);
        assertThat(decode(processor.render(processor.prepareSource(AvatarTestImages.padded(png, twentyMb)), null))
                        .getWidth())
                .isEqualTo(256);
        assertThatThrownBy(() -> processor.prepareSource(AvatarTestImages.padded(png, twentyMb + 1)))
                .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.TOO_LARGE));
        assertThatThrownBy(() -> processor.prepareSource(new byte[twentyMb + 1]))
                .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.TOO_LARGE));
    }

    @Test
    void refusesNonImagesAnimatedWebpAnimatedPngAndBrokenImages() throws IOException {
        assertThatThrownBy(() -> processor.prepareSource(AvatarTestImages.text()))
                .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_IMAGE));
        assertThatThrownBy(() -> processor.prepareSource(new byte[0]))
                .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_IMAGE));
        assertThatThrownBy(() -> processor.prepareSource(null))
                .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_IMAGE));
        assertThatThrownBy(() -> processor.prepareSource(AvatarTestImages.animatedWebp()))
                .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_IMAGE));
        assertThatThrownBy(() -> processor.prepareSource(CoverTestImages.animatedWebp(256, 256)))
                .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_IMAGE));
        assertThatThrownBy(() -> processor.prepareSource(CoverTestImages.animatedPng(64, 64)))
                .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_IMAGE));
        assertThatThrownBy(() -> processor.prepareSource(AvatarTestImages.truncatedJpeg(256, 256)))
                .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_IMAGE));

        byte[] fakeJpeg = new byte[64];
        fakeJpeg[0] = (byte) 0xFF;
        fakeJpeg[1] = (byte) 0xD8;
        fakeJpeg[2] = (byte) 0xFF;
        assertThatThrownBy(() -> processor.prepareSource(fakeJpeg))
                .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_IMAGE));

        byte[] gif = "GIF89a\u0001\u0000\u0001\u0000".getBytes(StandardCharsets.ISO_8859_1);
        assertThatThrownBy(() -> processor.prepareSource(gif))
                .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_IMAGE));
    }

    private static void assertDominantChannel(Color color, char channel) {
        switch (channel) {
            case 'R' -> {
                assertThat(color.getRed()).isGreaterThan(170);
                assertThat(color.getGreen()).isLessThan(80);
                assertThat(color.getBlue()).isLessThan(80);
            }
            case 'G' -> {
                assertThat(color.getGreen()).isGreaterThan(140);
                assertThat(color.getRed()).isLessThan(80);
                assertThat(color.getBlue()).isLessThan(80);
            }
            case 'B' -> {
                assertThat(color.getBlue()).isGreaterThan(170);
                assertThat(color.getRed()).isLessThan(80);
                assertThat(color.getGreen()).isLessThan(100);
            }
            default -> throw new IllegalArgumentException("Unknown channel: " + channel);
        }
    }
}
