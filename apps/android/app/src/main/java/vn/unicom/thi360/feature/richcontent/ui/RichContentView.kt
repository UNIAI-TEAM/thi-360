package vn.unicom.thi360.feature.richcontent.ui

import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.os.Build
import android.text.Layout as AndroidLayout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.TextView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import vn.unicom.thi360.R
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine
import vn.unicom.thi360.feature.richcontent.formula.FormulaRenderResult
import vn.unicom.thi360.feature.richcontent.model.RichBlock
import vn.unicom.thi360.feature.richcontent.model.RichContentMode
import vn.unicom.thi360.feature.richcontent.model.RichDocument
import vn.unicom.thi360.feature.richcontent.model.RichInline

private const val MAX_VISUAL_LIST_DEPTH = 6
private val FORMULA_INLINE_OVERFLOW_MARGIN_DP = 130.dp
private val FORMULA_BLOCK_OVERFLOW_MARGIN_DP = 80.dp
private val FORMULA_MIN_INLINE_THRESHOLD_DP = 100.dp
private val FORMULA_MIN_BLOCK_THRESHOLD_DP = 140.dp
private val WIDE_SCREEN_MIN_DP = 600.dp
private val WIDE_PANE_SAFE_WIDTH_DP = 340.dp

@Composable
fun RichContentView(
    document: RichDocument,
    assets: AttemptAssetSource?,
    mode: RichContentMode = RichContentMode.Answering,
    modifier: Modifier = Modifier,
    slots: Map<String, @Composable () -> Unit> = emptyMap(),
    blankNumbers: List<Int> = emptyList(),
    formulaEngine: FormulaEngine? = null,
    textSizeSp: Float = 16f,
) {
    val palette = RichContentPalette.current()
    val resolvedEngine = formulaEngine ?: rememberDefaultFormulaEngine()
    val effectiveBlankNumbers = blankNumbers.ifEmpty { document.blankNumbers }

    if (document.blocks.size == 1) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .testTag(RichContentTestTags.ROOT),
        ) {
            RichBlockItem(
                block = document.blocks[0],
                assets = assets,
                mode = mode,
                slots = slots,
                effectiveBlankNumbers = effectiveBlankNumbers,
                formulaEngine = resolvedEngine,
                palette = palette,
                textSizeSp = textSizeSp,
                listDepth = 0,
                forceBold = false,
                alignEnd = false,
                tabularNums = false,
                insideTableCell = false,
            )
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .testTag(RichContentTestTags.ROOT),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            document.blocks.forEach { block ->
                RichBlockItem(
                    block = block,
                    assets = assets,
                    mode = mode,
                    slots = slots,
                    effectiveBlankNumbers = effectiveBlankNumbers,
                    formulaEngine = resolvedEngine,
                    palette = palette,
                    textSizeSp = textSizeSp,
                    listDepth = 0,
                    forceBold = false,
                    alignEnd = false,
                    tabularNums = false,
                    insideTableCell = false,
                )
            }
        }
    }
}

@Composable
internal fun RichBlocksColumn(
    blocks: List<RichBlock>,
    assets: AttemptAssetSource?,
    mode: RichContentMode,
    slots: Map<String, @Composable () -> Unit>,
    effectiveBlankNumbers: List<Int>,
    formulaEngine: FormulaEngine,
    palette: RichContentPalette,
    textSizeSp: Float,
    listDepth: Int = 0,
    forceBold: Boolean = false,
    alignEnd: Boolean = false,
    tabularNums: Boolean = false,
    insideTableCell: Boolean = false,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(if (insideTableCell) 4.dp else 8.dp),
    ) {
        blocks.forEach { block ->
            RichBlockItem(
                block = block,
                assets = assets,
                mode = mode,
                slots = slots,
                effectiveBlankNumbers = effectiveBlankNumbers,
                formulaEngine = formulaEngine,
                palette = palette,
                textSizeSp = textSizeSp,
                listDepth = listDepth,
                forceBold = forceBold,
                alignEnd = alignEnd,
                tabularNums = tabularNums,
                insideTableCell = insideTableCell,
            )
        }
    }
}

