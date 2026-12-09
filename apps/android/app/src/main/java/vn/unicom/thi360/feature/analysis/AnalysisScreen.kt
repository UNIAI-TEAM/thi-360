package vn.unicom.thi360.feature.analysis

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import vn.unicom.thi360.R
import vn.unicom.thi360.core.brand.BrandMark
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.theme.LocalAppLocale
import vn.unicom.thi360.core.theme.Thi360Motion
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadFailureKind
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.LoadStateView
import vn.unicom.thi360.core.ui.LocalShellWidth
import vn.unicom.thi360.core.ui.ShellWidth
import vn.unicom.thi360.core.ui.StaleBanner
import vn.unicom.thi360.core.ui.Thi360Button
import vn.unicom.thi360.core.ui.Thi360OutlinedButton
import vn.unicom.thi360.core.ui.Thi360TextButton
import vn.unicom.thi360.core.ui.TwoColumnLayout
import vn.unicom.thi360.core.ui.thi360ChevronRotation
import vn.unicom.thi360.feature.ai.AiBlock
import vn.unicom.thi360.feature.ai.AiBlockState
import vn.unicom.thi360.feature.myexams.ChipPill
import vn.unicom.thi360.feature.myexams.MyExamsIcons
import vn.unicom.thi360.feature.myexams.NavigationClickGuard
import vn.unicom.thi360.feature.result.ResultFormat
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine

