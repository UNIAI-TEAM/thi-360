package vn.unicom.thi360.feature.richcontent.ui

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.PrecomputedText
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.SpannedString
import android.text.TextPaint
import android.text.style.LineHeightSpan
import android.text.style.MetricAffectingSpan
import android.text.style.ReplacementSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import androidx.compose.ui.graphics.toArgb
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine
import vn.unicom.thi360.feature.richcontent.formula.FormulaRenderResult
import vn.unicom.thi360.feature.richcontent.formula.RaTeXDrawable
import vn.unicom.thi360.feature.richcontent.model.RichBlock
import vn.unicom.thi360.feature.richcontent.model.RichInline
import vn.unicom.thi360.feature.richcontent.model.RichParseOptions
import vn.unicom.thi360.feature.richcontent.model.resolveBlankNumber
import vn.unicom.thi360.feature.richcontent.model.RichTextStyle
import vn.unicom.thi360.feature.richcontent.parser.RichHtmlParser

class RaTeXSpan(
    val rendered: FormulaRenderResult.Rendered,
    val latexSource: String,
) : ReplacementSpan() {
    override fun getSize(
        paint: Paint,
        text: CharSequence?,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int {
        if (fm != null) {
            val base = paint.fontMetricsInt
            fm.ascent = min(base.ascent, -rendered.ascent)
            fm.descent = max(base.descent, rendered.descent)
            fm.top = min(base.top, fm.ascent)
            fm.bottom = max(base.bottom, fm.descent)
        }
        return rendered.width
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence?,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        val save = canvas.save()
        canvas.translate(x, (y - rendered.ascent).toFloat())
        rendered.drawable.setBounds(0, 0, rendered.width, rendered.ascent + rendered.descent)
        rendered.drawable.draw(canvas)
        canvas.restoreToCount(save)
    }
}

class FormulaFallbackSpan(
    val source: String,
    val fgColor: Int,
    val bgColor: Int,
    val borderColor: Int,
    private val density: Float,
) : ReplacementSpan() {
    private fun configureMonoPaint(base: Paint): Paint = Paint(base).apply {
        typeface = Typeface.MONOSPACE
        textSize = base.textSize * 0.85f
        color = fgColor
    }

    private fun padX(): Float = 6f * density
    private fun padY(): Float = 2f * density

    override fun getSize(
        paint: Paint,
        text: CharSequence?,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int {
        val mono = configureMonoPaint(paint)
        if (fm != null) {
            val base = paint.fontMetricsInt
            val monoFm = mono.fontMetricsInt
            val vPad = ceil(padY().toDouble()).toInt()
            fm.ascent = min(base.ascent, monoFm.ascent - vPad)
            fm.descent = max(base.descent, monoFm.descent + vPad)
            fm.top = min(base.top, fm.ascent)
            fm.bottom = max(base.bottom, fm.descent)
        }
        return ceil((mono.measureText(source) + padX() * 2f).toDouble()).toInt()
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence?,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        val mono = configureMonoPaint(paint)
        val monoFm = mono.fontMetrics
        val width = mono.measureText(source) + padX() * 2f
        val rectTop = y + monoFm.ascent - padY()
        val rectBottom = y + monoFm.descent + padY()
        val rect = RectF(x, rectTop, x + width, rectBottom)
        val radius = 4f * density

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bgColor
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = borderColor
            style = Paint.Style.STROKE
            strokeWidth = max(1f, density)
        }
        canvas.drawRoundRect(rect, radius, radius, bgPaint)
        canvas.drawRoundRect(rect, radius, radius, borderPaint)
        canvas.drawText(source, x + padX(), y.toFloat(), mono)
    }
}

class BlankChipSpan(
    val chipText: String,
    val fgColor: Int,
    val bgColor: Int,
    val borderColor: Int,
    private val density: Float,
) : ReplacementSpan() {
    private fun configureChipPaint(base: Paint): Paint = Paint(base).apply {
        typeface = Typeface.create(base.typeface, Typeface.BOLD)
        textSize = base.textSize * 0.85f
        color = fgColor
    }

    private fun padX(): Float = 8f * density
    private fun padY(): Float = 2f * density

    override fun getSize(
        paint: Paint,
        text: CharSequence?,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int {
        val chipPaint = configureChipPaint(paint)
        if (fm != null) {
            val base = paint.fontMetricsInt
            val chipFm = chipPaint.fontMetricsInt
            val vPad = ceil(padY().toDouble()).toInt()
            fm.ascent = min(base.ascent, chipFm.ascent - vPad)
            fm.descent = max(base.descent, chipFm.descent + vPad)
            fm.top = min(base.top, fm.ascent)
            fm.bottom = max(base.bottom, fm.descent)
        }
        return ceil((chipPaint.measureText(chipText) + padX() * 2f).toDouble()).toInt()
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence?,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        val chipPaint = configureChipPaint(paint)
        val chipFm = chipPaint.fontMetrics
        val width = chipPaint.measureText(chipText) + padX() * 2f
        val rect = RectF(x, y + chipFm.ascent - padY(), x + width, y + chipFm.descent + padY())
        val radius = 6f * density

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bgColor
            style = Paint.Style.FILL
        }
        val stroke = max(1f, density)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = borderColor
            style = Paint.Style.STROKE
            strokeWidth = stroke
            pathEffect = DashPathEffect(floatArrayOf(4f * density, 3f * density), 0f)
        }
        canvas.drawRoundRect(rect, radius, radius, bgPaint)
        canvas.drawRoundRect(rect, radius, radius, borderPaint)
        canvas.drawText(chipText, x + padX(), y.toFloat(), chipPaint)
    }
}

