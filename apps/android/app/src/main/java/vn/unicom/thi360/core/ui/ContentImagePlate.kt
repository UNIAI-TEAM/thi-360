package vn.unicom.thi360.core.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.ImagePlateColors
import vn.unicom.thi360.core.theme.ImagePlatePalette
import vn.unicom.thi360.core.theme.Thi360Theme

enum class ImageInkTone {
    OPAQUE,
    EMPTY,
    DARK_INK,
    LIGHT_INK,
    MIXED_INK,
}

object TransparentImageContrast {
    const val ALPHA_VISIBLE_THRESHOLD = 26
    const val LUMINANCE_DARK_THRESHOLD = 0.5
    const val DARK_INK_RATIO_THRESHOLD = 0.85
    const val LIGHT_INK_RATIO_THRESHOLD = 0.15

    private const val MAX_CACHE_ENTRIES = 256
    private val cacheLock = Any()
    private val toneCache = LinkedHashMap<String, ImageInkTone>(64, 0.75f, true)

    fun analyzeArgbPixels(pixels: IntArray): ImageInkTone {
        if (pixels.isEmpty()) return ImageInkTone.EMPTY
        val acc = InkAccumulator()
        acc.consume(pixels, pixels.size)
        return acc.finish()
    }

    fun analyzeBitmap(bitmap: Bitmap): ImageInkTone? = runCatching {
        if (bitmap.isRecycled) return null
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return ImageInkTone.EMPTY
        if (!bitmap.hasAlpha()) return ImageInkTone.OPAQUE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) {
            return null
        }

        val row = IntArray(width)
        val acc = InkAccumulator()
        for (y in 0 until height) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
            acc.consume(row, width)
        }
        acc.finish()
    }.getOrNull()

    fun resolvePlateColor(
        tone: ImageInkTone?,
        isDarkSurface: Boolean,
        colors: ImagePlateColors = ImagePlatePalette.Default,
    ): Color? = when (tone) {
        ImageInkTone.DARK_INK -> if (isDarkSurface) colors.onDarkSurface else null
        ImageInkTone.LIGHT_INK -> if (isDarkSurface) null else colors.onLightSurface
        ImageInkTone.MIXED_INK -> if (isDarkSurface) colors.onDarkSurface else null
        ImageInkTone.OPAQUE,
        ImageInkTone.EMPTY,
        null,
        -> null
    }

    fun getCached(cacheKey: String): ImageInkTone? = synchronized(cacheLock) {
        toneCache[cacheKey]
    }

    fun analyzeAndCache(cacheKey: String, bitmap: Bitmap): ImageInkTone? =
        analyzeAndCache(cacheKey) { analyzeBitmap(bitmap) }

    internal fun analyzeAndCache(
        cacheKey: String,
        analyzer: () -> ImageInkTone?,
    ): ImageInkTone? {
        getCached(cacheKey)?.let { return it }
        val computed = runCatching(analyzer).getOrNull() ?: return null
        synchronized(cacheLock) {
            toneCache[cacheKey] = computed
            if (toneCache.size > MAX_CACHE_ENTRIES) {
                val eldestKey = toneCache.entries.iterator().next().key
                toneCache.remove(eldestKey)
            }
        }
        return computed
    }

    internal fun clearCache() {
        synchronized(cacheLock) {
            toneCache.clear()
        }
    }

    internal fun cacheSize(): Int = synchronized(cacheLock) {
        toneCache.size
    }

    private class InkAccumulator {
        private var hasTransparency = false
        private var darkWeight = 0.0
        private var totalWeight = 0.0

        fun consume(pixels: IntArray, count: Int) {
            for (i in 0 until count) {
                val argb = pixels[i]
                val alpha = (argb ushr 24) and 0xFF
                if (alpha < 255) {
                    hasTransparency = true
                }
                if (alpha >= ALPHA_VISIBLE_THRESHOLD) {
                    val r = ((argb ushr 16) and 0xFF) / 255.0
                    val g = ((argb ushr 8) and 0xFF) / 255.0
                    val b = (argb and 0xFF) / 255.0
                    val luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b
                    val weight = alpha.toDouble()
                    totalWeight += weight
                    if (luminance < LUMINANCE_DARK_THRESHOLD) {
                        darkWeight += weight
                    }
                }
            }
        }

        fun finish(): ImageInkTone {
            if (!hasTransparency) return ImageInkTone.OPAQUE
            if (totalWeight <= 0.0) return ImageInkTone.EMPTY
            val darkRatio = darkWeight / totalWeight
            return when {
                darkRatio >= DARK_INK_RATIO_THRESHOLD -> ImageInkTone.DARK_INK
                darkRatio <= LIGHT_INK_RATIO_THRESHOLD -> ImageInkTone.LIGHT_INK
                else -> ImageInkTone.MIXED_INK
            }
        }
    }
}

private val IMAGE_PLATE_CORNER_RADIUS = 4.dp

@Composable
internal fun ContrastAwareBitmapImage(
    bitmap: Bitmap,
    cacheKey: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    isDarkSurface: Boolean = Thi360Theme.themeMode == ThemeMode.DARK,
    plateColors: ImagePlateColors = Thi360Theme.imagePlateColors,
) {
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    var inkTone by remember(cacheKey, bitmap) {
        mutableStateOf(TransparentImageContrast.getCached(cacheKey))
    }

    LaunchedEffect(cacheKey, bitmap) {
        if (inkTone == null) {
            inkTone = withContext(Dispatchers.Default) {
                TransparentImageContrast.analyzeAndCache(cacheKey, bitmap)
            }
        }
    }

    val plateColor = TransparentImageContrast.resolvePlateColor(
        tone = inkTone,
        isDarkSurface = isDarkSurface,
        colors = plateColors,
    )
    val plateModifier = if (plateColor != null) {
        Modifier.background(plateColor, RoundedCornerShape(IMAGE_PLATE_CORNER_RADIUS))
    } else {
        Modifier
    }

    Image(
        bitmap = imageBitmap,
        contentDescription = contentDescription,
        contentScale = contentScale,
        colorFilter = null,
        modifier = modifier.then(plateModifier),
    )
}