@Composable
fun AnalysisScreen(
    uiState: AnalysisUiState,
    showCompactBrandHeader: Boolean,
    onSelectHistoryTab: () -> Unit,
    onSelectKind: (String) -> Unit,
    onSelectSubject: (String?) -> Unit,
    onSelectRange: (AnalysisRange) -> Unit,
    onSelectProgressTopic: (String?) -> Unit,
    onRetry: () -> Unit,
    onRetryCommentary: () -> Unit,
    onOpenAiOutput: (String) -> Unit,
    onReportAiOutput: ((String) -> Unit)? = null,
    onStartPrepare: (String) -> Unit,
    onOpenStorefront: (String?) -> Unit,
    onOpenReviewQuestion: (attemptId: String, itemId: String) -> Unit,
    onGoToMyExams: () -> Unit,
    modifier: Modifier = Modifier,
    formulaEngine: FormulaEngine? = null,
    clickGuard: NavigationClickGuard = remember { NavigationClickGuard() },
) {
    val colors = Thi360Theme.colors
    val locale = LocalAppLocale.current
    val shellWidth = LocalShellWidth.current
    val horizontalPadding = when (shellWidth) {
        ShellWidth.Narrow -> 16.dp
        ShellWidth.Wide -> 24.dp
        ShellWidth.TwoColumn -> 28.dp
    }
    val dimAlpha by animateFloatAsState(
        targetValue = if (uiState.isFilterRefreshing) 0.6f else 1f,
        animationSpec = Thi360Motion.fast(),
        label = "analysis_filter_dim",
    )

    val loadedModel = (uiState.loadState as? LoadState.Loaded)?.value

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgPage)
            .testTag(AnalysisTestTags.SCREEN),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 960.dp)
                .testTag(AnalysisTestTags.LIST),
            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "analysis_header") {
                AnalysisHeader(showCompactBrandHeader = showCompactBrandHeader)
            }

            item(key = "analysis_tabs") {
                AnalysisTabsBar(
                    activeTab = AnalysisSectionTab.ANALYSIS,
                    onSelectHistory = { clickGuard.run(onSelectHistoryTab) },
                    onSelectAnalysis = {},
                )
            }

            item(key = "analysis_filters") {
                AnalysisFilterCard(
                    filter = uiState.filter,
                    availableKinds = loadedModel?.availableKinds.orEmpty(),
                    availableSubjects = loadedModel?.availableSubjects.orEmpty(),
                    locale = locale,
                    onSelectKind = onSelectKind,
                    onSelectSubject = onSelectSubject,
                    onSelectRange = onSelectRange,
                )
            }

            when (val loadState = uiState.loadState) {
                LoadState.Loading -> {
                    item(key = "analysis_loading") {
                        AnalysisLoadingCard()
                    }
                }

                LoadState.Empty -> {
                    item(key = "analysis_empty") {
                        AnalysisEmptyCard(
                            onGoToMyExams = { clickGuard.run(onGoToMyExams) },
                        )
                    }
                }

                is LoadState.Failed -> {
                    item(key = "analysis_error") {
                        val serverErrorTitle = stringResource(R.string.analysis_error_title)
                        val serverErrorDesc = stringResource(R.string.analysis_error_description)
                        Box(modifier = Modifier.testTag(AnalysisTestTags.ERROR)) {
                            LoadStateView(
                                state = loadState,
                                onRetry = onRetry,
                                emptyContent = {},
                                customErrorTitle = { failed ->
                                    if (failed.kind == LoadFailureKind.Offline) null else serverErrorTitle
                                },
                                customErrorDescription = { failed ->
                                    if (failed.kind == LoadFailureKind.Offline) null else serverErrorDesc
                                },
                                content = {},
                            )
                        }
                    }
                }

                is LoadState.Loaded -> {
                    val model = loadState.value
                    if (loadState.stale) {
                        item(key = "analysis_stale") {
                            StaleBanner(
                                message = stringResource(R.string.analysis_error_title),
                                onRetry = onRetry,
                                retryEnabled = !uiState.isRetrying,
                                modifier = Modifier.testTag(AnalysisTestTags.STALE_BANNER),
                            )
                        }
                    }

                    item(key = "analysis_summary") {
                        Box(modifier = Modifier.alpha(dimAlpha)) {
                            AnalysisSummaryCard(model = model, locale = locale)
                        }
                    }

                    val visibleNotices = model.notices.filter { it !is AnalysisNoticeModel.NoScoredAttempts }
                    if (visibleNotices.isNotEmpty()) {
                        item(key = "analysis_notices") {
                            Box(modifier = Modifier.alpha(dimAlpha)) {
                                AnalysisNoticesCard(notices = visibleNotices, locale = locale)
                            }
                        }
                    }

                    val showCommentaryItem = uiState.commentaryState !is AiBlockState.Hidden &&
                        uiState.commentaryState !is AiBlockState.MediaUnsupported &&
                        (uiState.commentaryState !is AiBlockState.NoBenefit || uiState.commentaryState.showNotice)
                    if (showCommentaryItem) {
                        item(key = "analysis_commentary") {
                            Box(
                                modifier = Modifier
                                    .alpha(dimAlpha)
                                    .testTag(AnalysisTestTags.COMMENTARY_SECTION),
                            ) {
                                var commentaryExpanded by rememberSaveable { mutableStateOf(true) }
                                AiBlock(
                                    state = uiState.commentaryState,
                                    title = stringResource(R.string.analysis_commentary_title),
                                    onRetry = onRetryCommentary,
                                    onOpen = onOpenAiOutput,
                                    onReport = onReportAiOutput,
                                    serviceErrorDetail = stringResource(R.string.analysis_commentary_serviceErrorDetail),
                                    headerAction = if (uiState.commentaryState is AiBlockState.Ready ||
                                        uiState.commentaryState is AiBlockState.Outdated ||
                                        (uiState.commentaryState is AiBlockState.Generating && uiState.commentaryState.previous != null) ||
                                        (uiState.commentaryState is AiBlockState.Failed && uiState.commentaryState.previous != null)
                                    ) {
                                        {
                                            Thi360TextButton(
                                                onClick = { commentaryExpanded = !commentaryExpanded },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag(AnalysisTestTags.COMMENTARY_TOGGLE),
                                            ) {
                                                Text(
                                                    text = stringResource(
                                                        if (commentaryExpanded) {
                                                            R.string.analysis_commentary_collapse
                                                        } else {
                                                            R.string.analysis_commentary_expand
                                                        },
                                                    ),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = colors.primaryText,
                                                )
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                    renderContent = { output ->
                                        AnalysisCommentaryContent(
                                            content = output.content,
                                            expanded = commentaryExpanded,
                                            formulaEngine = formulaEngine,
                                        )
                                    },
                                )
                            }
                        }
                    }

                    item(key = "analysis_focus") {
                        Box(modifier = Modifier.alpha(dimAlpha)) {
                            AnalysisFocusSection(
                                model = model,
                                locale = locale,
                                onSelectSubject = onSelectSubject,
                                onStartPrepare = { id -> clickGuard.run { onStartPrepare(id) } },
                                onOpenStorefront = { kind -> clickGuard.run { onOpenStorefront(kind) } },
                                onOpenReviewQuestion = { attemptId, itemId ->
                                    clickGuard.run { onOpenReviewQuestion(attemptId, itemId) }
                                },
                            )
                        }
                    }

                    item(key = "analysis_strengths") {
                        Box(modifier = Modifier.alpha(dimAlpha)) {
                            AnalysisStrengthSection(
                                items = model.strengthItems,
                                isExamScope = model.isExamScope,
                                locale = locale,
                            )
                        }
                    }

                    if (model.progress.isNotEmpty()) {
                        item(key = "analysis_progress") {
                            Box(modifier = Modifier.alpha(dimAlpha)) {
                                AnalysisProgressSection(
                                    model = model,
                                    selectedTopicId = uiState.selectedProgressTopicId,
                                    locale = locale,
                                    onSelectProgressTopic = onSelectProgressTopic,
                                )
                            }
                        }
                    }

                    item(key = "analysis_stats") {
                        Box(modifier = Modifier.alpha(dimAlpha)) {
                            AnalysisStatsSection(
                                model = model,
                                locale = locale,
                                onSelectSubject = onSelectSubject,
                                onOpenReviewQuestion = { attemptId, itemId ->
                                    clickGuard.run { onOpenReviewQuestion(attemptId, itemId) }
                                },
                            )
                        }
                    }
                }
            }

            item(key = "analysis_bottom_spacer") {
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun AnalysisHeader(showCompactBrandHeader: Boolean) {
    val colors = Thi360Theme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showCompactBrandHeader) {
            BrandMark(markSize = 32.dp)
        }
        Text(
            text = stringResource(R.string.analysis_pageTitle),
            style = if (showCompactBrandHeader) {
                MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
            } else {
                MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)
            },
            color = colors.text,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.analysis_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
    }
}

@Composable
private fun AnalysisFilterCard(
    filter: AnalysisFilter,
    availableKinds: List<AnalysisKindOption>,
    availableSubjects: List<AnalysisSubjectOption>,
    locale: AppLocale,
    onSelectKind: (String) -> Unit,
    onSelectSubject: (String?) -> Unit,
    onSelectRange: (AnalysisRange) -> Unit,
) {
    val colors = Thi360Theme.colors
    val filterDesc = stringResource(R.string.analysis_filters_label)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = filterDesc }
            .testTag(AnalysisTestTags.FILTER_SECTION),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TwoColumnLayout(
                spacing = 10.dp,
                start = {
                    val selectedKindOption = availableKinds.firstOrNull {
                        it.code.equals(filter.kindCode, ignoreCase = true)
                    }
                    val kindLabel = selectedKindOption?.let {
                        AnalysisMapper.pickLocalized(it.nameVi, it.nameEn, it.code, locale)
                    } ?: filter.kindCode.orEmpty().ifEmpty { "—" }

                    AnalysisDropdownField(
                        label = stringResource(R.string.analysis_filters_kind),
                        selectedValue = kindLabel,
                        enabled = availableKinds.isNotEmpty(),
                        dropdownTag = AnalysisTestTags.KIND_DROPDOWN,
                    ) { dismiss ->
                        availableKinds.forEach { option ->
                            val optionLabel = AnalysisMapper.pickLocalized(
                                option.nameVi,
                                option.nameEn,
                                option.code,
                                locale,
                            )
                            DropdownMenuItem(
                                text = { Text(text = optionLabel) },
                                onClick = {
                                    dismiss()
                                    onSelectKind(option.code)
                                },
                                modifier = Modifier.testTag(AnalysisTestTags.kindOption(option.code)),
                            )
                        }
                    }
                },
                end = {
                    val allScopeLabel = stringResource(R.string.analysis_filters_scopeAll)
                    val selectedSubjectOption = availableSubjects.firstOrNull {
                        it.subjectItemId == filter.subjectItemId
                    }
                    val scopeLabel = selectedSubjectOption?.let {
                        AnalysisMapper.pickLocalized(it.nameVi, it.nameEn, it.code, locale)
                    } ?: allScopeLabel

                    AnalysisDropdownField(
                        label = stringResource(R.string.analysis_filters_scope),
                        selectedValue = scopeLabel,
                        enabled = availableKinds.isNotEmpty(),
                        dropdownTag = AnalysisTestTags.SCOPE_DROPDOWN,
                    ) { dismiss ->
                        DropdownMenuItem(
                            text = { Text(text = allScopeLabel) },
                            onClick = {
                                dismiss()
                                onSelectSubject(null)
                            },
                            modifier = Modifier.testTag(AnalysisTestTags.scopeOption(null)),
                        )
                        availableSubjects.forEach { subject ->
                            val optionLabel = AnalysisMapper.pickLocalized(
                                subject.nameVi,
                                subject.nameEn,
                                subject.code,
                                locale,
                            )
                            DropdownMenuItem(
                                text = { Text(text = optionLabel) },
                                onClick = {
                                    dismiss()
                                    onSelectSubject(subject.subjectItemId)
                                },
                                modifier = Modifier.testTag(AnalysisTestTags.scopeOption(subject.subjectItemId)),
                            )
                        }
                    }
                },
            )

            AnalysisDropdownField(
                label = stringResource(R.string.analysis_filters_range),
                selectedValue = rangeLabel(filter.range),
                enabled = true,
                dropdownTag = AnalysisTestTags.RANGE_DROPDOWN,
            ) { dismiss ->
                AnalysisRange.entries.forEach { range ->
                    DropdownMenuItem(
                        text = { Text(text = rangeLabel(range)) },
                        onClick = {
                            dismiss()
                            onSelectRange(range)
                        },
                        modifier = Modifier.testTag(AnalysisTestTags.rangeOption(range)),
                    )
                }
            }
        }
    }
}