class LabeledUnderlineSpan(
    val label: Char,
    val textColor: Int,
    val accentColor: Int,
    private val density: Float,
) : ReplacementSpan() {
    private fun configureLabelPaint(base: Paint): Paint = Paint(base).apply {
        typeface = Typeface.create(base.typeface, Typeface.BOLD)
        textSize = max(11f * density, base.textSize * 0.68f)
        color = accentColor
        textAlign = Paint.Align.CENTER
    }

    override fun getSize(
        paint: Paint,
        text: CharSequence?,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int {
        val labelPaint = configureLabelPaint(paint)
        val segmentWidth = if (text != null && end > start) paint.measureText(text, start, end) else 0f
        val labelWidth = labelPaint.measureText(label.toString())
        val width = ceil(max(segmentWidth, labelWidth).toDouble()).toInt()
        if (fm != null) {
            val base = paint.fontMetricsInt
            val labelFm = labelPaint.fontMetricsInt
            val underlineGap = ceil((3f * density).toDouble()).toInt()
            val labelHeight = labelFm.descent - labelFm.ascent
            val extraBottom = underlineGap + labelHeight + ceil((2f * density).toDouble()).toInt()
            fm.ascent = base.ascent
            fm.top = base.top
            fm.descent = max(base.descent, base.descent + extraBottom)
            fm.bottom = max(base.bottom, fm.descent)
        }
        return width
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence?,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        if (text == null || end <= start) return
        val segmentWidth = paint.measureText(text, start, end)
        val labelPaint = configureLabelPaint(paint)
        val labelStr = label.toString()
        val labelWidth = labelPaint.measureText(labelStr)
        val spanWidth = max(segmentWidth, labelWidth)

        val textPaint = Paint(paint).apply { color = textColor }
        val textX = x + (spanWidth - segmentWidth) / 2f
        canvas.drawText(text, start, end, textX, y.toFloat(), textPaint)

        val lineY = y + 2.5f * density
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            strokeWidth = max(1.5f, 1.5f * density)
            style = Paint.Style.STROKE
        }
        canvas.drawLine(x, lineY, x + spanWidth, lineY, linePaint)

        val labelFm = labelPaint.fontMetrics
        val labelBaseline = lineY + 2f * density - labelFm.ascent
        canvas.drawText(labelStr, x + spanWidth / 2f, labelBaseline, labelPaint)
    }
}

class RichScriptSpan(
    val kind: Kind,
) : MetricAffectingSpan() {
    enum class Kind { SUB, SUP }

    override fun updateMeasureState(tp: TextPaint) {
        applyMetrics(tp)
    }

    override fun updateDrawState(tp: TextPaint) {
        applyMetrics(tp)
    }

    private fun applyMetrics(tp: TextPaint) {
        val baseSize = tp.textSize
        tp.textSize = baseSize * SCALE
        tp.baselineShift += when (kind) {
            Kind.SUB -> (baseSize * SUB_SHIFT_RATIO).roundToInt()
            Kind.SUP -> -(baseSize * SUP_SHIFT_RATIO).roundToInt()
        }
    }

    companion object {
        const val SCALE = 0.75f
        const val SUB_SHIFT_RATIO = 0.28f
        const val SUP_SHIFT_RATIO = 0.34f

        fun requiredDescentPx(baseTextSizePx: Float): Int =
            ceil((baseTextSizePx * (SUB_SHIFT_RATIO + 0.24f * SCALE)).toDouble()).toInt() + 2

        fun requiredAscentPx(baseTextSizePx: Float): Int =
            ceil((baseTextSizePx * (SUP_SHIFT_RATIO + 0.93f * SCALE)).toDouble()).toInt() + 2
    }
}

