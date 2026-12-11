package vn.unicom.thi360.feature.richcontent.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vn.unicom.thi360.R
import vn.unicom.thi360.core.ui.ContrastAwareBitmapImage
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine
import vn.unicom.thi360.feature.richcontent.formula.FormulaRenderResult
import vn.unicom.thi360.feature.richcontent.model.AttemptAssetRef
import vn.unicom.thi360.feature.richcontent.model.RichInline
import vn.unicom.thi360.feature.richcontent.model.RichTextStyle
import vn.unicom.thi360.feature.richcontent.model.resolveBlankNumber

internal const val INLINE_CONTENT_ANNOTATION_TAG = "androidx.compose.foundation.text.inlineContent"
internal const val INLINE_IMAGE_ID_PREFIX = "inline_img_"
internal const val INLINE_FORMULA_ID_PREFIX = "inline_formula_"
internal const val INLINE_BLANK_ID_PREFIX = "inline_blank_"
internal const val INLINE_UNDERLINE_ID_PREFIX = "inline_underline_"
internal const val INLINE_SLOT_ID_PREFIX = "inline_slot_"

internal data class InlineImageEntry(
    val id: String,
    val image: RichInline.Image,
    val rangeStart: Int,
    val rangeEnd: Int,
)

internal data class InlineFormulaEntry(
    val id: String,
    val formula: RichInline.Formula,
    val indexInParent: Int,
)

internal data class InlineBlankEntry(
    val id: String,
    val chipText: String,
)

internal data class InlineUnderlineEntry(
    val id: String,
    val text: String,
    val label: Char,
)

internal data class InlineSlotEntry(
    val id: String,
    val slotId: String,
)

internal data class BuiltInlineAnnotatedParagraph(
    val annotatedString: AnnotatedString,
    val accessibleText: String,
    val images: List<InlineImageEntry>,
    val formulas: List<InlineFormulaEntry>,
    val blanks: List<InlineBlankEntry>,
    val underlines: List<InlineUnderlineEntry>,
    val slots: List<InlineSlotEntry>,
)

internal fun buildInlineAnnotatedParagraph(
    inlines: List<RichInline>,
    effectiveBlankNumbers: List<Int>,
    textSizeSp: Float,
    availableSlotIds: Set<String> = emptySet(),
): BuiltInlineAnnotatedParagraph {
    val images = mutableListOf<InlineImageEntry>()
    val formulas = mutableListOf<InlineFormulaEntry>()
    val blanks = mutableListOf<InlineBlankEntry>()
    val underlines = mutableListOf<InlineUnderlineEntry>()
    val slots = mutableListOf<InlineSlotEntry>()
    val accessible = StringBuilder()

    val annotated = buildAnnotatedString {
        inlines.forEachIndexed { idx, inline ->
            when (inline) {
                is RichInline.Text -> {
                    val style = inline.styles.toInlineSpanStyle(textSizeSp)
                    if (style != null) {
                        withStyle(style) {
                            append(inline.text)
                        }
                    } else {
                        append(inline.text)
                    }
                    accessible.append(inline.text)
                }

                RichInline.LineBreak -> {
                    append('\n')
                    accessible.append('\n')
                }

                is RichInline.Image -> {
                    val id = "$INLINE_IMAGE_ID_PREFIX$idx"
                    val altText = inline.alt.trim()
                    val start = length
                    appendInlineContent(id = id, alternateText = altText.ifEmpty { "\uFFFC" })
                    val end = length
                    images += InlineImageEntry(
                        id = id,
                        image = inline,
                        rangeStart = start,
                        rangeEnd = end,
                    )
                    if (altText.isNotEmpty()) {
                        accessible.append(altText)
                    }
                }

                is RichInline.Formula -> {
                    val id = "$INLINE_FORMULA_ID_PREFIX$idx"
                    val delimited = inline.delimitedSource()
                    appendInlineContent(id = id, alternateText = delimited.ifEmpty { "\uFFFC" })
                    formulas += InlineFormulaEntry(id = id, formula = inline, indexInParent = idx)
                    accessible.append(delimited)
                }

                is RichInline.Blank -> {
                    val id = "$INLINE_BLANK_ID_PREFIX$idx"
                    val displayNumber = resolveBlankNumber(inline.rawNumber, effectiveBlankNumbers)
                    val chipText = "($displayNumber) ____"
                    appendInlineContent(id = id, alternateText = chipText)
                    blanks += InlineBlankEntry(id = id, chipText = chipText)
                    accessible.append(chipText)
                }

                is RichInline.LabeledUnderline -> {
                    val id = "$INLINE_UNDERLINE_ID_PREFIX$idx"
                    val plainText = flattenInlineChildrenText(inline.children)
                    if (plainText.isNotEmpty()) {
                        appendInlineContent(id = id, alternateText = "$plainText (${inline.label})")
                        underlines += InlineUnderlineEntry(id = id, text = plainText, label = inline.label)
                        accessible.append(plainText).append(" (").append(inline.label).append(')')
                    }
                }

                is RichInline.Slot -> {
                    if (inline.id in availableSlotIds) {
                        val id = "$INLINE_SLOT_ID_PREFIX$idx"
                        appendInlineContent(id = id, alternateText = "[[${inline.id}]]")
                        slots += InlineSlotEntry(id = id, slotId = inline.id)
                    }
                }
            }
        }
    }

    return BuiltInlineAnnotatedParagraph(
        annotatedString = annotated,
        accessibleText = accessible.toString(),
        images = images,
        formulas = formulas,
        blanks = blanks,
        underlines = underlines,
        slots = slots,
    )
}

