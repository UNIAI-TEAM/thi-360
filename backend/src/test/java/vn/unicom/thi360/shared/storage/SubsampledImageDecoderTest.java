package vn.unicom.thi360.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.management.ThreadMXBean;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.CRC32;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * AC-3 / SPEC-A AC-36 / D-9 / D-13: proves subsampled / native scaled decoding avoids allocating full-size rasters for
 * 48 MP JPEG, PNG and static WEBP (lossy &amp; lossless) inputs within {@code -Xmx512m}, handles just-above-target
 * images, and rejects truncated streams cleanly.
 */
class SubsampledImageDecoderTest {

    private static final int FULL_W = 8000;
    private static final int FULL_H = 6000;
    private static final long FULL_RGBA_BYTES = (long) FULL_W * FULL_H * 4L;
    private static final long COVER_TARGET_W = 2560;
    private static final long COVER_TARGET_H = 1920;
    private static final long COVER_RASTER_BUDGET = (long) (COVER_TARGET_W * COVER_TARGET_H * 4L * 1.5);
    private static final long AVATAR_TARGET_W = 1365;
    private static final long AVATAR_TARGET_H = 1024;
    private static final long AVATAR_RASTER_BUDGET = (long) (AVATAR_TARGET_W * AVATAR_TARGET_H * 4L * 1.5);

    private static byte[] jpeg48Mp;
    private static byte[] png48Mp;
    private static byte[] webp48MpLossy;
    private static byte[] webp48MpLossless;

    @BeforeAll
    static void generate48MpSamples() throws IOException {
        jpeg48Mp = CoverTestImages.rgbJpeg(FULL_W, FULL_H);
        png48Mp = CoverTestImages.streamedRgbPng(FULL_W, FULL_H);
        webp48MpLossy = CoverTestImages.rgbWebp(FULL_W, FULL_H, false);
        webp48MpLossless = CoverTestImages.rgbWebp(FULL_W, FULL_H, true);
    }

    @Test
    void decodes48MpJpegWithSubsampling3WithinRasterAndAllocationBounds() throws IOException {
        ThreadMXBean bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().threadId();

        // Warm reader registration once on a tiny image so classloading is not counted.
        SubsampledImageDecoder.decodeForLongEdge(
                CoverTestImages.rgbJpeg(64, 64), "image/jpeg", ImageLimits.COVER_MAX_LONG_EDGE);

        long before = bean.getThreadAllocatedBytes(threadId);
        SubsampledImageDecoder.DecodedImage decoded =
                SubsampledImageDecoder.decodeForLongEdge(jpeg48Mp, "image/jpeg", ImageLimits.COVER_MAX_LONG_EDGE);
        long allocated = bean.getThreadAllocatedBytes(threadId) - before;

        assertThat(decoded.sourceWidth()).isEqualTo(FULL_W);
        assertThat(decoded.sourceHeight()).isEqualTo(FULL_H);
        assertThat(decoded.xSubsampling()).isEqualTo(3);
        assertThat(decoded.ySubsampling()).isEqualTo(3);
        assertThat(decoded.image().getWidth()).isLessThanOrEqualTo(2667);
        assertThat(decoded.image().getHeight()).isLessThanOrEqualTo(2000);
        assertThat(decoded.rasterBytes()).isLessThanOrEqualTo(COVER_RASTER_BUDGET);
        assertThat(allocated).isLessThan(FULL_RGBA_BYTES / 2);
    }

    @Test
    void decodes48MpPngWithSubsampling3WithinRasterAndAllocationBounds() throws IOException {
        ThreadMXBean bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().threadId();

        SubsampledImageDecoder.decodeForLongEdge(
                CoverTestImages.rgbPng(64, 64), "image/png", ImageLimits.COVER_MAX_LONG_EDGE);

        long before = bean.getThreadAllocatedBytes(threadId);
        SubsampledImageDecoder.DecodedImage decoded =
                SubsampledImageDecoder.decodeForLongEdge(png48Mp, "image/png", ImageLimits.COVER_MAX_LONG_EDGE);
        long allocated = bean.getThreadAllocatedBytes(threadId) - before;

        assertThat(decoded.sourceWidth()).isEqualTo(FULL_W);
        assertThat(decoded.sourceHeight()).isEqualTo(FULL_H);
        assertThat(decoded.xSubsampling()).isEqualTo(3);
        assertThat(decoded.ySubsampling()).isEqualTo(3);
        assertThat(decoded.image().getWidth()).isLessThanOrEqualTo(2667);
        assertThat(decoded.image().getHeight()).isLessThanOrEqualTo(2000);
        assertThat(decoded.rasterBytes()).isLessThanOrEqualTo(COVER_RASTER_BUDGET);
        assertThat(allocated).isLessThan(FULL_RGBA_BYTES / 2);
    }