@Composable
private fun RichBlockItem(
    block: RichBlock,
    assets: AttemptAssetSource?,
    mode: RichContentMode,
    slots: Map<String, @Composable () -> Unit>,
    effectiveBlankNumbers: List<Int>,
    formulaEngine: FormulaEngine,
    palette: RichContentPalette,
    textSizeSp: Float,
    listDepth: Int,
    forceBold: Boolean,
    alignEnd: Boolean,
    tabularNums: Boolean,
    insideTableCell: Boolean,
) {
    when (block) {
        is RichBlock.Paragraph -> {
            RichParagraphView(
                inlines = block.inlines,
                assets = assets,
                slots = slots,
                effectiveBlankNumbers = effectiveBlankNumbers,
                formulaEngine = formulaEngine,
                palette = palette,
                textSizeSp = textSizeSp,
                textColorArgb = palette.text.toArgb(),
                forceBold = forceBold,
                gravity = if (alignEnd) Gravity.END else Gravity.START,
                tabularNums = tabularNums,
                insideTableCell = insideTableCell,
            )
        }

        is RichBlock.FormulaBlock -> {
            val density = LocalDensity.current
            val textSizePx = textSizeSp * density.density * density.fontScale
            val result = remember(block.formula, textSizePx, palette.text, formulaEngine) {
                FormulaRenderCache.render(formulaEngine, block.formula, textSizePx, palette.text.toArgb())
            }
            RichFormulaBlockView(
                formula = block.formula,
                result = result,
                palette = palette,
                textSizeSp = textSizeSp,
                centered = true,
                insideTableCell = insideTableCell,
            )
        }

        is RichBlock.BulletList -> {
            RichListView(
                items = block.items,
                ordered = false,
                assets = assets,
                mode = mode,
                slots = slots,
                effectiveBlankNumbers = effectiveBlankNumbers,
                formulaEngine = formulaEngine,
                palette = palette,
                textSizeSp = textSizeSp,
                listDepth = listDepth,
            )
        }

        is RichBlock.OrderedList -> {
            RichListView(
                items = block.items,
                ordered = true,
                assets = assets,
                mode = mode,
                slots = slots,
                effectiveBlankNumbers = effectiveBlankNumbers,
                formulaEngine = formulaEngine,
                palette = palette,
                textSizeSp = textSizeSp,
                listDepth = listDepth,
            )
        }

        is RichBlock.Table -> {
            RichTableView(
                table = block.table,
                assets = assets,
                mode = mode,
                slots = slots,
                effectiveBlankNumbers = effectiveBlankNumbers,
                formulaEngine = formulaEngine,
                palette = palette,
                textSizeSp = textSizeSp,
            )
        }

        is RichBlock.DataTableFigure -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(12.dp))
                    .padding(12.dp)
                    .testTag(RichContentTestTags.TABLE_FIGURE),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                block.caption?.let { caption ->
                    RichParagraphView(
                        inlines = caption,
                        assets = assets,
                        slots = emptyMap(),
                        effectiveBlankNumbers = effectiveBlankNumbers,
                        formulaEngine = formulaEngine,
                        palette = palette,
                        textSizeSp = 14f,
                        textColorArgb = palette.text.toArgb(),
                        forceBold = true,
                        gravity = Gravity.CENTER_HORIZONTAL,
                    )
                }
                RichTableView(
                    table = block.table,
                    assets = assets,
                    mode = mode,
                    slots = slots,
                    effectiveBlankNumbers = effectiveBlankNumbers,
                    formulaEngine = formulaEngine,
                    palette = palette,
                    textSizeSp = textSizeSp,
                )
                block.notes.forEach { note ->
                    RichParagraphView(
                        inlines = note,
                        assets = assets,
                        slots = emptyMap(),
                        effectiveBlankNumbers = effectiveBlankNumbers,
                        formulaEngine = formulaEngine,
                        palette = palette,
                        textSizeSp = 13f,
                        textColorArgb = palette.textMuted.toArgb(),
                    )
                }
                block.sources.forEach { source ->
                    RichParagraphView(
                        inlines = source,
                        assets = assets,
                        slots = emptyMap(),
                        effectiveBlankNumbers = effectiveBlankNumbers,
                        formulaEngine = formulaEngine,
                        palette = palette,
                        textSizeSp = 13f,
                        textColorArgb = palette.textMuted.toArgb(),
                    )
                }
            }
        }

        is RichBlock.CrossFigure -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(12.dp))
                    .padding(12.dp)
                    .testTag(RichContentTestTags.CROSS_FIGURE),
            ) {
                RichTableView(
                    table = block.table,
                    assets = assets,
                    mode = mode,
                    slots = slots,
                    effectiveBlankNumbers = effectiveBlankNumbers,
                    formulaEngine = formulaEngine,
                    palette = palette,
                    textSizeSp = textSizeSp,
                )
            }
        }

        is RichBlock.ImageFigure -> {
            val captionPlain = block.caption?.let { extractPlainText(it) }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(12.dp))
                    .padding(12.dp)
                    .testTag(RichContentTestTags.IMAGE_FIGURE),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RichImageView(
                    image = block.image,
                    figureWidth = block.width,
                    zoomable = block.zoomable,
                    captionText = captionPlain,
                    assets = assets,
                    palette = palette,
                )
                block.caption?.let { caption ->
                    RichParagraphView(
                        inlines = caption,
                        assets = assets,
                        slots = emptyMap(),
                        effectiveBlankNumbers = effectiveBlankNumbers,
                        formulaEngine = formulaEngine,
                        palette = palette,
                        textSizeSp = 14f,
                        textColorArgb = palette.text.toArgb(),
                        forceBold = true,
                        gravity = Gravity.CENTER_HORIZONTAL,
                    )
                }
                block.sources.forEach { source ->
                    RichParagraphView(
                        inlines = source,
                        assets = assets,
                        slots = emptyMap(),
                        effectiveBlankNumbers = effectiveBlankNumbers,
                        formulaEngine = formulaEngine,
                        palette = palette,
                        textSizeSp = 13f,
                        textColorArgb = palette.textMuted.toArgb(),
                    )
                }
            }
        }

        is RichBlock.Quote -> {
            RichQuoteView(
                quote = block,
                assets = assets,
                slots = slots,
                effectiveBlankNumbers = effectiveBlankNumbers,
                formulaEngine = formulaEngine,
                palette = palette,
                textSizeSp = textSizeSp,
            )
        }
    }
}

