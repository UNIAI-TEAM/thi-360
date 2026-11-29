package vn.unicom.thi360.feature.richcontent.formula

import io.ratex.DisplayItem
import io.ratex.DisplayList
import kotlin.math.abs
import kotlin.math.max

internal data class ChargeSignLayout(
    val displayList: DisplayList,
    val chargeSigns: List<DisplayItem.GlyphPath>,
)

/**
 * R-1 of docs/specs/2026-11-29-dau-dien-tich-dam.md on RaTeX's flat display list.
 *
 * RaTeX exposes no parse tree, but its mhchem output (`{\vphantom{X}}^{…}` for a charge) goes through the
 * macro expander, so redefining `\vphantom` makes every mhchem anchor emit a zero-size `Line` in a marker
 * colour. Unlike a glyph marker, an empty `\rule` leaves width, height, depth and every other item unchanged.
 */
internal object ChargeSigns {
    private val CE_COMMAND = Regex("""\\ce(?![A-Za-z])""")
    private const val MARKER_RGB = 0x010203
    private const val EPS = 1e-6
    private const val PLUS = 0x2B
    private const val MINUS = 0x2212

    fun appliesTo(latex: String): Boolean = CE_COMMAND.containsMatchIn(latex)

    /**
     * The body is one group so the redefined `\vphantom` stays one atom and a script written after it still
     * attaches to the phantom. The colour has no `#`, which a TeX macro body reads as a parameter.
     */
    fun markedSource(latex: String): String =
        "\\let\\thiChargeVphantom\\vphantom" +
            "\\renewcommand{\\vphantom}[1]{{\\thiChargeVphantom{#1}\\textcolor{%06X}{\\rule{0pt}{0pt}}}}".format(MARKER_RGB) +
            latex

    /**
     * Removes the anchor markers and picks every `+`/`−` glyph that sits above the baseline of a charge anchor
     * and is smaller than the anchor's base glyph (so it belongs to that anchor's scripts). An anchor counts only
     * when a base glyph precedes it on the same baseline; mhchem's other `\vphantom`s (nuclear prefixes,
     * alignment copies) have none.
     */
    fun select(marked: DisplayList): ChargeSignLayout {
        val items = ArrayList<DisplayItem>(marked.items.size)
        val signs = ArrayList<DisplayItem.GlyphPath>()
        var base: DisplayItem.GlyphPath? = null
        var anchorBase: DisplayItem.GlyphPath? = null
        var anchorY = 0.0
        for (item in marked.items) {
            if (item is DisplayItem.Line && item.isMarker()) {
                anchorBase = base?.takeIf { abs(it.y - item.y) < EPS }
                anchorY = item.y
                continue
            }
            items += item
            if (item !is DisplayItem.GlyphPath) {
                anchorBase = null
                base = null
                continue
            }
            val anchor = anchorBase
            if (anchor != null && item.scale < anchor.scale - EPS) {
                if (item.y < anchorY - EPS && (item.charCode == PLUS || item.charCode == MINUS)) signs += item
            } else {
                anchorBase = null
                base = item
            }
        }
        val displayList = if (items.size == marked.items.size) marked else marked.copy(items = items)
        return ChargeSignLayout(displayList, signs)
    }

    fun strokeWidthPx(glyphSizePx: Float, density: Float): Float = max(0.03f * glyphSizePx, 0.5f * density)

    private fun DisplayItem.Line.isMarker(): Boolean =
        width == 0.0 && thickness == 0.0 &&
            color.r.isChannel(MARKER_RGB shr 16) && color.g.isChannel(MARKER_RGB shr 8) && color.b.isChannel(MARKER_RGB)

    private fun Float.isChannel(rgb: Int): Boolean = abs(this * 255f - (rgb and 0xFF)) < 0.5f
}
