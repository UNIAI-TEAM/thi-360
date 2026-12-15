package vn.unicom.thi360.feature.ai

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import vn.unicom.thi360.R
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.Thi360FilledTonalButton
import vn.unicom.thi360.core.ui.Thi360OutlinedButton
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine

object AiTestTags {
    const val BLOCK_ROOT = "ai_block_root"
    const val BLOCK_TITLE = "ai_block_title"
    const val STATUS_CHIP = "ai_block_status_chip"
    const val GENERATING = "ai_block_generating"
    const val FAILED = "ai_block_failed"
    const val PAUSED = "ai_block_paused"
    const val NO_BENEFIT = "ai_block_no_benefit"
    const val NOT_ENOUGH_DATA = "ai_block_not_enough_data"
    const val GRADING = "ai_block_grading"
    const val ANALYZING = "ai_block_analyzing"
    const val CREATABLE = "ai_block_creatable"
    const val CREATE_BUTTON = "ai_block_create_button"
    const val RETRY_BUTTON = "ai_block_retry_button"
    const val UNDER_REVIEW = "ai_block_under_review"
    const val TIMESTAMP = "ai_block_timestamp"
    const val REPORT_LINK = "ai_block_report_link"
    const val AI_TEXT = "ai_text"
    const val EXPLANATION_CONTENT = "ai_explanation_content"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> AiBlock(
    state: AiBlockState<T>,
    title: String,
    renderContent: @Composable (AiOutput<T>) -> Unit,
    modifier: Modifier = Modifier,
    open: Boolean = true,
    showNoBenefit: Boolean = false,
    onCreate: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onOpen: ((outputId: String) -> Unit)? = null,
    onReport: ((outputId: String) -> Unit)? = null,
    showReportLink: Boolean = true,
    serviceErrorDetail: String? = null,
    titleBadge: (@Composable () -> Unit)? = null,
    headerAction: (@Composable () -> Unit)? = null,
) {
    val displayedOutput = state.displayedOutput()
    val displayedOutputId = displayedOutput?.id
    val reportedIds = remember { LinkedHashSet<String>() }
    val currentOnOpen by rememberUpdatedState(onOpen)
    val hasOnOpen = onOpen != null

    LaunchedEffect(open, displayedOutputId, hasOnOpen) {
        val callback = currentOnOpen
        if (open && displayedOutputId != null && callback != null && reportedIds.add(displayedOutputId)) {
            callback(displayedOutputId)
        }
    }

    val shouldHide = !open ||
        state is AiBlockState.Hidden ||
        state is AiBlockState.MediaUnsupported ||
        (state is AiBlockState.NoBenefit && !(showNoBenefit || state.showNotice))
    if (shouldHide) return

    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val isUpdatingPrevious = (state is AiBlockState.Generating && state.previous != null) ||
        (state is AiBlockState.Outdated && state.refresh == AiRefreshAction.CREATE)
    val isFailedWithPrevious = state is AiBlockState.Failed && state.previous != null

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, colors.borderStrong),
        modifier = modifier
            .fillMaxWidth()
            .testTag(AiTestTags.BLOCK_ROOT),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = AiIcons.Sparkles,
                            contentDescription = null,
                            tint = colors.primaryText,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primaryText,
                            modifier = Modifier
                                .semantics { heading() }
                                .testTag(AiTestTags.BLOCK_TITLE),
                        )
                    }

                    if (titleBadge != null) {
                        titleBadge()
                    }
                    if (isUpdatingPrevious) {
                        AiStatusBadge(
                            label = stringResource(R.string.ai_status_updating),
                            containerColor = statusColors.infoBg,
                            contentColor = statusColors.info,
                            showSpinner = true,
                        )
                    }
                    if (isFailedWithPrevious) {
                        AiStatusBadge(
                            label = stringResource(R.string.ai_status_updateFailed),
                            containerColor = colors.dangerBg,
                            contentColor = colors.dangerText,
                            icon = AiIcons.AlertCircle,
                        )
                    }
                }

                if (headerAction != null) {
                    headerAction()
                }
            }

            when (state) {
                AiBlockState.Creatable -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.testTag(AiTestTags.CREATABLE),
                    ) {
                        Text(
                            text = stringResource(R.string.ai_empty_creatable),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                        if (onCreate != null) {
                            Thi360FilledTonalButton(
                                onClick = onCreate,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = colors.primaryContainerStrong,
                                    contentColor = colors.primaryText,
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag(AiTestTags.CREATE_BUTTON),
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
                                        text = stringResource(R.string.ai_actions_create),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }

                is AiBlockState.Generating -> {
                    if (state.previous == null) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag(AiTestTags.GENERATING),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(
                                    color = colors.primaryText,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = stringResource(R.string.ai_status_generating),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.text,
                                )
                            }
                            AiSkeletonLine(widthFraction = 1f)
                            AiSkeletonLine(widthFraction = 0.84f)
                            AiSkeletonLine(widthFraction = 0.66f)
                        }
                    }
                }

                is AiBlockState.Failed -> {
                    if (state.previous == null) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag(AiTestTags.FAILED),
                        ) {
                            val shape = RoundedCornerShape(10.dp)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .background(colors.dangerBg)
                                    .border(1.dp, colors.dangerText.copy(alpha = 0.35f), shape)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = AiIcons.AlertCircle,
                                        contentDescription = null,
                                        tint = colors.dangerText,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.ai_status_serviceError),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.dangerText,
                                    )
                                }
                                Text(
                                    text = serviceErrorDetail ?: stringResource(R.string.ai_status_serviceErrorDetail),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.dangerText,
                                )
                            }
                            if (onRetry != null) {
                                AiRetryButton(onClick = onRetry)
                            }
                        }
                    }
                }

                AiBlockState.Paused -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag(AiTestTags.PAUSED),
                    ) {
                        Text(
                            text = stringResource(R.string.ai_status_paused),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.text,
                        )
                        Text(
                            text = stringResource(R.string.ai_empty_paused),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                        )
                    }
                }

                is AiBlockState.NoBenefit -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag(AiTestTags.NO_BENEFIT),
                    ) {
                        Text(
                            text = stringResource(R.string.ai_status_noBenefit),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.text,
                        )
                        Text(
                            text = stringResource(R.string.ai_status_noBenefitDetail),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                        )
                    }
                }

                is AiBlockState.NotEnoughData -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag(AiTestTags.NOT_ENOUGH_DATA),
                    ) {
                        Text(
                            text = stringResource(R.string.ai_status_notEnoughData),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.text,
                        )
                        state.reasons.forEach { reason ->
                            Text(
                                text = "• $reason",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }

                AiBlockState.Grading -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag(AiTestTags.GRADING),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = AiIcons.Clock,
                                contentDescription = null,
                                tint = statusColors.info,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.ai_status_grading),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.text,
                            )
                        }
                        Text(
                            text = stringResource(R.string.ai_status_gradingDetail),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                        )
                    }
                }

                is AiBlockState.Analyzing -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag(AiTestTags.ANALYZING),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                color = statusColors.info,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.ai_status_analyzing),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.text,
                            )
                        }
                        val detail = state.detail?.takeIf { it.isNotBlank() }
                        if (detail != null) {
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }

                AiBlockState.Unknown -> {
                    Text(
                        text = stringResource(R.string.unknown_update_app_to_view),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }

                is AiBlockState.Ready,
                is AiBlockState.Outdated,
                AiBlockState.Hidden,
                AiBlockState.MediaUnsupported,
                -> Unit
            }

            if (displayedOutput != null) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    renderContent(displayedOutput)

                    if (displayedOutput.underReview) {
                        val shape = RoundedCornerShape(10.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(statusColors.warningBg)
                                .border(1.dp, statusColors.warning.copy(alpha = 0.4f), shape)
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .testTag(AiTestTags.UNDER_REVIEW),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = AiIcons.Info,
                                contentDescription = null,
                                tint = statusColors.warning,
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.ai_underReview),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = statusColors.warning,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    if (isFailedWithPrevious && onRetry != null) {
                        AiRetryButton(onClick = onRetry)
                    }

                    HorizontalDivider(color = colors.border)

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.ai_generatedAt,
                                formatAiTimestamp(displayedOutput.createdAt),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                            modifier = Modifier.testTag(AiTestTags.TIMESTAMP),
                        )
                        if (showReportLink) {
                            AiFeedbackLink(
                                outputId = displayedOutput.id,
                                onReport = onReport,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ExplanationContent(
    content: ExplanationContentData?,
    modifier: Modifier = Modifier,
    formulaEngine: FormulaEngine? = null,
) {
    if (content == null) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(AiTestTags.EXPLANATION_CONTENT),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (content.outcome) {
            ExplanationOutcome.WRONG -> {
                content.whyCorrect?.let {
                    ExplanationTextSection(
                        heading = stringResource(R.string.ai_explanation_section_whyCorrect),
                        text = it,
                        formulaEngine = formulaEngine,
                    )
                }
                content.whyChosenWrong?.let {
                    ExplanationTextSection(
                        heading = stringResource(R.string.ai_explanation_section_whyChosenWrong),
                        text = it,
                        formulaEngine = formulaEngine,
                    )
                }
                ExplanationPartsBreakdown(parts = content.parts, formulaEngine = formulaEngine)
            }

            ExplanationOutcome.PARTIAL -> {
                ExplanationPartsBreakdown(parts = content.parts, formulaEngine = formulaEngine)
                content.whyCorrect?.let {
                    ExplanationTextSection(
                        heading = stringResource(R.string.ai_explanation_section_whyCorrect),
                        text = it,
                        formulaEngine = formulaEngine,
                    )
                }
                content.whyChosenWrong?.let {
                    ExplanationTextSection(
                        heading = stringResource(R.string.ai_explanation_section_whyChosenWrong),
                        text = it,
                        formulaEngine = formulaEngine,
                    )
                }
                content.basis?.let {
                    ExplanationTextSection(
                        heading = stringResource(R.string.ai_explanation_section_basis),
                        text = it,
                        formulaEngine = formulaEngine,
                    )
                }
                content.howToStart?.let {
                    ExplanationTextSection(
                        heading = stringResource(R.string.ai_explanation_section_howToStart),
                        text = it,
                        formulaEngine = formulaEngine,
                    )
                }
                content.howToSolve?.let {
                    ExplanationTextSection(
                        heading = stringResource(R.string.ai_explanation_section_howToSolve),
                        text = it,
                        formulaEngine = formulaEngine,
                    )
                }
            }

            ExplanationOutcome.CORRECT -> {
                content.basis?.let {
                    ExplanationTextSection(
                        heading = stringResource(R.string.ai_explanation_section_basis),
                        text = it,
                        formulaEngine = formulaEngine,
                    )
                }
                ExplanationPartsBreakdown(parts = content.parts, formulaEngine = formulaEngine)
            }

            ExplanationOutcome.BLANK -> {
                content.howToStart?.let {
                    ExplanationTextSection(
                        heading = stringResource(R.string.ai_explanation_section_howToStart),
                        text = it,
                        formulaEngine = formulaEngine,
                    )
                }
                content.howToSolve?.let {
                    ExplanationTextSection(
                        heading = stringResource(R.string.ai_explanation_section_howToSolve),
                        text = it,
                        formulaEngine = formulaEngine,
                    )
                }
                ExplanationPartsBreakdown(parts = content.parts, formulaEngine = formulaEngine)
            }
        }
    }
}

@Composable
private fun ExplanationTextSection(
    heading: String,
    text: String,
    formulaEngine: FormulaEngine?,
) {
    val colors = Thi360Theme.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = heading,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = colors.text,
        )
        AiText(
            text = text,
            formulaEngine = formulaEngine,
        )
    }
}

