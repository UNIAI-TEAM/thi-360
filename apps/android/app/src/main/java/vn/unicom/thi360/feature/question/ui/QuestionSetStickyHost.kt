package vn.unicom.thi360.feature.question.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import vn.unicom.thi360.R
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine
import vn.unicom.thi360.feature.richcontent.model.RichBlock
import vn.unicom.thi360.feature.richcontent.model.RichContentMode
import vn.unicom.thi360.feature.richcontent.model.RichDocument
import vn.unicom.thi360.feature.richcontent.model.RichInline
import vn.unicom.thi360.feature.richcontent.model.resolveBlankNumber
import vn.unicom.thi360.feature.richcontent.ui.RichContentView

@Immutable
internal data class StickyPassageEntry(
    val setId: String,
    val rangeLabel: String,
    val excerpt: String,
    val stemDoc: RichDocument?,
    val passageDoc: RichDocument,
    val blankNumbers: List<Int>,
    val mode: RichContentMode,
    val assets: AttemptAssetSource?,
    val formulaEngine: FormulaEngine?,
)

internal class StickyPassageController {
    var viewportTopPx by mutableFloatStateOf(Float.NaN)
        private set
    var viewportBottomPx by mutableFloatStateOf(Float.NaN)
        private set
    var viewportHeightPx by mutableIntStateOf(0)
        private set

    var activeEntry by mutableStateOf<StickyPassageEntry?>(null)
        private set
    var expandedSetId by mutableStateOf<String?>(null)
        private set

    private val entries = LinkedHashMap<String, StickyPassageEntry>()
    private val visibleIds = LinkedHashSet<String>()

    fun updateViewport(topPx: Float, bottomPx: Float, heightPx: Int) {
        if (viewportTopPx != topPx) viewportTopPx = topPx
        if (viewportBottomPx != bottomPx) viewportBottomPx = bottomPx
        if (viewportHeightPx != heightPx) viewportHeightPx = heightPx
    }

    fun report(entry: StickyPassageEntry, isVisible: Boolean) {
        entries[entry.setId] = entry
        val changed = if (isVisible) {
            visibleIds.add(entry.setId)
        } else {
            visibleIds.remove(entry.setId)
        }
        if (changed || activeEntry?.setId == entry.setId) {
            recomputeActive()
        }
    }

    fun remove(setId: String) {
        val removedEntry = entries.remove(setId) != null
        val removedVis = visibleIds.remove(setId)
        if (expandedSetId == setId) {
            expandedSetId = null
        }
        if (removedEntry || removedVis) {
            recomputeActive()
        }
    }

    fun toggleExpanded(setId: String) {
        expandedSetId = if (expandedSetId == setId) null else setId
    }

    fun collapse() {
        if (expandedSetId != null) {
            expandedSetId = null
        }
    }

    private fun recomputeActive() {
        val next = visibleIds.firstOrNull()?.let { entries[it] }
        if (activeEntry != next) {
            val prevId = activeEntry?.setId
            activeEntry = next
            if (next == null || (prevId != null && prevId != next.setId)) {
                expandedSetId = null
            }
        }
    }
}

internal val LocalStickyPassageController = staticCompositionLocalOf<StickyPassageController?> { null }

object QuestionSetPassageSummary {
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val LATEX_CMD_WRAPPER = Regex("""\\(?:ce|pu|text|mathrm|mathbf|mathit|operatorname)\{([^{}]*)\}""")

