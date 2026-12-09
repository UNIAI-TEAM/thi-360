package vn.unicom.thi360.feature.result.review

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import vn.unicom.thi360.R
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.generated.model.AttemptResultResponse
import vn.unicom.thi360.core.network.generated.model.AttemptReviewResponse
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.theme.LocalAppLocale
import vn.unicom.thi360.core.theme.Thi360Motion
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadFailureKind
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.LoadStateView
import vn.unicom.thi360.core.ui.MotionValueRef
import vn.unicom.thi360.core.ui.Thi360Button
import vn.unicom.thi360.core.ui.Thi360ExpandableSection
import vn.unicom.thi360.core.ui.Thi360FilledTonalButton
import vn.unicom.thi360.core.ui.Thi360IconButton
import vn.unicom.thi360.core.ui.Thi360OutlinedButton
import vn.unicom.thi360.core.ui.thi360AnimateItem
import vn.unicom.thi360.feature.ai.AiBlock
import vn.unicom.thi360.feature.ai.AiBlockState
import vn.unicom.thi360.feature.ai.AiIcons
import vn.unicom.thi360.feature.ai.AiRepository
import vn.unicom.thi360.feature.ai.ExplanationContent
import vn.unicom.thi360.feature.ai.ExplanationContentData
import vn.unicom.thi360.feature.ai.LocalAiRepositoryOverride
import vn.unicom.thi360.feature.question.model.ItemOutcome
import vn.unicom.thi360.feature.question.model.QuestionItem
import vn.unicom.thi360.feature.question.ui.LocalQuestionAfterSolution
import vn.unicom.thi360.feature.question.ui.QuestionSetView
import vn.unicom.thi360.feature.question.ui.QuestionView
import vn.unicom.thi360.feature.result.ResultClickGuard
import vn.unicom.thi360.feature.result.ResultFormat
import vn.unicom.thi360.feature.result.ResultIcons
import vn.unicom.thi360.feature.result.ResultPill
import vn.unicom.thi360.feature.result.scopeDisplayLabel
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine

private val REVIEW_TWO_PANE_BREAKPOINT_DP = 840.dp