    @Test
    void decodes48MpWebpLossyAndLosslessWithNativeScalingWithinBounds() throws IOException {
        ThreadMXBean bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().threadId();

        // Warm native libwebp loader once so classloading / native extraction is not counted.
        SubsampledImageDecoder.decodeForLongEdge(
                CoverTestImages.rgbWebp(64, 64, false), "image/webp", ImageLimits.COVER_MAX_LONG_EDGE);

        for (byte[] sample : new byte[][] {webp48MpLossy, webp48MpLossless}) {
            long beforeCover = bean.getThreadAllocatedBytes(threadId);
            SubsampledImageDecoder.DecodedImage cover =
                    SubsampledImageDecoder.decodeForLongEdge(sample, "image/webp", ImageLimits.COVER_MAX_LONG_EDGE);
            long allocCover = bean.getThreadAllocatedBytes(threadId) - beforeCover;

            assertThat(cover.sourceWidth()).isEqualTo(FULL_W);
            assertThat(cover.sourceHeight()).isEqualTo(FULL_H);
            assertThat(cover.image().getWidth()).isEqualTo((int) COVER_TARGET_W);
            assertThat(cover.image().getHeight()).isEqualTo((int) COVER_TARGET_H);
            assertThat(cover.rasterBytes()).isLessThanOrEqualTo(COVER_RASTER_BUDGET);
            assertThat(allocCover).isLessThan(FULL_RGBA_BYTES / 2);

            long beforeAvatar = bean.getThreadAllocatedBytes(threadId);
            SubsampledImageDecoder.DecodedImage avatar = SubsampledImageDecoder.decodeForBounds(
                    sample, "image/webp", ImageLimits.AVATAR_MAX_SHORT_EDGE, ImageLimits.AVATAR_MAX_LONG_EDGE);
            long allocAvatar = bean.getThreadAllocatedBytes(threadId) - beforeAvatar;

            assertThat(avatar.image().getWidth()).isEqualTo((int) AVATAR_TARGET_W);
            assertThat(avatar.image().getHeight()).isEqualTo((int) AVATAR_TARGET_H);
            assertThat(avatar.rasterBytes()).isLessThanOrEqualTo(AVATAR_RASTER_BUDGET);
            assertThat(allocAvatar).isLessThan(FULL_RGBA_BYTES / 2);
        }
    }