@Composable
private fun RichListView(
    items: List<List<RichBlock>>,
    ordered: Boolean,
    assets: AttemptAssetSource?,
    mode: RichContentMode,
    slots: Map<String, @Composable () -> Unit>,
    effectiveBlankNumbers: List<Int>,
    formulaEngine: FormulaEngine,
    palette: RichContentPalette,
    textSizeSp: Float,
    listDepth: Int,
) {
    val indentDp = if (listDepth > 0 && listDepth <= MAX_VISUAL_LIST_DEPTH) 16.dp else 0.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = indentDp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items.forEachIndexed { index, itemBlocks ->
            val marker = if (ordered) {
                "${index + 1}."
            } else {
                when (listDepth % 3) {
                    0 -> "•"
                    1 -> "◦"
                    else -> "▪"
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = marker,
                    color = palette.text,
                    fontSize = textSizeSp.sp,
                    modifier = Modifier.width(if (ordered) 28.dp else 20.dp),
                    textAlign = TextAlign.End,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f)) {
                    RichBlocksColumn(
                        blocks = itemBlocks,
                        assets = assets,
                        mode = mode,
                        slots = slots,
                        effectiveBlankNumbers = effectiveBlankNumbers,
                        formulaEngine = formulaEngine,
                        palette = palette,
                        textSizeSp = textSizeSp,
                        listDepth = listDepth + 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun RichQuoteView(
    quote: RichBlock.Quote,
    assets: AttemptAssetSource?,
    slots: Map<String, @Composable () -> Unit>,
    effectiveBlankNumbers: List<Int>,
    formulaEngine: FormulaEngine,
    palette: RichContentPalette,
    textSizeSp: Float,
) {
    val quoteTextSizeSp = textSizeSp * 0.94f
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.quoteBackground)
            .padding(16.dp)
            .testTag(RichContentTestTags.QUOTE_BLOCK),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (quote.lineNumberStep > 0) {
            var lineNumber = 0
            quote.paragraphs.forEach { stanza ->
                val lines = splitLinesOnBreak(stanza)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    lines.forEach { lineInlines ->
                        lineNumber += 1
                        val numberLabel = if (lineNumber % quote.lineNumberStep == 0) lineNumber.toString() else ""
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = numberLabel,
                                color = palette.textMuted,
                                fontSize = 12.sp,
                                textAlign = TextAlign.End,
                                modifier = Modifier
                                    .width(28.dp)
                                    .padding(top = 2.dp)
                                    .testTag("${RichContentTestTags.QUOTE_LINE_NUMBER}_$lineNumber"),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Box(modifier = Modifier.weight(1f)) {
                                RichParagraphView(
                                    inlines = lineInlines,
                                    assets = assets,
                                    slots = slots,
                                    effectiveBlankNumbers = effectiveBlankNumbers,
                                    formulaEngine = formulaEngine,
                                    palette = palette,
                                    textSizeSp = quoteTextSizeSp,
                                    textColorArgb = palette.text.toArgb(),
                                    lineSpacingMultiplier = 1.35f,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            quote.paragraphs.forEach { paragraph ->
                RichParagraphView(
                    inlines = paragraph,
                    assets = assets,
                    slots = slots,
                    effectiveBlankNumbers = effectiveBlankNumbers,
                    formulaEngine = formulaEngine,
                    palette = palette,
                    textSizeSp = quoteTextSizeSp,
                    textColorArgb = palette.text.toArgb(),
                    lineSpacingMultiplier = 1.35f,
                )
            }
        }

        quote.footer?.let { footerInlines ->
            RichParagraphView(
                inlines = footerInlines,
                assets = assets,
                slots = emptyMap(),
                effectiveBlankNumbers = effectiveBlankNumbers,
                formulaEngine = formulaEngine,
                palette = palette,
                textSizeSp = 14f,
                textColorArgb = palette.textSecondary.toArgb(),
                gravity = Gravity.END,
            )
        }

        quote.source?.let { sourceInlines ->
            RichParagraphView(
                inlines = sourceInlines,
                assets = assets,
                slots = emptyMap(),
                effectiveBlankNumbers = effectiveBlankNumbers,
                formulaEngine = formulaEngine,
                palette = palette,
                textSizeSp = 13f,
                textColorArgb = palette.textMuted.toArgb(),
            )
        }
    }
}

@Composable
internal fun RichFormulaBlockView(
    formula: RichInline.Formula,
    result: FormulaRenderResult,
    palette: RichContentPalette,
    textSizeSp: Float,
    centered: Boolean,
    insideTableCell: Boolean = false,
) {
    val delimited = formula.delimitedSource()
    val scrollDesc = stringResource(R.string.richcontent_formula_scroll_region)
    val baseModifier = (if (insideTableCell) Modifier else Modifier.fillMaxWidth())
        .semantics {
            contentDescription = delimited
        }
        .testTag(
            if (result is FormulaRenderResult.Unsupported) {
                RichContentTestTags.FORMULA_FALLBACK
            } else {
                RichContentTestTags.FORMULA_BLOCK
            },
        )

    if (insideTableCell) {
        Box(
            modifier = baseModifier.padding(vertical = 2.dp),
            contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart,
        ) {
            when (result) {
                is FormulaRenderResult.Rendered -> {
                    AndroidView(
                        factory = { ctx -> FormulaDrawableView(ctx) },
                        onReset = { view -> view.clearRendered() },
                        update = { view ->
                            view.updateRendered(result, delimited)
                        },
                    )
                }

                is FormulaRenderResult.Unsupported -> {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.warningBg)
                            .border(1.dp, palette.warningFg, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = result.source,
                            color = palette.warningFg,
                            fontFamily = FontFamily.Monospace,
                            fontSize = (textSizeSp * 0.85f).sp,
                        )
                    }
                }
            }
        }
        return
    }

    val density = LocalDensity.current
    val screenWidthDp = LocalConfiguration.current.screenWidthDp.dp
    val effectiveContainerDp = if (screenWidthDp >= WIDE_SCREEN_MIN_DP) {
        minOf(screenWidthDp, WIDE_PANE_SAFE_WIDTH_DP)
    } else {
        screenWidthDp
    }
    val blockThresholdDp = (effectiveContainerDp - FORMULA_BLOCK_OVERFLOW_MARGIN_DP)
        .coerceAtLeast(FORMULA_MIN_BLOCK_THRESHOLD_DP)
    val overflowThresholdPx = with(density) { blockThresholdDp.roundToPx() }
    if (result is FormulaRenderResult.Rendered && result.width <= overflowThresholdPx) {
        val widthDp = with(density) { max(1, result.width).toDp() }
        val heightDp = with(density) { max(1, result.ascent + result.descent).toDp() }
        Box(
            modifier = baseModifier.padding(vertical = 4.dp),
            contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart,
        ) {
            Canvas(
                modifier = Modifier.size(width = widthDp, height = heightDp),
            ) {
                drawIntoCanvas { canvas ->
                    result.drawable.setBounds(0, 0, result.width, result.ascent + result.descent)
                    result.drawable.draw(canvas.nativeCanvas)
                }
            }
        }
        return
    }

    val scrollState = rememberScrollState()
    BoxWithConstraints(modifier = baseModifier) {
        val availableWidthPx = constraints.maxWidth.takeIf { it != Constraints.Infinity } ?: Int.MAX_VALUE
        when (result) {
            is FormulaRenderResult.Rendered -> {
                val overflows = result.width > availableWidthPx
                val alignment = if (centered && !overflows) Alignment.Center else Alignment.CenterStart
                val scrollModifier = if (overflows) {
                    Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = "$delimited, $scrollDesc" }
                        .testTag(RichContentTestTags.FORMULA_SCROLL)
                        .nestedScroll(ConsumeHorizontalNestedScroll)
                        .horizontalScroll(scrollState)
                } else {
                    Modifier.fillMaxWidth()
                }
                Box(
                    modifier = scrollModifier.padding(vertical = 4.dp),
                    contentAlignment = alignment,
                ) {
                    if (overflows) {
                        AndroidView(
                            factory = { ctx -> FormulaDrawableView(ctx) },
                            onReset = { view -> view.clearRendered() },
                            update = { view ->
                                view.updateRendered(result, delimited)
                            },
                        )
                    } else {
                        val widthDp = with(density) { max(1, result.width).toDp() }
                        val heightDp = with(density) { max(1, result.ascent + result.descent).toDp() }
                        Canvas(
                            modifier = Modifier.size(width = widthDp, height = heightDp),
                        ) {
                            drawIntoCanvas { canvas ->
                                result.drawable.setBounds(0, 0, result.width, result.ascent + result.descent)
                                result.drawable.draw(canvas.nativeCanvas)
                            }
                        }
                    }
                }
            }

            is FormulaRenderResult.Unsupported -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .nestedScroll(ConsumeHorizontalNestedScroll)
                        .horizontalScroll(scrollState)
                        .padding(vertical = 2.dp),
                    contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.warningBg)
                            .border(1.dp, palette.warningFg, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = result.source,
                            color = palette.warningFg,
                            fontFamily = FontFamily.Monospace,
                            fontSize = (textSizeSp * 0.85f).sp,
                        )
                    }
                }
            }
        }
    }
}

