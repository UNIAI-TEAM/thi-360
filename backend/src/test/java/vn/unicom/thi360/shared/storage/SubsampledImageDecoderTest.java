package vn.unicom.thi360.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.management.ThreadMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * AC-3 / SPEC-A AC-36 / D-9: proves subsampled decoding avoids allocating full-size rasters for 48 MP JPEG and PNG
 * inputs, handles just-above-target images and truncated tails, and isolates the WEBP branch behind {@code WebpDecoder}.
 *
 * <p>Note: AC-3 WEBP 48 MP is pending Q-6 (A1-r2.md / D-9).
 */
class SubsampledImageDecoderTest {

    private static final int FULL_W = 8000;
    private static final int FULL_H = 6000;
    private static final long FULL_RGBA_BYTES = (long) FULL_W * FULL_H * 4L;
    private static final long COVER_TARGET_W = 2560;
    private static final long COVER_TARGET_H = 1920;
    private static final long RASTER_BUDGET_BYTES = (long) (COVER_TARGET_W * COVER_TARGET_H * 4L * 1.5);

    private static byte[] jpeg48Mp;
    private static byte[] png48Mp;

    @BeforeAll
    static void generate48MpSamples() throws IOException {
        jpeg48Mp = CoverTestImages.rgbJpeg(FULL_W, FULL_H);
        png48Mp = CoverTestImages.streamedRgbPng(FULL_W, FULL_H);
    }

    @Test
    void decodes48MpJpegWithSubsampling3WithinRasterAndAllocationBounds() throws IOException {
        ThreadMXBean bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().threadId();

        // Warm reader registration once on a tiny image so classloading is not counted.
        SubsampledImageDecoder.decodeForLongEdge(CoverTestImages.rgbJpeg(64, 64), "image/jpeg", ImageLimits.COVER_MAX_LONG_EDGE);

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
        assertThat(decoded.rasterBytes()).isLessThanOrEqualTo(RASTER_BUDGET_BYTES);
        assertThat(allocated).isLessThan(FULL_RGBA_BYTES / 2);
    }

    @Test
    void decodes48MpPngWithSubsampling3WithinRasterAndAllocationBounds() throws IOException {
        ThreadMXBean bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().threadId();

        SubsampledImageDecoder.decodeForLongEdge(CoverTestImages.rgbPng(64, 64), "image/png", ImageLimits.COVER_MAX_LONG_EDGE);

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
        assertThat(decoded.rasterBytes()).isLessThanOrEqualTo(RASTER_BUDGET_BYTES);
        assertThat(allocated).isLessThan(FULL_RGBA_BYTES / 2);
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
    }

    @Test
    void rejectsTruncatedTailForJpegAndPng() throws IOException {
        byte[] jpeg = CoverTestImages.rgbJpeg(1200, 800);
        byte[] truncatedJpeg = Arrays.copyOf(jpeg, jpeg.length - 24);
        assertThatThrownBy(() -> SubsampledImageDecoder.decodeForLongEdge(
                truncatedJpeg, "image/jpeg", ImageLimits.COVER_MAX_LONG_EDGE))
                .isInstanceOf(IOException.class);

        byte[] png = CoverTestImages.rgbPng(1200, 800);
        byte[] truncatedPng = Arrays.copyOf(png, png.length - 24);
        assertThatThrownBy(() -> SubsampledImageDecoder.decodeForLongEdge(
                truncatedPng, "image/png", ImageLimits.COVER_MAX_LONG_EDGE))
                .isInstanceOf(IOException.class);
    }

    @Test
    void isolatesWebpBranchBehindPluggableHookAndSafePixelCeiling() throws IOException {
        byte[] smallWebp = new ClassPathResource("exam/cover-600x500.webp").getContentAsByteArray();
        AtomicBoolean hookCalled = new AtomicBoolean(false);
        SubsampledImageDecoder.DecodedImage decoded = SubsampledImageDecoder.decodeForBounds(
                smallWebp, "image/webp", 0, ImageLimits.COVER_MAX_LONG_EDGE,
                (input, w, h, xStep, yStep) -> {
                    hookCalled.set(true);
                    return SubsampledImageDecoder.TWELVEMONKEYS_WEBP_DECODER.decode(input, w, h, xStep, yStep);
                });
        assertThat(hookCalled).isTrue();
        assertThat(decoded.image().getWidth()).isEqualTo(600);
        assertThat(decoded.image().getHeight()).isEqualTo(500);
    }
}