class ScriptLineHeightSpan(
    private val baseTextSizePx: Float,
) : LineHeightSpan {
    override fun chooseHeight(
        text: CharSequence,
        start: Int,
        end: Int,
        spanstartv: Int,
        lineHeight: Int,
        fm: Paint.FontMetricsInt,
    ) {
        val spanned = text as? Spanned ?: return
        val scripts = spanned.getSpans(start, end, RichScriptSpan::class.java)
        if (scripts.isEmpty()) return
        if (scripts.any { it.kind == RichScriptSpan.Kind.SUB }) {
            val neededDescent = RichScriptSpan.requiredDescentPx(baseTextSizePx)
            if (fm.descent < neededDescent) fm.descent = neededDescent
            if (fm.bottom < fm.descent) fm.bottom = fm.descent
        }
        if (scripts.any { it.kind == RichScriptSpan.Kind.SUP }) {
            val neededAscent = -RichScriptSpan.requiredAscentPx(baseTextSizePx)
            if (fm.ascent > neededAscent) fm.ascent = neededAscent
            if (fm.top > fm.ascent) fm.top = fm.ascent
        }
    }
}

private fun applyCenteredVerticalMetrics(
    paint: Paint,
    heightPx: Int,
    fm: Paint.FontMetricsInt?,
) {
    if (fm == null) return
    val base = paint.fontMetricsInt
    val textMid = (base.ascent + base.descent) / 2
    val halfH = heightPx / 2
    val spanAscent = textMid - halfH
    val spanDescent = textMid + (heightPx - halfH)
    fm.ascent = min(base.ascent, spanAscent)
    fm.descent = max(base.descent, spanDescent)
    fm.top = min(base.top, fm.ascent)
    fm.bottom = max(base.bottom, fm.descent)
}

class SlotPlaceholderSpan(
    val slotId: String,
    val widthPx: Int,
    val heightPx: Int,
) : ReplacementSpan() {
    override fun getSize(
        paint: Paint,
        text: CharSequence?,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int {
        applyCenteredVerticalMetrics(paint, heightPx, fm)
        return widthPx
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence?,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) = Unit
}

class InlineImagePlaceholderSpan(
    val imageIndex: Int,
    val widthPx: Int,
    val heightPx: Int,
) : ReplacementSpan() {
    override fun getSize(
        paint: Paint,
        text: CharSequence?,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int {
        applyCenteredVerticalMetrics(paint, heightPx, fm)
        return widthPx
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence?,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) = Unit
}

internal sealed interface ParagraphSegment {
    data class TextRun(
        val inlines: List<RichInline>,
        val preRenderedFormulas: Map<Int, FormulaRenderResult>,
    ) : ParagraphSegment

    data class OverflowFormula(
        val formula: RichInline.Formula,
        val result: FormulaRenderResult,
    ) : ParagraphSegment
}

internal data class BuiltSpannable(
    val spannable: Spanned,
    val accessibleText: String,
    val slotRanges: List<SlotRange>,
    val imageRanges: List<InlineImageRange> = emptyList(),
    val hasFallback: Boolean,
) {
    @Volatile
    var precomputedText: PrecomputedText? = null
}

internal object ParagraphPrecomputer {
    @Volatile
    private var defaultParams: PrecomputedText.Params? = null

    @Volatile
    private var defaultTextSizePxBits: Int = 0

    fun captureDefaultParams(params: PrecomputedText.Params, textSizePx: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || Build.FINGERPRINT == "robolectric") return
        val sizeBits = textSizePx.toRawBits()
        if (defaultParams != null && defaultTextSizePxBits == sizeBits) return
        defaultParams = params
        defaultTextSizePxBits = sizeBits
    }

    fun precomputeIfReady(built: BuiltSpannable, textSizePx: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || Build.FINGERPRINT == "robolectric") return
        if (built.precomputedText != null) return
        val params = defaultParams ?: return
        if (defaultTextSizePxBits != textSizePx.toRawBits()) return
        if (built.spannable.isEmpty()) return
        val computed = runCatching { PrecomputedText.create(built.spannable, params) }.getOrNull() ?: return
        built.precomputedText = computed
    }
}

internal data class SlotRange(
    val slotId: String,
    val start: Int,
    val end: Int,
    val widthPx: Int,
    val heightPx: Int,
)

internal data class InlineImageRange(
    val imageIndex: Int,
    val start: Int,
    val end: Int,
    val widthPx: Int,
    val heightPx: Int,
)

internal object FormulaRenderCache {
    private const val MAX_ENTRIES_PER_ENGINE = 1024

    private data class Key(
        val formula: RichInline.Formula,
        val textSizePxBits: Int,
        val color: Int,
    )

    private val lock = Any()
    private val caches = WeakHashMap<FormulaEngine, ConcurrentHashMap<Key, FormulaRenderResult>>()

    private fun mapFor(engine: FormulaEngine): ConcurrentHashMap<Key, FormulaRenderResult> =
        synchronized(lock) {
            caches.getOrPut(engine) { ConcurrentHashMap(128) }
        }

    fun render(
        engine: FormulaEngine,
        formula: RichInline.Formula,
        textSizePx: Float,
        color: Int,
    ): FormulaRenderResult {
        val key = Key(formula, textSizePx.toRawBits(), color)
        val map = mapFor(engine)
        map[key]?.let { return it }
        val rendered = engine.render(formula, textSizePx, color)
        if (Thread.currentThread().isInterrupted) {
            return rendered
        }
        if (map.size >= MAX_ENTRIES_PER_ENGINE) {
            map.clear()
        }
        return map.putIfAbsent(key, rendered) ?: rendered
    }
}

