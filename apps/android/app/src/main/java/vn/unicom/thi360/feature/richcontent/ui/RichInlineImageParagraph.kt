package vn.unicom.thi360.feature.richcontent.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.os.Build
import android.text.Layout as AndroidLayout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vn.unicom.thi360.R
import vn.unicom.thi360.core.ui.ContrastAwareBitmapImage
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine
import vn.unicom.thi360.feature.richcontent.model.AttemptAssetRef
import vn.unicom.thi360.feature.richcontent.model.RichInline

private const val MAX_INLINE_ERROR_BADGE_WIDTH_DP = 220f
private const val MIN_INLINE_ERROR_BADGE_HEIGHT_DP = 24f

private data class InlineImageEntry(
    val indexInParent: Int,
    val image: RichInline.Image,
)

private sealed interface InlineImageLoadState {
    data object Loading : InlineImageLoadState
    data class Loaded(val bitmap: Bitmap, val cacheKey: String) : InlineImageLoadState
    data object Failed : InlineImageLoadState
}

private class MixedParagraphStateHolder {
    var textView: RichParagraphTextView? = null
    var lastBuilt: BuiltSpannable? = null
    var lastBuiltKey: BuiltKey? = null

    data class BuiltKey(
        val inlines: List<RichInline>,
        val slotSizes: Map<String, Pair<Int, Int>>,
        val imageSizes: Map<Int, Pair<Int, Int>>,
        val palette: RichContentPalette,
        val densityBits: Int,
        val effectiveBlankNumbers: List<Int>,
        val formulaEngine: FormulaEngine,
        val textSizePxBits: Int,
        val textColorArgb: Int,
    )
}