private class FormulaDrawableView(context: android.content.Context) : View(context) {
    private var rendered: FormulaRenderResult.Rendered? = null

    fun updateRendered(value: FormulaRenderResult.Rendered, accessibleLabel: String) {
        if (contentDescription != accessibleLabel) {
            contentDescription = accessibleLabel
        }
        if (rendered == value) return
        rendered = value
        requestLayout()
        invalidate()
    }

    fun clearRendered() {
        rendered = null
        contentDescription = null
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val r = rendered
        if (r == null) {
            setMeasuredDimension(0, 0)
            return
        }
        val w = max(1, r.width)
        val h = max(1, r.ascent + r.descent)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: AndroidCanvas) {
        val r = rendered ?: return
        r.drawable.setBounds(0, 0, r.width, r.ascent + r.descent)
        r.drawable.draw(canvas)
    }
}

@Composable
internal fun RichParagraphView(
    inlines: List<RichInline>,
    assets: AttemptAssetSource?,
    slots: Map<String, @Composable () -> Unit>,
    effectiveBlankNumbers: List<Int>,
    formulaEngine: FormulaEngine,
    palette: RichContentPalette,
    textSizeSp: Float,
    textColorArgb: Int,
    forceBold: Boolean = false,
    gravity: Int = Gravity.START,
    tabularNums: Boolean = false,
    lineSpacingMultiplier: Float = 1.2f,
    insideTableCell: Boolean = false,
) {
    val density = LocalDensity.current
    val textSizePx = textSizeSp * density.density * density.fontScale

    val unboundedPlan = remember(
        inlines,
        palette,
        density.density,
        effectiveBlankNumbers,
        formulaEngine,
        textSizePx,
        textColorArgb,
    ) {
        RichInlineLayoutPlanner.planUnboundedParagraph(
            inlines = inlines,
            palette = palette,
            density = density.density,
            effectiveBlankNumbers = effectiveBlankNumbers,
            formulaEngine = formulaEngine,
            textSizePx = textSizePx,
            baseTextColorArgb = textColorArgb,
        )
    }

    val minThresholdPx = with(density) { FORMULA_MIN_INLINE_THRESHOLD_DP.roundToPx() }
    val needsOverflowMeasure = if (insideTableCell || unboundedPlan.maxFormulaWidthPx <= minThresholdPx) {
        false
    } else {
        val screenWidthDp = LocalConfiguration.current.screenWidthDp.dp
        val effectiveContainerDp = if (screenWidthDp >= WIDE_SCREEN_MIN_DP) {
            minOf(screenWidthDp, WIDE_PANE_SAFE_WIDTH_DP)
        } else {
            screenWidthDp
        }
        val inlineThresholdDp = (effectiveContainerDp - FORMULA_INLINE_OVERFLOW_MARGIN_DP)
            .coerceAtLeast(FORMULA_MIN_INLINE_THRESHOLD_DP)
        unboundedPlan.maxFormulaWidthPx > with(density) { inlineThresholdDp.roundToPx() }
    }

    if (!needsOverflowMeasure) {
        val singleFormula = if (!insideTableCell && slots.isEmpty()) unboundedPlan.singleRenderedFormula else null
        if (singleFormula != null) {
            RichSingleFormulaParagraph(
                formula = singleFormula.first,
                rendered = singleFormula.second,
                textSizePx = textSizePx,
                forceBold = forceBold,
                gravity = gravity,
            )
            return
        }
        val fastBuilt = if (slots.isEmpty()) unboundedPlan.singleTextBuilt else null
        if (fastBuilt != null) {
            RichNativeTextView(
                built = fastBuilt,
                textSizePx = textSizePx,
                textColorArgb = textColorArgb,
                forceBold = forceBold,
                gravity = gravity,
                tabularNums = tabularNums,
                lineSpacingMultiplier = lineSpacingMultiplier,
                fillMaxWidth = true,
            )
        } else {
            RichParagraphSegments(
                inlines = inlines,
                availableWidthPx = 0,
                precomputedSegments = unboundedPlan.segments,
                assets = assets,
                slots = slots,
                effectiveBlankNumbers = effectiveBlankNumbers,
                formulaEngine = formulaEngine,
                palette = palette,
                textSizeSp = textSizeSp,
                textSizePx = textSizePx,
                textColorArgb = textColorArgb,
                forceBold = forceBold,
                gravity = gravity,
                tabularNums = tabularNums,
                lineSpacingMultiplier = lineSpacingMultiplier,
                insideTableCell = insideTableCell,
            )
        }
    } else {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val availableWidthPx = if (constraints.hasBoundedWidth) constraints.maxWidth else 0
            RichParagraphSegments(
                inlines = inlines,
                availableWidthPx = availableWidthPx,
                precomputedSegments = null,
                assets = assets,
                slots = slots,
                effectiveBlankNumbers = effectiveBlankNumbers,
                formulaEngine = formulaEngine,
                palette = palette,
                textSizeSp = textSizeSp,
                textSizePx = textSizePx,
                textColorArgb = textColorArgb,
                forceBold = forceBold,
                gravity = gravity,
                tabularNums = tabularNums,
                lineSpacingMultiplier = lineSpacingMultiplier,
                insideTableCell = false,
            )
        }
    }
}

