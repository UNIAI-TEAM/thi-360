package vn.unicom.thi360.feature.richcontent

import io.ratex.DisplayItem
import io.ratex.DisplayList
import io.ratex.RaTeXColor
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.feature.richcontent.formula.ChargeSigns

/**
 * The display lists below are RaTeX 0.1.16 output for the marked source (`ChargeSigns.markedSource`), recorded on
 * the API 34 emulator (reports/RT-3A/spike.md); the device-side proof over all 868 cases is
 * ChargeSignCorpusInstrumentedTest.
 */
class ChargeSignSelectionTest {

    private val black = RaTeXColor(0f, 0f, 0f, 1f)
    private val marker = 0x010203
    private val markerColor = RaTeXColor(1f / 255f, 2f / 255f, 3f / 255f, 1f)

    private fun g(char: Char, x: Double, y: Double, scale: Double) =
        DisplayItem.GlyphPath(x, y, scale, "Main-Regular", char.code, emptyList(), black)

    private fun mark(x: Double, y: Double) = DisplayItem.Line(x, y, 0.0, 0.0, markerColor, false)

    private fun list(vararg items: DisplayItem) = DisplayList(10.0, 1.0, 0.3, items.toList())

    private fun boldOf(marked: DisplayList): List<String> =
        ChargeSigns.select(marked, marker).chargeSigns.map { "${it.charCode.toChar()}@${it.x}" }

    @Test
    fun ionChargeIsSelected() {
        val na = list(g('N', 0.0, 0.845, 1.0), g('a', 0.75, 0.845, 1.0), mark(1.25, 0.845), g('+', 1.25, 0.408, 0.7))
        assertEquals(listOf("+@1.25"), boldOf(na))
    }

    @Test
    fun subscriptAnchorBeforeTheChargeDoesNotStopSelection() {
        val so4 = list(
            g('S', 0.0, 0.887, 1.0), g('O', 0.556, 0.887, 1.0),
            mark(1.333, 0.887), g('4', 1.333, 1.037, 0.7),
            mark(1.733, 0.887), g('2', 1.733, 0.451, 0.7), g('−', 2.083, 0.451, 0.7),
        )
        assertEquals(listOf("−@2.083"), boldOf(so4))
    }

    @Test
    fun nuclearPrefixSubscriptStaysRegularAndTrailingChargeIsBold() {
        val neutronMinus = list(
            mark(0.0, 0.887), mark(0.944, 0.887), mark(0.944, 0.451), g('0', 0.594, 0.451, 0.7),
            mark(0.944, 1.134), g('−', 0.05, 1.134, 0.7), g('1', 0.594, 1.134, 0.7),
            g('n', 0.994, 0.887, 1.0), mark(1.55, 0.887), g('−', 1.55, 0.451, 0.7),
        )
        assertEquals(listOf("−@1.55"), boldOf(neutronMinus))
    }

    @Test
    fun equationPlusAndBondMinusStayRegular() {
        val equation = list(
            g('C', 0.0, 0.887, 1.0), g('u', 0.722, 0.887, 1.0), mark(1.278, 0.887),
            g('2', 1.278, 0.451, 0.7), g('+', 1.628, 0.451, 0.7),
            g('+', 2.444, 0.887, 1.0), g('2', 3.444, 0.887, 1.0), g('O', 4.111, 0.887, 1.0),
            g('H', 4.889, 0.887, 1.0), mark(5.639, 0.887), g('−', 5.639, 0.451, 0.7),
            g('−', 6.2, 0.887, 1.0), g('C', 6.9, 0.887, 1.0),
        )
        assertEquals(listOf("+@1.628", "−@5.639"), boldOf(equation))
    }

    @Test
    fun chargeInsideAnArrowLabelIsBold() {
        val arrow = list(
            g('A', 0.0, 1.215, 1.0),
            DisplayItem.Path(1.028, 0.965, emptyList(), true, black),
            g('H', 1.378, 0.593, 0.7), mark(1.903, 0.593), g('+', 1.903, 0.292, 0.5),
            g('B', 2.969, 1.215, 1.0),
        )
        assertEquals(listOf("+@1.903"), boldOf(arrow))
    }

    @Test
    fun anchorWithoutBaseGlyphAfterLabelPrefixIsIgnored() {
        val label = list(
            g('0', 8.5556, 1.7007, 0.7), mark(9.0422, 1.7007), mark(9.3345, 1.7007), mark(9.3345, 1.4593),
            g('o', 9.0922, 1.4593, 0.5), mark(9.3345, 1.9187), g('C', 9.3845, 1.7007, 0.7),
            g('4', 10.5179, 1.1003, 1.0), g('+', 12.9345, 1.1003, 1.0),
        )
        assertEquals(emptyList<String>(), boldOf(label))
    }