@Composable
fun ReviewScreen(
    uiState: ReviewUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSelectPart: (Int) -> Unit,
    onSelectGroup: (Int) -> Unit,
    onPreviousGroup: () -> Int?,
    onNextGroup: () -> Int?,
    onGoToMyExams: () -> Unit,
    onGoToHistory: () -> Unit,
    modifier: Modifier = Modifier,
    assets: AttemptAssetSource? = null,
    formulaEngine: FormulaEngine? = null,
    clickGuard: ResultClickGuard = remember { ResultClickGuard() },
    onToggleAiExplanation: ((String) -> Unit)? = null,
    onCollapseAiExplanation: ((String) -> Unit)? = null,
    onRequestAiExplanation: ((String) -> Unit)? = null,
    onOpenAiOutput: ((String) -> Unit)? = null,
    onReportAiOutput: ((String) -> Unit)? = null,
) {
    val colors = Thi360Theme.colors
    val subtitle = buildReviewSubtitle(uiState.headerResult)
    val serverErrorTitle = stringResource(R.string.review_errorTitle)
    val serverErrorDescription = stringResource(R.string.review_errorDescription)

    val hasExternalAiCallbacks = onToggleAiExplanation != null ||
        onCollapseAiExplanation != null ||
        onRequestAiExplanation != null ||
        onOpenAiOutput != null
    val sessionAiBinding = rememberReviewAiSessionBinding(
        attemptId = uiState.attemptId,
        enabled = !hasExternalAiCallbacks &&
            uiState.aiExplanations.isEmpty() &&
            uiState.loadState is LoadState.Loaded,
    )
    val effectiveAiExplanations = sessionAiBinding?.explanations ?: uiState.aiExplanations
    val effectiveAiOpenIds = sessionAiBinding?.openItemIds ?: uiState.aiOpenItemIds
    val effectiveOnToggleAi = onToggleAiExplanation ?: sessionAiBinding?.onToggle ?: {}
    val effectiveOnCollapseAi = onCollapseAiExplanation ?: sessionAiBinding?.onCollapse ?: {}
    val effectiveOnRequestAi = onRequestAiExplanation ?: sessionAiBinding?.onRequest ?: {}
    val effectiveOnOpenAiOutput = onOpenAiOutput ?: sessionAiBinding?.onOpenOutput

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgPage)
            .testTag(ReviewTestTags.SCREEN),
    ) {
        Box(modifier = Modifier.testTag(ReviewTestTags.screenFor(uiState.attemptId))) {
            ReviewTopBar(
                title = stringResource(R.string.review_pageTitle),
                subtitle = subtitle,
                backContentDescription = stringResource(R.string.review_backToResult),
                onBack = { clickGuard.tryRun(onBack) },
            )
        }

        val lastLoaded = remember { MotionValueRef<LoadState.Loaded<ReviewModel>?>(null) }
        val lastFailed = remember { MotionValueRef<LoadState.Failed?>(null) }
        when (val load = uiState.loadState) {
            is LoadState.Loaded -> lastLoaded.value = load
            is LoadState.Failed -> lastFailed.value = load
            LoadState.Loading, LoadState.Empty -> Unit
        }
        val loadPhase = when (uiState.loadState) {
            LoadState.Loading -> 0
            is LoadState.Failed -> 1
            LoadState.Empty -> 2
            is LoadState.Loaded -> 3
        }

        Crossfade(
            targetState = loadPhase,
            animationSpec = Thi360Motion.fast(),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "review_load_crossfade",
        ) { phase ->
            when (phase) {
                0 -> {
                    val loadingLabel = stringResource(R.string.review_loading)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .semantics { contentDescription = loadingLabel }
                            .testTag(ReviewTestTags.LOADING),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(color = colors.primaryFill)
                            Text(
                                text = loadingLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textMuted,
                            )
                        }
                    }
                }

                1 -> {
                    val load = (uiState.loadState as? LoadState.Failed) ?: lastFailed.value
                    if (load != null) {
                        when {
                            load.kind is LoadFailureKind.Conflict &&
                                load.kind.code == ReviewViewModel.REVIEW_NOT_AVAILABLE_CODE -> {
                                ReviewTerminalMessageView(
                                    tag = ReviewTestTags.NOT_AVAILABLE,
                                    title = stringResource(R.string.review_notAvailable_title),
                                    description = stringResource(R.string.review_notAvailable_description),
                                    primaryLabel = stringResource(R.string.review_notAvailable_backToResult),
                                    onPrimary = { clickGuard.tryRun(onBack) },
                                )
                            }

                            load.kind is LoadFailureKind.NotFound -> {
                                ReviewNotFoundView(
                                    onGoToMyExams = { clickGuard.tryRun(onGoToMyExams) },
                                    onGoToHistory = { clickGuard.tryRun(onGoToHistory) },
                                )
                            }

                            else -> {
                                LoadStateView(
                                    state = load,
                                    onRetry = onRetry,
                                    emptyContent = {},
                                    customErrorTitle = { failed ->
                                        if (failed.kind == LoadFailureKind.Offline) null else serverErrorTitle
                                    },
                                    customErrorDescription = { failed ->
                                        if (failed.kind == LoadFailureKind.Offline) null else serverErrorDescription
                                    },
                                    content = {},
                                )
                            }
                        }
                    }
                }

                2 -> Unit

                3 -> {
                    val model = ((uiState.loadState as? LoadState.Loaded) ?: lastLoaded.value)?.value
                    if (model != null) {
                        ReviewLoadedBody(
                            model = model,
                            selectedPartIndex = uiState.selectedPartIndex,
                            activeGroupIndex = uiState.activeGroupIndex,
                            onSelectPart = onSelectPart,
                            onSelectGroup = onSelectGroup,
                            onPreviousGroup = onPreviousGroup,
                            onNextGroup = onNextGroup,
                            assets = assets,
                            formulaEngine = formulaEngine,
                            aiExplanations = effectiveAiExplanations,
                            aiOpenItemIds = effectiveAiOpenIds,
                            onToggleAiExplanation = effectiveOnToggleAi,
                            onCollapseAiExplanation = effectiveOnCollapseAi,
                            onRequestAiExplanation = effectiveOnRequestAi,
                            onOpenAiOutput = effectiveOnOpenAiOutput,
                            onReportAiOutput = onReportAiOutput,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewTopBar(
    title: String,
    subtitle: String?,
    backContentDescription: String,
    onBack: () -> Unit,
) {
    val colors = Thi360Theme.colors
    Surface(
        color = colors.bgSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Thi360IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag(ReviewTestTags.BACK_BUTTON),
                ) {
                    Icon(
                        imageVector = ResultIcons.ArrowBack,
                        contentDescription = backContentDescription,
                        tint = colors.text,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag(ReviewTestTags.HEADER_SUBTITLE),
                        )
                    }
                }
            }
            HorizontalDivider(color = colors.border)
        }
    }
}