private val PART_STATUS_ORDER: List<ExplanationPartStatus> = listOf(
    ExplanationPartStatus.CORRECT,
    ExplanationPartStatus.WRONG,
    ExplanationPartStatus.MISSING,
)

@Composable
private fun ExplanationPartsBreakdown(
    parts: List<ExplanationPartItem>,
    formulaEngine: FormulaEngine?,
) {
    if (parts.isEmpty()) return
    val colors = Thi360Theme.colors

    for (status in PART_STATUS_ORDER) {
        val group = parts.filter { it.status == status }
        if (group.isEmpty()) continue
        val heading = when (status) {
            ExplanationPartStatus.CORRECT -> stringResource(R.string.ai_explanation_section_partsCorrect)
            ExplanationPartStatus.WRONG -> stringResource(R.string.ai_explanation_section_partsWrong)
            ExplanationPartStatus.MISSING -> stringResource(R.string.ai_explanation_section_partsMissing)
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = heading,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
            )
            group.forEach { part ->
                val formattedLabel = if (part.label.endsWith(".") || part.label.endsWith(":")) {
                    part.label
                } else {
                    "${part.label}."
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = formattedLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                    )
                    AiText(
                        text = part.note,
                        formulaEngine = formulaEngine,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun AiStatusBadge(
    label: String,
    containerColor: Color,
    contentColor: Color,
    showSpinner: Boolean = false,
    icon: ImageVector? = null,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(containerColor)
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .testTag(AiTestTags.STATUS_CHIP),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showSpinner) {
            CircularProgressIndicator(
                color = contentColor,
                strokeWidth = 1.8.dp,
                modifier = Modifier.size(12.dp),
            )
        } else if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = contentColor,
        )
    }
}

@Composable
private fun AiRetryButton(onClick: () -> Unit) {
    val colors = Thi360Theme.colors
    Thi360OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colors.borderStrong),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(AiTestTags.RETRY_BUTTON),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = AiIcons.Refresh,
                contentDescription = null,
                tint = colors.text,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(R.string.ai_actions_retry),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun AiSkeletonLine(widthFraction: Float) {
    val colors = Thi360Theme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth(widthFraction)
            .height(14.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(colors.bgSubtle),
    )
}

internal object AiIcons {
    val Sparkles: ImageVector by lazy {
        ImageVector.Builder(
            name = "AiSparkles",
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
                moveTo(12f, 3f)
                lineTo(13.8f, 8.6f)
                lineTo(19.5f, 10.5f)
                lineTo(13.8f, 12.4f)
                lineTo(12f, 18f)
                lineTo(10.2f, 12.4f)
                lineTo(4.5f, 10.5f)
                lineTo(10.2f, 8.6f)
                close()
                moveTo(19f, 3f)
                verticalLineTo(7f)
                moveTo(17f, 5f)
                horizontalLineTo(21f)
            }
        }.build()
    }

    val Flag: ImageVector by lazy {
        ImageVector.Builder(
            name = "AiFlag",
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
                moveTo(4f, 15f)
                reflectiveCurveTo(5f, 14f, 8f, 14f)
                reflectiveCurveTo(13f, 16f, 16f, 16f)
                reflectiveCurveTo(20f, 15f, 20f, 15f)
                verticalLineTo(3f)
                reflectiveCurveTo(19f, 4f, 16f, 4f)
                reflectiveCurveTo(11f, 2f, 8f, 2f)
                reflectiveCurveTo(4f, 3f, 4f, 3f)
                close()
                moveTo(4f, 22f)
                verticalLineTo(15f)
            }
        }.build()
    }

    val Refresh: ImageVector by lazy {
        ImageVector.Builder(
            name = "AiRefresh",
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
                moveTo(3f, 12f)
                arcToRelative(9f, 9f, 0f, false, true, 15.74f, -6.26f)
                lineTo(21f, 8f)
                moveTo(21f, 3f)
                verticalLineTo(8f)
                horizontalLineTo(16f)
                moveTo(21f, 12f)
                arcToRelative(9f, 9f, 0f, false, true, -15.74f, 6.26f)
                lineTo(3f, 16f)
                moveTo(8f, 16f)
                horizontalLineTo(3f)
                verticalLineTo(21f)
            }
        }.build()
    }

    val ChevronUp: ImageVector by lazy {
        ImageVector.Builder(
            name = "AiChevronUp",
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

    val AlertCircle: ImageVector by lazy {
        ImageVector.Builder(
            name = "AiAlertCircle",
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
                moveTo(12f, 2f)
                arcToRelative(10f, 10f, 0f, true, false, 0f, 20f)
                arcToRelative(10f, 10f, 0f, true, false, 0f, -20f)
                close()
                moveTo(12f, 8f)
                verticalLineTo(12f)
                moveTo(12f, 16f)
                horizontalLineTo(12.01f)
            }
        }.build()
    }

    val Info: ImageVector by lazy {
        ImageVector.Builder(
            name = "AiInfo",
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
                moveTo(12f, 2f)
                arcToRelative(10f, 10f, 0f, true, false, 0f, 20f)
                arcToRelative(10f, 10f, 0f, true, false, 0f, -20f)
                close()
                moveTo(12f, 16f)
                verticalLineTo(12f)
                moveTo(12f, 8f)
                horizontalLineTo(12.01f)
            }
        }.build()
    }

    val Clock: ImageVector by lazy {
        ImageVector.Builder(
            name = "AiClock",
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
                moveTo(12f, 2f)
                arcToRelative(10f, 10f, 0f, true, false, 0f, 20f)
                arcToRelative(10f, 10f, 0f, true, false, 0f, -20f)
                close()
                moveTo(12f, 6f)
                verticalLineTo(12f)
                lineTo(16f, 14f)
            }
        }.build()
    }
}
