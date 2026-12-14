package vn.unicom.thi360.identity.avatar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.management.ThreadMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.application.AvatarImageProcessor;
import vn.unicom.thi360.identity.application.AvatarImageProcessor.SourceImage;
import vn.unicom.thi360.identity.application.AvatarRejectedException;
import vn.unicom.thi360.identity.application.AvatarRejectedException.Reason;
import vn.unicom.thi360.shared.storage.CoverTestImages;
import vn.unicom.thi360.shared.storage.ImageLimits;
import vn.unicom.thi360.shared.storage.SubsampledImageDecoder;

class AvatarSubsampleTest {

    private static final int FULL_W = 8000;
    private static final int FULL_H = 6000;
    private static final long FULL_RGBA_BYTES = (long) FULL_W * FULL_H * 4L;
    private static final int TARGET_W = 1365;
    private static final int TARGET_H = 1024;
    private static final long AVATAR_RASTER_BUDGET = (long) (TARGET_W * TARGET_H * 4L * 1.5);

    private static byte[] jpeg48Mp;
    private static byte[] png48Mp;
    private static byte[] webp48MpLossy;
    private static byte[] webp48MpLossless;

    private final AvatarImageProcessor processor = new AvatarImageProcessor();

    @BeforeAll
    static void generateSamples() throws IOException {
        jpeg48Mp = CoverTestImages.rgbJpeg(FULL_W, FULL_H);
        png48Mp = CoverTestImages.streamedRgbPng(FULL_W, FULL_H);
        webp48MpLossy = CoverTestImages.rgbWebp(FULL_W, FULL_H, false);
        webp48MpLossless = CoverTestImages.rgbWebp(FULL_W, FULL_H, true);
    }

    @AfterAll
    static void releaseSamples() {
        jpeg48Mp = null;
        png48Mp = null;
        webp48MpLossy = null;
        webp48MpLossless = null;
    }

    @Test
    void decodes48MpJpegPngAndWebpAtAvatarBoundsWithoutFullRaster() throws IOException {
        ThreadMXBean bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().threadId();

        processor.prepareSource(CoverTestImages.rgbJpeg(64, 64));
        processor.prepareSource(CoverTestImages.rgbPng(64, 64));
        processor.prepareSource(CoverTestImages.rgbWebp(64, 64, false));

        for (Object[] sample : new Object[][] {
                {"image/jpeg", jpeg48Mp, 5},
                {"image/png", png48Mp, 5},
                {"image/webp", webp48MpLossy, -1},
                {"image/webp", webp48MpLossless, -1}
        }) {
            String mime = (String) sample[0];
            byte[] bytes = (byte[]) sample[1];
            int expectedStep = (Integer) sample[2];

            long beforeDecode = bean.getThreadAllocatedBytes(threadId);
            SubsampledImageDecoder.DecodedImage decoded = SubsampledImageDecoder.decodeForBounds(
                    bytes, mime, ImageLimits.AVATAR_MAX_SHORT_EDGE, ImageLimits.AVATAR_MAX_LONG_EDGE);
            long decodeAllocated = bean.getThreadAllocatedBytes(threadId) - beforeDecode;

            assertThat(decoded.sourceWidth()).as("%s sourceWidth", mime).isEqualTo(FULL_W);
            assertThat(decoded.sourceHeight()).as("%s sourceHeight", mime).isEqualTo(FULL_H);
            if (expectedStep > 0) {
                assertThat(decoded.xSubsampling()).as("%s xSubsampling", mime).isEqualTo(expectedStep);
                assertThat(decoded.ySubsampling()).as("%s ySubsampling", mime).isEqualTo(expectedStep);
                assertThat(decoded.image().getWidth()).as("%s subsampled width", mime).isLessThanOrEqualTo(1600);
                assertThat(decoded.image().getHeight()).as("%s subsampled height", mime).isLessThanOrEqualTo(1200);
            } else {
                assertThat(decoded.image().getWidth()).as("%s scaled width", mime).isEqualTo(TARGET_W);
                assertThat(decoded.image().getHeight()).as("%s scaled height", mime).isEqualTo(TARGET_H);
            }
            assertThat(decoded.rasterBytes()).as("%s rasterBytes", mime).isLessThanOrEqualTo(AVATAR_RASTER_BUDGET);
            assertThat(decodeAllocated).as("%s decode allocated bytes", mime).isLessThan(FULL_RGBA_BYTES / 2);

            long beforePrepare = bean.getThreadAllocatedBytes(threadId);
            SourceImage prepared = processor.prepareSource(bytes);
            long prepareAllocated = bean.getThreadAllocatedBytes(threadId) - beforePrepare;

            assertThat(prepared.width()).as("%s prepared width", mime).isEqualTo(TARGET_W);
            assertThat(prepared.height()).as("%s prepared height", mime).isEqualTo(TARGET_H);
            assertThat(prepareAllocated).as("%s prepareSource allocated bytes", mime).isLessThan(FULL_RGBA_BYTES / 2);
        }
    }