private fun Set<RichTextStyle>.toInlineSpanStyle(baseTextSizeSp: Float): SpanStyle? {
    if (isEmpty()) return null
    val decorations = mutableListOf<TextDecoration>()
    if (RichTextStyle.Underline in this) decorations += TextDecoration.Underline
    if (RichTextStyle.Strike in this) decorations += TextDecoration.LineThrough
    val isSub = RichTextStyle.Sub in this
    val isSup = RichTextStyle.Sup in this
    return SpanStyle(
        fontWeight = if (RichTextStyle.Bold in this) FontWeight.Bold else null,
        fontStyle = if (RichTextStyle.Italic in this) FontStyle.Italic else null,
        textDecoration = if (decorations.isEmpty()) null else TextDecoration.combine(decorations),
        fontSize = if (isSub || isSup) (baseTextSizeSp * RichScriptSpan.SCALE).sp else androidx.compose.ui.unit.TextUnit.Unspecified,
        baselineShift = when {
            isSub -> BaselineShift.Subscript
            isSup -> BaselineShift.Superscript
            else -> null
        },
    )
}

private fun flattenInlineChildrenText(inlines: List<RichInline>): String = buildString {
    for (inline in inlines) {
        when (inline) {
            is RichInline.Text -> append(inline.text)
            RichInline.LineBreak -> append(' ')
            is RichInline.LabeledUnderline -> append(flattenInlineChildrenText(inline.children))
            is RichInline.Formula -> append(inline.delimitedSource())
            is RichInline.Blank -> append("(${inline.number}) ____")
            is RichInline.Slot -> append("[[${inline.id}]]")
            is RichInline.Image -> append(inline.alt)
        }
    }
}

private sealed interface InlineImageLoadState {
    data object Loading : InlineImageLoadState
    data class Loaded(val bitmap: Bitmap, val cacheKey: String) : InlineImageLoadState
    data object Failed : InlineImageLoadState
}

@Composable
internal fun RichInlineImageParagraph(
    segment: ParagraphSegment.TextRun,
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
    if (insideTableCell) {
        val density = LocalDensity.current
        var measuredWidthPx by remember { mutableIntStateOf(0) }
        val availableWidthDp = if (measuredWidthPx > 0) {
            with(density) { measuredWidthPx.toDp().value }.coerceAtLeast(1f)
        } else {
            Float.POSITIVE_INFINITY
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { measuredWidthPx = it.width },
        ) {
            RichInlineImageParagraphContent(
                segment = segment,
                availableWidthDp = availableWidthDp,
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
            )
        }
    } else {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val availableWidthDp = if (constraints.hasBoundedWidth) {
                maxWidth.value.coerceAtLeast(1f)
            } else {
                Float.POSITIVE_INFINITY
            }
            RichInlineImageParagraphContent(
                segment = segment,
                availableWidthDp = availableWidthDp,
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
            )
        }
    }
}

