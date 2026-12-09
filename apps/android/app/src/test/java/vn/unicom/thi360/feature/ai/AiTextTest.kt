package vn.unicom.thi360.feature.ai

import android.text.Spanned
import android.text.style.URLSpan
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine
import vn.unicom.thi360.feature.richcontent.formula.FormulaRenderResult
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine
import vn.unicom.thi360.feature.richcontent.model.FormulaDisplay
import vn.unicom.thi360.feature.richcontent.model.FormulaNotation
import vn.unicom.thi360.feature.richcontent.model.RichBlock
import vn.unicom.thi360.feature.richcontent.model.RichInline

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class AiTextTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun parsesInlineAndBlockMathAndKeepsUnclosedDelimiterAsPlainText() {
        val segments = parseAiTextSegments(
            "Tổng là \\(\\frac{n(n+1)}{2}\\) và khối \\[x^2 + 1 = 0\\] còn \\(chưa đóng",
        )
        assertEquals(
            listOf(
                AiTextSegment.Text("Tổng là "),
                AiTextSegment.Math("\\frac{n(n+1)}{2}", displayMode = false, raw = "\\(\\frac{n(n+1)}{2}\\)"),
                AiTextSegment.Text(" và khối "),
                AiTextSegment.Math("x^2 + 1 = 0", displayMode = true, raw = "\\[x^2 + 1 = 0\\]"),
                AiTextSegment.Text(" còn \\(chưa đóng"),
            ),
            segments,
        )
    }

    @Test
    fun buildsRichDocumentWithFormulaAndChemistryAndLiteralHtmlAndUrls() {
        val doc = buildAiRichDocument(
            "Công thức \\(\\frac{n(n+1)}{2}\\) và \\(\\ce{H2O}\\).\n" +
                "<script>alert(1)</script> https://evil.example javascript:alert(2)\n" +
                "\\[S_n = \\frac{n(n+1)}{2}\\]",
        )
        assertEquals(2, doc.blocks.size)
        val paragraph = doc.blocks[0] as RichBlock.Paragraph
        val formulas = paragraph.inlines.filterIsInstance<RichInline.Formula>()
        assertEquals(2, formulas.size)
        assertEquals("\\frac{n(n+1)}{2}", formulas[0].source)
        assertEquals(FormulaDisplay.Inline, formulas[0].display)
        assertEquals(FormulaNotation.Tex, formulas[0].notation)
        assertEquals("\\ce{H2O}", formulas[1].source)
        assertEquals(FormulaNotation.Ce, formulas[1].notation)

        val literalText = paragraph.inlines.filterIsInstance<RichInline.Text>().joinToString("") { it.text }
        assertTrue(literalText.contains("<script>alert(1)</script>"))
        assertTrue(literalText.contains("https://evil.example"))
        assertTrue(literalText.contains("javascript:alert(2)"))

        val blockFormula = (doc.blocks[1] as RichBlock.FormulaBlock).formula
        assertEquals("S_n = \\frac{n(n+1)}{2}", blockFormula.source)
        assertEquals(FormulaDisplay.Block, blockFormula.display)
    }

    @Test
    fun rendersFormulasThroughFormulaEngineAndNeverLinkifiesScriptOrUrls() {
        val renderedFormulas = mutableListOf<RichInline.Formula>()
        val delegate = SourceBoxFormulaEngine()
        val recordingEngine = object : FormulaEngine {
            override fun render(
                formula: RichInline.Formula,
                textSizePx: Float,
                color: Int,
            ): FormulaRenderResult {
                renderedFormulas.add(formula)
                return delegate.render(formula, textSizePx, color)
            }
        }

        val input = "Kết quả \\(\\frac{n(n+1)}{2}\\) — <script>alert(1)</script> và https://example.test/x"
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                AiText(
                    text = input,
                    formulaEngine = recordingEngine,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(AiTestTags.AI_TEXT).assertExists()
        assertTrue(
            "Expected formula engine to render \\frac{n(n+1)}{2}",
            renderedFormulas.any { it.source == "\\frac{n(n+1)}{2}" && it.display == FormulaDisplay.Inline },
        )

        val rootView = composeRule.activity.window.decorView
        val textViews = collectTextViews(rootView)
        assertTrue("Expected rendered TextView in RichContentView", textViews.isNotEmpty())
        val combinedText = textViews.joinToString("\n") { it.text?.toString().orEmpty() }
        assertTrue("Literal <script> must stay as plain text", combinedText.contains("<script>alert(1)</script>"))
        assertTrue("Literal URL must stay as plain text", combinedText.contains("https://example.test/x"))

        for (tv in textViews) {
            assertEquals("autoLinkMask must be disabled", 0, tv.autoLinkMask)
            assertFalse("linksClickable must be false", tv.linksClickable)
            val spanned = tv.text as? Spanned
            val urlSpans = spanned?.getSpans(0, spanned.length, URLSpan::class.java).orEmpty()
            assertEquals("No URLSpan should be attached to AI text", 0, urlSpans.size)
        }
    }

    private fun collectTextViews(view: View): List<TextView> {
        val result = mutableListOf<TextView>()
        if (view is TextView) {
            result.add(view)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                result.addAll(collectTextViews(view.getChildAt(i)))
            }
        }
        return result
    }
}
