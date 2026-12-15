package vn.unicom.thi360.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import vn.unicom.thi360.R
import vn.unicom.thi360.core.network.generated.model.AnswerValue
import vn.unicom.thi360.core.network.generated.model.AttemptItemView
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.theme.LocalAppLocale
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.attemptengine.AnswerSyncStatus
import vn.unicom.thi360.feature.attemptengine.EnginePosition
import vn.unicom.thi360.feature.attemptengine.ItemId
import vn.unicom.thi360.feature.attemptengine.PartId
import vn.unicom.thi360.feature.question.model.QuestionItem
import vn.unicom.thi360.feature.question.model.QuestionMode
import vn.unicom.thi360.feature.question.ui.QuestionSetStickyHost
import vn.unicom.thi360.feature.question.ui.QuestionSetView
import vn.unicom.thi360.feature.question.ui.QuestionView
import vn.unicom.thi360.feature.result.ResultFormat
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine
import vn.unicom.thi360.feature.richcontent.model.RichParseOptions
import vn.unicom.thi360.feature.richcontent.ui.RichContentPalette
import vn.unicom.thi360.feature.richcontent.ui.RichContentPrewarmer
import vn.unicom.thi360.feature.richcontent.ui.rememberDefaultFormulaEngine

internal sealed interface PlayerContentRow {
    val rowKey: String
    val contentType: Any

    data class Header(
        override val rowKey: String,
        val header: UnitGroupHeader,
    ) : PlayerContentRow {
        override val contentType: Any
            get() = when (header) {
                is UnitGroupHeader.Part -> "header:part"
                is UnitGroupHeader.Segment -> "header:segment"
                is UnitGroupHeader.Subject -> "header:subject"
                UnitGroupHeader.None -> "header:none"
            }
    }

    data class Unit(
        override val rowKey: String,
        val unit: QuestionDisplayUnit,
    ) : PlayerContentRow {
        override val contentType: Any = computeUnitContentType(unit.questionItem)
        val hasAttachments: Boolean = PlayerAttachmentContext.hasAttachments(
            item = unit.parentItem,
            childItems = unit.childItems,
        )
    }

    data class InlineChoice(
        override val rowKey: String,
        val partId: PartId,
    ) : PlayerContentRow {
        override val contentType: Any = "panel:choice"
    }

    data class InlineGeneration(
        override val rowKey: String,
        val partId: PartId,
    ) : PlayerContentRow {
        override val contentType: Any = "panel:generation"
    }
}

internal data class VisibleRowInfo(
    val index: Int,
    val offset: Int,
    val size: Int,
)

internal fun buildPlayerContentRows(unitGroups: List<UnitGroup>): List<PlayerContentRow> = buildList {
    for (group in unitGroups) {
        if (group.header != UnitGroupHeader.None) {
            val headerKey = when (val hdr = group.header) {
                is UnitGroupHeader.Part -> "hdr::${hdr.key}"
                else -> "hdr::${group.key}"
            }
            add(PlayerContentRow.Header(rowKey = headerKey, header = group.header))
        }
        for (unit in group.units) {
            add(PlayerContentRow.Unit(rowKey = "unit::${unit.key}", unit = unit))
        }
        val panelPartId = group.partId
        if (panelPartId != null) {
            when (group.inlinePanelKind) {
                InlinePartPanelKind.Choice -> {
                    add(
                        PlayerContentRow.InlineChoice(
                            rowKey = "panel::$panelPartId",
                            partId = panelPartId,
                        ),
                    )
                }
                InlinePartPanelKind.Generation -> {
                    add(
                        PlayerContentRow.InlineGeneration(
                            rowKey = "panel::$panelPartId",
                            partId = panelPartId,
                        ),
                    )
                }
                null -> Unit
            }
        }
    }
}