@Composable
private fun ReviewLoadedBody(
    model: ReviewModel,
    selectedPartIndex: Int,
    activeGroupIndex: Int,
    onSelectPart: (Int) -> Unit,
    onSelectGroup: (Int) -> Unit,
    onPreviousGroup: () -> Int?,
    onNextGroup: () -> Int?,
    assets: AttemptAssetSource?,
    formulaEngine: FormulaEngine?,
    aiExplanations: Map<String, AiBlockState<ExplanationContentData?>>,
    aiOpenItemIds: Set<String>,
    onToggleAiExplanation: (String) -> Unit,
    onCollapseAiExplanation: (String) -> Unit,
    onRequestAiExplanation: (String) -> Unit,
    onOpenAiOutput: ((String) -> Unit)?,
    onReportAiOutput: ((String) -> Unit)?,
) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val selectedPart = model.parts.getOrNull(selectedPartIndex) ?: model.parts.firstOrNull()
    val questionListState = rememberLazyListState()
    val paletteRowState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(selectedPartIndex) {
        questionListState.scrollToItem(0)
        paletteRowState.scrollToItem(0)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (model.state == AttemptReviewResponse.State.PENDING_REVIEW) {
            ReviewBanner(
                text = stringResource(R.string.review_pendingBanner),
                containerColor = statusColors.warningBg,
                contentColor = statusColors.warning,
                icon = ResultIcons.Warning,
                tag = ReviewTestTags.PENDING_BANNER,
            )
        }

        if (model.parts.size > 1) {
            ReviewPartTabs(
                parts = model.parts,
                selectedIndex = selectedPartIndex,
                onSelectPart = onSelectPart,
            )
        }

        if (selectedPart == null) {
            ReviewEmptyPartCard()
            return
        }

        if (selectedPart.isSkipped) {
            ReviewSkippedPartCard(part = selectedPart)
            return
        }

        if (selectedPart.groups.isEmpty()) {
            ReviewEmptyPartCard()
            return
        }

        val jumpToGroup: (Int) -> Unit = { targetIndex ->
            onSelectGroup(targetIndex)
            coroutineScope.launch {
                questionListState.animateScrollToItem(targetIndex)
                paletteRowState.animateScrollToItem(targetIndex)
            }
        }
        val handlePrev: () -> Unit = {
            val target = onPreviousGroup()
            if (target != null) {
                coroutineScope.launch {
                    questionListState.animateScrollToItem(target)
                    paletteRowState.animateScrollToItem(target)
                }
            }
        }
        val handleNext: () -> Unit = {
            val target = onNextGroup()
            if (target != null) {
                coroutineScope.launch {
                    questionListState.animateScrollToItem(target)
                    paletteRowState.animateScrollToItem(target)
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            val isWide = maxWidth >= REVIEW_TWO_PANE_BREAKPOINT_DP
            if (isWide) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    ReviewPaletteSidePane(
                        part = selectedPart,
                        activeGroupIndex = activeGroupIndex,
                        onSelectGroup = jumpToGroup,
                        onPrevious = handlePrev,
                        onNext = handleNext,
                        modifier = Modifier
                            .width(300.dp)
                            .fillMaxHeight(),
                    )
                    ReviewQuestionList(
                        groups = selectedPart.groups,
                        activeGroupIndex = activeGroupIndex,
                        listState = questionListState,
                        assets = assets,
                        formulaEngine = formulaEngine,
                        aiExplanations = aiExplanations,
                        aiOpenItemIds = aiOpenItemIds,
                        onToggleAiExplanation = onToggleAiExplanation,
                        onCollapseAiExplanation = onCollapseAiExplanation,
                        onRequestAiExplanation = onRequestAiExplanation,
                        onOpenAiOutput = onOpenAiOutput,
                        onReportAiOutput = onReportAiOutput,
                        contentPadding = PaddingValues(bottom = 24.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    ReviewPaletteStrip(
                        part = selectedPart,
                        activeGroupIndex = activeGroupIndex,
                        paletteRowState = paletteRowState,
                        onSelectGroup = jumpToGroup,
                        onPrevious = handlePrev,
                        onNext = handleNext,
                    )
                    HorizontalDivider(color = colors.border)
                    ReviewQuestionList(
                        groups = selectedPart.groups,
                        activeGroupIndex = activeGroupIndex,
                        listState = questionListState,
                        assets = assets,
                        formulaEngine = formulaEngine,
                        aiExplanations = aiExplanations,
                        aiOpenItemIds = aiOpenItemIds,
                        onToggleAiExplanation = onToggleAiExplanation,
                        onCollapseAiExplanation = onCollapseAiExplanation,
                        onRequestAiExplanation = onRequestAiExplanation,
                        onOpenAiOutput = onOpenAiOutput,
                        onReportAiOutput = onReportAiOutput,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewBanner(
    text: String,
    containerColor: Color,
    contentColor: Color,
    icon: ImageVector,
    tag: String,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(1.dp, contentColor.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag(tag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = contentColor,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ReviewPartTabs(
    parts: List<ReviewPart>,
    selectedIndex: Int,
    onSelectPart: (Int) -> Unit,
) {
    val colors = Thi360Theme.colors
    val partsLabel = stringResource(R.string.review_nav_partsLabel)

    Surface(
        color = colors.bgSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = partsLabel }
                    .testTag(ReviewTestTags.PARTS_BAR),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(parts, key = { _, part -> part.key }) { index, part ->
                    val isSelected = index == selectedIndex
                    val label = part.partName?.takeIf { it.isNotBlank() }
                        ?: part.partCode?.takeIf { it.isNotBlank() }
                        ?: part.key
                    val tabBg by animateColorAsState(
                        targetValue = if (isSelected) colors.primaryContainer else colors.bgSubtle,
                        animationSpec = Thi360Motion.fast(),
                        label = "review_part_tab_bg",
                    )
                    val tabBorder by animateColorAsState(
                        targetValue = if (isSelected) colors.primaryFill else colors.border,
                        animationSpec = Thi360Motion.fast(),
                        label = "review_part_tab_border",
                    )
                    val tabTextColor by animateColorAsState(
                        targetValue = if (isSelected) colors.primaryText else colors.text,
                        animationSpec = Thi360Motion.fast(),
                        label = "review_part_tab_text",
                    )

                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = tabBg,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = tabBorder,
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .semantics { selected = isSelected }
                            .clickable(role = Role.Tab) { onSelectPart(index) }
                            .testTag(ReviewTestTags.partTab(index)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = tabTextColor,
                            )
                            if (part.isSkipped) {
                                ResultPill(
                                    text = stringResource(R.string.review_nav_skippedPartBadge),
                                    containerColor = colors.bgSurface,
                                    contentColor = colors.textMuted,
                                    mergeSemantics = false,
                                )
                            }
                        }
                    }
                }
            }
            HorizontalDivider(color = colors.border)
        }
    }
}

@Composable
private fun ReviewPaletteStrip(
    part: ReviewPart,
    activeGroupIndex: Int,
    paletteRowState: LazyListState,
    onSelectGroup: (Int) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = Thi360Theme.colors
    val prevEnabled = activeGroupIndex > 0
    val nextEnabled = activeGroupIndex < part.groups.lastIndex

    Surface(
        color = colors.bgSurface,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(ReviewTestTags.PALETTE_STRIP),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.review_nav_paletteTitle),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                )
            }
            Text(
                text = stringResource(
                    R.string.review_nav_paletteSummary,
                    part.summary.correct,
                    part.summary.partial,
                    part.summary.wrong,
                    part.summary.blank,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                modifier = Modifier.testTag(ReviewTestTags.PALETTE_SUMMARY),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Thi360IconButton(
                    onClick = onPrevious,
                    enabled = prevEnabled,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag(ReviewTestTags.PREV_BUTTON),
                ) {
                    Icon(
                        imageVector = ResultIcons.ChevronLeft,
                        contentDescription = stringResource(R.string.review_nav_prev),
                        tint = if (prevEnabled) colors.text else colors.borderStrong,
                    )
                }

                LazyRow(
                    state = paletteRowState,
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(part.groups, key = { _, g -> g.id }) { index, group ->
                        PaletteCell(
                            group = group,
                            index = index,
                            isActive = index == activeGroupIndex,
                            onClick = { onSelectGroup(index) },
                        )
                    }
                }

                Thi360IconButton(
                    onClick = onNext,
                    enabled = nextEnabled,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag(ReviewTestTags.NEXT_BUTTON),
                ) {
                    Icon(
                        imageVector = ResultIcons.ChevronRight,
                        contentDescription = stringResource(R.string.review_nav_next),
                        tint = if (nextEnabled) colors.text else colors.borderStrong,
                    )
                }
            }
            ReviewPaletteLegend()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewPaletteSidePane(
    part: ReviewPart,
    activeGroupIndex: Int,
    onSelectGroup: (Int) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val prevEnabled = activeGroupIndex > 0
    val nextEnabled = activeGroupIndex < part.groups.lastIndex

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier.testTag(ReviewTestTags.PALETTE_SIDE_PANE),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.review_nav_paletteTitle),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.text,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(
                    R.string.review_nav_paletteSummary,
                    part.summary.correct,
                    part.summary.partial,
                    part.summary.wrong,
                    part.summary.blank,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                modifier = Modifier.testTag(ReviewTestTags.PALETTE_SUMMARY),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                part.groups.forEachIndexed { index, group ->
                    PaletteCell(
                        group = group,
                        index = index,
                        isActive = index == activeGroupIndex,
                        onClick = { onSelectGroup(index) },
                    )
                }
            }
            HorizontalDivider(color = colors.border)
            ReviewPaletteLegend()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Thi360OutlinedButton(
                    onClick = onPrevious,
                    enabled = prevEnabled,
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, if (prevEnabled) colors.borderStrong else colors.border),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = colors.text,
                        disabledContentColor = colors.textMuted,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag(ReviewTestTags.PREV_BUTTON),
                ) {
                    Text(
                        text = stringResource(R.string.review_nav_prev),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Thi360OutlinedButton(
                    onClick = onNext,
                    enabled = nextEnabled,
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, if (nextEnabled) colors.borderStrong else colors.border),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = colors.text,
                        disabledContentColor = colors.textMuted,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag(ReviewTestTags.NEXT_BUTTON),
                ) {
                    Text(
                        text = stringResource(R.string.review_nav_next),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun PaletteCell(
    group: ReviewGroup,
    index: Int,
    isActive: Boolean,
    onClick: () -> Unit,
) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val displayText = if (group.rangeFrom != null && group.rangeTo != null) {
        "${group.rangeFrom}–${group.rangeTo}"
    } else {
        "${group.displayNo}"
    }
    val questionAriaLabel = if (group.rangeFrom != null && group.rangeTo != null) {
        stringResource(R.string.review_questionRangeLabel, group.rangeFrom, group.rangeTo)
    } else {
        stringResource(R.string.review_questionLabel, group.displayNo)
    }
    val outcomeAriaLabel = outcomeDisplayLabel(group.outcome)
    val cellAria = stringResource(R.string.review_nav_paletteItemAria, questionAriaLabel, outcomeAriaLabel)
    val currentLabel = stringResource(R.string.review_nav_currentItem)

    val (bgColor, fgColor, borderColor, borderWidthDp, dashed, icon) = when (group.outcome) {
        ItemOutcome.CORRECT -> PaletteCellStyle(
            bg = statusColors.success,
            fg = Color.White,
            border = statusColors.success,
            borderWidth = 1.dp,
            dashed = false,
            icon = ResultIcons.Check,
        )
        ItemOutcome.PARTIAL -> PaletteCellStyle(
            bg = statusColors.warningBg,
            fg = statusColors.warning,
            border = statusColors.warning,
            borderWidth = 2.dp,
            dashed = false,
            icon = ResultIcons.Partial,
        )
        ItemOutcome.WRONG -> PaletteCellStyle(
            bg = colors.dangerBg,
            fg = colors.dangerText,
            border = colors.dangerText,
            borderWidth = 2.dp,
            dashed = true,
            icon = ResultIcons.Close,
        )
        ItemOutcome.BLANK,
        ItemOutcome.PENDING_REVIEW,
        -> PaletteCellStyle(
            bg = colors.bgSubtle,
            fg = colors.textSecondary,
            border = colors.borderStrong,
            borderWidth = 1.dp,
            dashed = true,
            icon = ResultIcons.Dash,
        )
    }

    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(shape)
            .background(bgColor)
            .drawBehind {
                val strokePx = borderWidthDp.toPx()
                val radiusPx = 10.dp.toPx()
                val effect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f) else null
                drawRoundRect(
                    color = borderColor,
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                    style = Stroke(width = strokePx, pathEffect = effect),
                )
                if (isActive) {
                    drawRoundRect(
                        color = colors.primaryFill,
                        cornerRadius = CornerRadius(radiusPx, radiusPx),
                        style = Stroke(width = 3.dp.toPx()),
                    )
                }
            }
            .semantics(mergeDescendants = true) {
                contentDescription = cellAria
                selected = isActive
                if (isActive) {
                    stateDescription = currentLabel
                }
            }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag(ReviewTestTags.paletteCell(index)),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = displayText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = fgColor,
                maxLines = 1,
            )
        }
    }
}

private data class PaletteCellStyle(
    val bg: Color,
    val fg: Color,
    val border: Color,
    val borderWidth: androidx.compose.ui.unit.Dp,
    val dashed: Boolean,
    val icon: ImageVector,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewPaletteLegend() {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val legendLabel = stringResource(R.string.review_nav_paletteLegend)

    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = legendLabel }
            .testTag(ReviewTestTags.PALETTE_LEGEND),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LegendItem(
            icon = ResultIcons.Check,
            tint = statusColors.success,
            label = stringResource(R.string.result_stats_correct),
        )
        LegendItem(
            icon = ResultIcons.Partial,
            tint = statusColors.warning,
            label = stringResource(R.string.result_stats_partial),
        )
        LegendItem(
            icon = ResultIcons.Close,
            tint = colors.dangerText,
            label = stringResource(R.string.result_stats_wrong),
        )
        LegendItem(
            icon = ResultIcons.Dash,
            tint = colors.textMuted,
            label = stringResource(R.string.result_stats_blank),
        )
    }
}

@Composable
private fun LegendItem(
    icon: ImageVector,
    tint: Color,
    label: String,
) {
    val colors = Thi360Theme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
        )
    }
}

