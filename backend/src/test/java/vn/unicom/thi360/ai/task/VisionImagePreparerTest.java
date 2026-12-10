package vn.unicom.thi360.ai.task;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import vn.unicom.thi360.ai.application.task.VisionImagePreparer;
import vn.unicom.thi360.ai.application.task.VisionImagePreparer.PreparedImage;

class VisionImagePreparerTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "ai/vision/06f5d04d-c604-46b3-889a-dbba64d30b14.png",
        "ai/vision/301f18f3-2e25-4376-a414-cd4c33c6d2a0.png",
        "ai/vision/90499290-a10d-4ea1-a0df-e99a88706745.png"
    })
    void realFormulaPngFixturesCompositeOntoWhiteOpaquePngKeepingDarkInkContrast(String resource) throws Exception {
        byte[] raw = AiTaskTestSupport.readTestResource(resource);
        BufferedImage original = ImageIO.read(new ByteArrayInputStream(raw));
        int[] sampleBackground = findFirstPixel(original, argb -> ((argb >>> 24) & 0xFF) == 0);
        int[] sampleInk = findFirstPixel(original, argb -> ((argb >>> 24) & 0xFF) >= 200 && luminance(argb) < 0.2);
        assertThat(sampleBackground).isNotNull();
        assertThat(sampleInk).isNotNull();

        PreparedImage prepared = VisionImagePreparer.prepare(raw, "image/png");

        assertThat(prepared.mime()).isEqualTo("image/png");
        assertThat(prepared.bytes()).isNotEqualTo(raw);
        BufferedImage out = ImageIO.read(new ByteArrayInputStream(prepared.bytes()));
        assertThat(out).isNotNull();
        assertThat(out.getColorModel().hasAlpha()).isFalse();
        assertThat(out.getWidth()).isEqualTo(original.getWidth());
        assertThat(out.getHeight()).isEqualTo(original.getHeight());
        assertThat(out.getRGB(sampleBackground[0], sampleBackground[1]) & 0xFFFFFF).isEqualTo(0xFFFFFF);
        assertThat(luminance(out.getRGB(sampleInk[0], sampleInk[1]))).isLessThan(0.25);
    }

    @Test
    void whiteInkOnTransparentBackgroundCompositesOntoBlackOpaquePng() throws Exception {
        BufferedImage img = new BufferedImage(20, 20, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(255, 255, 255, 255));
        g.fillRect(5, 5, 10, 10);
        g.dispose();
        byte[] raw = encode(img, "png");

        PreparedImage prepared = VisionImagePreparer.prepare(raw, "image/png");

        assertThat(prepared.mime()).isEqualTo("image/png");
        BufferedImage out = ImageIO.read(new ByteArrayInputStream(prepared.bytes()));
        assertThat(out.getColorModel().hasAlpha()).isFalse();
        assertThat(out.getRGB(0, 0) & 0xFFFFFF).isEqualTo(0x000000);
        assertThat(out.getRGB(10, 10) & 0xFFFFFF).isEqualTo(0xFFFFFF);
    }

    @Test
    void multicolorImageOnTransparentBackgroundCompositesOntoNeutralGrayOpaquePng() throws Exception {
        BufferedImage img = new BufferedImage(20, 20, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(15, 20, 30, 255));
        g.fillRect(2, 5, 7, 10);
        g.setColor(new Color(245, 240, 220, 255));
        g.fillRect(11, 5, 7, 10);
        g.dispose();
        byte[] raw = encode(img, "png");

        PreparedImage prepared = VisionImagePreparer.prepare(raw, "image/png");

        assertThat(prepared.mime()).isEqualTo("image/png");
        BufferedImage out = ImageIO.read(new ByteArrayInputStream(prepared.bytes()));
        assertThat(out.getColorModel().hasAlpha()).isFalse();
        assertThat(out.getRGB(0, 0) & 0xFFFFFF).isEqualTo(0x808080);
        assertThat(luminance(out.getRGB(5, 10))).isLessThan(0.2);
        assertThat(luminance(out.getRGB(14, 10))).isGreaterThan(0.85);
    }

    @Test
    void boundaryThresholdsMatchSpecExactly() throws Exception {
        BufferedImage exact85 = new BufferedImage(21, 1, BufferedImage.TYPE_INT_ARGB);
        exact85.setRGB(0, 0, 0x00000000);
        for (int x = 1; x <= 17; x++) {
            exact85.setRGB(x, 0, 0xFF000000);
        }
        for (int x = 18; x <= 20; x++) {
            exact85.setRGB(x, 0, 0xFFFFFFFF);
        }
        PreparedImage out85 = VisionImagePreparer.prepare(encode(exact85, "png"), "image/png");
        BufferedImage img85 = ImageIO.read(new ByteArrayInputStream(out85.bytes()));
        assertThat(img85.getRGB(0, 0) & 0xFFFFFF).isEqualTo(0xFFFFFF);

        BufferedImage exact15 = new BufferedImage(21, 1, BufferedImage.TYPE_INT_ARGB);
        exact15.setRGB(0, 0, 0x00000000);
        for (int x = 1; x <= 3; x++) {
            exact15.setRGB(x, 0, 0xFF000000);
        }
        for (int x = 4; x <= 20; x++) {
            exact15.setRGB(x, 0, 0xFFFFFFFF);
        }
        PreparedImage out15 = VisionImagePreparer.prepare(encode(exact15, "png"), "image/png");
        BufferedImage img15 = ImageIO.read(new ByteArrayInputStream(out15.bytes()));
        assertThat(img15.getRGB(0, 0) & 0xFFFFFF).isEqualTo(0x000000);
    }

    @Test
    void fullyTransparentOrBelowAlphaThresholdImageIsLeftUnchanged() throws Exception {
        BufferedImage blank = new BufferedImage(10, 10, BufferedImage.TYPE_INT_ARGB);
        blank.setRGB(2, 2, (25 << 24));
        byte[] raw = encode(blank, "png");

        PreparedImage prepared = VisionImagePreparer.prepare(raw, "image/png");

        assertThat(prepared.bytes()).isSameAs(raw);
        assertThat(prepared.mime()).isEqualTo("image/png");
    }

    @Test
    void opaqueJpegAndOpaqueRgbaPngAreLeftUnchanged() throws Exception {
        BufferedImage rgb = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = rgb.createGraphics();
        g.setColor(Color.BLUE);
        g.fillRect(0, 0, 16, 16);
        g.dispose();
        byte[] jpeg = encode(rgb, "jpg");

        PreparedImage preparedJpeg = VisionImagePreparer.prepare(jpeg, "image/jpeg");
        assertThat(preparedJpeg.bytes()).isSameAs(jpeg);
        assertThat(preparedJpeg.mime()).isEqualTo("image/jpeg");

        byte[] opaqueRgbaPng = AiTaskTestSupport.readTestResource("ai/probe/vision-probe.png");
        PreparedImage preparedOpaquePng = VisionImagePreparer.prepare(opaqueRgbaPng, "image/png");
        assertThat(preparedOpaquePng.bytes()).isSameAs(opaqueRgbaPng);
        assertThat(preparedOpaquePng.mime()).isEqualTo("image/png");
    }

    @Test
    void corruptOrUndecodableBytesAreLeftUnchangedWithoutThrowing() {
        byte[] corrupt = new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 1, 2, 3, 4};
        PreparedImage preparedCorrupt = VisionImagePreparer.prepare(corrupt, "image/png");
        assertThat(preparedCorrupt.bytes()).isSameAs(corrupt);
        assertThat(preparedCorrupt.mime()).isEqualTo("image/png");

        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>".getBytes(StandardCharsets.UTF_8);
        PreparedImage preparedSvg = VisionImagePreparer.prepare(svg, "image/svg+xml");
        assertThat(preparedSvg.bytes()).isSameAs(svg);
        assertThat(preparedSvg.mime()).isEqualTo("image/svg+xml");
    }

    private static byte[] encode(BufferedImage image, String format) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(image, format, out)).isTrue();
        return out.toByteArray();
    }

    private static int[] findFirstPixel(BufferedImage image, java.util.function.IntPredicate predicate) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (predicate.test(image.getRGB(x, y))) {
                    return new int[] {x, y};
                }
            }
        }
        return null;
    }

    private static double luminance(int argb) {
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        return (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0;
    }
}