    fun extractPlainExcerpt(
        stemDoc: RichDocument?,
        passageDoc: RichDocument,
        blankNumbers: List<Int>,
        fallbackLabel: String,
    ): String {
        val parts = mutableListOf<String>()
        if (stemDoc != null && stemDoc.blocks.isNotEmpty()) {
            collectBlocks(stemDoc.blocks, blankNumbers, parts)
        }
        if (passageDoc.blocks.isNotEmpty()) {
            collectBlocks(passageDoc.blocks, blankNumbers, parts)
        }
        val combined = parts.joinToString(" ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
        return combined.ifBlank { fallbackLabel }
    }

    private fun collectBlocks(
        blocks: List<RichBlock>,
        blankNumbers: List<Int>,
        out: MutableList<String>,
    ) {
        for (block in blocks) {
            when (block) {
                is RichBlock.Paragraph -> appendInlines(block.inlines, blankNumbers, out)
                is RichBlock.FormulaBlock -> {
                    val cleaned = cleanFormulaForExcerpt(block.formula.source)
                    if (cleaned.isNotEmpty()) out.add(cleaned)
                }
                is RichBlock.BulletList -> {
                    for (itemBlocks in block.items) {
                        collectBlocks(itemBlocks, blankNumbers, out)
                    }
                }
                is RichBlock.OrderedList -> {
                    for (itemBlocks in block.items) {
                        collectBlocks(itemBlocks, blankNumbers, out)
                    }
                }
                is RichBlock.Table -> collectTable(block.table.rows, blankNumbers, out)
                is RichBlock.DataTableFigure -> {
                    block.caption?.let { appendInlines(it, blankNumbers, out) }
                    collectTable(block.table.rows, blankNumbers, out)
                }
                is RichBlock.CrossFigure -> collectTable(block.table.rows, blankNumbers, out)
                is RichBlock.ImageFigure -> {
                    val caption = block.caption
                    if (caption != null) {
                        appendInlines(caption, blankNumbers, out)
                    } else if (block.image.alt.isNotBlank()) {
                        out.add(block.image.alt.trim())
                    }
                }
                is RichBlock.Quote -> {
                    for (para in block.paragraphs) {
                        appendInlines(para, blankNumbers, out)
                    }
                }
            }
        }
    }

    private fun collectTable(
        rows: List<vn.unicom.thi360.feature.richcontent.model.RichTableRow>,
        blankNumbers: List<Int>,
        out: MutableList<String>,
    ) {
        for (row in rows) {
            for (cell in row.cells) {
                collectBlocks(cell.blocks, blankNumbers, out)
            }
        }
    }

    private fun appendInlines(
        inlines: List<RichInline>,
        blankNumbers: List<Int>,
        out: MutableList<String>,
    ) {
        val sb = StringBuilder()
        fun walk(list: List<RichInline>) {
            for (inline in list) {
                when (inline) {
                    is RichInline.Text -> sb.append(inline.text)
                    RichInline.LineBreak -> sb.append(' ')
                    is RichInline.Formula -> {
                        val cleaned = cleanFormulaForExcerpt(inline.source)
                        if (cleaned.isNotEmpty()) {
                            if (sb.isNotEmpty() && !sb.last().isWhitespace()) sb.append(' ')
                            sb.append(cleaned)
                        }
                    }
                    is RichInline.LabeledUnderline -> walk(inline.children)
                    is RichInline.Blank -> {
                        val resolved = resolveBlankNumber(inline.rawNumber, blankNumbers)
                        if (sb.isNotEmpty() && !sb.last().isWhitespace()) sb.append(' ')
                        sb.append("($resolved) ____")
                    }
                    is RichInline.Image -> {
                        if (inline.alt.isNotBlank()) {
                            if (sb.isNotEmpty() && !sb.last().isWhitespace()) sb.append(' ')
                            sb.append(inline.alt.trim())
                        }
                    }
                    is RichInline.Slot -> Unit
                }
            }
        }
        walk(inlines)
        val text = sb.toString().replace(WHITESPACE_REGEX, " ").trim()
        if (text.isNotEmpty()) {
            out.add(text)
        }
    }

    private fun cleanFormulaForExcerpt(source: String): String {
        var current = source.trim()
        if (current.isEmpty()) return ""
        repeat(3) {
            val next = LATEX_CMD_WRAPPER.replace(current, "$1")
            if (next == current) return@repeat
            current = next
        }
        return current
            .replace("\\,", " ")
            .replace("\\;", " ")
            .replace("\\cdot", "·")
            .replace("\\times", "×")
            .replace("\\rightarrow", "→")
            .replace("\\to", "→")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }
}

@Composable
fun QuestionSetStickyHost(
    modifier: Modifier = Modifier,
    imeVisibleOverride: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val controller = remember { StickyPassageController() }
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val isKeyboardVisible = imeVisibleOverride ?: (imeBottomPx > 0)

    LaunchedEffect(isKeyboardVisible) {
        if (isKeyboardVisible) {
            controller.collapse()
        }
    }

    val viewportHeightDp = if (controller.viewportHeightPx > 0) {
        with(density) { controller.viewportHeightPx.toDp() }
    } else {
        LocalConfiguration.current.screenHeightDp.dp
    }

    CompositionLocalProvider(LocalStickyPassageController provides controller) {
        Box(
            modifier = modifier.onGloballyPositioned { coords ->
                val top = coords.positionInWindow().y
                val height = coords.size.height
                controller.updateViewport(
                    topPx = top,
                    bottomPx = top + height,
                    heightPx = height,
                )
            },
        ) {
            content()

            val active = controller.activeEntry
            if (active != null) {
                val isExpanded = controller.expandedSetId == active.setId && !isKeyboardVisible
                val focusManager = LocalFocusManager.current
                val keyboardController = LocalSoftwareKeyboardController.current
                StickyPassageOverlayBar(
                    entry = active,
                    isExpanded = isExpanded,
                    isKeyboardVisible = isKeyboardVisible,
                    viewportHeightDp = viewportHeightDp,
                    onToggle = {
                        if (!isExpanded && isKeyboardVisible) {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                        }
                        controller.toggleExpanded(active.setId)
                    },
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StickyPassageOverlayBar(
    entry: StickyPassageEntry,
    isExpanded: Boolean,
    isKeyboardVisible: Boolean,
    viewportHeightDp: Dp,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val fontScale = LocalDensity.current.fontScale
    val titleLabel = stringResource(R.string.question_stickyPassageLabel)
    val actionLabel = stringResource(
        if (isExpanded) R.string.question_stickyPassageCollapse else R.string.question_stickyPassageExpand,
    )
    val stateLabel = stringResource(
        if (isExpanded) R.string.question_stickyPassageStateExpanded else R.string.question_stickyPassageStateCollapsed,
    )
    val expandedMaxHeight = (viewportHeightDp * 0.50f).coerceIn(160.dp, 460.dp)
    val excerptMaxLines = if (fontScale >= 1.3f) 2 else 3
    val expandedScrollState = rememberScrollState()

    Surface(
        color = colors.bgSurface,
        shadowElevation = 4.dp,
        border = BorderStroke(1.dp, colors.borderStrong),
        shape = RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag(QuestionTestTags.SET_STICKY_BAR),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = actionLabel,
                        onClick = onToggle,
                    )
                    .semantics(mergeDescendants = true) {
                        stateDescription = stateLabel
                    }
                    .testTag(QuestionTestTags.SET_STICKY_TOGGLE)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .height(14.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.primaryFill),
                    )
                    FlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = titleLabel,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.primaryText,
                        )
                        Surface(
                            color = colors.primaryContainer,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(
                                text = entry.rangeLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.primaryText,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Icon(
                        imageVector = if (isExpanded) StickyChevronUp else StickyChevronDown,
                        contentDescription = null,
                        tint = colors.primaryText,
                        modifier = Modifier.size(20.dp),
                    )
                }

                if (!isExpanded && !isKeyboardVisible && entry.excerpt.isNotBlank()) {
                    Text(
                        text = entry.excerpt,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = excerptMaxLines,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(QuestionTestTags.SET_STICKY_EXCERPT),
                    )
                }
            }

            if (isExpanded) {
                HorizontalDivider(color = colors.border, thickness = 1.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = expandedMaxHeight)
                        .verticalScroll(expandedScrollState)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag(QuestionTestTags.SET_STICKY_EXPANDED_BODY),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (entry.stemDoc != null && entry.stemDoc.blocks.isNotEmpty()) {
                        RichContentView(
                            document = entry.stemDoc,
                            assets = entry.assets,
                            mode = entry.mode,
                            formulaEngine = entry.formulaEngine,
                        )
                    }
                    if (entry.passageDoc.blocks.isNotEmpty()) {
                        RichContentView(
                            document = entry.passageDoc,
                            assets = entry.assets,
                            mode = entry.mode,
                            blankNumbers = entry.blankNumbers,
                            formulaEngine = entry.formulaEngine,
                        )
                    }
                }
            }
        }
    }
}

private val StickyChevronDown: ImageVector by lazy {
    ImageVector.Builder(
        name = "StickyPassageChevronDown",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6f, 9f)
            lineTo(12f, 15f)
            lineTo(18f, 9f)
        }
    }.build()
}

private val StickyChevronUp: ImageVector by lazy {
    ImageVector.Builder(
        name = "StickyPassageChevronUp",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(18f, 15f)
            lineTo(12f, 9f)
            lineTo(6f, 15f)
        }
    }.build()
}
