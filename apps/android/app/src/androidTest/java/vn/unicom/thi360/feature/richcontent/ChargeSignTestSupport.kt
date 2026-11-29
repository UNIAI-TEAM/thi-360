package vn.unicom.thi360.feature.richcontent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.test.platform.app.InstrumentationRegistry
import io.ratex.DisplayItem
import io.ratex.DisplayList
import io.ratex.RaTeXEngine
import io.ratex.RaTeXFontLoader
import io.ratex.RaTeXRenderer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import vn.unicom.thi360.feature.richcontent.formula.FormulaBitmapCache
import vn.unicom.thi360.feature.richcontent.formula.FormulaRenderResult
import vn.unicom.thi360.feature.richcontent.formula.RaTeXDrawable
import vn.unicom.thi360.feature.richcontent.formula.RaTeXFormulaEngine
import vn.unicom.thi360.feature.richcontent.formula.VietnameseGlyphShield
import vn.unicom.thi360.feature.richcontent.model.FormulaDisplay
import vn.unicom.thi360.feature.richcontent.model.RichInline
import vn.unicom.thi360.feature.richcontent.parser.RichHtmlParser

@Serializable
internal data class ChargeSignCaseFile(val version: Int, val cases: List<ChargeSignCase>)

@Serializable
internal data class ChargeSignCase(
    val id: String,
    val latex: String,
    val display: Boolean,
    val glyphs: String,
    val signs: List<ChargeSignSign>,
)

@Serializable
internal data class ChargeSignSign(
    val char: String,
    val bold: Boolean,
    val glyphIndex: Int,
    val script: String,
    val size: String,
    val inArrowLabel: String? = null,
)

/** Web glyph index -> app glyph index, plus web indices whose tile had an equally long rival placement. */
internal data class GlyphTiling(val appIndexOfWeb: IntArray, val ambiguousWeb: Set<Int>)

/** A formula drawn twice at the same place: by the engine under test, and by RaTeX alone without any prefix. */
internal class ChargeSignRendering(
    val case: ChargeSignCase,
    val plain: DisplayList,
    val engineDrawable: RaTeXDrawable,
    val engineBitmap: Bitmap,
    val plainBitmap: Bitmap,
    val plainGlyphs: List<DisplayItem.GlyphPath>,
    val glyphOrigin: (DisplayItem.GlyphPath) -> Pair<Float, Float>,
)

internal object ChargeSignTestSupport {
    private val json = Json { ignoreUnknownKeys = false }
    private const val PAD = 24
    private const val PLUS = 0x2B
    private const val MINUS = 0x2212

    fun loadCases(): ChargeSignCaseFile {
        val text = InstrumentationRegistry.getInstrumentation().context.assets
            .open("rich-text/charge-sign-cases.json")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        return json.decodeFromString<ChargeSignCaseFile>(text)
    }

    fun vectorEngine(): RaTeXFormulaEngine = RaTeXFormulaEngine(
        context = InstrumentationRegistry.getInstrumentation().targetContext,
        maxCacheEntries = 64,
        bitmapCache = null,
    )

    fun rasterEngine(): RaTeXFormulaEngine = RaTeXFormulaEngine(
        context = InstrumentationRegistry.getInstrumentation().targetContext,
        maxCacheEntries = 64,
        bitmapCache = FormulaBitmapCache(maxBytes = 64 * 1024 * 1024),
    )

    fun formula(latex: String, display: Boolean) = RichInline.Formula(
        source = latex,
        display = if (display) FormulaDisplay.Block else FormulaDisplay.Inline,
        notation = RichHtmlParser.detectNotation(latex),
    )

    /** RaTeX without any charge-sign prefix, through the same Vietnamese glyph shield the engine uses. */
    fun parsePlain(latex: String, display: Boolean, color: Int): DisplayList {
        val (shielded, wasShielded) = VietnameseGlyphShield.shield(latex)
        val raw = RaTeXEngine.parseBlocking(shielded, display, color)
        return if (wasShielded) VietnameseGlyphShield.restore(raw) else raw
    }

    fun glyphString(glyphs: List<DisplayItem.GlyphPath>): String =
        buildString { glyphs.forEach { appendCodePoint(it.charCode) } }

    fun isSign(glyph: DisplayItem.GlyphPath) = glyph.charCode == PLUS || glyph.charCode == MINUS