object RichContentPrewarmer {
    fun prewarmHtml(
        html: String,
        options: RichParseOptions = RichParseOptions(),
        formulaEngine: FormulaEngine,
        palette: RichContentPalette,
        density: Float,
        textSizePx: Float,
    ) {
        if (html.isBlank()) return
        val document = RichHtmlParser.parse(html, options)
        val textColorArgb = palette.text.toArgb()
        prewarmBlocks(
            blocks = document.blocks,
            formulaEngine = formulaEngine,
            palette = palette,
            density = density,
            effectiveBlankNumbers = document.blankNumbers,
            textSizePx = textSizePx,
            textColorArgb = textColorArgb,
        )
    }

    private fun prewarmBlocks(
        blocks: List<RichBlock>,
        formulaEngine: FormulaEngine,
        palette: RichContentPalette,
        density: Float,
        effectiveBlankNumbers: List<Int>,
        textSizePx: Float,
        textColorArgb: Int,
    ) {
        for (block in blocks) {
            when (block) {
                is RichBlock.Paragraph -> prewarmInlines(
                    inlines = block.inlines,
                    formulaEngine = formulaEngine,
                    palette = palette,
                    density = density,
                    effectiveBlankNumbers = effectiveBlankNumbers,
                    textSizePx = textSizePx,
                    textColorArgb = textColorArgb,
                )

                is RichBlock.FormulaBlock -> {
                    val result = FormulaRenderCache.render(formulaEngine, block.formula, textSizePx, textColorArgb)
                    if (result is FormulaRenderResult.Rendered) {
                        (result.drawable as? RaTeXDrawable)?.warmBitmap()
                    }
                }

                is RichBlock.BulletList -> block.items.forEach { itemBlocks ->
                    prewarmBlocks(itemBlocks, formulaEngine, palette, density, effectiveBlankNumbers, textSizePx, textColorArgb)
                }

                is RichBlock.OrderedList -> block.items.forEach { itemBlocks ->
                    prewarmBlocks(itemBlocks, formulaEngine, palette, density, effectiveBlankNumbers, textSizePx, textColorArgb)
                }

                is RichBlock.Table -> prewarmTable(
                    block.table.rows,
                    formulaEngine,
                    palette,
                    density,
                    effectiveBlankNumbers,
                    textSizePx,
                    textColorArgb,
                )

                is RichBlock.DataTableFigure -> {
                    block.caption?.let {
                        prewarmInlines(it, formulaEngine, palette, density, effectiveBlankNumbers, textSizePx, textColorArgb)
                    }
                    prewarmTable(
                        block.table.rows,
                        formulaEngine,
                        palette,
                        density,
                        effectiveBlankNumbers,
                        textSizePx,
                        textColorArgb,
                    )
                }

                is RichBlock.CrossFigure -> prewarmTable(
                    block.table.rows,
                    formulaEngine,
                    palette,
                    density,
                    effectiveBlankNumbers,
                    textSizePx,
                    textColorArgb,
                )

                is RichBlock.ImageFigure -> {
                    block.caption?.let {
                        prewarmInlines(it, formulaEngine, palette, density, effectiveBlankNumbers, textSizePx, textColorArgb)
                    }
                }

                is RichBlock.Quote -> block.paragraphs.forEach { para ->
                    prewarmInlines(para, formulaEngine, palette, density, effectiveBlankNumbers, textSizePx, textColorArgb)
                }
            }
        }
    }

    private fun prewarmTable(
        rows: List<vn.unicom.thi360.feature.richcontent.model.RichTableRow>,
        formulaEngine: FormulaEngine,
        palette: RichContentPalette,
        density: Float,
        effectiveBlankNumbers: List<Int>,
        textSizePx: Float,
        textColorArgb: Int,
    ) {
        for (row in rows) {
            for (cell in row.cells) {
                prewarmBlocks(cell.blocks, formulaEngine, palette, density, effectiveBlankNumbers, textSizePx, textColorArgb)
            }
        }
    }

    private fun prewarmInlines(
        inlines: List<RichInline>,
        formulaEngine: FormulaEngine,
        palette: RichContentPalette,
        density: Float,
        effectiveBlankNumbers: List<Int>,
        textSizePx: Float,
        textColorArgb: Int,
    ) {
        if (inlines.isEmpty()) return
        val plan = RichInlineLayoutPlanner.planUnboundedParagraph(
            inlines = inlines,
            palette = palette,
            density = density,
            effectiveBlankNumbers = effectiveBlankNumbers,
            formulaEngine = formulaEngine,
            textSizePx = textSizePx,
            baseTextColorArgb = textColorArgb,
        )
        val singleFormula = plan.singleRenderedFormula
        if (singleFormula != null) {
            (singleFormula.second.drawable as? RaTeXDrawable)?.warmBitmap()
        } else {
            plan.singleTextBuilt?.let { built ->
                val spans = built.spannable.getSpans(0, built.spannable.length, RaTeXSpan::class.java)
                for (span in spans) {
                    (span.rendered.drawable as? RaTeXDrawable)?.warmBitmap()
                }
                ParagraphPrecomputer.precomputeIfReady(built, textSizePx)
            }
        }
    }
}