@Composable
private fun RichParagraphSegments(
    inlines: List<RichInline>,
    availableWidthPx: Int,
    precomputedSegments: List<ParagraphSegment>?,
    assets: AttemptAssetSource?,
    slots: Map<String, @Composable () -> Unit>,
    effectiveBlankNumbers: List<Int>,
    formulaEngine: FormulaEngine,
    palette: RichContentPalette,
    textSizeSp: Float,
    textSizePx: Float,
    textColorArgb: Int,
    forceBold: Boolean,
    gravity: Int,
    tabularNums: Boolean,
    lineSpacingMultiplier: Float,
    insideTableCell: Boolean,
) {
    val density = LocalDensity.current
    val segments = precomputedSegments ?: remember(inlines, availableWidthPx, textSizePx, palette, formulaEngine, textColorArgb) {
        RichInlineLayoutPlanner.splitIntoSegments(
            inlines = inlines,
            availableWidthPx = availableWidthPx,
            textSizePx = textSizePx,
            palette = palette,
            density = density.density,
            formulaEngine = formulaEngine,
            textColorArgb = textColorArgb,
        )
    }

    if (segments.size == 1) {
        RichParagraphSegmentItem(
            segment = segments[0],
            assets = assets,
            slots = slots,
            effectiveBlankNumbers = effectiveBlankNumbers,
            formulaEngine = formulaEngine,
            palette = palette,
            density = density.density,
            textSizeSp = textSizeSp,
            textSizePx = textSizePx,
            textColorArgb = textColorArgb,
            forceBold = forceBold,
            gravity = gravity,
            tabularNums = tabularNums,
            lineSpacingMultiplier = lineSpacingMultiplier,
            insideTableCell = insideTableCell,
        )
    } else if (segments.isNotEmpty()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            segments.forEach { segment ->
                RichParagraphSegmentItem(
                    segment = segment,
                    assets = assets,
                    slots = slots,
                    effectiveBlankNumbers = effectiveBlankNumbers,
                    formulaEngine = formulaEngine,
                    palette = palette,
                    density = density.density,
                    textSizeSp = textSizeSp,
                    textSizePx = textSizePx,
                    textColorArgb = textColorArgb,
                    forceBold = forceBold,
                    gravity = gravity,
                    tabularNums = tabularNums,
                    lineSpacingMultiplier = lineSpacingMultiplier,
                    insideTableCell = insideTableCell,
                )
            }
        }
    }
}

