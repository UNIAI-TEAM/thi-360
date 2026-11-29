package vn.unicom.thi360.feature.richcontent

import android.graphics.Bitmap
import android.util.Log
import android.util.TypedValue
import androidx.compose.ui.graphics.toArgb
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import vn.unicom.thi360.core.theme.BrandPalette

/**
 * AC-11 (UNI-2902): on every case with a bold sign, every selected sign gets more ink than the unthickened render
 * and every pixel outside the selected signs' frames (P2-D-97) is identical, in the light and dark palettes, at
 * body size and at 2× font scale. FormulaBitmapEquivalenceInstrumentedTest proves the cached bitmap paints the
 * same strokes.
 */
@RunWith(AndroidJUnit4::class)
class ChargeSignRenderInstrumentedTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val density = context.resources.displayMetrics.density

    private data class Palette(val name: String, val text: Int, val background: Int)

    private val palettes = listOf(
        Palette("light", BrandPalette.DefaultLightColors.text.toArgb(), BrandPalette.DefaultLightColors.bgSurface.toArgb()),
        Palette("dark", BrandPalette.DefaultDarkColors.text.toArgb(), BrandPalette.DefaultDarkColors.bgSurface.toArgb()),
    )

    @Test
    fun selectedSignsGainInkAndNothingElseChanges() {
        val cases = ChargeSignTestSupport.loadCases().cases.filter { case -> case.signs.any { it.bold } }
        assertTrue("R-1 table rows must be in the case file", cases.count { it.id.startsWith("R1-") } >= 11)
        val failures = mutableListOf<String>()
        var checkedSigns = 0
        for (fontScale in listOf(1f, 2f)) {
            val textSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, BODY_TEXT_SP * fontScale, context.resources.displayMetrics)
            for (palette in palettes) {
                val engine = ChargeSignTestSupport.vectorEngine()
                for (case in cases) {
                    val r = ChargeSignTestSupport.render(engine, case, textSizePx, palette.text, palette.background)
                    val tiling = ChargeSignTestSupport.tile(ChargeSignTestSupport.glyphString(r.plainGlyphs), case.glyphs)
                    val boldFrames = case.signs.filter { it.bold }.map { sign ->
                        val glyph = r.plainGlyphs[tiling.appIndexOfWeb[sign.glyphIndex]]
                        ChargeSignTestSupport.signFrame(glyph, r.glyphOrigin(glyph), textSizePx, density)
                    }
                    val label = "${palette.name} x$fontScale ${case.id} ${case.latex}"
                    for (frame in boldFrames) {
                        checkedSigns++
                        val before = ChargeSignTestSupport.inkPixels(r.plainBitmap, frame, palette.background)
                        val after = ChargeSignTestSupport.inkPixels(r.engineBitmap, frame, palette.background)
                        if (after <= before) failures += "$label: sign frame $frame ink $before -> $after"
                    }
                    val outside = ChargeSignTestSupport.differingPixelsOutside(r.engineBitmap, r.plainBitmap, boldFrames)
                    if (outside > 0) failures += "$label: $outside pixels differ outside the bold sign frames"
                    if (fontScale == 1f && case.id in SAVED_CASES) save(r.engineBitmap, "${case.id}-${palette.name}-bold")
                    if (fontScale == 1f && case.id in SAVED_CASES) save(r.plainBitmap, "${case.id}-${palette.name}-plain")
                }
            }
        }
        Log.i(TAG, "cases=${cases.size} checkedSigns=$checkedSigns failures=${failures.size}")
        assertTrue("expected bold signs to check", checkedSigns > 0)
        assertTrue("${failures.size} failures\n" + failures.take(30).joinToString("\n"), failures.isEmpty())
    }

    private fun save(bitmap: Bitmap, name: String) {
        val file = File(RichContentAndroidTestSupport.outputDir("charge-sign"), "$name.png")
        RichContentAndroidTestSupport.savePng(bitmap, file)
        RichContentAndroidTestSupport.mirrorToHostTmp(file, "charge-sign/$name.png")
    }

    private companion object {
        const val TAG = "ChargeSignRender"
        const val BODY_TEXT_SP = 16f
        val SAVED_CASES = setOf("R1-1-1", "R1-1-3", "R1-2-1", "R1-4-1", "R1-6-3", "R1-8-1")
    }
}