@Composable
private fun ReviewQuestionList(
    groups: List<ReviewGroup>,
    activeGroupIndex: Int,
    listState: LazyListState,
    assets: AttemptAssetSource?,
    formulaEngine: FormulaEngine?,
    aiExplanations: Map<String, AiBlockState<ExplanationContentData?>>,
    aiOpenItemIds: Set<String>,
    onToggleAiExplanation: (String) -> Unit,
    onCollapseAiExplanation: (String) -> Unit,
    onRequestAiExplanation: (String) -> Unit,
    onOpenAiOutput: ((String) -> Unit)?,
    onReportAiOutput: ((String) -> Unit)?,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val currentLabel = stringResource(R.string.review_nav_currentItem)

    LazyColumn(
        state = listState,
        modifier = modifier.testTag(ReviewTestTags.QUESTION_LIST),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        itemsIndexed(groups, key = { _, group -> group.id }) { index, group ->
            val isActive = index == activeGroupIndex
            val cardBorderColor by animateColorAsState(
                targetValue = if (isActive) colors.primaryFill else colors.border,
                animationSpec = Thi360Motion.fast(),
                label = "review_question_card_border",
            )
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.bgSurface,
                border = BorderStroke(
                    width = if (isActive) 2.dp else 1.dp,
                    color = cardBorderColor,
                ),
                modifier = thi360AnimateItem(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            if (isActive) {
                                stateDescription = currentLabel
                            }
                        }
                        .testTag(ReviewTestTags.questionCard(index)),
                ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    CompositionLocalProvider(
                        LocalQuestionAfterSolution provides { questionItem ->
                            if (questionItem !is QuestionItem.Essay && questionItem !is QuestionItem.QuestionSet) {
                                ReviewAiSlot(
                                    itemId = questionItem.id,
                                    state = aiExplanations[questionItem.id],
                                    open = questionItem.id in aiOpenItemIds,
                                    onToggle = { onToggleAiExplanation(questionItem.id) },
                                    onCollapse = { onCollapseAiExplanation(questionItem.id) },
                                    onRequest = { onRequestAiExplanation(questionItem.id) },
                                    onOpenOutput = onOpenAiOutput,
                                    onReportOutput = onReportAiOutput,
                                    formulaEngine = formulaEngine,
                                )
                            }
                        },
                    ) {
                        val item = group.item
                        if (item is QuestionItem.QuestionSet) {
                            QuestionSetView(
                                item = item,
                                answers = group.childAnswers,
                                mode = group.mode,
                                assets = assets,
                                formulaEngine = formulaEngine,
                            )
                        } else {
                            QuestionView(
                                item = item,
                                answer = group.studentAnswer,
                                mode = group.mode,
                                assets = assets,
                                formulaEngine = formulaEngine,
                            )
                        }
                    }

                    group.essayCriteriaBlocks.forEach { block ->
                        EssayCriteriaSection(block = block)
                    }
                }
            }
        }
    }
}