    @Test
    fun hyphenAndUnanchoredExponentAreNotSigns() {
        val pu = list(g('1', 0.0, 0.814, 1.0), g('0', 0.5, 0.814, 1.0), g('−', 1.0, 0.451, 0.7), g('3', 1.544, 0.451, 0.7))
        assertEquals(emptyList<String>(), boldOf(pu))
        val hyphen = list(g('n', 0.0, 0.8, 1.0), mark(0.5, 0.8), g('-', 0.5, 0.4, 0.7))
        assertEquals(emptyList<String>(), boldOf(hyphen))
    }

    @Test
    fun markersAreRemovedAndOtherItemsKeptInOrder() {
        val fractionBar = DisplayItem.Line(0.0, 0.5, 2.0, 0.04, black, false)
        val marked = list(g('N', 0.0, 0.845, 1.0), mark(0.75, 0.845), fractionBar, g('+', 0.75, 0.408, 0.7))
        val layout = ChargeSigns.select(marked, marker)
        assertEquals(listOf(marked.items[0], fractionBar, marked.items[3]), layout.displayList.items)
        assertEquals(marked.width, layout.displayList.width, 0.0)
        val unmarked = list(g('x', 0.0, 0.8, 1.0))
        assertSame(unmarked, ChargeSigns.select(unmarked, marker).displayList)
    }

    @Test
    fun markerColourNeverEqualsTheTextColour() {
        assertEquals(0x010203, ChargeSigns.markerRgb(0xFF11181C.toInt()))
        assertEquals(0x030201, ChargeSigns.markerRgb(0xFF010203.toInt()))
        val other = RaTeXColor(3f / 255f, 2f / 255f, 1f / 255f, 1f)
        val marked = list(g('N', 0.0, 0.845, 1.0), DisplayItem.Line(0.75, 0.845, 0.0, 0.0, other, false), g('+', 0.75, 0.408, 0.7))
        assertEquals(emptyList<String>(), boldOf(marked))
        assertEquals(1, ChargeSigns.select(marked, 0x030201).chargeSigns.size)
        assertTrue(ChargeSigns.markedSource("\\ce{Na+}", 0x030201).contains("#030201"))
    }

    @Test
    fun strokeWidthFollowsTheSpec() {
        assertEquals(1.3125f, ChargeSigns.strokeWidthPx(30.8f, 2.625f), 1e-6f)
        assertEquals(3.0f, ChargeSigns.strokeWidthPx(100f, 2.625f), 1e-6f)
    }

    @Test
    fun onlyFormulasWithCeTakeTheMarkerPrefix() {
        assertTrue(ChargeSigns.appliesTo("\\ce{Na+}"))
        assertTrue(ChargeSigns.appliesTo("E^\\circ_{\\ce{Cu^2+/Cu}}"))
        assertFalse(ChargeSigns.appliesTo("\\pu{10^-3 mol}"))
        assertFalse(ChargeSigns.appliesTo("\\cent + x^{-1}"))
        assertFalse(ChargeSigns.appliesTo("x^{-1}"))

        val repoRoot = ContractFixtureLoader.openApiSpecFile().canonicalFile.parentFile!!.parentFile!!.parentFile!!
        val corpus = Json.parseToJsonElement(File(repoRoot, "contracts/mobile/rich-text/formulas.json").readText())
        val entries = corpus.jsonObject.getValue("entries").jsonArray.map { it.jsonObject }
        val latexes = entries.map { entry ->
            entry.getValue("latex").jsonPrimitive.content.takeIf { entry.getValue("katexRenders").jsonPrimitive.content == "true" }
        }
        val cases = Json.parseToJsonElement(File(repoRoot, "contracts/mobile/rich-text/charge-sign-cases.json").readText())
            .jsonObject.getValue("cases").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
        val webCeEntries = cases.filter { it.startsWith("F-") }.map { it.removePrefix("F-").toInt() }.toSet()
        val appCeEntries = latexes.indices.filter { latexes[it]?.let(ChargeSigns::appliesTo) == true }.toSet()
        assertEquals("renderable formulas.json entries that take the marker prefix = the web's \\ce entries", webCeEntries, appCeEntries)
    }
}