    @Test
    void decodes4032x3024JpegAndPngWithinTargetRasterBudget() throws IOException {
        int sourceW = 4032;
        int sourceH = 3024;
        BufferedImage quadrantImg = new BufferedImage(sourceW, sourceH, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D g = quadrantImg.createGraphics();
        try {
            g.setColor(Color.RED);
            g.fillRect(0, 0, sourceW / 2, sourceH / 2);
            g.setColor(Color.GREEN);
            g.fillRect(sourceW / 2, 0, sourceW / 2, sourceH / 2);
            g.setColor(Color.BLUE);
            g.fillRect(0, sourceH / 2, sourceW / 2, sourceH / 2);
            g.setColor(Color.YELLOW);
            g.fillRect(sourceW / 2, sourceH / 2, sourceW / 2, sourceH / 2);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream jpgOut = new ByteArrayOutputStream();
        assertThat(ImageIO.write(quadrantImg, "jpeg", jpgOut)).isTrue();
        ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
        assertThat(ImageIO.write(quadrantImg, "png", pngOut)).isTrue();

        for (Object[] sample : new Object[][] {
                new Object[] {"image/jpeg", jpgOut.toByteArray()},
                new Object[] {"image/png", pngOut.toByteArray()}
        }) {
            String mime = (String) sample[0];
            byte[] bytes = (byte[]) sample[1];
            SubsampledImageDecoder.DecodedImage decoded =
                    SubsampledImageDecoder.decodeForLongEdge(bytes, mime, ImageLimits.COVER_MAX_LONG_EDGE);

            assertThat(decoded.sourceWidth()).as("%s sourceWidth", mime).isEqualTo(sourceW);
            assertThat(decoded.sourceHeight()).as("%s sourceHeight", mime).isEqualTo(sourceH);
            assertThat(decoded.rasterBytes()).as("%s rasterBytes within cover budget (P1)", mime)
                    .isLessThanOrEqualTo(COVER_RASTER_BUDGET);
            assertThat(decoded.image().getWidth()).as("%s raster width must match target, not full source", mime)
                    .isEqualTo((int) COVER_TARGET_W);
            assertThat(decoded.image().getHeight()).as("%s raster height must match target, not full source", mime)
                    .isEqualTo((int) COVER_TARGET_H);

            Color topLeft = new Color(decoded.image().getRGB(300, 300));
            Color topRight = new Color(decoded.image().getRGB(2200, 300));
            Color bottomLeft = new Color(decoded.image().getRGB(300, 1600));
            Color bottomRight = new Color(decoded.image().getRGB(2200, 1600));
            assertThat(topLeft.getRed()).as("%s top-left red", mime).isGreaterThan(200);
            assertThat(topRight.getGreen()).as("%s top-right green", mime).isGreaterThan(200);
            assertThat(bottomLeft.getBlue()).as("%s bottom-left blue", mime).isGreaterThan(200);
            assertThat(bottomRight.getRed()).as("%s bottom-right yellow-r", mime).isGreaterThan(200);
            assertThat(bottomRight.getGreen()).as("%s bottom-right yellow-g", mime).isGreaterThan(200);
        }
    }

    @Test
    void decodesAvatarBoundsAndExtremeStripWithinRasterBudget() throws IOException {
        byte[] jpg4k = CoverTestImages.rgbJpeg(4000, 3000);
        byte[] png4k = CoverTestImages.streamedRgbPng(4000, 3000);
        for (Object[] sample : new Object[][] {
                new Object[] {"image/jpeg", jpg4k},
                new Object[] {"image/png", png4k}
        }) {
            String mime = (String) sample[0];
            SubsampledImageDecoder.DecodedImage decoded = SubsampledImageDecoder.decodeForBounds(
                    (byte[]) sample[1], mime, ImageLimits.AVATAR_MAX_SHORT_EDGE, ImageLimits.AVATAR_MAX_LONG_EDGE);
            assertThat(decoded.image().getWidth()).as("%s avatar width", mime).isEqualTo((int) AVATAR_TARGET_W);
            assertThat(decoded.image().getHeight()).as("%s avatar height", mime).isEqualTo((int) AVATAR_TARGET_H);
            assertThat(decoded.rasterBytes()).as("%s avatar rasterBytes", mime)
                    .isLessThanOrEqualTo(AVATAR_RASTER_BUDGET);
        }

        byte[] wideStrip = CoverTestImages.streamedRgbPng(5000, 1);
        SubsampledImageDecoder.DecodedImage stripDecoded = SubsampledImageDecoder.decodeForLongEdge(
                wideStrip, "image/png", ImageLimits.COVER_MAX_LONG_EDGE);
        assertThat(stripDecoded.image().getWidth()).isEqualTo(ImageLimits.COVER_MAX_LONG_EDGE);
        assertThat(stripDecoded.image().getHeight()).isEqualTo(1);
        assertThat(stripDecoded.rasterBytes()).isLessThanOrEqualTo((long) ImageLimits.COVER_MAX_LONG_EDGE * 6L);
    }

    @Test
    void handlesImagesJustAboveTargetLongEdge() throws IOException {
        int justAboveW = ImageLimits.COVER_MAX_LONG_EDGE + 1;
        int justAboveH = 1440;
        ImageNormalizer.Dimensions expectedTarget =
                ImageNormalizer.targetDimensions(justAboveW, justAboveH, 0, ImageLimits.COVER_MAX_LONG_EDGE);
        long budget = (long) (expectedTarget.width() * expectedTarget.height() * 4L * 1.5);

        SubsampledImageDecoder.DecodedImage jpg = SubsampledImageDecoder.decodeForLongEdge(
                CoverTestImages.rgbJpeg(justAboveW, justAboveH), "image/jpeg", ImageLimits.COVER_MAX_LONG_EDGE);
        assertThat(jpg.image().getWidth()).isLessThanOrEqualTo(expectedTarget.width());
        assertThat(jpg.image().getHeight()).isLessThanOrEqualTo(expectedTarget.height());
        assertThat(jpg.rasterBytes()).isLessThanOrEqualTo(budget);

        SubsampledImageDecoder.DecodedImage png = SubsampledImageDecoder.decodeForLongEdge(
                CoverTestImages.streamedRgbPng(justAboveW, justAboveH), "image/png", ImageLimits.COVER_MAX_LONG_EDGE);
        assertThat(png.image().getWidth()).isLessThanOrEqualTo(expectedTarget.width());
        assertThat(png.image().getHeight()).isLessThanOrEqualTo(expectedTarget.height());
        assertThat(png.rasterBytes()).isLessThanOrEqualTo(budget);

        SubsampledImageDecoder.DecodedImage webp = SubsampledImageDecoder.decodeForLongEdge(
                CoverTestImages.rgbWebp(justAboveW, justAboveH, false), "image/webp", ImageLimits.COVER_MAX_LONG_EDGE);
        assertThat(webp.image().getWidth()).isEqualTo(expectedTarget.width());
        assertThat(webp.image().getHeight()).isEqualTo(expectedTarget.height());
        assertThat(webp.rasterBytes()).isLessThanOrEqualTo(budget);
    }

    @Test
    void rejectsTruncatedTailForJpegPngAndWebp() throws IOException {
        byte[] jpeg = CoverTestImages.rgbJpeg(1200, 800);
        assertThatThrownBy(() -> SubsampledImageDecoder.decodeForLongEdge(
                Arrays.copyOf(jpeg, jpeg.length - 24), "image/jpeg", ImageLimits.COVER_MAX_LONG_EDGE))
                .isInstanceOf(IOException.class);

        byte[] bandedJpeg = CoverTestImages.rgbJpeg(4032, 3024);
        assertThatThrownBy(() -> SubsampledImageDecoder.decodeForLongEdge(
                Arrays.copyOf(bandedJpeg, bandedJpeg.length - 24), "image/jpeg", ImageLimits.COVER_MAX_LONG_EDGE))
                .isInstanceOf(IOException.class);

        byte[] png = CoverTestImages.rgbPng(1200, 800);
        assertThatThrownBy(() -> SubsampledImageDecoder.decodeForLongEdge(
                Arrays.copyOf(png, png.length - 24), "image/png", ImageLimits.COVER_MAX_LONG_EDGE))
                .isInstanceOf(IOException.class);

        byte[] bandedPng = CoverTestImages.streamedRgbPng(4032, 3024);
        assertThatThrownBy(() -> SubsampledImageDecoder.decodeForLongEdge(
                Arrays.copyOf(bandedPng, bandedPng.length - 24), "image/png", ImageLimits.COVER_MAX_LONG_EDGE))
                .isInstanceOf(IOException.class);

        byte[] webpLossy = CoverTestImages.rgbWebp(1200, 800, false);
        assertThatThrownBy(() -> SubsampledImageDecoder.decodeForLongEdge(
                Arrays.copyOf(webpLossy, webpLossy.length - 24), "image/webp", ImageLimits.COVER_MAX_LONG_EDGE))
                .isInstanceOf(IOException.class);

        byte[] webpLossless = CoverTestImages.rgbWebp(1200, 800, true);
        assertThatThrownBy(() -> SubsampledImageDecoder.decodeForLongEdge(
                Arrays.copyOf(webpLossless, webpLossless.length - 24), "image/webp", ImageLimits.COVER_MAX_LONG_EDGE))
                .isInstanceOf(IOException.class);
    }

    @Test
    void neverAllocatesFullSourceBufferForThinStripsAndTransposedAndPreservesEdgeColors() throws IOException {
        int[][] dims = new int[][] {
                {2561, 1}, {2561, 2}, {2561, 3}, {4032, 4},
                {1, 2561}, {2, 2561}, {3, 2561}
        };
        for (int[] d : dims) {
            int srcW = d[0];
            int srcH = d[1];
            boolean wide = srcW > srcH;
            ImageNormalizer.Dimensions expected =
                    ImageNormalizer.targetDimensions(srcW, srcH, 0, ImageLimits.COVER_MAX_LONG_EDGE);
            BufferedImage img = new BufferedImage(srcW, srcH, BufferedImage.TYPE_3BYTE_BGR);
            Graphics2D g = img.createGraphics();
            try {
                if (wide) {
                    int b1 = srcW / 3;
                    int b2 = (srcW * 2) / 3;
                    g.setColor(Color.RED);
                    g.fillRect(0, 0, b1, srcH);
                    g.setColor(Color.GREEN);
                    g.fillRect(b1, 0, b2 - b1, srcH);
                    g.setColor(Color.BLUE);
                    g.fillRect(b2, 0, srcW - b2, srcH);
                } else {
                    int b1 = srcH / 3;
                    int b2 = (srcH * 2) / 3;
                    g.setColor(Color.RED);
                    g.fillRect(0, 0, srcW, b1);
                    g.setColor(Color.GREEN);
                    g.fillRect(0, b1, srcW, b2 - b1);
                    g.setColor(Color.BLUE);
                    g.fillRect(0, b2, srcW, srcH - b2);
                }
            } finally {
                g.dispose();
            }

            ByteArrayOutputStream jpgOut = new ByteArrayOutputStream();
            assertThat(ImageIO.write(img, "jpeg", jpgOut)).isTrue();
            ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
            assertThat(ImageIO.write(img, "png", pngOut)).isTrue();

            for (Object[] sample : new Object[][] {
                    {"image/jpeg", jpgOut.toByteArray()},
                    {"image/png", pngOut.toByteArray()}
            }) {
                String mime = (String) sample[0];
                byte[] bytes = (byte[]) sample[1];
                List<int[]> allocated = new ArrayList<>();
                SubsampledImageDecoder.DecodedImage decoded = SubsampledImageDecoder.decodeForBounds(
                        bytes,
                        mime,
                        0,
                        ImageLimits.COVER_MAX_LONG_EDGE,
                        (w, h) -> allocated.add(new int[] {w, h}));

                assertThat(decoded.image().getWidth()).as("%s %dx%d width", mime, srcW, srcH)
                        .isEqualTo(expected.width());
                assertThat(decoded.image().getHeight()).as("%s %dx%d height", mime, srcW, srcH)
                        .isEqualTo(expected.height());
                assertThat(allocated).as("%s %dx%d recorded buffer allocations", mime, srcW, srcH).isNotEmpty();

                long fullPixels = (long) srcW * srcH;
                for (int[] buf : allocated) {
                    long bufPixels = (long) buf[0] * buf[1];
                    assertThat(bufPixels)
                            .as("%s %dx%d allocated buffer %dx%d must be strictly smaller than full source",
                                    mime, srcW, srcH, buf[0], buf[1])
                            .isLessThan(fullPixels);
                }

                BufferedImage out = decoded.image();
                int lastX = out.getWidth() - 1;
                int lastY = out.getHeight() - 1;
                if (wide) {
                    assertRed(out.getRGB(0, 0), mime, srcW, srcH, "left-top");
                    assertRed(out.getRGB(0, lastY), mime, srcW, srcH, "left-bottom");
                    assertGreen(out.getRGB(out.getWidth() / 2, 0), mime, srcW, srcH, "mid-top");
                    assertGreen(out.getRGB(out.getWidth() / 2, lastY), mime, srcW, srcH, "mid-bottom");
                    assertBlue(out.getRGB(lastX, 0), mime, srcW, srcH, "right-top");
                    assertBlue(out.getRGB(lastX, lastY), mime, srcW, srcH, "right-bottom");
                } else {
                    assertRed(out.getRGB(0, 0), mime, srcW, srcH, "top-left");
                    assertRed(out.getRGB(lastX, 0), mime, srcW, srcH, "top-right");
                    assertGreen(out.getRGB(0, out.getHeight() / 2), mime, srcW, srcH, "mid-left");
                    assertGreen(out.getRGB(lastX, out.getHeight() / 2), mime, srcW, srcH, "mid-right");
                    assertBlue(out.getRGB(0, lastY), mime, srcW, srcH, "bottom-left");
                    assertBlue(out.getRGB(lastX, lastY), mime, srcW, srcH, "bottom-right");
                }
            }
        }
    }

    @Test
    void rejectsTruncatedAndCorruptedPngTailOnDirectAndBandedPathsWithoutFullRaster() throws IOException {
        byte[] directPng = CoverTestImages.rgbPng(640, 1440);
        byte[] bandedPng = CoverTestImages.rgbPng(2561, 1440);

        SubsampledImageDecoder.DecodedImage intactDirect = SubsampledImageDecoder.decodeForLongEdge(
                directPng, "image/png", ImageLimits.COVER_MAX_LONG_EDGE);
        assertThat(intactDirect.image().getWidth()).isEqualTo(640);
        assertThat(intactDirect.image().getHeight()).isEqualTo(1440);

        SubsampledImageDecoder.DecodedImage intactBanded = SubsampledImageDecoder.decodeForLongEdge(
                bandedPng, "image/png", ImageLimits.COVER_MAX_LONG_EDGE);
        assertThat(intactBanded.image().getWidth()).isEqualTo(2560);
        assertThat(intactBanded.image().getHeight()).isEqualTo(1439);

        for (Object[] pathCase : new Object[][] {
                {"direct-640x1440", directPng, 640, 1440},
                {"banded-2561x1440", bandedPng, 2561, 1440},
                {"subsampled-48mp", png48Mp, FULL_W, FULL_H}
        }) {
            String label = (String) pathCase[0];
            byte[] valid = (byte[]) pathCase[1];
            long fullPixels = (long) (Integer) pathCase[2] * (Integer) pathCase[3];

            for (int cut : new int[] {1, 12, 16, 20, 24}) {
                byte[] truncated = Arrays.copyOf(valid, valid.length - cut);
                List<int[]> allocated = new ArrayList<>();
                assertThatThrownBy(() -> SubsampledImageDecoder.decodeForBounds(
                        truncated,
                        "image/png",
                        0,
                        ImageLimits.COVER_MAX_LONG_EDGE,
                        (w, h) -> allocated.add(new int[] {w, h})))
                        .as("%s cut=%d bytes must fail", label, cut)
                        .isInstanceOf(IOException.class);
                for (int[] buf : allocated) {
                    assertThat((long) buf[0] * buf[1])
                            .as("%s cut=%d must not allocate full source raster", label, cut)
                            .isLessThan(fullPixels);
                }
            }
        }

        byte[] badIendCrc = Arrays.copyOf(bandedPng, bandedPng.length);
        badIendCrc[badIendCrc.length - 1] ^= 0x01;
        assertThatThrownBy(() -> SubsampledImageDecoder.decodeForLongEdge(
                badIendCrc, "image/png", ImageLimits.COVER_MAX_LONG_EDGE))
                .isInstanceOf(IOException.class);

        byte[] badIdatCrc = Arrays.copyOf(bandedPng, bandedPng.length);
        badIdatCrc[badIdatCrc.length - 13] ^= 0x01;
        assertThatThrownBy(() -> SubsampledImageDecoder.decodeForLongEdge(
                badIdatCrc, "image/png", ImageLimits.COVER_MAX_LONG_EDGE))
                .isInstanceOf(IOException.class);

        byte[] forgedTruncatedZlib = forgeTruncatedZlibPngWithValidChunks(bandedPng, 4);
        assertThatThrownBy(() -> SubsampledImageDecoder.decodeForLongEdge(
                forgedTruncatedZlib, "image/png", ImageLimits.COVER_MAX_LONG_EDGE))
                .isInstanceOf(IOException.class);

        byte[] interlacedPng = interlacedRgbPng(640, 360);
        assertThat(interlacedPng[28]).isEqualTo((byte) 1);
        SubsampledImageDecoder.DecodedImage intactInterlaced = SubsampledImageDecoder.decodeForLongEdge(
                interlacedPng, "image/png", ImageLimits.COVER_MAX_LONG_EDGE);
        assertThat(intactInterlaced.image().getWidth()).isEqualTo(640);
        assertThat(intactInterlaced.image().getHeight()).isEqualTo(360);
        assertThatThrownBy(() -> SubsampledImageDecoder.decodeForLongEdge(
                Arrays.copyOf(interlacedPng, interlacedPng.length - 20), "image/png", ImageLimits.COVER_MAX_LONG_EDGE))
                .isInstanceOf(IOException.class);
    }

    private static byte[] interlacedRgbPng(int width, int height) throws IOException {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(new Color(40, 120, 200));
            g.fillRect(0, 0, width, height);
        } finally {
            g.dispose();
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName("png").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
            writer.write(null, new IIOImage(img, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    private static byte[] forgeTruncatedZlibPngWithValidChunks(byte[] png, int trimIdatDataBytes) {
        int pos = 8;
        int lastIdatPos = -1;
        int lastIdatLen = -1;
        while (pos + 12 <= png.length) {
            int len = ByteBuffer.wrap(png, pos, 4).getInt();
            if (png[pos + 4] == 'I' && png[pos + 5] == 'D' && png[pos + 6] == 'A' && png[pos + 7] == 'T') {
                lastIdatPos = pos;
                lastIdatLen = len;
            }
            pos += 12 + len;
        }
        assertThat(lastIdatPos).isPositive();
        assertThat(lastIdatLen).isGreaterThan(trimIdatDataBytes);

        int newLen = lastIdatLen - trimIdatDataBytes;
        ByteArrayOutputStream out = new ByteArrayOutputStream(png.length);
        out.write(png, 0, lastIdatPos);
        out.writeBytes(ByteBuffer.allocate(4).putInt(newLen).array());
        byte[] idatType = new byte[] {'I', 'D', 'A', 'T'};
        out.writeBytes(idatType);
        out.write(png, lastIdatPos + 8, newLen);
        CRC32 crc = new CRC32();
        crc.update(idatType);
        crc.update(png, lastIdatPos + 8, newLen);
        out.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
        out.writeBytes(new byte[] {0, 0, 0, 0, 'I', 'E', 'N', 'D', (byte) 0xAE, 0x42, 0x60, (byte) 0x82});
        return out.toByteArray();
    }

    private static void assertRed(int rgb, String mime, int w, int h, String pos) {
        Color c = new Color(rgb);
        assertThat(c.getRed()).as("%s %dx%d %s red", mime, w, h, pos).isGreaterThan(200);
        assertThat(c.getGreen()).as("%s %dx%d %s red-g", mime, w, h, pos).isLessThan(60);
        assertThat(c.getBlue()).as("%s %dx%d %s red-b", mime, w, h, pos).isLessThan(60);
    }

    private static void assertGreen(int rgb, String mime, int w, int h, String pos) {
        Color c = new Color(rgb);
        assertThat(c.getGreen()).as("%s %dx%d %s green", mime, w, h, pos).isGreaterThan(200);
        assertThat(c.getRed()).as("%s %dx%d %s green-r", mime, w, h, pos).isLessThan(60);
        assertThat(c.getBlue()).as("%s %dx%d %s green-b", mime, w, h, pos).isLessThan(60);
    }

    private static void assertBlue(int rgb, String mime, int w, int h, String pos) {
        Color c = new Color(rgb);
        assertThat(c.getBlue()).as("%s %dx%d %s blue", mime, w, h, pos).isGreaterThan(200);
        assertThat(c.getRed()).as("%s %dx%d %s blue-r", mime, w, h, pos).isLessThan(60);
        assertThat(c.getGreen()).as("%s %dx%d %s blue-g", mime, w, h, pos).isLessThan(60);
    }
}