private data class ReviewAiSessionBinding(
    val explanations: Map<String, AiBlockState<ExplanationContentData?>>,
    val openItemIds: Set<String>,
    val onToggle: (String) -> Unit,
    val onCollapse: (String) -> Unit,
    val onRequest: (String) -> Unit,
    val onOpenOutput: (String) -> Unit,
)

@Composable
private fun rememberReviewAiSessionBinding(
    attemptId: String,
    enabled: Boolean,
): ReviewAiSessionBinding? {
    if (!enabled) return null
    val overrideRepo = LocalAiRepositoryOverride.current
    val context = LocalContext.current
    val repo = if (overrideRepo != null) {
        overrideRepo
    } else {
        val app = remember(context) { context.applicationContext as? Thi360Application } ?: return null
        val stack = remember(app) { AppSessionContainer.get(app) }
        val sessionState by stack.sessionManager.state.collectAsState()
        val generation by stack.sessionManager.sessionGeneration.collectAsState()
        if (sessionState !is SessionState.Active) return null
        remember(stack, generation) { AiRepository.fromSessionStack(stack) }
    }

    val locale = LocalAppLocale.current
    val coroutineScope = rememberCoroutineScope()
    var explanations by remember(attemptId, repo, locale) {
        mutableStateOf<Map<String, AiBlockState<ExplanationContentData?>>>(emptyMap())
    }
    var openItemIds by remember(attemptId, repo, locale) {
        mutableStateOf<Set<String>>(emptySet())
    }
    val inFlight = remember(attemptId, repo, locale) { LinkedHashSet<String>() }

    suspend fun refreshOnce() {
        when (val outcome = repo.loadAttemptExplanations(attemptId)) {
            is ApiResult.Success -> {
                val merged = LinkedHashMap<String, AiBlockState<ExplanationContentData?>>(
                    outcome.data.statesByItemId.size,
                )
                for ((itemId, incoming) in outcome.data.statesByItemId) {
                    val existing = explanations[itemId]
                    merged[itemId] = when {
                        itemId in inFlight -> AiBlockState.Generating(previous = null)
                        existing is AiBlockState.NoBenefit && existing.showNotice && incoming is AiBlockState.NoBenefit ->
                            existing
                        else -> incoming
                    }
                }
                for ((itemId, existing) in explanations) {
                    if (itemId !in merged && (itemId in inFlight || (existing is AiBlockState.NoBenefit && existing.showNotice))) {
                        merged[itemId] = existing
                    }
                }
                explanations = merged
            }
            else -> Unit
        }
    }

    LaunchedEffect(attemptId, repo, locale) {
        refreshOnce()
    }

    val hasGenerating = explanations.values.any { it is AiBlockState.Generating }
    LaunchedEffect(attemptId, repo, locale, hasGenerating) {
        if (!hasGenerating) return@LaunchedEffect
        while (true) {
            delay(ReviewViewModel.DEFAULT_AI_POLL_INTERVAL_MILLIS)
            refreshOnce()
            if (explanations.values.none { it is AiBlockState.Generating }) break
        }
    }

    val requestItem: (String) -> Unit = { itemId ->
        if (inFlight.add(itemId)) {
            explanations = explanations + (itemId to AiBlockState.Generating(previous = null))
            openItemIds = openItemIds + itemId
            coroutineScope.launch {
                try {
                    val next = repo.requestAttemptItemExplanation(attemptId, itemId)
                    explanations = explanations + (itemId to next)
                } finally {
                    inFlight.remove(itemId)
                }
            }
        }
    }

    val toggleItem: (String) -> Unit = { itemId ->
        if (itemId in openItemIds) {
            openItemIds = openItemIds - itemId
        } else {
            val current = explanations[itemId]
            openItemIds = openItemIds + itemId
            if (current is AiBlockState.Creatable) {
                requestItem(itemId)
            }
        }
    }

    val collapseItem: (String) -> Unit = { itemId ->
        openItemIds = openItemIds - itemId
    }

    val openOutput: (String) -> Unit = { outputId ->
        coroutineScope.launch { repo.recordOutputView(outputId) }
    }

    return ReviewAiSessionBinding(
        explanations = explanations,
        openItemIds = openItemIds,
        onToggle = toggleItem,
        onCollapse = collapseItem,
        onRequest = requestItem,
        onOpenOutput = openOutput,
    )
}

