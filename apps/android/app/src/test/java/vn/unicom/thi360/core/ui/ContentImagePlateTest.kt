package vn.unicom.thi360.core.ui

import androidx.compose.ui.graphics.Color
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.unicom.thi360.core.theme.ImagePlatePalette
import vn.unicom.thi360.core.theme.contrastRatio

class ContentImagePlateTest {

    @Before
    fun setUp() {
        TransparentImageContrast.clearCache()
    }

    @After
    fun tearDown() {
        TransparentImageContrast.clearCache()
    }

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    @Test
    fun opaquePixelsReturnOpaqueRegardlessOfBrightness() {
        val pixels = intArrayOf(
            argb(255, 0, 0, 0),
            argb(255, 10, 10, 10),
            argb(255, 255, 255, 255),
        )
        assertEquals(ImageInkTone.OPAQUE, TransparentImageContrast.analyzeArgbPixels(pixels))
    }

    @Test
    fun emptyOrSubThresholdAlphaReturnsEmpty() {
        assertEquals(ImageInkTone.EMPTY, TransparentImageContrast.analyzeArgbPixels(intArrayOf()))
        assertEquals(
            ImageInkTone.EMPTY,
            TransparentImageContrast.analyzeArgbPixels(intArrayOf(argb(0, 0, 0, 0), argb(25, 0, 0, 0))),
        )
    }

    @Test
    fun alpha26CountsAsVisibleInk() {
        val pixels = intArrayOf(argb(0, 0, 0, 0), argb(26, 0, 0, 0))
        assertEquals(ImageInkTone.DARK_INK, TransparentImageContrast.analyzeArgbPixels(pixels))
    }

    @Test
    fun darkLightAndMixedInkThresholdsFollowSpec() {
        val transparent = argb(0, 0, 0, 0)
        val black = argb(255, 0, 0, 0)
        val white = argb(255, 255, 255, 255)

        val dark85 = IntArray(101) { i ->
            when {
                i == 0 -> transparent
                i <= 85 -> black
                else -> white
            }
        }
        assertEquals(ImageInkTone.DARK_INK, TransparentImageContrast.analyzeArgbPixels(dark85))

        val mixed84 = IntArray(101) { i ->
            when {
                i == 0 -> transparent
                i <= 84 -> black
                else -> white
            }
        }
        assertEquals(ImageInkTone.MIXED_INK, TransparentImageContrast.analyzeArgbPixels(mixed84))

        val mixed16 = IntArray(101) { i ->
            when {
                i == 0 -> transparent
                i <= 16 -> black
                else -> white
            }
        }
        assertEquals(ImageInkTone.MIXED_INK, TransparentImageContrast.analyzeArgbPixels(mixed16))

        val light15 = IntArray(101) { i ->
            when {
                i == 0 -> transparent
                i <= 15 -> black
                else -> white
            }
        }
        assertEquals(ImageInkTone.LIGHT_INK, TransparentImageContrast.analyzeArgbPixels(light15))
    }

    @Test
    fun luminanceUsesRec709WeightsAndAlphaWeighting() {
        val transparent = argb(0, 0, 0, 0)
        assertEquals(
            ImageInkTone.LIGHT_INK,
            TransparentImageContrast.analyzeArgbPixels(intArrayOf(transparent, argb(255, 0, 255, 0))),
        )
        assertEquals(
            ImageInkTone.DARK_INK,
            TransparentImageContrast.analyzeArgbPixels(intArrayOf(transparent, argb(255, 255, 0, 0))),
        )
        assertEquals(
            ImageInkTone.DARK_INK,
            TransparentImageContrast.analyzeArgbPixels(intArrayOf(transparent, argb(255, 0, 0, 255))),
        )

        val weighted = intArrayOf(transparent, argb(255, 0, 0, 0), argb(30, 255, 255, 255))
        assertEquals(ImageInkTone.DARK_INK, TransparentImageContrast.analyzeArgbPixels(weighted))
    }

    @Test
    fun resolvePlateColorMatchesThemeContrastMatrix() {
        val colors = ImagePlatePalette.Default

        assertNull(TransparentImageContrast.resolvePlateColor(ImageInkTone.DARK_INK, isDarkSurface = false, colors))
        assertEquals(colors.onDarkSurface, TransparentImageContrast.resolvePlateColor(ImageInkTone.DARK_INK, isDarkSurface = true, colors))

        assertEquals(colors.onLightSurface, TransparentImageContrast.resolvePlateColor(ImageInkTone.LIGHT_INK, isDarkSurface = false, colors))
        assertNull(TransparentImageContrast.resolvePlateColor(ImageInkTone.LIGHT_INK, isDarkSurface = true, colors))

        assertNull(TransparentImageContrast.resolvePlateColor(ImageInkTone.MIXED_INK, isDarkSurface = false, colors))
        assertEquals(colors.onDarkSurface, TransparentImageContrast.resolvePlateColor(ImageInkTone.MIXED_INK, isDarkSurface = true, colors))

        for (tone in listOf(ImageInkTone.OPAQUE, ImageInkTone.EMPTY, null)) {
            assertNull(TransparentImageContrast.resolvePlateColor(tone, isDarkSurface = false, colors))
            assertNull(TransparentImageContrast.resolvePlateColor(tone, isDarkSurface = true, colors))
        }

        assertTrue(contrastRatio(Color.Black, colors.onDarkSurface) >= 4.5f)
        assertTrue(contrastRatio(Color.White, colors.onLightSurface) >= 4.5f)
    }

    @Test
    fun cacheAnalyzesEachKeyOnceAndDoesNotCacheErrors() {
        val calls = AtomicInteger(0)
        val first = TransparentImageContrast.analyzeAndCache("asset-1") {
            calls.incrementAndGet()
            ImageInkTone.DARK_INK
        }
        val second = TransparentImageContrast.analyzeAndCache("asset-1") {
            calls.incrementAndGet()
            ImageInkTone.LIGHT_INK
        }
        assertEquals(ImageInkTone.DARK_INK, first)
        assertEquals(ImageInkTone.DARK_INK, second)
        assertEquals(1, calls.get())
        assertEquals(1, TransparentImageContrast.cacheSize())

        val failed = TransparentImageContrast.analyzeAndCache("asset-err") {
            error("Simulated decode error")
        }
        assertNull(failed)
        assertNull(TransparentImageContrast.getCached("asset-err"))
        assertEquals(1, TransparentImageContrast.cacheSize())
    }
}