@Composable
private fun RichParagraphSegmentItem(
    segment: ParagraphSegment,
    assets: AttemptAssetSource?,
    slots: Map<String, @Composable () -> Unit>,
    effectiveBlankNumbers: List<Int>,
    formulaEngine: FormulaEngine,
    palette: RichContentPalette,
    density: Float,
    textSizeSp: Float,
    textSizePx: Float,
    textColorArgb: Int,
    forceBold: Boolean,
    gravity: Int,
    tabularNums: Boolean,
    lineSpacingMultiplier: Float,
    insideTableCell: Boolean,
) {
    when (segment) {
        is ParagraphSegment.OverflowFormula -> {
            RichFormulaBlockView(
                formula = segment.formula,
                result = segment.result,
                palette = palette,
                textSizeSp = textSizeSp,
                centered = false,
                insideTableCell = insideTableCell,
            )
        }

        is ParagraphSegment.TextRun -> {
            val hasInlineImages = remember(segment.inlines) {
                segment.inlines.any { it is RichInline.Image }
            }
            if (hasInlineImages) {
                RichInlineImageParagraph(
                    segment = segment,
                    assets = assets,
                    slots = slots,
                    effectiveBlankNumbers = effectiveBlankNumbers,
                    formulaEngine = formulaEngine,
                    palette = palette,
                    textSizeSp = textSizeSp,
                    textSizePx = textSizePx,
                    textColorArgb = textColorArgb,
                    forceBold = forceBold,
                    gravity = gravity,
                    tabularNums = tabularNums,
                    lineSpacingMultiplier = lineSpacingMultiplier,
                    insideTableCell = insideTableCell,
                )
                return
            }

            val activeSlots = remember(segment.inlines, slots) {
                if (slots.isEmpty()) {
                    emptyList()
                } else {
                    segment.inlines
                        .filterIsInstance<RichInline.Slot>()
                        .map { it.id }
                        .filter { it in slots }
                        .distinct()
                }
            }

            if (activeSlots.isEmpty()) {
                val built = remember(
                    segment,
                    palette,
                    density,
                    effectiveBlankNumbers,
                    formulaEngine,
                    textSizePx,
                    textColorArgb,
                ) {
                    RichInlineLayoutPlanner.buildSpannable(
                        inlines = segment.inlines,
                        preRenderedFormulas = segment.preRenderedFormulas,
                        palette = palette,
                        density = density,
                        effectiveBlankNumbers = effectiveBlankNumbers,
                        slotSizes = emptyMap(),
                        formulaEngine = formulaEngine,
                        textSizePx = textSizePx,
                        baseTextColorArgb = textColorArgb,
                    )
                }
                RichNativeTextView(
                    built = built,
                    textSizePx = textSizePx,
                    textColorArgb = textColorArgb,
                    forceBold = forceBold,
                    gravity = gravity,
                    tabularNums = tabularNums,
                    lineSpacingMultiplier = lineSpacingMultiplier,
                    fillMaxWidth = true,
                )
            } else {
                RichParagraphWithSlots(
                    segment = segment,
                    activeSlotIds = activeSlots,
                    slots = slots,
                    palette = palette,
                    density = density,
                    effectiveBlankNumbers = effectiveBlankNumbers,
                    formulaEngine = formulaEngine,
                    textSizePx = textSizePx,
                    textColorArgb = textColorArgb,
                    forceBold = forceBold,
                    gravity = gravity,
                    tabularNums = tabularNums,
                    lineSpacingMultiplier = lineSpacingMultiplier,
                )
            }
        }
    }
}

private class RichParagraphTextView(context: android.content.Context) : TextView(context) {
    private var lastTextSizePx: Float = Float.NaN
    private var lastTextColorArgb: Int? = null
    private var lastForceBold: Boolean? = null
    private var lastGravity: Int? = null
    private var lastTabularNums: Boolean? = null
    private var lastLineSpacingMultiplier: Float = Float.NaN
    private var lastSpannable: android.text.Spanned? = null
    private var lastAccessibleText: String? = null
    private var cachedMetricsParams: Any? = null

