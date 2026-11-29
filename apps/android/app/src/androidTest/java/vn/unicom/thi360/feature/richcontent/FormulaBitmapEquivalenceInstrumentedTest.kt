package vn.unicom.thi360.feature.richcontent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Log
import android.util.TypedValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import vn.unicom.thi360.feature.richcontent.formula.DetailedFormulaOutcome
import vn.unicom.thi360.feature.richcontent.formula.FormulaBitmapCache
import vn.unicom.thi360.feature.richcontent.formula.RaTeXDrawable
import vn.unicom.thi360.feature.richcontent.formula.RaTeXFormulaEngine
import vn.unicom.thi360.feature.richcontent.model.FormulaDisplay
import vn.unicom.thi360.feature.richcontent.model.RichInline
import vn.unicom.thi360.feature.richcontent.parser.RichHtmlParser

@RunWith(AndroidJUnit4::class)
class FormulaBitmapEquivalenceInstrumentedTest {

    @Test
    fun rasterBitmapNeverClipsInkAndMatchesVectorDrawAtFontScale1() = verifyCorpusAtFontScale(1.0f)

    @Test
    fun rasterBitmapNeverClipsInkAndMatchesVectorDrawAtFontScale2() = verifyCorpusAtFontScale(2.0f)

    private fun verifyCorpusAtFontScale(fontScale: Float) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = RaTeXFormulaEngine(
            context = context,
            maxCacheEntries = 64,
            bitmapCache = FormulaBitmapCache(maxBytes = 64 * 1024 * 1024),
        )
        val uncachedEngine = RaTeXFormulaEngine(context = context, maxCacheEntries = 64, bitmapCache = null)
        val textSizePx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            BODY_TEXT_SP * fontScale,
            context.resources.displayMetrics,
        )
        val failures = mutableListOf<String>()
        var compared = 0
        var vectorOnly = 0
        var withoutSigns = 0

        for (entry in RichContentAndroidTestSupport.loadFormulaCorpus().entries) {
            val formula = RichInline.Formula(
                source = entry.latex,
                display = if (entry.display == "block") FormulaDisplay.Block else FormulaDisplay.Inline,
                notation = RichHtmlParser.detectNotation(entry.latex),
            )
            val outcome = engine.renderDetailed(formula, textSizePx, Color.BLACK)
            if (outcome !is DetailedFormulaOutcome.Rendered) continue
            val drawable = outcome.value.drawable as RaTeXDrawable
            val raster = drawable.warmBitmap()
            if (raster == null) {
                vectorOnly += 1
                continue
            }
            compared += 1

            val inkOnRing = ringInkPixels(raster)
            if (inkOnRing > 0) {
                failures += "${entry.latex}: $inkOnRing ink pixels on the outer 1 px ring of the padded bitmap"
            }

            val pad = drawable.bitmapPadPx
            val viaBitmap = Bitmap.createBitmap(raster.width, raster.height, Bitmap.Config.ARGB_8888)
            drawable.setBounds(pad, pad, pad + drawable.intrinsicWidth, pad + drawable.intrinsicHeight)
            drawable.draw(Canvas(viaBitmap))

            val uncached = uncachedEngine.renderDetailed(formula, textSizePx, Color.BLACK)
            if (uncached !is DetailedFormulaOutcome.Rendered) {
                failures += "${entry.latex}: renders with the bitmap cache, not without it"
                continue
            }
            val viaUncachedDraw = Bitmap.createBitmap(raster.width, raster.height, Bitmap.Config.ARGB_8888)
            val reference = uncached.value
            reference.drawable.setBounds(pad, pad, pad + reference.width, pad + reference.ascent + reference.descent)
            reference.drawable.draw(Canvas(viaUncachedDraw))
            val differing = differingPixels(viaBitmap, viaUncachedDraw)
            if (differing > 0) {
                failures += "${entry.latex}: bitmap path differs from the uncached draw in $differing pixels"
            }

            if (drawable.chargeSigns.isEmpty()) {
                withoutSigns += 1
                val viaVector = Bitmap.createBitmap(raster.width, raster.height, Bitmap.Config.ARGB_8888)
                Canvas(viaVector).apply {
                    translate(pad.toFloat(), pad + outcome.value.ascent - drawable.renderer.heightPx)
                    drawable.renderer.draw(this)
                }
                val differingFromRenderer = differingPixels(viaBitmap, viaVector)
                if (differingFromRenderer > 0) {
                    failures += "${entry.latex}: bitmap path differs from renderer.draw in $differingFromRenderer pixels"
                }
            }
        }

        Log.i(
            TAG,
            "fontScale=$fontScale textSizePx=$textSizePx compared=$compared withoutSigns=$withoutSigns vectorOnly=$vectorOnly",
        )
        assertTrue("Expected the corpus to exercise the raster path", compared > 0)
        assertTrue("Expected formulas with and without charge signs", withoutSigns in 1 until compared)
        assertTrue(
            "fontScale=$fontScale: ${failures.size} formulas differ\n" + failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    private fun ringInkPixels(bitmap: Bitmap): Int {
        val w = bitmap.width
        val h = bitmap.height
        var ink = 0
        for (x in 0 until w) {
            if (Color.alpha(bitmap.getPixel(x, 0)) != 0) ink += 1
            if (h > 1 && Color.alpha(bitmap.getPixel(x, h - 1)) != 0) ink += 1
        }
        for (y in 1 until h - 1) {
            if (Color.alpha(bitmap.getPixel(0, y)) != 0) ink += 1
            if (w > 1 && Color.alpha(bitmap.getPixel(w - 1, y)) != 0) ink += 1
        }
        return ink
    }

    private fun differingPixels(a: Bitmap, b: Bitmap): Int {
        val pa = IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        val pb = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return pa.indices.count { pa[it] != pb[it] }
    }

    private companion object {
        const val TAG = "FormulaBitmapEquivalence"
        const val BODY_TEXT_SP = 16f
    }
}