    @Test
    void handlesImagesJustAboveAvatarShortAndLongStorageEdges() throws IOException {
        int[][] cases = new int[][] {
                {ImageLimits.AVATAR_MAX_SHORT_EDGE + 1, ImageLimits.AVATAR_MAX_SHORT_EDGE + 1, 1024, 1024},
                {ImageLimits.AVATAR_MAX_LONG_EDGE + 1, 512, 4096, 512}
        };
        for (int[] c : cases) {
            int srcW = c[0];
            int srcH = c[1];
            int expectedW = c[2];
            int expectedH = c[3];
            long budget = (long) (expectedW * expectedH * 4L * 1.5);

            for (Object[] sample : new Object[][] {
                    {"image/jpeg", CoverTestImages.rgbJpeg(srcW, srcH)},
                    {"image/png", CoverTestImages.streamedRgbPng(srcW, srcH)},
                    {"image/webp", CoverTestImages.rgbWebp(srcW, srcH, false)}
            }) {
                String mime = (String) sample[0];
                byte[] bytes = (byte[]) sample[1];

                SubsampledImageDecoder.DecodedImage decoded = SubsampledImageDecoder.decodeForBounds(
                        bytes, mime, ImageLimits.AVATAR_MAX_SHORT_EDGE, ImageLimits.AVATAR_MAX_LONG_EDGE);
                assertThat(decoded.image().getWidth()).as("%s %dx%d decodedW", mime, srcW, srcH).isEqualTo(expectedW);
                assertThat(decoded.image().getHeight()).as("%s %dx%d decodedH", mime, srcW, srcH).isEqualTo(expectedH);
                assertThat(decoded.rasterBytes()).as("%s %dx%d rasterBytes", mime, srcW, srcH)
                        .isLessThanOrEqualTo(budget);

                SourceImage prepared = processor.prepareSource(bytes);
                assertThat(prepared.width()).as("%s %dx%d preparedW", mime, srcW, srcH).isEqualTo(expectedW);
                assertThat(prepared.height()).as("%s %dx%d preparedH", mime, srcW, srcH).isEqualTo(expectedH);
            }
        }
    }

    @Test
    void rejectsTruncatedTailForJpegPngAndWebp() throws IOException {
        for (byte[] valid : new byte[][] {
                CoverTestImages.rgbJpeg(600, 400),
                CoverTestImages.rgbJpeg(1025, 1025),
                CoverTestImages.rgbPng(600, 400),
                CoverTestImages.streamedRgbPng(1025, 1025),
                CoverTestImages.rgbWebp(600, 400, false),
                CoverTestImages.rgbWebp(600, 400, true)
        }) {
            byte[] truncated = Arrays.copyOf(valid, valid.length - 20);
            assertThatThrownBy(() -> processor.prepareSource(truncated))
                    .isInstanceOf(AvatarRejectedException.class)
                    .satisfies(ex -> assertThat(((AvatarRejectedException) ex).reason())
                            .isEqualTo(Reason.INVALID_IMAGE));
        }

        byte[] png = CoverTestImages.rgbPng(600, 400);
        byte[] badIendCrc = Arrays.copyOf(png, png.length);
        badIendCrc[badIendCrc.length - 1] ^= 0x01;
        assertThatThrownBy(() -> processor.prepareSource(badIendCrc))
                .isInstanceOf(AvatarRejectedException.class)
                .satisfies(ex -> assertThat(((AvatarRejectedException) ex).reason())
                        .isEqualTo(Reason.INVALID_IMAGE));
    }
}