    /**
     * Greedy string tiling: repeatedly takes the longest common run not yet tiled. Unlike a longest common
     * subsequence it survives block moves (RaTeX lists a nuclear prefix's superscript before its subscript,
     * a fraction's numerator before its denominator and `\underset`'s base before its label; KaTeX's DOM is the
     * other way round).
     */
    fun tile(app: String, web: String): GlyphTiling {
        val tiledApp = BooleanArray(app.length)
        val tiledWeb = BooleanArray(web.length)
        val map = IntArray(web.length) { -1 }
        val ambiguous = HashSet<Int>()
        while (true) {
            var best = 0
            val starts = mutableListOf<Pair<Int, Int>>()
            for (i in app.indices) for (j in web.indices) {
                var k = 0
                while (i + k < app.length && j + k < web.length && !tiledApp[i + k] && !tiledWeb[j + k] &&
                    app[i + k] == web[j + k]
                ) {
                    k++
                }
                if (k > best) {
                    best = k
                    starts.clear()
                    starts += i to j
                } else if (k == best && k > 0) {
                    starts += i to j
                }
            }
            if (best == 0) break
            val (i, j) = starts.first()
            if (starts.drop(1).any { (i2, j2) -> j2 == j || i2 == i }) {
                for (k in 0 until best) ambiguous += j + k
            }
            for (k in 0 until best) {
                tiledApp[i + k] = true
                tiledWeb[j + k] = true
                map[j + k] = i + k
            }
        }
        return GlyphTiling(map, ambiguous)
    }

    fun render(
        engine: RaTeXFormulaEngine,
        case: ChargeSignCase,
        textSizePx: Float,
        color: Int,
        background: Int,
    ): ChargeSignRendering {
        val rendered = engine.render(formula(case.latex, case.display), textSizePx, color)
        check(rendered is FormulaRenderResult.Rendered) { "${case.id}: engine did not render ${case.latex}" }
        val drawable = rendered.drawable as RaTeXDrawable
        val plain = parsePlain(case.latex, case.display, color)
        val plainRenderer = RaTeXRenderer(plain, textSizePx) { RaTeXFontLoader.getTypeface(it) }
        val width = rendered.width + PAD * 2
        val height = rendered.ascent + rendered.descent + PAD * 2
        val engineBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(engineBitmap).apply {
            drawColor(background)
            drawable.setBounds(PAD, PAD, PAD + rendered.width, PAD + rendered.ascent + rendered.descent)
            drawable.draw(this)
        }
        val baselineDelta = rendered.ascent - plainRenderer.heightPx
        val plainBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(plainBitmap).apply {
            drawColor(background)
            translate(PAD.toFloat(), PAD + baselineDelta)
            plainRenderer.draw(this)
        }
        val originY = PAD + baselineDelta + plainRenderer.glyphVerticalBleedPx
        return ChargeSignRendering(
            case = case,
            plain = plain,
            engineDrawable = drawable,
            engineBitmap = engineBitmap,
            plainBitmap = plainBitmap,
            plainGlyphs = plain.items.filterIsInstance<DisplayItem.GlyphPath>(),
            glyphOrigin = { g -> (PAD + g.x * textSizePx).toFloat() to (originY + g.y * textSizePx).toFloat() },
        )
    }

    /**
     * P2-D-97: the frame of a sign is its geometric glyph box (from the font's glyph bounds, not from the drawn
     * image), grown by half the stroke width `max(0.03 × glyph size, 0.5 dp)` on each side, then by 1 px.
     */
    fun signFrame(glyph: DisplayItem.GlyphPath, origin: Pair<Float, Float>, textSizePx: Float, density: Float): Rect {
        val glyphSize = textSizePx * glyph.scale.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = RaTeXFontLoader.getTypeface(glyph.font)
            textSize = glyphSize
        }
        val text = String(Character.toChars(glyph.charCode))
        val bounds = Rect()
        paint.getTextBounds(text, 0, text.length, bounds)
        val halfStroke = max(0.03f * glyphSize, 0.5f * density) / 2f
        val box = RectF(bounds)
        box.offset(origin.first, origin.second)
        box.inset(-halfStroke - 1f, -halfStroke - 1f)
        return Rect(floor(box.left).toInt(), floor(box.top).toInt(), ceil(box.right).toInt(), ceil(box.bottom).toInt())
    }

    fun inkPixels(bitmap: Bitmap, frame: Rect, background: Int): Int {
        var ink = 0
        for (y in max(0, frame.top) until minOf(bitmap.height, frame.bottom)) {
            for (x in max(0, frame.left) until minOf(bitmap.width, frame.right)) {
                if (bitmap.getPixel(x, y) != background) ink++
            }
        }
        return ink
    }

    /** Pixels that differ between the two bitmaps and lie outside every frame in [excluded]. */
    fun differingPixelsOutside(a: Bitmap, b: Bitmap, excluded: List<Rect>): Int {
        val w = a.width
        val h = a.height
        val pa = IntArray(w * h).also { a.getPixels(it, 0, w, 0, 0, w, h) }
        val pb = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        var differing = 0
        for (index in pa.indices) {
            if (pa[index] == pb[index]) continue
            val x = index % w
            val y = index / w
            if (excluded.none { it.contains(x, y) }) differing++
        }
        return differing
    }

    fun differingPixelsInside(a: Bitmap, b: Bitmap, frame: Rect, excluded: List<Rect>): Int {
        var differing = 0
        for (y in max(0, frame.top) until minOf(a.height, frame.bottom)) {
            for (x in max(0, frame.left) until minOf(a.width, frame.right)) {
                if (a.getPixel(x, y) != b.getPixel(x, y) && excluded.none { it.contains(x, y) }) differing++
            }
        }
        return differing
    }
}