@Composable
private fun RichInlineImageParagraphContent(
    segment: ParagraphSegment.TextRun,
    availableWidthDp: Float,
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
) {
    val density = LocalDensity.current
    val availableSlotIds = remember(slots) { slots.keys }
    val built = remember(segment.inlines, effectiveBlankNumbers, textSizeSp, availableSlotIds) {
        buildInlineAnnotatedParagraph(
            inlines = segment.inlines,
            effectiveBlankNumbers = effectiveBlankNumbers,
            textSizeSp = textSizeSp,
            availableSlotIds = availableSlotIds,
        )
    }

    val uniqueRefs = remember(built.images) {
        built.images.map { it.image.ref }.distinct()
    }
    val loadStates = remember(uniqueRefs, assets) {
        mutableStateMapOf<AttemptAssetRef, InlineImageLoadState>()
    }
    val retryTokens = remember(uniqueRefs, assets) {
        mutableStateMapOf<AttemptAssetRef, Int>()
    }

    uniqueRefs.forEach { ref ->
        val retryToken = retryTokens[ref] ?: 0
        LaunchedEffect(ref, assets, retryToken) {
            if (ref === AttemptAssetRef.Blocked || assets == null) {
                loadStates[ref] = InlineImageLoadState.Failed
                return@LaunchedEffect
            }
            loadStates[ref] = InlineImageLoadState.Loading
            val cacheKey = runCatching { assets.resolveUrl(ref) }.getOrElse { ref.toString() }
            val decoded = runCatching {
                val bytes = assets.load(ref)
                withContext(Dispatchers.Default) {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            }.getOrNull()
            loadStates[ref] = if (decoded != null) {
                InlineImageLoadState.Loaded(bitmap = decoded, cacheKey = cacheKey)
            } else {
                InlineImageLoadState.Failed
            }
        }
    }

    val loadingFallbackDesc = stringResource(R.string.richcontent_image_loading)
    val failedText = stringResource(R.string.richcontent_image_load_failed)

    val inlineContent = buildMap<String, InlineTextContent> {
        built.images.forEach { entry ->
            val ref = entry.image.ref
            val state = loadStates[ref] ?: if (ref === AttemptAssetRef.Blocked || assets == null) {
                InlineImageLoadState.Failed
            } else {
                InlineImageLoadState.Loading
            }
            val displaySize = when (state) {
                InlineImageLoadState.Loading -> resolveRichImageSizeDp(
                    sizing = RichImageSizing.Intrinsic,
                    availableWidthDp = availableWidthDp,
                    attributeWidthPx = entry.image.width,
                    attributeHeightPx = entry.image.height,
                    intrinsicWidthPx = null,
                    intrinsicHeightPx = null,
                )

                is InlineImageLoadState.Loaded -> resolveRichImageSizeDp(
                    sizing = RichImageSizing.Intrinsic,
                    availableWidthDp = availableWidthDp,
                    attributeWidthPx = entry.image.width,
                    attributeHeightPx = entry.image.height,
                    intrinsicWidthPx = state.bitmap.width,
                    intrinsicHeightPx = state.bitmap.height,
                )

                InlineImageLoadState.Failed -> {
                    val label = entry.image.alt.trim().ifEmpty { failedText }
                    val rawW = (label.length * 7f + 34f).coerceIn(48f, 220f)
                    val clampedW = if (availableWidthDp.isFinite()) minOf(rawW, availableWidthDp) else rawW
                    RichImageDisplaySize(widthDp = clampedW.coerceAtLeast(1f), heightDp = 28f)
                }
            }
            val placeholderWidth = with(density) { displaySize.widthDp.dp.toSp() }
            val placeholderHeight = with(density) { displaySize.heightDp.dp.toSp() }

            put(
                entry.id,
                InlineTextContent(
                    placeholder = Placeholder(
                        width = placeholderWidth,
                        height = placeholderHeight,
                        placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                    ),
                ) {
                    when (state) {
                        InlineImageLoadState.Loading -> {
                            val loadingDesc = entry.image.alt.ifBlank { loadingFallbackDesc }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(palette.quoteBackground)
                                    .border(1.dp, palette.border, RoundedCornerShape(6.dp))
                                    .semantics { contentDescription = loadingDesc }
                                    .testTag(RichContentTestTags.IMAGE_LOADING),
                            )
                        }

                        is InlineImageLoadState.Loaded -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag(RichContentTestTags.IMAGE_CONTENT),
                                contentAlignment = Alignment.Center,
                            ) {
                                ContrastAwareBitmapImage(
                                    bitmap = state.bitmap,
                                    cacheKey = state.cacheKey,
                                    contentDescription = entry.image.alt.ifBlank { null },
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }

                        InlineImageLoadState.Failed -> {
                            val trimmedAlt = entry.image.alt.trim()
                            val errorDesc = if (trimmedAlt.isEmpty()) failedText else "$trimmedAlt. $failedText"
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(palette.quoteBackground)
                                    .border(1.dp, palette.border, RoundedCornerShape(6.dp))
                                    .clickable(role = Role.Button) {
                                        if (loadStates[ref] is InlineImageLoadState.Failed) {
                                            loadStates[ref] = InlineImageLoadState.Loading
                                            retryTokens[ref] = (retryTokens[ref] ?: 0) + 1
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .semantics { contentDescription = errorDesc }
                                    .testTag(RichContentTestTags.IMAGE_ERROR),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                BrokenImageIcon(color = palette.textMuted, modifier = Modifier.size(16.dp))
                                Text(
                                    text = trimmedAlt.ifEmpty { failedText },
                                    color = palette.textSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                },
            )
        }

        built.formulas.forEach { entry ->
            val result = segment.preRenderedFormulas[entry.indexInParent]
                ?: FormulaRenderCache.render(formulaEngine, entry.formula, textSizePx, textColorArgb)
            when (result) {
                is FormulaRenderResult.Rendered -> {
                    val widthSp = with(density) { max(1, result.width).toDp().toSp() }
                    val heightSp = with(density) { max(1, result.ascent + result.descent).toDp().toSp() }
                    put(
                        entry.id,
                        InlineTextContent(
                            placeholder = Placeholder(
                                width = widthSp,
                                height = heightSp,
                                placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                            ),
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .semantics { contentDescription = entry.formula.delimitedSource() },
                            ) {
                                drawIntoCanvas { canvas ->
                                    result.drawable.setBounds(0, 0, result.width, result.ascent + result.descent)
                                    result.drawable.draw(canvas.nativeCanvas)
                                }
                            }
                        },
                    )
                }

                is FormulaRenderResult.Unsupported -> {
                    val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        typeface = Typeface.MONOSPACE
                        textSize = textSizePx * 0.85f
                    }
                    val padX = 6f * density.density
                    val padY = 2f * density.density
                    val widthPx = ceil(monoPaint.measureText(result.source) + padX * 2f).toInt().coerceAtLeast(1)
                    val fm = monoPaint.fontMetricsInt
                    val heightPx = max(1, (fm.descent - fm.ascent) + ceil(padY * 2f).toInt())
                    val widthSp = with(density) { widthPx.toDp().toSp() }
                    val heightSp = with(density) { heightPx.toDp().toSp() }
                    put(
                        entry.id,
                        InlineTextContent(
                            placeholder = Placeholder(
                                width = widthSp,
                                height = heightSp,
                                placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                            ),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(palette.warningBg)
                                    .border(1.dp, palette.warningFg, RoundedCornerShape(4.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = result.source,
                                    color = palette.warningFg,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = (textSizeSp * 0.85f).sp,
                                    maxLines = 1,
                                )
                            }
                        },
                    )
                }
            }
        }

        built.blanks.forEach { entry ->
            val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.DEFAULT_BOLD
                textSize = textSizePx * 0.85f
            }
            val padX = 8f * density.density
            val padY = 2f * density.density
            val widthPx = ceil(chipPaint.measureText(entry.chipText) + padX * 2f).toInt().coerceAtLeast(1)
            val fm = chipPaint.fontMetricsInt
            val heightPx = max(1, (fm.descent - fm.ascent) + ceil(padY * 2f).toInt())
            val widthSp = with(density) { widthPx.toDp().toSp() }
            val heightSp = with(density) { heightPx.toDp().toSp() }
            put(
                entry.id,
                InlineTextContent(
                    placeholder = Placeholder(
                        width = widthSp,
                        height = heightSp,
                        placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                    ),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.blankBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            drawRoundRect(
                                color = palette.blankFg,
                                style = Stroke(
                                    width = max(1f, density.density),
                                    pathEffect = PathEffect.dashPathEffect(
                                        floatArrayOf(4f * density.density, 3f * density.density),
                                        0f,
                                    ),
                                ),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f * density.density),
                            )
                        }
                        Text(
                            text = entry.chipText,
                            color = palette.blankFg,
                            fontWeight = FontWeight.Bold,
                            fontSize = (textSizeSp * 0.85f).sp,
                            maxLines = 1,
                        )
                    }
                },
            )
        }

        built.underlines.forEach { entry ->
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = if (forceBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                textSize = textSizePx
            }
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.DEFAULT_BOLD
                textSize = max(11f * density.density, textSizePx * 0.68f)
            }
            val widthPx = ceil(max(textPaint.measureText(entry.text), labelPaint.measureText(entry.label.toString())))
                .toInt()
                .coerceAtLeast(1)
            val textH = textPaint.fontMetricsInt.let { it.descent - it.ascent }
            val labelH = labelPaint.fontMetricsInt.let { it.descent - it.ascent }
            val heightPx = max(1, textH + labelH + ceil(6f * density.density).toInt())
            val widthSp = with(density) { widthPx.toDp().toSp() }
            val heightSp = with(density) { heightPx.toDp().toSp() }
            put(
                entry.id,
                InlineTextContent(
                    placeholder = Placeholder(
                        width = widthSp,
                        height = heightSp,
                        placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                    ),
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = entry.text,
                            color = Color(textColorArgb),
                            fontSize = textSizeSp.sp,
                            fontWeight = if (forceBold) FontWeight.Bold else null,
                            textDecoration = TextDecoration.Underline,
                            maxLines = 1,
                        )
                        Text(
                            text = entry.label.toString(),
                            color = palette.primaryText,
                            fontSize = max(11f, textSizeSp * 0.68f).sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                },
            )
        }

        built.slots.forEach { entry ->
            val composable = slots[entry.slotId] ?: return@forEach
            val widthSp = with(density) { 80.dp.toSp() }
            val heightSp = with(density) { 36.dp.toSp() }
            put(
                entry.id,
                InlineTextContent(
                    placeholder = Placeholder(
                        width = widthSp,
                        height = heightSp,
                        placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                    ),
                ) {
                    composable()
                },
            )
        }
    }

    val textAlign = when (gravity) {
        Gravity.CENTER_HORIZONTAL -> TextAlign.Center
        Gravity.END -> TextAlign.End
        else -> TextAlign.Start
    }

    Text(
        text = built.annotatedString,
        inlineContent = inlineContent,
        color = Color(textColorArgb),
        fontSize = textSizeSp.sp,
        fontWeight = if (forceBold) FontWeight.Bold else FontWeight.Normal,
        textAlign = textAlign,
        style = TextStyle(
            lineHeight = (textSizeSp * lineSpacingMultiplier).sp,
            fontFeatureSettings = if (tabularNums) "tnum" else null,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(RichContentTestTags.PARAGRAPH),
    )
}