internal fun resolveVisibleContentPosition(
    visibleItems: List<VisibleRowInfo>,
    rows: List<PlayerContentRow>,
    viewportStartOffset: Int,
    fallbackPartId: PartId?,
    topThresholdPx: Int = 40,
): EnginePosition? {
    if (visibleItems.isEmpty() || rows.isEmpty()) return null

    fun rowPosition(row: PlayerContentRow): EnginePosition? = when (row) {
        is PlayerContentRow.Unit -> {
            val partId = row.unit.partId ?: fallbackPartId ?: return null
            val leafId = row.unit.leafItems.firstOrNull()?.itemId
            EnginePosition(partId = partId, itemId = leafId)
        }
        is PlayerContentRow.InlineChoice -> EnginePosition(partId = row.partId, itemId = null)
        is PlayerContentRow.InlineGeneration -> EnginePosition(partId = row.partId, itemId = null)
        is PlayerContentRow.Header -> null
    }

    val visibleContent = visibleItems.mapNotNull { info ->
        val row = rows.getOrNull(info.index) ?: return@mapNotNull null
        val position = rowPosition(row) ?: return@mapNotNull null
        info to position
    }
    if (visibleContent.isNotEmpty()) {
        val meaningful = visibleContent.firstOrNull { (info, _) ->
            info.offset >= viewportStartOffset || (info.offset + info.size) > viewportStartOffset + topThresholdPx
        }
        return (meaningful ?: visibleContent.first()).second
    }

    val visiblePartHeader = visibleItems
        .mapNotNull { rows.getOrNull(it.index) as? PlayerContentRow.Header }
        .mapNotNull { it.header as? UnitGroupHeader.Part }
        .firstOrNull()
    return visiblePartHeader?.let { EnginePosition(partId = it.partId, itemId = null) }
}

internal fun resolveRestoreRowIndex(
    rows: List<PlayerContentRow>,
    position: EnginePosition?,
    fallbackItemId: ItemId? = null,
): Int? {
    if (rows.isEmpty()) return null

    fun includePrecedingHeaders(index: Int): Int {
        var scrollIdx = index
        while (scrollIdx > 0 && rows[scrollIdx - 1] is PlayerContentRow.Header) {
            scrollIdx -= 1
        }
        return scrollIdx
    }

    val preferredItemId = position?.itemId
    if (preferredItemId != null) {
        val unitIdx = rows.indexOfFirst { row ->
            row is PlayerContentRow.Unit && preferredItemId in row.unit.leafIds
        }
        if (unitIdx >= 0) {
            return includePrecedingHeaders(unitIdx)
        }
    }

    val preferredPartId = position?.partId
    if (preferredPartId != null) {
        val panelIdx = rows.indexOfFirst { row ->
            (row is PlayerContentRow.InlineChoice && row.partId == preferredPartId) ||
                (row is PlayerContentRow.InlineGeneration && row.partId == preferredPartId)
        }
        if (panelIdx >= 0) {
            return includePrecedingHeaders(panelIdx)
        }
        val firstPartUnitIdx = rows.indexOfFirst { row ->
            row is PlayerContentRow.Unit && row.unit.partId == preferredPartId
        }
        if (firstPartUnitIdx >= 0) {
            return includePrecedingHeaders(firstPartUnitIdx)
        }
        val partHeaderIdx = rows.indexOfFirst { row ->
            row is PlayerContentRow.Header && (row.header as? UnitGroupHeader.Part)?.partId == preferredPartId
        }
        if (partHeaderIdx >= 0) {
            return partHeaderIdx
        }
    }

    if (fallbackItemId != null) {
        val fallbackIdx = rows.indexOfFirst { row ->
            row is PlayerContentRow.Unit && fallbackItemId in row.unit.leafIds
        }
        if (fallbackIdx >= 0) {
            return includePrecedingHeaders(fallbackIdx)
        }
    }

    return null
}

private fun computeUnitContentType(item: QuestionItem): String {
    val blockTag = if (item.stem.contains("math-block")) ":blk" else ""
    return when (item) {
        is QuestionItem.SingleChoice -> "unit:single:${item.options.size}$blockTag"
        is QuestionItem.MultipleChoice -> "unit:multi:${item.options.size}$blockTag"
        is QuestionItem.TrueFalse -> "unit:tf:${item.statements.size}$blockTag"
        is QuestionItem.ShortAnswer -> "unit:short$blockTag"
        is QuestionItem.Cloze -> "unit:cloze:${item.blanks.size}$blockTag"
        is QuestionItem.Matching -> "unit:matching:${item.left.size}$blockTag"
        is QuestionItem.Essay -> "unit:essay$blockTag"
        is QuestionItem.QuestionSet -> "unit:set$blockTag"
        is QuestionItem.Unsupported -> "unit:unsupported$blockTag"
    }
}