@Composable
private fun AnalysisDropdownField(
    label: String,
    selectedValue: String,
    enabled: Boolean,
    dropdownTag: String,
    menuContent: @Composable (dismiss: () -> Unit) -> Unit,
) {
    val colors = Thi360Theme.colors
    var expanded by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.bgSurface,
                border = BorderStroke(1.dp, if (enabled) colors.borderStrong else colors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = enabled, role = Role.DropdownList) { expanded = true }
                    .testTag(dropdownTag),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = selectedValue,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (enabled) colors.text else colors.textMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = MyExamsIcons.ChevronDown,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier
                            .size(18.dp)
                            .thi360ChevronRotation(expanded = expanded, snappy = true),
                    )
                }
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                menuContent { expanded = false }
            }
        }
    }
}

@Composable
private fun AnalysisLoadingCard() {
    val colors = Thi360Theme.colors
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(AnalysisTestTags.LOADING),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(color = colors.primaryFill)
            Text(
                text = stringResource(R.string.analysis_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted,
            )
        }
    }
}

@Composable
private fun AnalysisEmptyCard(onGoToMyExams: () -> Unit) {
    val colors = Thi360Theme.colors
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(AnalysisTestTags.EMPTY),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.analysis_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.analysis_empty_description),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Thi360Button(
                onClick = onGoToMyExams,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primaryFill,
                    contentColor = colors.onPrimary,
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(AnalysisTestTags.EMPTY_TO_MY_EXAMS),
            ) {
                Text(text = stringResource(R.string.analysis_empty_toMyExams))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnalysisSummaryCard(
    model: AnalysisModel,
    locale: AppLocale,
) {
    val colors = Thi360Theme.colors
    val summary = model.summary
    val completionText = AnalysisMapper.formatPercent(summary.completionRate, locale)
    val accuracyText = AnalysisMapper.formatPercent(summary.accuracyRate, locale)

    val summaryLine = if (model.isExamScope) {
        val kindLabel = model.selectedKind?.code ?: model.selectedKindCode.orEmpty()
        stringResource(
            R.string.analysis_summary_exam,
            summary.attemptCount,
            kindLabel,
            summary.answeredCount,
            summary.countableCount,
            completionText,
        )
    } else {
        val subjectLabel = model.selectedSubject?.let {
            AnalysisMapper.pickLocalized(it.nameVi, it.nameEn, it.code, locale)
        }.orEmpty()
        stringResource(
            R.string.analysis_summary_subject,
            summary.attemptCount,
            subjectLabel,
            summary.answeredCount,
            summary.countableCount,
            completionText,
        )
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = summaryLine,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = colors.text,
                modifier = Modifier.testTag(AnalysisTestTags.SUMMARY_TEXT),
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                val accuracyDisplay = if (summary.answeredCount == 0 && summary.accuracyRate == null) {
                    stringResource(R.string.analysis_summary_accuracy, "—") +
                        " (${stringResource(R.string.analysis_summary_noAnswered)})"
                } else {
                    stringResource(R.string.analysis_summary_accuracy, accuracyText)
                }
                ChipPill(
                    text = accuracyDisplay,
                    containerColor = colors.primaryContainer,
                    contentColor = colors.primaryText,
                )
                model.scopeLabel?.let { label ->
                    AnalysisLabelPill(label = label.code)
                }
            }

            if (model.scopeLabel?.code == AnalysisLabelCode.NOT_ENOUGH) {
                val reason = buildMissingReasonText(model.scopeLabel)
                if (reason != null) {
                    Text(
                        text = reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }

            if (model.isExamScope && model.fullExamScores.isNotEmpty()) {
                HorizontalDivider(color = colors.border)
                Text(
                    text = stringResource(R.string.analysis_summary_fullExamScoresTitle),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSecondary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    model.fullExamScores.forEach { score ->
                        val date = AnalysisMapper.formatShortDate(score.finishedAt)
                        val formatted = ResultFormat.formatScore(score.displayScore, locale)
                        val maxFormatted = score.scaleMax?.let { ResultFormat.formatScore(it, locale) }
                        val scoreStr = if (maxFormatted != null) "$formatted/$maxFormatted" else formatted
                        ChipPill(
                            text = "$date · $scoreStr",
                            containerColor = colors.bgSubtle,
                            contentColor = colors.text,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AnalysisNoticesCard(
    notices: List<AnalysisNoticeModel>,
    locale: AppLocale,
) {
    val statusColors = Thi360Theme.statusColors
    val colors = Thi360Theme.colors

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = statusColors.infoBg,
        border = BorderStroke(1.dp, statusColors.info.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(AnalysisTestTags.NOTICE_CARD),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            notices.forEach { notice ->
                val text = when (notice) {
                    is AnalysisNoticeModel.PartialSubjectsPracticed -> {
                        val names = if (locale == AppLocale.EN) {
                            notice.practicedNamesEn.ifEmpty { notice.practicedNamesVi }
                        } else {
                            notice.practicedNamesVi.ifEmpty { notice.practicedNamesEn }
                        }
                        stringResource(
                            R.string.analysis_notice_partialSubjects,
                            names.joinToString(", "),
                            notice.examKindCode,
                        )
                    }
                    is AnalysisNoticeModel.NotEnoughData ->
                        stringResource(R.string.analysis_notice_notEnoughData)
                    AnalysisNoticeModel.NoHighlightNeedsWork ->
                        stringResource(R.string.analysis_notice_noHighlightNeedsWork)
                    AnalysisNoticeModel.NoScoredAttempts ->
                        stringResource(R.string.analysis_empty_title)
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = colors.text,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnalysisFocusSection(
    model: AnalysisModel,
    locale: AppLocale,
    onSelectSubject: (String?) -> Unit,
    onStartPrepare: (String) -> Unit,
    onOpenStorefront: (String?) -> Unit,
    onOpenReviewQuestion: (attemptId: String, itemId: String) -> Unit,
) {
    val colors = Thi360Theme.colors

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(AnalysisTestTags.FOCUS_SECTION),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.analysis_focus_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = colors.text,
            modifier = Modifier.semantics { heading() },
        )

        if (model.focusItems.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.bgSurface,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.analysis_focus_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(16.dp),
                )
            }
            return
        }

        model.focusItems.forEach { item ->
            AnalysisFocusItemCard(
                item = item,
                isExamScope = model.isExamScope,
                locale = locale,
                onSelectSubject = onSelectSubject,
                onStartPrepare = onStartPrepare,
                onOpenStorefront = onOpenStorefront,
                onOpenReviewQuestion = onOpenReviewQuestion,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnalysisFocusItemCard(
    item: AnalysisFocusItemModel,
    isExamScope: Boolean,
    locale: AppLocale,
    onSelectSubject: (String?) -> Unit,
    onStartPrepare: (String) -> Unit,
    onOpenStorefront: (String?) -> Unit,
    onOpenReviewQuestion: (attemptId: String, itemId: String) -> Unit,
) {
    val colors = Thi360Theme.colors
    var showBasisList by rememberSaveable(item.stableKey) { mutableStateOf(false) }

    val subjectTitle = AnalysisMapper.pickLocalized(
        item.subjectNameVi,
        item.subjectNameEn,
        item.subjectCode.orEmpty(),
        locale,
    )
    val topicTitle = AnalysisMapper.pickLocalized(
        item.topicNameVi,
        item.topicNameEn,
        item.topicCode.orEmpty(),
        locale,
    )

    // AC-47e: in exam scope, a topic under a non-NEEDS_WORK subject shows the subject as a plain group header without NEEDS_WORK badge.
    val showSubjectGroupHeader = isExamScope &&
        item.kind == AnalysisFocusKind.TOPIC &&
        item.subjectLabelCode != AnalysisLabelCode.NEEDS_WORK &&
        subjectTitle.isNotBlank()

    val itemHeading = if (item.kind == AnalysisFocusKind.TOPIC && topicTitle.isNotBlank()) {
        if (showSubjectGroupHeader) topicTitle else "$subjectTitle · $topicTitle"
    } else {
        subjectTitle
    }

    val evidenceText = if (item.partialCount > 0) {
        stringResource(
            R.string.analysis_focus_evidenceWithPartial,
            item.correctCount,
            item.sampleQuestionCount,
            item.partialCount,
            item.sampleAttemptCount,
        )
    } else {
        stringResource(
            R.string.analysis_focus_evidence,
            item.correctCount,
            item.sampleQuestionCount,
            item.sampleAttemptCount,
        )
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(AnalysisTestTags.focusCard(item.stableKey)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (showSubjectGroupHeader) {
                Text(
                    text = subjectTitle,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.textSecondary,
                )
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = itemHeading,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.text,
                )
                AnalysisLabelPill(label = item.label.code)
            }

            Text(
                text = evidenceText,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (item.basisItems.isNotEmpty()) {
                    Thi360OutlinedButton(
                        onClick = { showBasisList = !showBasisList },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(AnalysisTestTags.focusRelatedButton(item.stableKey)),
                    ) {
                        Text(
                            text = stringResource(
                                if (showBasisList) {
                                    R.string.analysis_focus_hideRelated
                                } else {
                                    R.string.analysis_focus_viewRelated
                                },
                            ),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                if (isExamScope && item.subjectItemId != null && subjectTitle.isNotBlank()) {
                    Thi360TextButton(
                        onClick = { onSelectSubject(item.subjectItemId) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(AnalysisTestTags.focusSubjectLink(item.subjectItemId)),
                    ) {
                        Text(
                            text = stringResource(R.string.analysis_focus_viewSubject, subjectTitle),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.primaryText,
                        )
                    }
                }
            }

            if (showBasisList && item.basisItems.isNotEmpty()) {
                BasisItemsList(
                    items = item.basisItems.take(5),
                    locale = locale,
                    onOpenReviewQuestion = onOpenReviewQuestion,
                )
            }

            HorizontalDivider(color = colors.border)

            Text(
                text = stringResource(R.string.analysis_tryout_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
            )

            when (val suggestions = item.suggestions) {
                is AnalysisSuggestionsModel.Exams -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        suggestions.items.forEach { exam ->
                            SuggestionExamRow(
                                exam = exam,
                                onStartPrepare = { onStartPrepare(exam.entitlementId) },
                            )
                        }
                    }
                }

                is AnalysisSuggestionsModel.Storefront -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.analysis_tryout_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                        )
                        Thi360TextButton(
                            onClick = { onOpenStorefront(suggestions.storefrontKind) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag(AnalysisTestTags.suggestionStorefrontLink(item.stableKey)),
                        ) {
                            Text(
                                text = stringResource(R.string.analysis_tryout_storefront),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.primaryText,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BasisItemsList(
    items: List<AnalysisBasisItemModel>,
    locale: AppLocale,
    onOpenReviewQuestion: (attemptId: String, itemId: String) -> Unit,
) {
    val colors = Thi360Theme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { basis ->
            val leafName = (if (locale == AppLocale.EN) basis.leafNamesEn else basis.leafNamesVi)
                .firstOrNull()
                ?: basis.leafNamesVi.firstOrNull()
                ?: outcomeLabel(basis.outcome)
            val dateText = AnalysisMapper.formatShortDate(basis.answeredAt)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.bgPage,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button) {
                        onOpenReviewQuestion(basis.attemptId, basis.itemId)
                    }
                    .testTag(AnalysisTestTags.focusBasisItem(basis.itemId)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = leafName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = colors.text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(
                                R.string.analysis_focus_relatedItemLabel,
                                dateText,
                                outcomeLabel(basis.outcome),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.analysis_focus_openQuestion),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primaryText,
                    )
                }
            }
        }
    }
}

@Composable
private fun SuggestionExamRow(
    exam: AnalysisSuggestionExamModel,
    onStartPrepare: () -> Unit,
) {
    val colors = Thi360Theme.colors
    val metaText = if (exam.expiresAt != null) {
        stringResource(
            R.string.analysis_tryout_remainingWithExpiry,
            exam.remainingAttempts,
            AnalysisMapper.formatFullDate(exam.expiresAt),
        )
    } else {
        stringResource(R.string.analysis_tryout_remaining, exam.remainingAttempts)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.bgPage,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ChipPill(
                    text = suggestionScopeLabel(exam.scope),
                    containerColor = colors.bgSubtle,
                    contentColor = colors.textSecondary,
                )
                Text(
                    text = exam.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                )
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
            Thi360Button(
                onClick = onStartPrepare,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primaryFill,
                    contentColor = colors.onPrimary,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(AnalysisTestTags.suggestionExamButton(exam.entitlementId)),
            ) {
                Text(
                    text = stringResource(R.string.analysis_tryout_start),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnalysisStrengthSection(
    items: List<AnalysisStrengthItemModel>,
    isExamScope: Boolean,
    locale: AppLocale,
) {
    val colors = Thi360Theme.colors

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(AnalysisTestTags.STRENGTH_SECTION),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.analysis_strength_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.text,
                modifier = Modifier.semantics { heading() },
            )

            if (items.isEmpty()) {
                Text(
                    text = stringResource(R.string.analysis_strength_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            } else {
                items.forEachIndexed { idx, item ->
                    if (idx > 0) {
                        HorizontalDivider(color = colors.border)
                    }
                    val subjectTitle = AnalysisMapper.pickLocalized(
                        item.subjectNameVi,
                        item.subjectNameEn,
                        item.subjectCode.orEmpty(),
                        locale,
                    )
                    val topicTitle = AnalysisMapper.pickLocalized(
                        item.topicNameVi,
                        item.topicNameEn,
                        item.topicCode.orEmpty(),
                        locale,
                    )
                    val displayName = when {
                        item.kind == AnalysisFocusKind.TOPIC && isExamScope && subjectTitle.isNotBlank() && topicTitle.isNotBlank() ->
                            "$subjectTitle · $topicTitle"
                        item.kind == AnalysisFocusKind.TOPIC && topicTitle.isNotBlank() -> topicTitle
                        else -> subjectTitle
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.text,
                            )
                            AnalysisLabelPill(label = AnalysisLabelCode.STRENGTH)
                        }
                        Text(
                            text = stringResource(
                                R.string.analysis_focus_evidence,
                                item.correctCount,
                                item.sampleQuestionCount,
                                item.sampleAttemptCount,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnalysisProgressSection(
    model: AnalysisModel,
    selectedTopicId: String?,
    locale: AppLocale,
    onSelectProgressTopic: (String?) -> Unit,
) {
    val colors = Thi360Theme.colors

    val activeMilestonesByAttempt: Map<String, List<AnalysisMilestoneModel>> = remember(
        model.progress,
        model.isExamScope,
        selectedTopicId,
    ) {
        model.progress.associate { point ->
            val list = if (!model.isExamScope && selectedTopicId != null) {
                point.topicMilestones.filter { it.targetId == selectedTopicId }
            } else {
                point.milestones
            }
            point.attemptId to list
        }
    }
    val milestoneAttemptIds = activeMilestonesByAttempt
        .filterValues { it.isNotEmpty() }
        .keys

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(AnalysisTestTags.PROGRESS_SECTION),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.analysis_progress_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.text,
                modifier = Modifier.semantics { heading() },
            )

            if (!model.isExamScope && model.topicStats.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProgressTopicFilterChip(
                        label = stringResource(R.string.analysis_progress_topicFilterAll),
                        isSelected = selectedTopicId == null,
                        tag = AnalysisTestTags.progressTopicChip(null),
                        onClick = { onSelectProgressTopic(null) },
                    )
                    model.topicStats.forEach { topic ->
                        val topicName = AnalysisMapper.pickLocalized(
                            topic.topicNameVi,
                            topic.topicNameEn,
                            topic.topicCode,
                            locale,
                        )
                        ProgressTopicFilterChip(
                            label = topicName,
                            isSelected = selectedTopicId == topic.topicItemId,
                            tag = AnalysisTestTags.progressTopicChip(topic.topicItemId),
                            onClick = { onSelectProgressTopic(topic.topicItemId) },
                        )
                    }
                }
            }

            AnalysisProgressChart(
                points = model.progress,
                milestoneAttemptIds = milestoneAttemptIds,
            )

            HorizontalDivider(color = colors.border)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.analysis_progress_colDate),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        modifier = Modifier.weight(0.24f),
                    )
                    Text(
                        text = stringResource(R.string.analysis_progress_colScope),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        modifier = Modifier.weight(0.46f),
                    )
                    Text(
                        text = stringResource(R.string.analysis_progress_colAccuracy),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(0.30f),
                    )
                }

                model.progress.forEach { point ->
                    HorizontalDivider(color = colors.border)
                    val date = AnalysisMapper.formatShortDate(point.finishedAt)
                    val accText = if (point.noAnsweredItems) {
                        "—"
                    } else {
                        AnalysisMapper.formatPercent(point.accuracyRate, locale)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = date,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.text,
                            modifier = Modifier.weight(0.24f),
                        )
                        Text(
                            text = suggestionScopeLabel(point.attemptScope),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(0.46f),
                        )
                        Text(
                            text = accText,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.text,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(0.30f),
                        )
                    }
                }
            }

            val milestoneLines = model.progress.flatMap { point ->
                val date = AnalysisMapper.formatShortDate(point.finishedAt)
                activeMilestonesByAttempt[point.attemptId].orEmpty().map { m ->
                    val targetName = AnalysisMapper.pickLocalized(
                        m.targetNameVi,
                        m.targetNameEn,
                        m.targetCode,
                        locale,
                    )
                    Triple(date, targetName, m.fromLabel to m.toLabel)
                }
            }
            if (milestoneLines.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    milestoneLines.forEach { (date, targetName, transition) ->
                        Text(
                            text = stringResource(
                                R.string.analysis_progress_milestoneLine,
                                date,
                                targetName,
                                labelDisplayText(transition.first),
                                labelDisplayText(transition.second),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = colors.text,
                        )
                    }
                }
            }

            model.progress.filter { it.noAnsweredItems }.forEach { point ->
                Text(
                    text = stringResource(
                        R.string.analysis_progress_noAnsweredNote,
                        AnalysisMapper.formatShortDate(point.finishedAt),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        }
    }
}

@Composable
private fun ProgressTopicFilterChip(
    label: String,
    isSelected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val colors = Thi360Theme.colors
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (isSelected) colors.primaryFill else colors.bgSubtle,
        border = BorderStroke(1.dp, if (isSelected) colors.primaryFill else colors.border),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .semantics { selected = isSelected }
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = if (isSelected) colors.onPrimary else colors.text,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnalysisStatsSection(
    model: AnalysisModel,
    locale: AppLocale,
    onSelectSubject: (String?) -> Unit,
    onOpenReviewQuestion: (attemptId: String, itemId: String) -> Unit,
) {
    val colors = Thi360Theme.colors

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(AnalysisTestTags.STATS_SECTION),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.analysis_stats_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.text,
                modifier = Modifier.semantics { heading() },
            )

            if (model.isExamScope) {
                model.subjectStats.forEachIndexed { idx, row ->
                    if (idx > 0) {
                        HorizontalDivider(color = colors.border)
                    }
                    SubjectStatRowCard(
                        row = row,
                        locale = locale,
                        onSelectSubject = if (row.practiceStatus != AnalysisPracticeStatus.UNPRACTICED) {
                            { onSelectSubject(row.subjectItemId) }
                        } else {
                            null
                        },
                    )
                }
                if (model.fullAttemptCount > 0 && model.subjectStats.size > 1) {
                    Text(
                        text = stringResource(R.string.analysis_stats_fullExamFootnote, model.fullAttemptCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )
                }
            } else {
                model.topicStats.forEachIndexed { idx, row ->
                    if (idx > 0) {
                        HorizontalDivider(color = colors.border)
                    }
                    TopicStatRowCard(
                        row = row,
                        locale = locale,
                        onOpenReviewQuestion = onOpenReviewQuestion,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubjectStatRowCard(
    row: AnalysisSubjectRowModel,
    locale: AppLocale,
    onSelectSubject: (() -> Unit)?,
) {
    val colors = Thi360Theme.colors
    val subjectName = AnalysisMapper.pickLocalized(row.subjectNameVi, row.subjectNameEn, row.subjectCode, locale)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .let { mod ->
                if (onSelectSubject != null) {
                    mod
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onSelectSubject)
                } else {
                    mod
                }
            }
            .padding(vertical = 6.dp)
            .testTag(AnalysisTestTags.subjectStatRow(row.subjectItemId)),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = subjectName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (onSelectSubject != null) colors.primaryText else colors.text,
            )
            when (row.practiceStatus) {
                AnalysisPracticeStatus.UNPRACTICED -> {
                    ChipPill(
                        text = stringResource(R.string.analysis_practiceStatus_UNPRACTICED),
                        containerColor = colors.bgSubtle,
                        contentColor = colors.textMuted,
                    )
                }
                AnalysisPracticeStatus.NOT_ENOUGH_SAMPLE -> {
                    ChipPill(
                        text = stringResource(R.string.analysis_practiceStatus_NOT_ENOUGH_SAMPLE),
                        containerColor = colors.bgSubtle,
                        contentColor = colors.textSecondary,
                    )
                }
                AnalysisPracticeStatus.PRACTICED -> {
                    AnalysisLabelPill(label = row.label.code)
                }
            }
        }

        if (row.practiceStatus != AnalysisPracticeStatus.UNPRACTICED) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                StatInlinePair(stringResource(R.string.analysis_stats_colAttempts), "${row.attemptCount}")
                StatInlinePair(stringResource(R.string.analysis_stats_colAnswered), "${row.answeredCount}")
                StatInlinePair(stringResource(R.string.analysis_stats_colBlank), "${row.blankCount}")
                StatInlinePair(stringResource(R.string.analysis_stats_colPartial), "${row.partialCount}")
                StatInlinePair(
                    stringResource(R.string.analysis_stats_colAccuracy),
                    AnalysisMapper.formatPercent(row.accuracyRate, locale),
                )
            }
        }

        if (row.label.code == AnalysisLabelCode.NOT_ENOUGH) {
            val missingText = buildMissingReasonText(row.label)
            if (missingText != null) {
                Text(
                    text = missingText,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopicStatRowCard(
    row: AnalysisTopicRowModel,
    locale: AppLocale,
    onOpenReviewQuestion: (attemptId: String, itemId: String) -> Unit,
) {
    val colors = Thi360Theme.colors
    val topicName = AnalysisMapper.pickLocalized(row.topicNameVi, row.topicNameEn, row.topicCode, locale)
    val chapterName = AnalysisMapper.pickLocalized(row.chapterNameVi, row.chapterNameEn, "", locale)
    var showBasis by rememberSaveable(row.topicItemId) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .testTag(AnalysisTestTags.topicStatRow(row.topicItemId)),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = topicName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
            )
            AnalysisLabelPill(label = row.label.code)
        }

        if (chapterName.isNotBlank()) {
            Text(
                text = chapterName,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            StatInlinePair(stringResource(R.string.analysis_stats_colSample), "${row.sampleQuestionCount}")
            StatInlinePair(
                stringResource(R.string.analysis_stats_colCorrect),
                "${row.correctCount}/${row.sampleQuestionCount}",
            )
            StatInlinePair(stringResource(R.string.analysis_stats_colPartial), "${row.partialCount}")
            StatInlinePair(stringResource(R.string.analysis_stats_colBlank), "${row.blankCount}")
            StatInlinePair(
                stringResource(R.string.analysis_stats_colAccuracy),
                AnalysisMapper.formatPercent(row.accuracyRate, locale),
            )
        }

        if (row.label.code == AnalysisLabelCode.NOT_ENOUGH) {
            val missingText = buildMissingReasonText(row.label)
            if (missingText != null) {
                Text(
                    text = missingText,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        }

        if (row.basisItems.isNotEmpty()) {
            Thi360TextButton(
                onClick = { showBasis = !showBasis },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(
                        if (showBasis) R.string.analysis_focus_hideRelated else R.string.analysis_focus_viewRelated,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primaryText,
                )
            }
            if (showBasis) {
                BasisItemsList(
                    items = row.basisItems.take(5),
                    locale = locale,
                    onOpenReviewQuestion = onOpenReviewQuestion,
                )
            }
        }
    }
}

@Composable
private fun StatInlinePair(label: String, value: String) {
    val colors = Thi360Theme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "$label:",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.text,
        )
    }
}

@Composable
private fun AnalysisLabelPill(label: AnalysisLabelCode) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val (bg, fg) = when (label) {
        AnalysisLabelCode.STRENGTH -> statusColors.successBg to statusColors.success
        AnalysisLabelCode.NEEDS_WORK -> statusColors.warningBg to statusColors.warning
        AnalysisLabelCode.NEUTRAL -> colors.bgSubtle to colors.textSecondary
        AnalysisLabelCode.NOT_ENOUGH -> colors.bgSubtle to colors.textMuted
        AnalysisLabelCode.NO_DATA -> colors.bgSubtle to colors.textMuted
    }
    ChipPill(
        text = labelDisplayText(label),
        containerColor = bg,
        contentColor = fg,
    )
}

@Composable
private fun buildMissingReasonText(label: AnalysisLabelModel): String? {
    if (label.coverageUnknown) {
        return stringResource(R.string.analysis_missing_coverageUnknown)
    }
    if (label.missingQuestions > 0 && label.missingAttempts > 0) {
        return stringResource(
            R.string.analysis_missing_questionsAndAttempts,
            label.sampleQuestions,
            label.requiredQuestions,
            label.sampleAttempts,
            label.missingQuestions,
            label.missingAttempts,
        )
    }
    if (label.missingQuestions > 0) {
        return stringResource(
            R.string.analysis_missing_questionsOnly,
            label.sampleQuestions,
            label.requiredQuestions,
            label.sampleAttempts,
            label.missingQuestions,
        )
    }
    if (label.missingAttempts > 0) {
        return stringResource(
            R.string.analysis_missing_attemptsOnly,
            label.sampleQuestions,
            label.requiredQuestions,
            label.sampleAttempts,
            label.missingAttempts,
        )
    }
    if (label.missingStrands.isNotEmpty()) {
        val strandNames = label.missingStrands.mapNotNull { it.name.takeIf(String::isNotBlank) }.joinToString(", ")
        if (strandNames.isNotEmpty()) {
            return stringResource(R.string.analysis_missing_strands, strandNames)
        }
    }
    return null
}

@Composable
private fun rangeLabel(range: AnalysisRange): String = when (range) {
    AnalysisRange.D30 -> stringResource(R.string.analysis_filters_range_D30)
    AnalysisRange.D90 -> stringResource(R.string.analysis_filters_range_D90)
    AnalysisRange.ALL -> stringResource(R.string.analysis_filters_range_ALL)
}

@Composable
private fun labelDisplayText(code: AnalysisLabelCode): String = when (code) {
    AnalysisLabelCode.NO_DATA -> stringResource(R.string.analysis_label_NO_DATA)
    AnalysisLabelCode.NOT_ENOUGH -> stringResource(R.string.analysis_label_NOT_ENOUGH)
    AnalysisLabelCode.STRENGTH -> stringResource(R.string.analysis_label_STRENGTH)
    AnalysisLabelCode.NEEDS_WORK -> stringResource(R.string.analysis_label_NEEDS_WORK)
    AnalysisLabelCode.NEUTRAL -> stringResource(R.string.analysis_label_NEUTRAL)
}

@Composable
private fun suggestionScopeLabel(scope: AnalysisSuggestionScope): String = when (scope) {
    AnalysisSuggestionScope.SUBJECT -> stringResource(R.string.analysis_tryout_scope_SUBJECT)
    AnalysisSuggestionScope.PART -> stringResource(R.string.analysis_tryout_scope_PART)
    AnalysisSuggestionScope.FULL -> stringResource(R.string.analysis_tryout_scope_FULL)
}

@Composable
private fun outcomeLabel(outcome: AnalysisBasisOutcome): String = when (outcome) {
    AnalysisBasisOutcome.WRONG -> stringResource(R.string.analysis_outcome_WRONG)
    AnalysisBasisOutcome.PARTIAL -> stringResource(R.string.analysis_outcome_PARTIAL)
    AnalysisBasisOutcome.BLANK -> stringResource(R.string.analysis_outcome_BLANK)
    AnalysisBasisOutcome.CORRECT -> stringResource(R.string.analysis_outcome_CORRECT)
}