@Composable
internal fun RichMixedInlineParagraph(
    segment: ParagraphSegment.TextRun,
    activeSlotIds: List<String>,
    assets: AttemptAssetSource?,
    slots: Map<String, @Composable () -> Unit>,
    effectiveBlankNumbers: List<Int>,
    formulaEngine: FormulaEngine,
    palette: RichContentPalette,
    density: Float,
    textSizePx: Float,
    textColorArgb: Int,
    forceBold: Boolean,
    gravity: Int,
    tabularNums: Boolean,
    lineSpacingMultiplier: Float,
) {
    val inlineImages = remember(segment.inlines) {
        buildList {
            segment.inlines.forEachIndexed { idx, inline ->
                if (inline is RichInline.Image) {
                    add(InlineImageEntry(indexInParent = idx, image = inline))
                }
            }
        }
    }

    val uniqueRefs = remember(inlineImages) {
        inlineImages.map { it.image.ref }.distinct()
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

    val imageStates = inlineImages.map { entry ->
        val ref = entry.image.ref
        loadStates[ref] ?: if (ref === AttemptAssetRef.Blocked || assets == null) {
            InlineImageLoadState.Failed
        } else {
            InlineImageLoadState.Loading
        }
    }

    val loadingFallbackDesc = stringResource(R.string.richcontent_image_loading)
    val failedText = stringResource(R.string.richcontent_image_load_failed)
    val accessibleText = remember(segment.inlines, effectiveBlankNumbers) {
        RichInlineLayoutPlanner.accessibleTextOf(segment.inlines, effectiveBlankNumbers)
    }
    val holder = remember { MixedParagraphStateHolder() }

    val measurePolicy = remember(
        segment,
        activeSlotIds,
        inlineImages,
        imageStates,
        palette,
        density,
        effectiveBlankNumbers,
        formulaEngine,
        textSizePx,
        textColorArgb,
        forceBold,
        gravity,
        tabularNums,
        lineSpacingMultiplier,
    ) {
        createMixedParagraphMeasurePolicy(
            holder = holder,
            segment = segment,
            activeSlotIds = activeSlotIds,
            inlineImages = inlineImages,
            imageStates = imageStates,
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

    Layout(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (activeSlotIds.isNotEmpty()) {
                    Modifier.testTag(RichContentTestTags.SLOT_HOST)
                } else {
                    Modifier
                },
            ),
        measurePolicy = measurePolicy,
        content = {
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = accessibleText }
                    .testTag(RichContentTestTags.PARAGRAPH),
                factory = { ctx ->
                    RichParagraphTextView(ctx).also { tv ->
                        holder.textView = tv
                        holder.lastBuilt?.let { built ->
                            tv.bind(
                                built = built,
                                textSizePx = textSizePx,
                                textColorArgb = textColorArgb,
                                forceBold = forceBold,
                                gravity = gravity,
                                tabularNums = tabularNums,
                                lineSpacingMultiplier = lineSpacingMultiplier,
                            )
                        }
                    }
                },
                onReset = { tv -> tv.resetForReuse() },
                onRelease = { tv ->
                    if (holder.textView === tv) {
                        holder.textView = null
                    }
                    tv.release()
                },
                update = { tv ->
                    holder.textView = tv
                    holder.lastBuilt?.let { built ->
                        tv.bind(
                            built = built,
                            textSizePx = textSizePx,
                            textColorArgb = textColorArgb,
                            forceBold = forceBold,
                            gravity = gravity,
                            tabularNums = tabularNums,
                            lineSpacingMultiplier = lineSpacingMultiplier,
                        )
                    }
                },
            )

            activeSlotIds.forEach { slotId ->
                key(slotId) {
                    Box {
                        slots[slotId]?.invoke()
                    }
                }
            }

            inlineImages.forEachIndexed { idx, entry ->
                val state = imageStates[idx]
                key(entry.indexInParent) {
                    InlineImageOverlayContent(
                        entry = entry,
                        state = state,
                        palette = palette,
                        loadingFallbackDesc = loadingFallbackDesc,
                        failedText = failedText,
                        onRetry = {
                            val ref = entry.image.ref
                            if (loadStates[ref] is InlineImageLoadState.Failed) {
                                loadStates[ref] = InlineImageLoadState.Loading
                                retryTokens[ref] = (retryTokens[ref] ?: 0) + 1
                            }
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun InlineImageOverlayContent(
    entry: InlineImageEntry,
    state: InlineImageLoadState,
    palette: RichContentPalette,
    loadingFallbackDesc: String,
    failedText: String,
    onRetry: () -> Unit,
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
                    .clip(RoundedCornerShape(6.dp))
                    .background(palette.quoteBackground)
                    .border(1.dp, palette.border, RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button, onClick = onRetry)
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
}

internal fun buildMixedParagraphTextPaint(
    textSizePx: Float,
    forceBold: Boolean,
    tabularNums: Boolean,
): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    textSize = textSizePx
    typeface = if (forceBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    fontFeatureSettings = if (tabularNums) "tnum" else null
}

internal fun buildMixedParagraphStaticLayout(
    built: BuiltSpannable,
    textPaint: TextPaint,
    layoutWidth: Int,
    gravity: Int,
    lineSpacingMultiplier: Float,
): StaticLayout {
    val alignment = when (gravity and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK) {
        Gravity.CENTER_HORIZONTAL -> AndroidLayout.Alignment.ALIGN_CENTER
        Gravity.END, Gravity.RIGHT -> AndroidLayout.Alignment.ALIGN_OPPOSITE
        else -> AndroidLayout.Alignment.ALIGN_NORMAL
    }
    val builder = StaticLayout.Builder
        .obtain(built.spannable, 0, built.spannable.length, textPaint, max(1, layoutWidth))
        .setAlignment(alignment)
        .setIncludePad(true)
        .setLineSpacing(0f, lineSpacingMultiplier)
        .setHyphenationFrequency(AndroidLayout.HYPHENATION_FREQUENCY_NONE)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        builder.setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE)
    }
    return builder.build()
}

internal fun computeInlineCenteredPlacement(
    staticLayout: StaticLayout,
    textPaint: TextPaint,
    layoutWidth: Int,
    start: Int,
    widthPx: Int,
    heightPx: Int,
): Pair<Int, Int> {
    val baseFm = textPaint.fontMetricsInt
    val textMid = (baseFm.ascent + baseFm.descent) / 2
    val line = staticLayout.getLineForOffset(start)
    val x = staticLayout.getPrimaryHorizontal(start).roundToInt()
        .coerceIn(0, max(0, layoutWidth - widthPx))
    val lineTop = staticLayout.getLineTop(line)
    val lineBottom = staticLayout.getLineBottom(line)
    val baseline = staticLayout.getLineBaseline(line)
    val y = (baseline + textMid - (heightPx / 2))
        .coerceIn(lineTop, max(lineTop, lineBottom - heightPx))
    return x to y
}

private fun createMixedParagraphMeasurePolicy(
    holder: MixedParagraphStateHolder,
    segment: ParagraphSegment.TextRun,
    activeSlotIds: List<String>,
    inlineImages: List<InlineImageEntry>,
    imageStates: List<InlineImageLoadState>,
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
): MeasurePolicy {
    fun buildTextPaint(): TextPaint = buildMixedParagraphTextPaint(
        textSizePx = textSizePx,
        forceBold = forceBold,
        tabularNums = tabularNums,
    )

    fun buildStaticLayout(built: BuiltSpannable, textPaint: TextPaint, layoutWidth: Int): StaticLayout =
        buildMixedParagraphStaticLayout(
            built = built,
            textPaint = textPaint,
            layoutWidth = layoutWidth,
            gravity = gravity,
            lineSpacingMultiplier = lineSpacingMultiplier,
        )

    fun buildIntrinsicSpannable(
        measurables: List<IntrinsicMeasurable>,
        availableWidthDp: Float,
        height: Int,
    ): BuiltSpannable {
        val slotMeasurables = measurables.subList(1, 1 + activeSlotIds.size)
        val imageMeasurables = measurables.subList(1 + activeSlotIds.size, measurables.size)
        val slotSizes = linkedMapOf<String, Pair<Int, Int>>()
        activeSlotIds.forEachIndexed { i, slotId ->
            val w = slotMeasurables[i].maxIntrinsicWidth(height).coerceAtLeast(1)
            val h = slotMeasurables[i].maxIntrinsicHeight(w).coerceAtLeast(1)
            slotSizes[slotId] = w to h
        }
        val imageSizes = linkedMapOf<Int, Pair<Int, Int>>()
        val maxErrorBadgePx = (MAX_INLINE_ERROR_BADGE_WIDTH_DP * density).roundToInt().coerceAtLeast(1)
        val minErrorBadgeH = (MIN_INLINE_ERROR_BADGE_HEIGHT_DP * density).roundToInt().coerceAtLeast(1)
        inlineImages.forEachIndexed { i, entry ->
            val state = imageStates[i]
            val sizePx = when (state) {
                InlineImageLoadState.Loading -> {
                    val dp = resolveRichImageSizeDp(
                        sizing = RichImageSizing.Intrinsic,
                        availableWidthDp = availableWidthDp,
                        attributeWidthPx = entry.image.width,
                        attributeHeightPx = entry.image.height,
                    )
                    (dp.widthDp * density).roundToInt().coerceAtLeast(1) to
                        (dp.heightDp * density).roundToInt().coerceAtLeast(1)
                }

                is InlineImageLoadState.Loaded -> {
                    val dp = resolveRichImageSizeDp(
                        sizing = RichImageSizing.Intrinsic,
                        availableWidthDp = availableWidthDp,
                        attributeWidthPx = entry.image.width,
                        attributeHeightPx = entry.image.height,
                        intrinsicWidthPx = state.bitmap.width,
                        intrinsicHeightPx = state.bitmap.height,
                    )
                    (dp.widthDp * density).roundToInt().coerceAtLeast(1) to
                        (dp.heightDp * density).roundToInt().coerceAtLeast(1)
                }

                InlineImageLoadState.Failed -> {
                    val w = imageMeasurables[i].maxIntrinsicWidth(height).coerceIn(1, maxErrorBadgePx)
                    val h = imageMeasurables[i].maxIntrinsicHeight(w).coerceAtLeast(minErrorBadgeH)
                    w to h
                }
            }
            imageSizes[entry.indexInParent] = sizePx
        }
        return RichInlineLayoutPlanner.buildSpannable(
            inlines = segment.inlines,
            preRenderedFormulas = segment.preRenderedFormulas,
            palette = palette,
            density = density,
            effectiveBlankNumbers = effectiveBlankNumbers,
            slotSizes = slotSizes,
            inlineImageSizes = imageSizes,
            formulaEngine = formulaEngine,
            textSizePx = textSizePx,
            baseTextColorArgb = textColorArgb,
        )
    }

    return object : MeasurePolicy {
        override fun MeasureScope.measure(
            measurables: List<Measurable>,
            constraints: Constraints,
        ): MeasureResult {
            val textMeasurable = measurables[0]
            val slotMeasurables = measurables.subList(1, 1 + activeSlotIds.size)
            val imageMeasurables = measurables.subList(1 + activeSlotIds.size, measurables.size)

            val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
            val availableWidthPx = if (constraints.hasBoundedWidth) {
                constraints.maxWidth.coerceAtLeast(1)
            } else {
                Int.MAX_VALUE
            }
            val availableWidthDp = if (constraints.hasBoundedWidth) {
                availableWidthPx / density
            } else {
                Float.POSITIVE_INFINITY
            }

            val slotPlaceables = linkedMapOf<String, Placeable>()
            val slotSizes = linkedMapOf<String, Pair<Int, Int>>()
            activeSlotIds.forEachIndexed { i, slotId ->
                val placeable = slotMeasurables[i].measure(looseConstraints)
                slotPlaceables[slotId] = placeable
                slotSizes[slotId] = placeable.width to placeable.height
            }

            val imagePlaceables = linkedMapOf<Int, Placeable>()
            val imageSizes = linkedMapOf<Int, Pair<Int, Int>>()
            val maxErrorBadgePx = if (constraints.hasBoundedWidth) {
                min(availableWidthPx, (MAX_INLINE_ERROR_BADGE_WIDTH_DP * density).roundToInt().coerceAtLeast(1))
            } else {
                (MAX_INLINE_ERROR_BADGE_WIDTH_DP * density).roundToInt().coerceAtLeast(1)
            }
            val minErrorBadgeH = (MIN_INLINE_ERROR_BADGE_HEIGHT_DP * density).roundToInt().coerceAtLeast(1)

            inlineImages.forEachIndexed { i, entry ->
                val state = imageStates[i]
                val placeable = when (state) {
                    InlineImageLoadState.Loading -> {
                        val displaySize = resolveRichImageSizeDp(
                            sizing = RichImageSizing.Intrinsic,
                            availableWidthDp = availableWidthDp,
                            attributeWidthPx = entry.image.width,
                            attributeHeightPx = entry.image.height,
                        )
                        val wPx = (displaySize.widthDp * density).roundToInt().coerceAtLeast(1)
                        val hPx = (displaySize.heightDp * density).roundToInt().coerceAtLeast(1)
                        imageMeasurables[i].measure(Constraints.fixed(wPx, hPx))
                    }

                    is InlineImageLoadState.Loaded -> {
                        val displaySize = resolveRichImageSizeDp(
                            sizing = RichImageSizing.Intrinsic,
                            availableWidthDp = availableWidthDp,
                            attributeWidthPx = entry.image.width,
                            attributeHeightPx = entry.image.height,
                            intrinsicWidthPx = state.bitmap.width,
                            intrinsicHeightPx = state.bitmap.height,
                        )
                        val wPx = (displaySize.widthDp * density).roundToInt().coerceAtLeast(1)
                        val hPx = (displaySize.heightDp * density).roundToInt().coerceAtLeast(1)
                        imageMeasurables[i].measure(Constraints.fixed(wPx, hPx))
                    }

                    InlineImageLoadState.Failed -> {
                        val errorConstraints = Constraints(
                            minWidth = 0,
                            maxWidth = maxErrorBadgePx,
                            minHeight = minErrorBadgeH,
                            maxHeight = Constraints.Infinity,
                        )
                        imageMeasurables[i].measure(errorConstraints)
                    }
                }
                imagePlaceables[entry.indexInParent] = placeable
                imageSizes[entry.indexInParent] = placeable.width to placeable.height
            }

            val builtKey = MixedParagraphStateHolder.BuiltKey(
                inlines = segment.inlines,
                slotSizes = slotSizes.toMap(),
                imageSizes = imageSizes.toMap(),
                palette = palette,
                densityBits = density.toRawBits(),
                effectiveBlankNumbers = effectiveBlankNumbers,
                formulaEngine = formulaEngine,
                textSizePxBits = textSizePx.toRawBits(),
                textColorArgb = textColorArgb,
            )
            val built = if (holder.lastBuiltKey == builtKey && holder.lastBuilt != null) {
                holder.lastBuilt!!
            } else {
                RichInlineLayoutPlanner.buildSpannable(
                    inlines = segment.inlines,
                    preRenderedFormulas = segment.preRenderedFormulas,
                    palette = palette,
                    density = density,
                    effectiveBlankNumbers = effectiveBlankNumbers,
                    slotSizes = slotSizes,
                    inlineImageSizes = imageSizes,
                    formulaEngine = formulaEngine,
                    textSizePx = textSizePx,
                    baseTextColorArgb = textColorArgb,
                ).also {
                    holder.lastBuilt = it
                    holder.lastBuiltKey = builtKey
                }
            }

            holder.textView?.bind(
                built = built,
                textSizePx = textSizePx,
                textColorArgb = textColorArgb,
                forceBold = forceBold,
                gravity = gravity,
                tabularNums = tabularNums,
                lineSpacingMultiplier = lineSpacingMultiplier,
            )

            val textPlaceable = textMeasurable.measure(constraints)
            val layoutWidth = max(1, textPlaceable.width)
            val textPaint = buildTextPaint()
            val staticLayout = buildStaticLayout(built, textPaint, layoutWidth)

            val placedSlots = built.slotRanges.map { range ->
                val (x, y) = computeInlineCenteredPlacement(
                    staticLayout = staticLayout,
                    textPaint = textPaint,
                    layoutWidth = layoutWidth,
                    start = range.start,
                    widthPx = range.widthPx,
                    heightPx = range.heightPx,
                )
                Triple(range.slotId, x, y)
            }
            val placedImages = built.imageRanges.map { range ->
                val (x, y) = computeInlineCenteredPlacement(
                    staticLayout = staticLayout,
                    textPaint = textPaint,
                    layoutWidth = layoutWidth,
                    start = range.start,
                    widthPx = range.widthPx,
                    heightPx = range.heightPx,
                )
                Triple(range.imageIndex, x, y)
            }

            val maxSlotBottom = placedSlots.maxOfOrNull { (id, _, y) ->
                y + (slotPlaceables[id]?.height ?: 0)
            } ?: 0
            val maxImageBottom = placedImages.maxOfOrNull { (idx, _, y) ->
                y + (imagePlaceables[idx]?.height ?: 0)
            } ?: 0
            val totalHeight = max(textPlaceable.height, max(maxSlotBottom, maxImageBottom))

            return layout(textPlaceable.width, totalHeight) {
                textPlaceable.placeRelative(0, 0)
                placedSlots.forEach { (slotId, x, y) ->
                    slotPlaceables[slotId]?.placeRelative(x, y)
                }
                placedImages.forEach { (imageIndex, x, y) ->
                    imagePlaceables[imageIndex]?.placeRelative(x, y)
                }
            }
        }

        override fun IntrinsicMeasureScope.maxIntrinsicWidth(
            measurables: List<IntrinsicMeasurable>,
            height: Int,
        ): Int {
            val built = buildIntrinsicSpannable(
                measurables = measurables,
                availableWidthDp = Float.POSITIVE_INFINITY,
                height = height,
            )
            return ceil(AndroidLayout.getDesiredWidth(built.spannable, buildTextPaint())).toInt().coerceAtLeast(1)
        }

        override fun IntrinsicMeasureScope.minIntrinsicWidth(
            measurables: List<IntrinsicMeasurable>,
            height: Int,
        ): Int = maxIntrinsicWidth(measurables, height)

        override fun IntrinsicMeasureScope.minIntrinsicHeight(
            measurables: List<IntrinsicMeasurable>,
            width: Int,
        ): Int {
            val widthDp = if (width != Constraints.Infinity && width > 0) width / density else Float.POSITIVE_INFINITY
            val built = buildIntrinsicSpannable(
                measurables = measurables,
                availableWidthDp = widthDp,
                height = Constraints.Infinity,
            )
            val textPaint = buildTextPaint()
            val layoutWidth = if (width != Constraints.Infinity && width > 0) {
                width
            } else {
                ceil(AndroidLayout.getDesiredWidth(built.spannable, textPaint)).toInt().coerceAtLeast(1)
            }
            return buildStaticLayout(built, textPaint, layoutWidth).height.coerceAtLeast(1)
        }

        override fun IntrinsicMeasureScope.maxIntrinsicHeight(
            measurables: List<IntrinsicMeasurable>,
            width: Int,
        ): Int = minIntrinsicHeight(measurables, width)
    }
}