@Composable
private fun ReviewAiSlot(
    itemId: String,
    state: AiBlockState<ExplanationContentData?>?,
    open: Boolean,
    onToggle: () -> Unit,
    onCollapse: () -> Unit,
    onRequest: () -> Unit,
    onOpenOutput: ((String) -> Unit)?,
    onReportOutput: ((String) -> Unit)?,
    formulaEngine: FormulaEngine?,
) {
    if (
        state == null ||
        state is AiBlockState.Hidden ||
        state is AiBlockState.MediaUnsupported ||
        (state is AiBlockState.NoBenefit && !state.showNotice)
    ) {
        return
    }

    val title = stringResource(R.string.ai_explanation_title)

    if (
        state is AiBlockState.Paused ||
        state is AiBlockState.NotEnoughData ||
        state is AiBlockState.Grading ||
        state is AiBlockState.Analyzing ||
        (state is AiBlockState.NoBenefit && state.showNotice)
    ) {
        AiBlock(
            state = state,
            title = title,
            open = true,
            showNoBenefit = state is AiBlockState.NoBenefit && state.showNotice,
            renderContent = { output ->
                ExplanationContent(
                    content = output.content,
                    formulaEngine = formulaEngine,
                )
            },
            modifier = Modifier.testTag(ReviewTestTags.aiPanel(itemId)),
        )
        return
    }

    val colors = Thi360Theme.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Thi360FilledTonalButton(
            onClick = onToggle,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = colors.primaryContainerStrong,
                contentColor = colors.primaryText,
            ),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag(ReviewTestTags.aiToggleButton(itemId)),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = AiIcons.Sparkles,
                    contentDescription = null,
                    tint = colors.primaryText,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.ai_explanation_button),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Thi360ExpandableSection(
            visible = open,
            label = "review_ai_panel_$itemId",
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(ReviewTestTags.aiPanel(itemId)),
            ) {
                AiBlock(
                    state = state,
                    title = title,
                    open = open,
                    onCreate = onRequest,
                    onRetry = onRequest,
                    onOpen = onOpenOutput,
                    onReport = onReportOutput,
                    renderContent = { output ->
                        ExplanationContent(
                            content = output.content,
                            formulaEngine = formulaEngine,
                        )
                    },
                    headerAction = {
                        Thi360OutlinedButton(
                            onClick = onCollapse,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, colors.border),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textSecondary),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag(ReviewTestTags.aiCollapseButton(itemId)),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = AiIcons.ChevronUp,
                                    contentDescription = null,
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = stringResource(R.string.ai_explanation_collapse),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun EssayCriteriaSection(
    block: EssayCriteriaBlock,
) {
    val colors = Thi360Theme.colors
    val locale = LocalAppLocale.current
    val baseHeading = stringResource(R.string.review_essayCriteria_title)
    val heading = if (block.childDisplayNo != null) {
        "$baseHeading · ${stringResource(R.string.review_questionLabel, block.childDisplayNo)}"
    } else {
        baseHeading
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(ReviewTestTags.essayCriteriaBlock(block.id)),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HorizontalDivider(color = colors.border)
        Text(
            text = heading,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.text,
            modifier = Modifier.semantics { heading() },
        )

        block.criteria.forEachIndexed { idx, row ->
            val criterionName = row.id
                ?: stringResource(R.string.review_essayCriteria_criterionFallback, idx + 1)
            val pointsText = row.points?.let { pts ->
                stringResource(
                    R.string.review_essayCriteria_pointsValue,
                    ResultFormat.formatScore(pts, locale),
                )
            } ?: "—"
            val commentText = row.comment ?: "—"

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.bgSubtle,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CriteriaFieldRow(
                        label = stringResource(R.string.review_essayCriteria_criterionCol),
                        value = criterionName,
                        boldValue = true,
                    )
                    CriteriaFieldRow(
                        label = stringResource(R.string.review_essayCriteria_pointsCol),
                        value = pointsText,
                        boldValue = true,
                    )
                    CriteriaFieldRow(
                        label = stringResource(R.string.review_essayCriteria_commentCol),
                        value = commentText,
                        boldValue = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun CriteriaFieldRow(
    label: String,
    value: String,
    boldValue: Boolean,
) {
    val colors = Thi360Theme.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (boldValue) FontWeight.SemiBold else FontWeight.Normal,
            color = colors.text,
        )
    }
}

@Composable
private fun ReviewSkippedPartCard(part: ReviewPart) {
    val colors = Thi360Theme.colors
    val locale = LocalAppLocale.current
    val description = if (part.score != null && part.maxScore != null) {
        stringResource(
            R.string.review_skippedPart_description,
            ResultFormat.formatScore(part.score, locale),
            ResultFormat.formatScore(part.maxScore, locale),
        )
    } else {
        stringResource(R.string.review_skippedPart_descriptionNoScore)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
            .testTag(ReviewTestTags.SKIPPED_PART_CARD),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.bgSurface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.widthIn(max = 460.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.review_skippedPart_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.text,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun ReviewEmptyPartCard() {
    val colors = Thi360Theme.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
            .testTag(ReviewTestTags.EMPTY_PART_CARD),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.bgSurface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.widthIn(max = 460.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.review_emptyPart_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.text,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.review_emptyPart_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun ReviewTerminalMessageView(
    tag: String,
    title: String,
    description: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
) {
    val colors = Thi360Theme.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.text,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted,
                textAlign = TextAlign.Center,
            )
            Thi360Button(
                onClick = onPrimary,
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primaryFill,
                    contentColor = colors.onPrimary,
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(ReviewTestTags.BACK_TO_RESULT_BUTTON),
            ) {
                Text(text = primaryLabel)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewNotFoundView(
    onGoToMyExams: () -> Unit,
    onGoToHistory: () -> Unit,
) {
    val colors = Thi360Theme.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
            .testTag(ReviewTestTags.NOT_FOUND),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.review_notFound_eyebrow),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = colors.dangerText,
            )
            Text(
                text = stringResource(R.string.review_notFound_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.text,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.review_notFound_description),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted,
                textAlign = TextAlign.Center,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Thi360Button(
                    onClick = onGoToMyExams,
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primaryFill,
                        contentColor = colors.onPrimary,
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag(ReviewTestTags.MY_EXAMS_BUTTON),
                ) {
                    Text(text = stringResource(R.string.review_notFound_toHome))
                }
                Thi360OutlinedButton(
                    onClick = onGoToHistory,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag(ReviewTestTags.HISTORY_BUTTON),
                ) {
                    Text(text = stringResource(R.string.review_notFound_toHistory))
                }
            }
        }
    }
}

@Composable
private fun buildReviewSubtitle(headerResult: AttemptResultResponse?): String? {
    if (headerResult == null) return null
    val examName = headerResult.examName?.takeIf { it.isNotBlank() } ?: return null
    val scopeLabel = scopeDisplayLabel(headerResult.scope)
    val attemptNo = headerResult.attemptNo ?: 1
    val locale = LocalAppLocale.current
    val resolvedScore = ResultFormat.resolveDisplayScore(headerResult)

    return when {
        resolvedScore != null && resolvedScore.max != null -> stringResource(
            R.string.review_subtitleWithScore,
            examName,
            scopeLabel,
            attemptNo,
            ResultFormat.formatScore(resolvedScore.score, locale),
            ResultFormat.formatScore(resolvedScore.max, locale),
        )
        resolvedScore != null -> {
            val base = stringResource(R.string.review_subtitle, examName, scopeLabel, attemptNo)
            "$base · ${stringResource(R.string.result_total_title)}: ${ResultFormat.formatScore(resolvedScore.score, locale)}"
        }
        else -> stringResource(R.string.review_subtitle, examName, scopeLabel, attemptNo)
    }
}

@Composable
private fun outcomeDisplayLabel(outcome: ItemOutcome): String = when (outcome) {
    ItemOutcome.CORRECT -> stringResource(R.string.review_outcomes_CORRECT)
    ItemOutcome.PARTIAL -> stringResource(R.string.review_outcomes_PARTIAL)
    ItemOutcome.WRONG -> stringResource(R.string.review_outcomes_WRONG)
    ItemOutcome.BLANK -> stringResource(R.string.review_outcomes_BLANK)
    ItemOutcome.PENDING_REVIEW -> stringResource(R.string.review_outcomes_PENDING_REVIEW)
}