    init {
        isClickable = false
        isLongClickable = false
        isFocusable = false
        isSaveEnabled = false
        isSaveFromParentEnabled = false
        linksClickable = false
        autoLinkMask = 0
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO
        }
        includeFontPadding = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            breakStrategy = LineBreaker.BREAK_STRATEGY_SIMPLE
        }
        hyphenationFrequency = AndroidLayout.HYPHENATION_FREQUENCY_NONE
    }

    fun bind(
        built: BuiltSpannable,
        textSizePx: Float,
        textColorArgb: Int,
        forceBold: Boolean,
        gravity: Int,
        tabularNums: Boolean,
        lineSpacingMultiplier: Float,
    ) {
        var metricsChanged = false
        if (lastTextSizePx != textSizePx) {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx)
            lastTextSizePx = textSizePx
            metricsChanged = true
        }
        if (lastTextColorArgb != textColorArgb) {
            setTextColor(textColorArgb)
            lastTextColorArgb = textColorArgb
        }
        if (lastForceBold != forceBold) {
            typeface = if (forceBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            lastForceBold = forceBold
            metricsChanged = true
        }
        if (lastGravity != gravity) {
            this.gravity = gravity
            lastGravity = gravity
        }
        if (lastTabularNums != tabularNums) {
            fontFeatureSettings = if (tabularNums) "tnum" else null
            lastTabularNums = tabularNums
            metricsChanged = true
        }
        if (lastLineSpacingMultiplier != lineSpacingMultiplier) {
            setLineSpacing(0f, lineSpacingMultiplier)
            lastLineSpacingMultiplier = lineSpacingMultiplier
        }
        if (metricsChanged) {
            cachedMetricsParams = null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && !forceBold && !tabularNums) {
            if (cachedMetricsParams == null) {
                val params = textMetricsParams
                cachedMetricsParams = params
                ParagraphPrecomputer.captureDefaultParams(params, textSizePx)
            }
        }
        if (lastSpannable !== built.spannable) {
            val appliedPrecomputed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && !forceBold && !tabularNums) {
                val precomputed = built.precomputedText
                val localParams = cachedMetricsParams as? android.text.PrecomputedText.Params
                if (precomputed != null && localParams != null && precomputed.params == localParams) {
                    try {
                        text = precomputed
                        true
                    } catch (_: IllegalArgumentException) {
                        false
                    }
                } else {
                    false
                }
            } else {
                false
            }
            if (!appliedPrecomputed) {
                text = built.spannable
            }
            lastSpannable = built.spannable
        }
        if (lastAccessibleText != built.accessibleText) {
            contentDescription = built.accessibleText
            lastAccessibleText = built.accessibleText
        }
    }

    fun resetForReuse() = Unit

    fun release() {
        text = ""
        contentDescription = null
        lastSpannable = null
        lastAccessibleText = null
    }
}

private object SingleFormulaBaseMetrics {
    private data class Key(val textSizePxBits: Int, val forceBold: Boolean)

    private val lock = Any()
    private val cache = HashMap<Key, Paint.FontMetricsInt>()

    fun forStyle(textSizePx: Float, forceBold: Boolean): Paint.FontMetricsInt {
        val key = Key(textSizePx.toRawBits(), forceBold)
        synchronized(lock) {
            cache[key]?.let { return it }
        }
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = textSizePx
            typeface = if (forceBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val fm = paint.fontMetricsInt
        synchronized(lock) {
            cache[key]?.let { return it }
            if (cache.size < 32) {
                cache[key] = fm
            }
        }
        return fm
    }
}

@Composable
private fun RichSingleFormulaParagraph(
    formula: RichInline.Formula,
    rendered: FormulaRenderResult.Rendered,
    textSizePx: Float,
    forceBold: Boolean,
    gravity: Int,
) {
    val density = LocalDensity.current
    val delimited = remember(formula) { formula.delimitedSource() }
    val baseFm = remember(textSizePx, forceBold) {
        SingleFormulaBaseMetrics.forStyle(textSizePx, forceBold)
    }
    val fmAscent = min(baseFm.ascent, -rendered.ascent)
    val fmDescent = max(baseFm.descent, rendered.descent)
    val fmTop = min(baseFm.top, fmAscent)
    val fmBottom = max(baseFm.bottom, fmDescent)
    val heightPx = max(1, fmBottom - fmTop)
    val drawTopY = (-fmTop - rendered.ascent).toFloat()
    val heightDp = with(density) { heightPx.toDp() }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp)
            .semantics { contentDescription = delimited }
            .testTag(RichContentTestTags.PARAGRAPH),
    ) {
        val drawX = when (gravity) {
            Gravity.END -> (size.width - rendered.width).coerceAtLeast(0f)
            Gravity.CENTER_HORIZONTAL -> ((size.width - rendered.width) / 2f).coerceAtLeast(0f)
            else -> 0f
        }
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            val save = native.save()
            native.translate(drawX, drawTopY)
            rendered.drawable.setBounds(0, 0, rendered.width, rendered.ascent + rendered.descent)
            rendered.drawable.draw(native)
            native.restoreToCount(save)
        }
    }
}