internal data class CachedParagraphPlan(
    val maxFormulaWidthPx: Int,
    val segments: List<ParagraphSegment>,
    val singleTextBuilt: BuiltSpannable?,
    val singleRenderedFormula: Pair<RichInline.Formula, FormulaRenderResult.Rendered>?,
)

internal object RichInlineLayoutPlanner {
    private const val MAX_SPANNABLE_CACHE_PER_ENGINE = 1024

    private data class SpannableCacheKey(
        val inlines: List<RichInline>,
        val palette: RichContentPalette,
        val densityBits: Int,
        val effectiveBlankNumbers: List<Int>,
        val textSizePxBits: Int,
        val baseTextColorArgb: Int,
    )

    private class IdentityPlanKey(
        val inlines: List<RichInline>,
        val palette: RichContentPalette,
        val densityBits: Int,
        val effectiveBlankNumbers: List<Int>,
        val textSizePxBits: Int,
        val baseTextColorArgb: Int,
    ) {
        private val hash: Int = run {
            var h = System.identityHashCode(inlines)
            h = 31 * h + System.identityHashCode(palette)
            h = 31 * h + densityBits
            h = 31 * h + effectiveBlankNumbers.hashCode()
            h = 31 * h + textSizePxBits
            h = 31 * h + baseTextColorArgb
            h
        }

        override fun hashCode(): Int = hash

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is IdentityPlanKey) return false
            return inlines === other.inlines &&
                palette === other.palette &&
                densityBits == other.densityBits &&
                effectiveBlankNumbers == other.effectiveBlankNumbers &&
                textSizePxBits == other.textSizePxBits &&
                baseTextColorArgb == other.baseTextColorArgb
        }
    }

    private val spannableCacheLock = Any()
    private val spannableCaches = WeakHashMap<FormulaEngine, LinkedHashMap<SpannableCacheKey, BuiltSpannable>>()
    private val planCaches = WeakHashMap<FormulaEngine, LinkedHashMap<SpannableCacheKey, CachedParagraphPlan>>()
    private val identityPlanCaches = WeakHashMap<FormulaEngine, ConcurrentHashMap<IdentityPlanKey, CachedParagraphPlan>>()

    private fun identityPlanMap(engine: FormulaEngine): ConcurrentHashMap<IdentityPlanKey, CachedParagraphPlan> =
        synchronized(spannableCacheLock) {
            identityPlanCaches.getOrPut(engine) { ConcurrentHashMap(128) }
        }

    fun planUnboundedParagraph(
        inlines: List<RichInline>,
        palette: RichContentPalette,
        density: Float,
        effectiveBlankNumbers: List<Int>,
        formulaEngine: FormulaEngine,
        textSizePx: Float,
        baseTextColorArgb: Int,
    ): CachedParagraphPlan {
        val densityBits = density.toRawBits()
        val textSizePxBits = textSizePx.toRawBits()
        val idKey = IdentityPlanKey(
            inlines = inlines,
            palette = palette,
            densityBits = densityBits,
            effectiveBlankNumbers = effectiveBlankNumbers,
            textSizePxBits = textSizePxBits,
            baseTextColorArgb = baseTextColorArgb,
        )
        val idMap = identityPlanMap(formulaEngine)
        idMap[idKey]?.let { return it }

        val key = SpannableCacheKey(
            inlines = inlines,
            palette = palette,
            densityBits = densityBits,
            effectiveBlankNumbers = effectiveBlankNumbers,
            textSizePxBits = textSizePxBits,
            baseTextColorArgb = baseTextColorArgb,
        )
        synchronized(spannableCacheLock) {
            planCaches[formulaEngine]?.get(key)?.let { cached ->
                if (idMap.size >= MAX_SPANNABLE_CACHE_PER_ENGINE) idMap.clear()
                idMap.putIfAbsent(idKey, cached)
                return cached
            }
        }

        val singleRenderedFormula = if (inlines.size == 1 && inlines[0] is RichInline.Formula) {
            val formula = inlines[0] as RichInline.Formula
            val rendered = FormulaRenderCache.render(formulaEngine, formula, textSizePx, baseTextColorArgb)
                as? FormulaRenderResult.Rendered
            rendered?.let { formula to it }
        } else {
            null
        }

        val maxWidth: Int
        val segments: List<ParagraphSegment>
        val singleTextBuilt: BuiltSpannable?
        if (singleRenderedFormula != null) {
            maxWidth = singleRenderedFormula.second.width
            segments = listOf(
                ParagraphSegment.TextRun(
                    inlines = inlines,
                    preRenderedFormulas = mapOf(0 to singleRenderedFormula.second),
                ),
            )
            singleTextBuilt = null
        } else {
            maxWidth = maxInlineFormulaWidthPx(
                inlines = inlines,
                textSizePx = textSizePx,
                palette = palette,
                density = density,
                formulaEngine = formulaEngine,
                textColorArgb = baseTextColorArgb,
            )
            segments = splitIntoSegments(
                inlines = inlines,
                availableWidthPx = 0,
                textSizePx = textSizePx,
                palette = palette,
                density = density,
                formulaEngine = formulaEngine,
                textColorArgb = baseTextColorArgb,
            )
            singleTextBuilt = if (segments.size == 1) {
                val only = segments[0]
                if (only is ParagraphSegment.TextRun && only.inlines.none { it is RichInline.Slot || it is RichInline.Image }) {
                    buildSpannable(
                        inlines = only.inlines,
                        preRenderedFormulas = only.preRenderedFormulas,
                        palette = palette,
                        density = density,
                        effectiveBlankNumbers = effectiveBlankNumbers,
                        slotSizes = emptyMap(),
                        formulaEngine = formulaEngine,
                        textSizePx = textSizePx,
                        baseTextColorArgb = baseTextColorArgb,
                    )
                } else {
                    null
                }
            } else {
                null
            }
        }

        val plan = CachedParagraphPlan(
            maxFormulaWidthPx = maxWidth,
            segments = segments,
            singleTextBuilt = singleTextBuilt,
            singleRenderedFormula = singleRenderedFormula,
        )
        if (Thread.currentThread().isInterrupted) {
            return plan
        }
        val resolved = synchronized(spannableCacheLock) {
            val map = planCaches.getOrPut(formulaEngine) {
                object : LinkedHashMap<SpannableCacheKey, CachedParagraphPlan>(128, 0.75f, true) {
                    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SpannableCacheKey, CachedParagraphPlan>?): Boolean =
                        size > MAX_SPANNABLE_CACHE_PER_ENGINE
                }
            }
            map[key] ?: plan.also { map[key] = it }
        }
        if (idMap.size >= MAX_SPANNABLE_CACHE_PER_ENGINE) idMap.clear()
        idMap.putIfAbsent(idKey, resolved)
        return resolved
    }

    fun maxInlineFormulaWidthPx(
        inlines: List<RichInline>,
        textSizePx: Float,
        palette: RichContentPalette,
        density: Float,
        formulaEngine: FormulaEngine,
        textColorArgb: Int = palette.text.toArgb(),
    ): Int {
        var maxWidth = 0
        for (inline in inlines) {
            if (inline is RichInline.Formula) {
                val result = FormulaRenderCache.render(formulaEngine, inline, textSizePx, textColorArgb)
                val w = when (result) {
                    is FormulaRenderResult.Rendered -> result.width
                    is FormulaRenderResult.Unsupported -> estimateFallbackWidthPx(result.source, textSizePx, density)
                }
                if (w > maxWidth) maxWidth = w
            }
        }
        return maxWidth
    }

    fun splitIntoSegments(
        inlines: List<RichInline>,
        availableWidthPx: Int,
        textSizePx: Float,
        palette: RichContentPalette,
        density: Float,
        formulaEngine: FormulaEngine,
        textColorArgb: Int = palette.text.toArgb(),
    ): List<ParagraphSegment> {
        val segments = mutableListOf<ParagraphSegment>()
        val runInlines = mutableListOf<RichInline>()
        val runFormulas = mutableMapOf<Int, FormulaRenderResult>()

        var afterBlockBreak = false

        fun flushRun(trimTrailing: Boolean) {
            if (runInlines.isEmpty()) return
            val trimmed = runInlines.toMutableList()
            val trimmedFormulas = runFormulas.toMutableMap()
            if (afterBlockBreak) {
                while (trimmed.isNotEmpty() && trimmed.first() is RichInline.Text) {
                    val first = trimmed.first() as RichInline.Text
                    val stripped = first.text.trimStart()
                    if (stripped.isEmpty()) {
                        trimmed.removeAt(0)
                        val shifted = mutableMapOf<Int, FormulaRenderResult>()
                        trimmedFormulas.forEach { (k, v) -> if (k > 0) shifted[k - 1] = v }
                        trimmedFormulas.clear()
                        trimmedFormulas.putAll(shifted)
                    } else {
                        trimmed[0] = first.copy(text = stripped)
                        break
                    }
                }
            }
            if (trimTrailing) {
                while (trimmed.isNotEmpty() && trimmed.last() is RichInline.Text) {
                    val lastIdx = trimmed.lastIndex
                    val last = trimmed[lastIdx] as RichInline.Text
                    val stripped = last.text.trimEnd()
                    if (stripped.isEmpty()) {
                        trimmed.removeAt(lastIdx)
                        trimmedFormulas.remove(lastIdx)
                    } else {
                        trimmed[lastIdx] = last.copy(text = stripped)
                        break
                    }
                }
            }
            if (trimmed.isNotEmpty()) {
                segments += ParagraphSegment.TextRun(trimmed.toList(), trimmedFormulas.toMap())
            }
            runInlines.clear()
            runFormulas.clear()
        }

        for (inline in inlines) {
            when (inline) {
                is RichInline.Formula -> {
                    val result = FormulaRenderCache.render(formulaEngine, inline, textSizePx, textColorArgb)
                    val itemWidthPx = when (result) {
                        is FormulaRenderResult.Rendered -> result.width
                        is FormulaRenderResult.Unsupported -> estimateFallbackWidthPx(result.source, textSizePx, density)
                    }
                    if (availableWidthPx > 0 && itemWidthPx > availableWidthPx) {
                        flushRun(trimTrailing = true)
                        segments += ParagraphSegment.OverflowFormula(inline, result)
                        afterBlockBreak = true
                    } else {
                        val idx = runInlines.size
                        runInlines += inline
                        runFormulas[idx] = result
                    }
                }
                else -> runInlines += inline
            }
        }
        flushRun(trimTrailing = false)
        return segments
    }

    fun accessibleTextOf(
        inlines: List<RichInline>,
        effectiveBlankNumbers: List<Int>,
    ): String = buildString {
        for (inline in inlines) {
            when (inline) {
                is RichInline.Text -> append(inline.text)
                RichInline.LineBreak -> append('\n')
                is RichInline.Formula -> append(inline.delimitedSource())
                is RichInline.LabeledUnderline -> {
                    append(flattenText(inline.children)).append(" (").append(inline.label).append(')')
                }
                is RichInline.Blank -> {
                    val displayNumber = resolveBlankNumber(inline.rawNumber, effectiveBlankNumbers)
                    append("($displayNumber) ____")
                }
                is RichInline.Slot -> Unit
                is RichInline.Image -> {
                    val trimmedAlt = inline.alt.trim()
                    if (trimmedAlt.isNotEmpty()) {
                        append(trimmedAlt)
                    }
                }
            }
        }
    }

    fun buildSpannable(
        inlines: List<RichInline>,
        preRenderedFormulas: Map<Int, FormulaRenderResult>,
        palette: RichContentPalette,
        density: Float,
        effectiveBlankNumbers: List<Int>,
        slotSizes: Map<String, Pair<Int, Int>>,
        formulaEngine: FormulaEngine,
        textSizePx: Float,
        baseTextColorArgb: Int = palette.text.toArgb(),
        inlineImageSizes: Map<Int, Pair<Int, Int>> = emptyMap(),
    ): BuiltSpannable {
        val cacheKey = if (slotSizes.isEmpty() && inlineImageSizes.isEmpty()) {
            SpannableCacheKey(
                inlines = inlines,
                palette = palette,
                densityBits = density.toRawBits(),
                effectiveBlankNumbers = effectiveBlankNumbers,
                textSizePxBits = textSizePx.toRawBits(),
                baseTextColorArgb = baseTextColorArgb,
            )
        } else {
            null
        }
        if (cacheKey != null) {
            synchronized(spannableCacheLock) {
                spannableCaches[formulaEngine]?.get(cacheKey)?.let { return it }
            }
        }

        val sb = SpannableStringBuilder()
        val accessible = StringBuilder()
        val slotRanges = mutableListOf<SlotRange>()
        val imageRanges = mutableListOf<InlineImageRange>()
        var hasFallback = false

        fun appendInline(inline: RichInline, indexInParent: Int?) {
            when (inline) {
                is RichInline.Text -> {
                    val start = sb.length
                    sb.append(inline.text)
                    accessible.append(inline.text)
                    val end = sb.length
                    applyStyles(sb, start, end, inline.styles)
                }
                RichInline.LineBreak -> {
                    sb.append('\n')
                    accessible.append('\n')
                }
                is RichInline.Formula -> {
                    val result = (indexInParent?.let { preRenderedFormulas[it] })
                        ?: FormulaRenderCache.render(formulaEngine, inline, textSizePx, baseTextColorArgb)
                    val delimited = inline.delimitedSource()
                    val start = sb.length
                    sb.append(delimited)
                    accessible.append(delimited)
                    val end = sb.length
                    when (result) {
                        is FormulaRenderResult.Rendered -> {
                            sb.setSpan(RaTeXSpan(result, delimited), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                        is FormulaRenderResult.Unsupported -> {
                            hasFallback = true
                            sb.setSpan(
                                FormulaFallbackSpan(
                                    source = result.source,
                                    fgColor = palette.warningFg.toArgb(),
                                    bgColor = palette.warningBg.toArgb(),
                                    borderColor = palette.warningFg.toArgb(),
                                    density = density,
                                ),
                                start,
                                end,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        }
                    }
                }
                is RichInline.LabeledUnderline -> {
                    val start = sb.length
                    val plainText = flattenText(inline.children)
                    sb.append(plainText)
                    accessible.append(plainText).append(" (").append(inline.label).append(')')
                    val end = sb.length
                    if (end > start) {
                        sb.setSpan(
                            LabeledUnderlineSpan(
                                label = inline.label,
                                textColor = baseTextColorArgb,
                                accentColor = palette.primaryText.toArgb(),
                                density = density,
                            ),
                            start,
                            end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                    }
                }
                is RichInline.Blank -> {
                    val displayNumber = resolveBlankNumber(inline.rawNumber, effectiveBlankNumbers)
                    val chipText = "($displayNumber) ____"
                    val start = sb.length
                    sb.append(chipText)
                    accessible.append(chipText)
                    val end = sb.length
                    sb.setSpan(
                        BlankChipSpan(
                            chipText = chipText,
                            fgColor = palette.blankFg.toArgb(),
                            bgColor = palette.blankBg.toArgb(),
                            borderColor = palette.blankFg.toArgb(),
                            density = density,
                        ),
                        start,
                        end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                is RichInline.Slot -> {
                    val size = slotSizes[inline.id]
                    if (size != null) {
                        val start = sb.length
                        sb.append('\uFFFC')
                        val end = sb.length
                        sb.setSpan(
                            SlotPlaceholderSpan(inline.id, size.first, size.second),
                            start,
                            end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                        slotRanges += SlotRange(inline.id, start, end, size.first, size.second)
                    }
                }
                is RichInline.Image -> {
                    val size = indexInParent?.let { inlineImageSizes[it] }
                    if (size != null) {
                        val start = sb.length
                        sb.append('\uFFFC')
                        val end = sb.length
                        sb.setSpan(
                            InlineImagePlaceholderSpan(indexInParent, size.first, size.second),
                            start,
                            end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                        imageRanges += InlineImageRange(indexInParent, start, end, size.first, size.second)
                    }
                    val trimmedAlt = inline.alt.trim()
                    if (trimmedAlt.isNotEmpty()) {
                        accessible.append(trimmedAlt)
                    }
                }
            }
        }

        inlines.forEachIndexed { idx, inline ->
            appendInline(inline, idx)
        }

        if (sb.isNotEmpty() && sb.getSpans(0, sb.length, RichScriptSpan::class.java).isNotEmpty()) {
            sb.setSpan(
                ScriptLineHeightSpan(textSizePx),
                0,
                sb.length,
                Spanned.SPAN_INCLUSIVE_EXCLUSIVE,
            )
        }

        val built = BuiltSpannable(
            spannable = if (cacheKey != null) SpannedString(sb) else sb,
            accessibleText = accessible.toString(),
            slotRanges = slotRanges,
            imageRanges = imageRanges,
            hasFallback = hasFallback,
        )
        if (cacheKey != null && !Thread.currentThread().isInterrupted) {
            synchronized(spannableCacheLock) {
                val map = spannableCaches.getOrPut(formulaEngine) {
                    object : LinkedHashMap<SpannableCacheKey, BuiltSpannable>(128, 0.75f, true) {
                        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SpannableCacheKey, BuiltSpannable>?): Boolean =
                            size > MAX_SPANNABLE_CACHE_PER_ENGINE
                    }
                }
                map[cacheKey]?.let { return it }
                map[cacheKey] = built
            }
        }
        return built
    }

    private fun applyStyles(
        sb: SpannableStringBuilder,
        start: Int,
        end: Int,
        styles: Set<RichTextStyle>,
    ) {
        if (end <= start || styles.isEmpty()) return
        val bold = RichTextStyle.Bold in styles
        val italic = RichTextStyle.Italic in styles
        when {
            bold && italic -> sb.setSpan(StyleSpan(Typeface.BOLD_ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            bold -> sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            italic -> sb.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (RichTextStyle.Underline in styles) {
            sb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (RichTextStyle.Strike in styles) {
            sb.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (RichTextStyle.Sub in styles) {
            sb.setSpan(RichScriptSpan(RichScriptSpan.Kind.SUB), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (RichTextStyle.Sup in styles) {
            sb.setSpan(RichScriptSpan(RichScriptSpan.Kind.SUP), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun flattenText(inlines: List<RichInline>): String = buildString {
        for (inline in inlines) {
            when (inline) {
                is RichInline.Text -> append(inline.text)
                RichInline.LineBreak -> append(' ')
                is RichInline.LabeledUnderline -> append(flattenText(inline.children))
                is RichInline.Formula -> append(inline.delimitedSource())
                is RichInline.Blank -> append("(${inline.number}) ____")
                is RichInline.Slot -> append("[[${inline.id}]]")
                is RichInline.Image -> append(inline.alt)
            }
        }
    }

    private fun estimateFallbackWidthPx(source: String, textSizePx: Float, density: Float): Int {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = textSizePx * 0.85f
        }
        return (paint.measureText(source) + 12f * density).roundToInt()
    }
}
