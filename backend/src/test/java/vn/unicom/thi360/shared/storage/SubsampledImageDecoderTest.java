package vn.unicom.thi360.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.management.ThreadMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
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
    void handlesImagesJustAboveTargetLongEdge() throws IOException {
        int justAboveW = ImageLimits.COVER_MAX_LONG_EDGE + 1;
        int justAboveH = 1440;
        long budget = (long) (ImageLimits.COVER_MAX_LONG_EDGE * justAboveH * 4L * 1.5);

        SubsampledImageDecoder.DecodedImage jpg = SubsampledImageDecoder.decodeForLongEdge(
                CoverTestImages.rgbJpeg(justAboveW, justAboveH), "image/jpeg", ImageLimits.COVER_MAX_LONG_EDGE);
        assertThat(jpg.xSubsampling()).isEqualTo(1);
        assertThat(jpg.rasterBytes()).isLessThanOrEqualTo(budget);

        SubsampledImageDecoder.DecodedImage png = SubsampledImageDecoder.decodeForLongEdge(
                CoverTestImages.streamedRgbPng(justAboveW, justAboveH), "image/png", ImageLimits.COVER_MAX_LONG_EDGE);
        assertThat(png.xSubsampling()).isEqualTo(1);
        assertThat(png.rasterBytes()).isLessThanOrEqualTo(budget);

        SubsampledImageDecoder.DecodedImage webp = SubsampledImageDecoder.decodeForLongEdge(
                CoverTestImages.rgbWebp(justAboveW, justAboveH, false), "image/webp", ImageLimits.COVER_MAX_LONG_EDGE);
        assertThat(webp.image().getWidth()).isEqualTo(ImageLimits.COVER_MAX_LONG_EDGE);
        assertThat(webp.rasterBytes()).isLessThanOrEqualTo(budget);
    }

    @Test
    void rejectsTruncatedTailForJpegPngAndWebp() throws IOException {
        byte[] jpeg = CoverTestImages.rgbJpeg(1200, 800);
        assertThatThrownBy(() -> SubsampledImageDecoder.decodeForLongEdge(
                Arrays.copyOf(jpeg, jpeg.length - 24), "image/jpeg", ImageLimits.COVER_MAX_LONG_EDGE))
                .isInstanceOf(IOException.class);

        byte[] png = CoverTestImages.rgbPng(1200, 800);
        assertThatThrownBy(() -> SubsampledImageDecoder.decodeForLongEdge(
                Arrays.copyOf(png, png.length - 24), "image/png", ImageLimits.COVER_MAX_LONG_EDGE))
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
}