@Composable
private fun RichNativeTextView(
    built: BuiltSpannable,
    textSizePx: Float,
    textColorArgb: Int,
    forceBold: Boolean,
    gravity: Int,
    tabularNums: Boolean,
    lineSpacingMultiplier: Float,
    fillMaxWidth: Boolean,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        modifier = modifier
            .then(if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier)
            .semantics { contentDescription = built.accessibleText }
            .testTag(RichContentTestTags.PARAGRAPH),
        factory = { ctx -> RichParagraphTextView(ctx) },
        onReset = { tv -> tv.resetForReuse() },
        onRelease = { tv -> tv.release() },
        update = { tv ->
            tv.bind(
                built = built,
                textSizePx = textSizePx,
                textColorArgb = textColorArgb,
                forceBold = forceBold,
                gravity = gravity,
                tabularNums = tabularNums,
                lineSpacingMultiplier = lineSpacingMultiplier,
            )
        },
    )
}

@Composable
private fun RichParagraphWithSlots(
    segment: ParagraphSegment.TextRun,
    activeSlotIds: List<String>,
    slots: Map<String, @Composable () -> Unit>,
    palette: RichContentPalette,
    density: Float,
    effectiveBlankNumbers: List<Int>,
    formulaEngine: FormulaEngine,
    textSizePx: Float,
    textColorArgb: Int,
    forceBold: Boolean,
    gravity: Int,
    tabularNums: Boolean,
    lineSpacingMultiplier: Float,
) {
    SubcomposeLayout(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(RichContentTestTags.SLOT_HOST),
    ) { constraints ->
        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val slotPlaceables = linkedMapOf<String, androidx.compose.ui.layout.Placeable>()
        val slotSizes = linkedMapOf<String, Pair<Int, Int>>()

        activeSlotIds.forEach { slotId ->
            val composable = slots[slotId] ?: return@forEach
            val measurables = subcompose("slot_$slotId", composable)
            if (measurables.isNotEmpty()) {
                val placeable = measurables.first().measure(looseConstraints)
                slotPlaceables[slotId] = placeable
                slotSizes[slotId] = placeable.width to placeable.height
            }
        }

        val built = RichInlineLayoutPlanner.buildSpannable(
            inlines = segment.inlines,
            preRenderedFormulas = segment.preRenderedFormulas,
            palette = palette,
            density = density,
            effectiveBlankNumbers = effectiveBlankNumbers,
            slotSizes = slotSizes,
            formulaEngine = formulaEngine,
            textSizePx = textSizePx,
            baseTextColorArgb = textColorArgb,
        )

        val textMeasurable = subcompose("text_${built.spannable.length}_${slotSizes.hashCode()}") {
            RichNativeTextView(
                built = built,
                textSizePx = textSizePx,
                textColorArgb = textColorArgb,
                forceBold = forceBold,
                gravity = gravity,
                tabularNums = tabularNums,
                lineSpacingMultiplier = lineSpacingMultiplier,
                fillMaxWidth = true,
            )
        }.first()
        val textPlaceable = textMeasurable.measure(constraints)

        val layoutWidth = max(1, textPlaceable.width)
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = textSizePx
            typeface = if (forceBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            fontFeatureSettings = if (tabularNums) "tnum" else null
        }
        val staticLayoutBuilder = StaticLayout.Builder
            .obtain(built.spannable, 0, built.spannable.length, textPaint, layoutWidth)
            .setIncludePad(true)
            .setLineSpacing(0f, lineSpacingMultiplier)
            .setHyphenationFrequency(AndroidLayout.HYPHENATION_FREQUENCY_NONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            staticLayoutBuilder.setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE)
        }
        val staticLayout = staticLayoutBuilder.build()

        val placedOffsets = built.slotRanges.map { range ->
            val line = staticLayout.getLineForOffset(range.start)
            val x = staticLayout.getPrimaryHorizontal(range.start).roundToInt()
                .coerceIn(0, max(0, layoutWidth - range.widthPx))
            val lineTop = staticLayout.getLineTop(line)
            val lineBottom = staticLayout.getLineBottom(line)
            val y = (lineTop + ((lineBottom - lineTop - range.heightPx) / 2)).coerceAtLeast(0)
            Triple(range.slotId, x, y)
        }

        val totalHeight = max(
            textPlaceable.height,
            placedOffsets.maxOfOrNull { (id, _, y) -> y + (slotPlaceables[id]?.height ?: 0) } ?: 0,
        )

        layout(textPlaceable.width, totalHeight) {
            textPlaceable.placeRelative(0, 0)
            placedOffsets.forEach { (slotId, x, y) ->
                slotPlaceables[slotId]?.placeRelative(x, y)
            }
        }
    }
}

private fun splitLinesOnBreak(inlines: List<RichInline>): List<List<RichInline>> {
    val lines = mutableListOf(mutableListOf<RichInline>())
    for (inline in inlines) {
        if (inline is RichInline.LineBreak) {
            lines += mutableListOf<RichInline>()
        } else {
            lines.last() += inline
        }
    }
    return lines
}

private fun extractPlainText(inlines: List<RichInline>): String = buildString {
    for (inline in inlines) {
        when (inline) {
            is RichInline.Text -> append(inline.text)
            RichInline.LineBreak -> append(' ')
            is RichInline.Formula -> append(inline.delimitedSource())
            is RichInline.LabeledUnderline -> append(extractPlainText(inline.children))
            is RichInline.Blank -> append("(${inline.number}) ____")
            is RichInline.Slot -> append("[[${inline.id}]]")
            is RichInline.Image -> append(inline.alt)
        }
    }
}
