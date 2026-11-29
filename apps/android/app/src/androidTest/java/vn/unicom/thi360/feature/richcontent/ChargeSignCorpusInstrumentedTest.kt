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
import vn.unicom.thi360.feature.richcontent.formula.ChargeSigns
import vn.unicom.thi360.feature.richcontent.formula.DetailedFormulaOutcome
import vn.unicom.thi360.feature.richcontent.formula.FormulaRenderResult
import vn.unicom.thi360.feature.richcontent.formula.KatexGrammarGuard
import vn.unicom.thi360.feature.richcontent.formula.RaTeXDrawable

/**
 * AC-10 (UNI-2902): on every case of contracts/mobile/rich-text/charge-sign-cases.json the engine thickens exactly
 * the signs the web marks bold, observed on drawn pixels. Also proves the `\vphantom` marker prefix changes nothing
 * else: with markers removed, the layout equals RaTeX's own layout without the prefix, for the case file, every
 * formula of formulas.json and author-written `\vphantom`s.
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

    /**
     * With markers removed the display list equals RaTeX's own (a data class: every item plus width, height and
     * depth), so `RaTeXRenderer.draw` paints the same pixels. Where no sign is selected the engine's drawable,
     * strokes included, must also paint exactly what RaTeX alone paints. A formula without `\ce` must have no
     * selected sign, which catches the prefix being applied to it.
     */
    @Test
    fun markerPrefixLeavesEveryLayoutUnchanged() {
        val engine = ChargeSignTestSupport.vectorEngine()
        val inputs = ChargeSignTestSupport.loadCases().cases.map { Triple(it.id, it.latex, it.display) } +
            RichContentAndroidTestSupport.loadFormulaCorpus().entries.mapIndexed { index, entry ->
                Triple("formulas[$index]", entry.latex, entry.display == "block")
            } +
            AUTHOR_VPHANTOM.mapIndexed { index, latex -> Triple("vphantom[$index]", latex, false) }
        val failures = mutableListOf<String>()
        var rendered = 0
        var notRendered = 0
        var drawableCompared = 0
        for ((id, latex, display) in inputs) {
            val formula = ChargeSignTestSupport.formula(latex, display)
            val outcome = engine.renderDetailed(formula, TEXT_SIZE_PX, Color.BLACK)
            val plain = plainLayout(latex, display)
            if (outcome !is DetailedFormulaOutcome.Rendered) {
                notRendered++
                if (plain != null) failures += "$id: engine ${outcome.javaClass.simpleName}, RaTeX alone renders $latex"
                if (latex in AUTHOR_VPHANTOM) failures += "$id: expected to render: $latex"
                continue
            }
            rendered++
            if (plain == null) {
                failures += "$id: engine renders, RaTeX alone does not: $latex"
                continue
            }
            val drawable = outcome.value.drawable as RaTeXDrawable
            if (drawable.renderer.displayList != plain) {
                failures += "$id: layout with markers removed differs from RaTeX alone: $latex"
                continue
            }
            if (!ChargeSigns.appliesTo(latex) && drawable.chargeSigns.isNotEmpty()) {
                failures += "$id: signs selected in a formula without \\ce: $latex"
            }
            if (drawable.chargeSigns.isEmpty()) {
                drawableCompared++
                val differing = differingFromPlain(outcome.value, plain)
                if (differing > 0) failures += "$id: engine drawable differs from RaTeX alone in $differing pixels: $latex"
            }
        }
        Log.i(
            TAG,
            "layout inputs=${inputs.size} rendered=$rendered notRendered=$notRendered " +
                "drawableCompared=$drawableCompared failures=${failures.size}",
        )
        assertTrue("${failures.size} failures\n" + failures.take(30).joinToString("\n"), failures.isEmpty())
    }

    private fun plainLayout(latex: String, display: Boolean): DisplayList? {
        val formulaDisplay = ChargeSignTestSupport.formula(latex, display).display
        if (latex.isBlank() || KatexGrammarGuard.rejectReason(latex, formulaDisplay) != null) return null
        return runCatching { ChargeSignTestSupport.parsePlain(latex, display, Color.BLACK) }.getOrNull()
    }

    private fun differingFromPlain(rendered: FormulaRenderResult.Rendered, plain: DisplayList): Int {
        val plainRenderer = RaTeXRenderer(plain, TEXT_SIZE_PX) { RaTeXFontLoader.getTypeface(it) }
        val w = rendered.width + 2 * EDGE
        val h = rendered.ascent + rendered.descent + 2 * EDGE
        val viaEngine = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        rendered.drawable.setBounds(EDGE, EDGE, EDGE + rendered.width, EDGE + rendered.ascent + rendered.descent)
        rendered.drawable.draw(Canvas(viaEngine))
        val viaPlain = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(viaPlain).apply {
            translate(EDGE.toFloat(), EDGE + rendered.ascent - plainRenderer.heightPx)
            plainRenderer.draw(this)
        }
        return ChargeSignTestSupport.differingPixelsOutside(viaEngine, viaPlain, emptyList())
    }

    private companion object {
        const val TAG = "ChargeSignCorpus"
        const val TEXT_SIZE_PX = 44f
        const val EDGE = 16

        /** Author-written `\vphantom` with a script attached, next to `\ce` and without it (review R1-2, R1-5). */
        val AUTHOR_VPHANTOM = listOf(
            "\\ce{H+} + x\\vphantom{X}^{2}",
            "\\ce{H+} + \\vphantom{\\dfrac12}^{-1}",
            "x\\vphantom{X}^{-}",
            "\\vphantom{\\dfrac{1}{2}}^{+} y",
        )
    }
}