private val GroupHeaderShape = RoundedCornerShape(12.dp)

data class ScrollToItemRequest(
    val itemId: ItemId,
    val nonce: Long,
)

@Composable
internal fun PlayerContent(
    ui: PlayerContentUi,
    answersSnapshot: AnswerMapSnapshot,
    positionProvider: () -> EnginePosition?,
    currentItemIdProvider: () -> ItemId?,
    scrollRequest: ScrollToItemRequest?,
    assets: AttemptAssetSource?,
    formulaEngine: FormulaEngine?,
    busyNoticeDelayMs: Long,
    onAnswer: (ItemId, AnswerValue) -> Unit,
    onFlag: (ItemId, Boolean) -> Unit,
    onVisibleItemChanged: (PartId, ItemId?) -> Unit,
    onSelectChoiceOption: (PartId, String) -> Unit,
    onToggleChoiceSubject: (PartId, String, Int) -> Unit,
    onConfirmPartChoice: (PartId, String, List<String>) -> Unit,
    onRetryLoadChoiceOptions: () -> Unit,
    onBackToMyExams: () -> Unit,
    onRetryGeneration: (PartId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val activePartId = ui.activePartId
    val contentScopeKey: Any? = if (ui.isFreeMultiPart) {
        "free::${ui.attempt?.attemptId}"
    } else {
        activePartId
    }
    val attachmentHost = LocalPlayerAttachmentHost.current
    val attempt = ui.attempt
    val resolvedFormulaEngine = formulaEngine ?: rememberDefaultFormulaEngine()
    val richPalette = RichContentPalette.current()
    val density = LocalDensity.current
    val bodyTextSizePx = 16f * density.density * density.fontScale

    val rows = remember(ui.unitGroups) { buildPlayerContentRows(ui.unitGroups) }

    if (rows.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp)
                .testTag(PlayerTestTags.CONTENT_EMPTY),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.attempt_player_noActiveQuestion),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted,
            )
        }
        return
    }

    val listState = rememberLazyListState()
    var programmaticScrollDepth by remember(contentScopeKey) { mutableIntStateOf(0) }
    val latestOnVisibleItemChanged by rememberUpdatedState(onVisibleItemChanged)
    val latestActivePartId by rememberUpdatedState(activePartId)
    val latestRows by rememberUpdatedState(rows)

    LaunchedEffect(contentScopeKey, rows, resolvedFormulaEngine, richPalette, density.density, bodyTextSizePx) {
        withFrameNanos { }
        withFrameNanos { }
        val startIndex = minOf(2, rows.size)
        if (startIndex >= rows.size) return@LaunchedEffect
        val eagerEnd = minOf(rows.size, 22)
        val nextEager = AtomicInteger(startIndex)
        withContext(Dispatchers.Default) {
            coroutineScope {
                repeat(2) {
                    launch {
                        while (isActive) {
                            val idx = nextEager.getAndIncrement()
                            if (idx >= eagerEnd) break
                            val row = rows[idx]
                            if (row is PlayerContentRow.Unit) {
                                prewarmQuestionItem(
                                    item = row.unit.questionItem,
                                    formulaEngine = resolvedFormulaEngine,
                                    palette = richPalette,
                                    density = density.density,
                                    textSizePx = bodyTextSizePx,
                                )
                            }
                            yield()
                        }
                    }
                }
            }
        }
        for (idx in eagerEnd until rows.size) {
            if (!isActive) break
            if (listState.isScrollInProgress) {
                snapshotFlow { listState.isScrollInProgress }.first { !it }
            }
            val row = rows[idx]
            if (row is PlayerContentRow.Unit) {
                withContext(Dispatchers.Default) {
                    prewarmQuestionItem(
                        item = row.unit.questionItem,
                        formulaEngine = resolvedFormulaEngine,
                        palette = richPalette,
                        density = density.density,
                        textSizePx = bodyTextSizePx,
                    )
                }
            }
            yield()
        }
    }

    LaunchedEffect(contentScopeKey) {
        val scrollIdx = resolveRestoreRowIndex(
            rows = latestRows,
            position = positionProvider(),
            fallbackItemId = currentItemIdProvider(),
        )
        // Index 0 is a real target: SEQUENTIAL reuses this list state when the next part opens.
        if (scrollIdx != null) {
            programmaticScrollDepth += 1
            try {
                listState.scrollToItem(scrollIdx)
            } finally {
                programmaticScrollDepth -= 1
            }
        }
    }

    LaunchedEffect(scrollRequest?.nonce) {
        val req = scrollRequest ?: return@LaunchedEffect
        val currentRows = latestRows
        val idx = currentRows.indexOfFirst { row ->
            row is PlayerContentRow.Unit && req.itemId in row.unit.leafIds
        }
        if (idx >= 0) {
            var scrollIdx = idx
            while (scrollIdx > 0 && currentRows[scrollIdx - 1] is PlayerContentRow.Header) {
                scrollIdx -= 1
            }
            programmaticScrollDepth += 1
            try {
                listState.animateScrollToItem(scrollIdx)
            } finally {
                programmaticScrollDepth -= 1
            }
        }
    }

    LaunchedEffect(listState, contentScopeKey) {
        var sawUserScroll = false
        snapshotFlow {
            listState.isScrollInProgress to (programmaticScrollDepth == 0)
        }
            .distinctUntilChanged()
            .collect { (scrolling, isUserDriven) ->
                if (scrolling) {
                    if (isUserDriven) {
                        sawUserScroll = true
                    } else {
                        sawUserScroll = false
                    }
                } else if (sawUserScroll && programmaticScrollDepth == 0) {
                    sawUserScroll = false
                    val layoutInfo = listState.layoutInfo
                    val visibleItems = layoutInfo.visibleItemsInfo.map { info ->
                        VisibleRowInfo(index = info.index, offset = info.offset, size = info.size)
                    }
                    val resolved = resolveVisibleContentPosition(
                        visibleItems = visibleItems,
                        rows = latestRows,
                        viewportStartOffset = layoutInfo.viewportStartOffset,
                        fallbackPartId = latestActivePartId,
                    )
                    if (resolved != null) {
                        latestOnVisibleItemChanged(resolved.partId, resolved.itemId)
                    }
                }
            }
    }

    val answers = answersSnapshot.answers

    QuestionSetStickyHost(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag(PlayerTestTags.CONTENT_LIST),
            contentPadding = PaddingValues(
                horizontal = if (ui.layout == PlayerLayout.Wide) 16.dp else 12.dp,
                vertical = 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
        items(
            items = rows,
            key = { it.rowKey },
            contentType = { it.contentType },
        ) { row ->
            when (row) {
                is PlayerContentRow.Header -> {
                    GroupHeaderCard(
                        header = row.header,
                        subjectsByCode = ui.subjectsByCode,
                    )
                }

                is PlayerContentRow.Unit -> {
                    val unit = row.unit
                    val unitPartId = unit.partId ?: activePartId
                    val unitPartEditable = if (unitPartId != null) {
                        unitPartId in ui.editablePartIds
                    } else {
                        ui.canEdit
                    }
                    val unitCanUseAttachments = unitPartEditable && ui.canUseAttachments
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(PlayerTestTags.contentUnit(unit.key)),
                    ) {
                        when (val qItem = unit.questionItem) {
                            is QuestionItem.QuestionSet -> {
                                val setEditable = unitPartEditable &&
                                    unit.leafIds.any { answers[it]?.sync != AnswerSyncStatus.Locked }
                                PlayerQuestionSetRow(
                                    unit = unit,
                                    questionItem = qItem,
                                    hasAttachments = row.hasAttachments,
                                    answersSnapshot = answersSnapshot,
                                    questionMode = if (setEditable) QuestionMode.Answering else QuestionMode.Locked,
                                    canEdit = setEditable,
                                    canUseAttachments = setEditable && unitCanUseAttachments,
                                    forceTwoColumn = ui.layout == PlayerLayout.Wide,
                                    attempt = attempt,
                                    partId = unitPartId,
                                    attachmentHost = attachmentHost,
                                    assets = assets,
                                    formulaEngine = resolvedFormulaEngine,
                                    onAnswer = onAnswer,
                                    onFlag = onFlag,
                                )
                            }

                            else -> {
                                val leafId = unit.parentItem.itemId
                                val localAns = leafId?.let { answers[it] }
                                val leafEditable = unitPartEditable && localAns?.sync != AnswerSyncStatus.Locked
                                PlayerLeafUnitRow(
                                    unit = unit,
                                    questionItem = qItem,
                                    hasAttachments = row.hasAttachments,
                                    leafId = leafId,
                                    answer = localAns?.value,
                                    flagged = localAns?.flagged == true,
                                    questionMode = if (leafEditable) QuestionMode.Answering else QuestionMode.Locked,
                                    canEdit = leafEditable,
                                    canUseAttachments = leafEditable && unitCanUseAttachments,
                                    attempt = attempt,
                                    partId = unitPartId,
                                    attachmentHost = attachmentHost,
                                    assets = assets,
                                    formulaEngine = resolvedFormulaEngine,
                                    onAnswer = onAnswer,
                                    onFlag = onFlag,
                                )
                            }
                        }
                    }
                }

                is PlayerContentRow.InlineChoice -> {
                    val panel = ui.inlineChoicePanels[row.partId]
                    if (panel != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(PlayerTestTags.inlineChoicePanel(row.partId.toString())),
                        ) {
                            PartChoicePanel(
                                panel = panel,
                                onSelectOption = { code ->
                                    if (!panel.isLocked) {
                                        onSelectChoiceOption(panel.partId, code)
                                    }
                                },
                                onToggleSubject = { code ->
                                    if (!panel.isLocked) {
                                        onToggleChoiceSubject(panel.partId, code, panel.requiredSubjectCount)
                                    }
                                },
                                onConfirm = {
                                    val code = panel.selectedOptionCode
                                    if (!code.isNullOrBlank()) {
                                        onConfirmPartChoice(
                                            panel.partId,
                                            code,
                                            panel.selectedSubjectCodes,
                                        )
                                    }
                                },
                                onRetryLoadOptions = onRetryLoadChoiceOptions,
                                onBackToMyExams = onBackToMyExams,
                                embedded = true,
                            )
                        }
                    }
                }

                is PlayerContentRow.InlineGeneration -> {
                    val panel = ui.inlineGenerationPanels[row.partId]
                    if (panel != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(PlayerTestTags.inlineGenerationPanel(row.partId.toString())),
                        ) {
                            GenerationPanel(
                                panel = panel,
                                onRetry = { onRetryGeneration(panel.partId) },
                                busyNoticeDelayMs = busyNoticeDelayMs,
                                embedded = true,
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun PlayerLeafUnitRow(
    unit: QuestionDisplayUnit,
    questionItem: QuestionItem,
    hasAttachments: Boolean,
    leafId: ItemId?,
    answer: AnswerValue?,
    flagged: Boolean,
    questionMode: QuestionMode,
    canEdit: Boolean,
    canUseAttachments: Boolean,
    attempt: AttemptStateResponse?,
    partId: PartId?,
    attachmentHost: PlayerAttachmentHost?,
    assets: AttemptAssetSource?,
    formulaEngine: FormulaEngine,
    onAnswer: (ItemId, AnswerValue) -> Unit,
    onFlag: (ItemId, Boolean) -> Unit,
) {
    val rememberedOnAnswer = remember(leafId, onAnswer) {
        { value: AnswerValue ->
            if (leafId != null) {
                onAnswer(leafId, value)
            }
        }
    }
    val rememberedOnFlag = remember(canEdit, leafId, flagged, onFlag) {
        if (canEdit && leafId != null) {
            { onFlag(leafId, !flagged) }
        } else {
            null
        }
    }
    val attachmentSlot = if (!hasAttachments || attachmentHost == null || attempt == null) {
        null
    } else {
        remember(attachmentHost, attempt, partId, unit.key, canUseAttachments) {
            buildAttachmentSlot(
                host = attachmentHost,
                attempt = attempt,
                partId = partId,
                item = unit.parentItem,
                isReadOnly = !canUseAttachments,
            )
        }
    }
    val itemModifier = remember(leafId) {
        if (leafId != null) {
            Modifier.testTag(PlayerTestTags.contentItem(leafId.toString()))
        } else {
            Modifier
        }
    }

    QuestionView(
        item = questionItem,
        answer = answer,
        mode = questionMode,
        flagged = flagged,
        onAnswer = rememberedOnAnswer,
        onFlag = rememberedOnFlag,
        assets = assets,
        formulaEngine = formulaEngine,
        attachments = attachmentSlot,
        modifier = itemModifier,
    )
}

@Composable
private fun PlayerQuestionSetRow(
    unit: QuestionDisplayUnit,
    questionItem: QuestionItem.QuestionSet,
    hasAttachments: Boolean,
    answersSnapshot: AnswerMapSnapshot,
    questionMode: QuestionMode,
    canEdit: Boolean,
    canUseAttachments: Boolean,
    forceTwoColumn: Boolean,
    attempt: AttemptStateResponse?,
    partId: PartId?,
    attachmentHost: PlayerAttachmentHost?,
    assets: AttemptAssetSource?,
    formulaEngine: FormulaEngine,
    onAnswer: (ItemId, AnswerValue) -> Unit,
    onFlag: (ItemId, Boolean) -> Unit,
) {
    val answers = answersSnapshot.answers
    val latestAnswers by rememberUpdatedState(answers)
    val childAnswers = remember(answersSnapshot, unit.leafIds) {
        buildMap<String, AnswerValue>(unit.leafIds.size) {
            for (id in unit.leafIds) {
                answers[id]?.value?.let { put(id.toString(), it) }
            }
        }
    }
    val childFlaggedIds = remember(answersSnapshot, unit.leafIds) {
        val result = HashSet<String>()
        for (id in unit.leafIds) {
            if (answers[id]?.flagged == true) {
                result.add(id.toString())
            }
        }
        result
    }
    val rememberedOnAnswer = remember(onAnswer) {
        { childIdStr: String, value: AnswerValue ->
            runCatching { UUID.fromString(childIdStr) }.getOrNull()?.let { id ->
                onAnswer(id, value)
            }
            Unit
        }
    }
    val rememberedOnFlag = remember(canEdit, onFlag) {
        if (canEdit) {
            { childIdStr: String ->
                runCatching { UUID.fromString(childIdStr) }.getOrNull()?.let { id ->
                    val next = !(latestAnswers[id]?.flagged == true)
                    onFlag(id, next)
                }
                Unit
            }
        } else {
            null
        }
    }
    val attachmentSlot = if (!hasAttachments || attachmentHost == null || attempt == null) {
        null
    } else {
        remember(attachmentHost, attempt, partId, unit.key, canUseAttachments) {
            buildAttachmentSlot(
                host = attachmentHost,
                attempt = attempt,
                partId = partId,
                item = unit.parentItem,
                childItems = unit.childItems,
                isReadOnly = !canUseAttachments,
            )
        }
    }

    QuestionSetView(
        item = questionItem,
        answers = childAnswers,
        mode = questionMode,
        flaggedIds = childFlaggedIds,
        onAnswer = rememberedOnAnswer,
        onFlag = rememberedOnFlag,
        assets = assets,
        formulaEngine = formulaEngine,
        attachments = attachmentSlot,
        forceTwoColumn = forceTwoColumn,
    )
}

private suspend fun prewarmQuestionItem(
    item: QuestionItem,
    formulaEngine: FormulaEngine,
    palette: RichContentPalette,
    density: Float,
    textSizePx: Float,
) {
    suspend fun warm(html: String, options: RichParseOptions = RichParseOptions()) {
        kotlin.coroutines.coroutineContext.ensureActive()
        if (html.isNotBlank()) {
            RichContentPrewarmer.prewarmHtml(
                html = html,
                options = options,
                formulaEngine = formulaEngine,
                palette = palette,
                density = density,
                textSizePx = textSizePx,
            )
        }
    }

    warm(item.stem)
    when (item) {
        is QuestionItem.SingleChoice -> {
            for (option in item.options) warm(option.content)
        }
        is QuestionItem.MultipleChoice -> {
            for (option in item.options) warm(option.content)
        }
        is QuestionItem.TrueFalse -> {
            for (stmt in item.statements) warm(stmt.content)
        }
        is QuestionItem.Cloze -> {
            warm(item.passage, RichParseOptions(slotMarkers = true))
        }
        is QuestionItem.Matching -> {
            for (left in item.left) warm(left.content)
            for (right in item.right) warm(right.content)
        }
        is QuestionItem.QuestionSet -> {
            warm(item.passage, RichParseOptions(blankNumbers = item.effectiveBlankNumbers))
            for (child in item.children) {
                prewarmQuestionItem(child, formulaEngine, palette, density, textSizePx)
            }
        }
        is QuestionItem.ShortAnswer,
        is QuestionItem.Essay,
        is QuestionItem.Unsupported,
        -> Unit
    }
}

private fun buildAttachmentSlot(
    host: PlayerAttachmentHost?,
    attempt: AttemptStateResponse?,
    partId: PartId?,
    item: AttemptItemView,
    childItems: List<AttemptItemView> = emptyList(),
    isReadOnly: Boolean,
): (@Composable () -> Unit)? {
    if (host == null || attempt == null) return null
    if (!PlayerAttachmentContext.hasAttachments(item = item, childItems = childItems)) return null
    val context = PlayerAttachmentContext(
        attempt = attempt,
        item = item,
        isReadOnly = isReadOnly,
        partId = partId,
        childItems = childItems,
    )
    return { host.RenderAttachments(context) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupHeaderCard(
    header: UnitGroupHeader,
    subjectsByCode: Map<String, vn.unicom.thi360.core.network.generated.model.ChoiceSubjectView>,
) {
    val colors = Thi360Theme.colors
    val locale = LocalAppLocale.current

    when (header) {
        is UnitGroupHeader.Part -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(GroupHeaderShape)
                    .background(colors.primaryContainer)
                    .border(1.dp, colors.primaryFill.copy(alpha = 0.3f), GroupHeaderShape)
                    .semantics(mergeDescendants = true) {}
                    .testTag(PlayerTestTags.partHeader(header.partId.toString()))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = header.name,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.primaryText,
                    modifier = Modifier.semantics { heading() },
                )
                if (header.fromDisplayNo != null && header.toDisplayNo != null && header.questionCount > 0) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(
                                R.string.attempt_subjects_range,
                                header.fromDisplayNo,
                                header.toDisplayNo,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary,
                        )
                        Text(
                            text = pluralStringResource(
                                R.plurals.attempt_subjects_questionCount,
                                header.questionCount,
                                header.questionCount,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }

        is UnitGroupHeader.Segment -> {
            val title = if (header.isUngrouped) {
                stringResource(R.string.attempt_segments_ungrouped)
            } else {
                header.name?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.attempt_segments_range, header.fromDisplayNo, header.toDisplayNo)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(GroupHeaderShape)
                    .background(colors.bgSubtle)
                    .border(1.dp, colors.border, GroupHeaderShape)
                    .semantics(mergeDescendants = true) {}
                    .testTag(PlayerTestTags.segmentHeader(header.key))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.text,
                    modifier = Modifier.semantics { heading() },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(
                            R.string.attempt_segments_range,
                            header.fromDisplayNo,
                            header.toDisplayNo,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                    val cmdCount = header.commandCount
                    if (cmdCount != null && cmdCount > 0) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.attempt_segments_commands,
                                cmdCount,
                                cmdCount,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary,
                        )
                    }
                    val points = header.maxPoints
                    if (points != null && points > BigDecimal.ZERO) {
                        Text(
                            text = stringResource(
                                R.string.attempt_segments_maxPoints,
                                ResultFormat.formatScore(points, locale),
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.primaryText,
                        )
                    }
                }
            }
        }

        is UnitGroupHeader.Subject -> {
            val subjectName = SubjectNames.resolveLocalized(header.subjectCode, subjectsByCode)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(GroupHeaderShape)
                    .background(colors.primaryContainer)
                    .border(1.dp, colors.primaryFill.copy(alpha = 0.3f), GroupHeaderShape)
                    .semantics(mergeDescendants = true) {}
                    .testTag(PlayerTestTags.subjectHeader(header.key))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.attempt_subjects_heading, subjectName),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.primaryText,
                    modifier = Modifier.semantics { heading() },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(
                            R.string.attempt_subjects_range,
                            header.fromDisplayNo,
                            header.toDisplayNo,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                    Text(
                        text = pluralStringResource(
                            R.plurals.attempt_subjects_questionCount,
                            header.questionCount,
                            header.questionCount,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                }
            }
        }

        UnitGroupHeader.None -> Unit
    }
}
