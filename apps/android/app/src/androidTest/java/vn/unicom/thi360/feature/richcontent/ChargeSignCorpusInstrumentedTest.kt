package vn.unicom.thi360.feature.richcontent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.ratex.DisplayList
import io.ratex.RaTeXFontLoader
import io.ratex.RaTeXRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import vn.unicom.thi360.feature.richcontent.formula.DetailedFormulaOutcome
import vn.unicom.thi360.feature.richcontent.formula.KatexGrammarGuard
import vn.unicom.thi360.feature.richcontent.formula.RaTeXDrawable

/**
 * AC-10 (UNI-2902): on every case of contracts/mobile/rich-text/charge-sign-cases.json the engine thickens exactly
 * the signs the web marks bold, observed on drawn pixels. Also proves the `\vphantom` marker prefix changes nothing
 * else: with markers removed, the layout equals RaTeX's own layout without the prefix, for the case file and for
 * every formula of formulas.json.
 */
@RunWith(AndroidJUnit4::class)
class ChargeSignCorpusInstrumentedTest {

    private val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density

    @Test
    fun engineThickensExactlyTheWebBoldSigns() {
        val cases = ChargeSignTestSupport.loadCases().cases
        assertEquals(868, cases.size)
        val engine = ChargeSignTestSupport.vectorEngine()
        val failures = mutableListOf<String>()
        var boldChecked = 0
        var plainChecked = 0
        for (case in cases) {
            val r = ChargeSignTestSupport.render(engine, case, TEXT_SIZE_PX, Color.BLACK, Color.WHITE)
            val app = ChargeSignTestSupport.glyphString(r.plainGlyphs)
            val tiling = ChargeSignTestSupport.tile(app, case.glyphs)
            val frames = mutableMapOf<Int, Pair<Boolean, android.graphics.Rect>>()
            for (sign in case.signs) {
                val appIndex = tiling.appIndexOfWeb[sign.glyphIndex]
                if (appIndex < 0 || sign.glyphIndex in tiling.ambiguousWeb) {
                    failures += "${case.id}: web sign #${sign.glyphIndex} has no unambiguous app glyph ($app | ${case.glyphs})"
                    continue
                }
                val glyph = r.plainGlyphs[appIndex]
                if (!ChargeSignTestSupport.isSign(glyph)) {
                    failures += "${case.id}: web sign #${sign.glyphIndex} tiled onto U+%04X".format(glyph.charCode)
                    continue
                }
                frames[appIndex] = sign.bold to ChargeSignTestSupport.signFrame(glyph, r.glyphOrigin(glyph), TEXT_SIZE_PX, density)
            }
            val appSigns = r.plainGlyphs.indices.filter { ChargeSignTestSupport.isSign(r.plainGlyphs[it]) }
            if (appSigns.toSet() != frames.keys) {
                failures += "${case.id}: app sign glyphs $appSigns, tiled web signs ${frames.keys.sorted()}"
            }
            val boldFrames = frames.values.filter { it.first }.map { it.second }
            for ((appIndex, entry) in frames) {
                val (bold, frame) = entry
                if (bold) {
                    boldChecked++
                    val before = ChargeSignTestSupport.inkPixels(r.plainBitmap, frame, Color.WHITE)
                    val after = ChargeSignTestSupport.inkPixels(r.engineBitmap, frame, Color.WHITE)
                    if (after <= before) failures += "${case.id}: bold sign glyph #$appIndex ink $before -> $after"
                } else {
                    plainChecked++
                    val changed = ChargeSignTestSupport.differingPixelsInside(r.engineBitmap, r.plainBitmap, frame, boldFrames)
                    if (changed > 0) failures += "${case.id}: regular sign glyph #$appIndex changed $changed pixels"
                }
            }
            val outside = ChargeSignTestSupport.differingPixelsOutside(r.engineBitmap, r.plainBitmap, boldFrames)
            if (outside > 0) failures += "${case.id}: $outside pixels differ outside the bold sign frames"
        }
        Log.i(TAG, "cases=${cases.size} boldChecked=$boldChecked regularChecked=$plainChecked failures=${failures.size}")
        assertEquals("bold signs of the case file", 436, boldChecked)
        assertEquals("regular signs of the case file", 1715 - 436, plainChecked)
        assertTrue("${failures.size} failures\n" + failures.take(30).joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun markerPrefixLeavesEveryLayoutUnchanged() {
        val engine = ChargeSignTestSupport.vectorEngine()
        val inputs = ChargeSignTestSupport.loadCases().cases.map { Triple(it.id, it.latex, it.display) } +
            RichContentAndroidTestSupport.loadFormulaCorpus().entries.mapIndexed { index, entry ->
                Triple("formulas[$index]", entry.latex, entry.display == "block")
            }
        val failures = mutableListOf<String>()
        var rendered = 0
        var notRendered = 0
        for ((id, latex, display) in inputs) {
            val formula = ChargeSignTestSupport.formula(latex, display)
            val outcome = engine.renderDetailed(formula, TEXT_SIZE_PX, Color.BLACK)
            val plain = plainLayout(latex, display)
            if (outcome !is DetailedFormulaOutcome.Rendered) {
                notRendered++
                if (plain != null) failures += "$id: engine ${outcome.javaClass.simpleName}, RaTeX alone renders $latex"
                continue
            }
            rendered++
            if (plain == null) {
                failures += "$id: engine renders, RaTeX alone does not: $latex"
                continue
            }
            val renderer = (outcome.value.drawable as RaTeXDrawable).renderer
            if (renderer.displayList != plain) {
                failures += "$id: layout with markers removed differs from RaTeX alone: $latex"
                continue
            }
            val differing = differingRendererPixels(renderer, RaTeXRenderer(plain, TEXT_SIZE_PX) { RaTeXFontLoader.getTypeface(it) })
            if (differing > 0) failures += "$id: $differing pixels differ from RaTeX alone: $latex"
        }
        Log.i(TAG, "layout inputs=${inputs.size} rendered=$rendered notRendered=$notRendered failures=${failures.size}")
        assertTrue("${failures.size} failures\n" + failures.take(30).joinToString("\n"), failures.isEmpty())
    }

    private fun plainLayout(latex: String, display: Boolean): DisplayList? {
        val formulaDisplay = ChargeSignTestSupport.formula(latex, display).display
        if (latex.isBlank() || KatexGrammarGuard.rejectReason(latex, formulaDisplay) != null) return null
        return runCatching { ChargeSignTestSupport.parsePlain(latex, display, Color.BLACK) }.getOrNull()
    }

    private fun differingRendererPixels(a: RaTeXRenderer, b: RaTeXRenderer): Int {
        val w = kotlin.math.ceil(a.widthPx).toInt() + 2 * EDGE
        val h = kotlin.math.ceil(a.totalHeightPx).toInt() + 2 * EDGE
        fun draw(renderer: RaTeXRenderer) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply {
                translate(EDGE.toFloat(), EDGE.toFloat())
                renderer.draw(this)
            }
        }
        val pa = IntArray(w * h).also { draw(a).getPixels(it, 0, w, 0, 0, w, h) }
        val pb = IntArray(w * h).also { draw(b).getPixels(it, 0, w, 0, 0, w, h) }
        return pa.indices.count { pa[it] != pb[it] }
    }

    private companion object {
        const val TAG = "ChargeSignCorpus"
        const val TEXT_SIZE_PX = 44f
        const val EDGE = 16
    }
}
