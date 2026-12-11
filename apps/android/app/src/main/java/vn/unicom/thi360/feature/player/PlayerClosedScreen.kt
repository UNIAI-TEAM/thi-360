package vn.unicom.thi360.feature.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import vn.unicom.thi360.R
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.ChoiceSubjectView
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.LocalAppLocale
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.attemptengine.AttemptClosedReason
import vn.unicom.thi360.feature.result.DurationParts
import vn.unicom.thi360.feature.result.ResolvedScore
import vn.unicom.thi360.feature.result.ResultFormat

private val CLOSED_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm · dd/MM/yyyy", Locale.US)

private const val PLACEHOLDER_DASH = "—"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerClosedScreen(
    reason: AttemptClosedReason?,
    summary: ClosedSummaryUi?,
    examTitle: String,
    subjectsByCode: Map<String, ChoiceSubjectView>,
    onViewResult: () -> Unit,
    onBackToMyExams: () -> Unit,
    onReloadGrading: () -> Unit = {},
) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val fontScale = LocalDensity.current.fontScale

    val headingRes = when (reason) {
        AttemptClosedReason.TimeUp -> R.string.attempt_closed_headingTimeUp
        AttemptClosedReason.ChoiceTimeout -> R.string.attempt_closed_headingChoiceTimeout
        AttemptClosedReason.NotOpen -> R.string.attempt_closed_headingClosed
        else -> R.string.attempt_closed_heading
    }
    val attemptState = summary?.attemptState
    val isGrading = attemptState == AttemptStateResponse.State.GRADING
    val isGradingTimedOut = isGrading && summary.isGradingTimedOut
    val subtitleRes = when {
        isGrading && isGradingTimedOut -> R.string.result_grading_timeoutDescription
        isGrading -> R.string.result_grading_description
        attemptState == AttemptStateResponse.State.SCORED -> R.string.attempt_closed_descriptionGraded
        reason == AttemptClosedReason.TimeUp ||
            reason == AttemptClosedReason.ChoiceTimeout ||
            reason == AttemptClosedReason.NotOpen -> R.string.attempt_closed_description
        else -> R.string.attempt_closed_subtitleSubmitted
    }

    val resolvedTitle = summary?.examTitle?.takeIf(String::isNotBlank) ?: examTitle
    val metaLine = buildClosedMetaLine(summary, subjectsByCode)
    val statusBadge = resolveClosedStatusBadge(summary?.attemptState)
    val submittedAtText = formatClosedSubmittedAt(summary?.submittedAt) ?: PLACEHOLDER_DASH
    val durationText = formatClosedDuration(summary?.duration) ?: PLACEHOLDER_DASH
    val answeredText = if (summary != null && summary.totalCount > 0) {
        pluralStringResource(
            R.plurals.attempt_closed_answeredValue,
            summary.totalCount,
            summary.answeredCount,
            summary.totalCount,
        )
    } else {
        PLACEHOLDER_DASH
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bgPage)
            .windowInsetsPadding(WindowInsets.statusBars)
            .testTag(PlayerTestTags.CLOSED_SCREEN),
    ) {
        val isWideCard = maxWidth >= 560.dp && fontScale < 1.5f
        val horizontalPadding = when {
            maxWidth >= 840.dp -> 28.dp
            maxWidth >= 600.dp -> 24.dp
            else -> 16.dp
        }
        val cardHorizontalPadding = if (isWideCard) 28.dp else 20.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = horizontalPadding, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(
                    onClick = onBackToMyExams,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag(PlayerTestTags.CLOSED_BACK_LINK),
                ) {
                    Icon(
                        imageVector = PlayerIcons.ArrowBack,
                        contentDescription = null,
                        tint = colors.primaryText,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.attempt_closed_backLink),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.primaryText,
                    )
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colors.bgSurface,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(statusColors.successBg)
                                .padding(
                                    horizontal = cardHorizontalPadding,
                                    vertical = if (isWideCard) 28.dp else 22.dp,
                                ),
                        ) {
                            if (isWideCard) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                                ) {
                                    ClosedHeroCopyAndActions(
                                        headingText = stringResource(headingRes),
                                        subtitleText = stringResource(subtitleRes),
                                        resolvedScore = summary?.resolvedScore,
                                        isVact = summary?.isVact == true,
                                        isGradingTimedOut = isGradingTimedOut,
                                        isReloadingGrading = summary?.isReloadingGrading == true,
                                        onViewResult = onViewResult,
                                        onBackToMyExams = onBackToMyExams,
                                        onReloadGrading = onReloadGrading,
                                        modifier = Modifier.weight(1f),
                                    )
                                    AnswerSheetIllustration(
                                        modifier = Modifier.size(width = 180.dp, height = 136.dp),
                                    )
                                }
                            } else {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    if (fontScale < 1.5f) {
                                        Box(
                                            modifier = Modifier.fillMaxWidth(),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            AnswerSheetIllustration(
                                                modifier = Modifier.size(width = 148.dp, height = 104.dp),
                                            )
                                        }
                                    }
                                    ClosedHeroCopyAndActions(
                                        headingText = stringResource(headingRes),
                                        subtitleText = stringResource(subtitleRes),
                                        resolvedScore = summary?.resolvedScore,
                                        isVact = summary?.isVact == true,
                                        isGradingTimedOut = isGradingTimedOut,
                                        isReloadingGrading = summary?.isReloadingGrading == true,
                                        onViewResult = onViewResult,
                                        onBackToMyExams = onBackToMyExams,
                                        onReloadGrading = onReloadGrading,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = cardHorizontalPadding, vertical = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            if (resolvedTitle.isNotBlank() || metaLine.isNotBlank() || statusBadge != null) {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    itemVerticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .padding(end = 8.dp),
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = colors.bgSurface,
                                            border = BorderStroke(1.5.dp, statusColors.success),
                                            modifier = Modifier.size(40.dp),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = PlayerIcons.ExamList,
                                                    contentDescription = null,
                                                    tint = statusColors.success,
                                                    modifier = Modifier.size(22.dp),
                                                )
                                            }
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            if (resolvedTitle.isNotBlank()) {
                                                Text(
                                                    text = resolvedTitle,
                                                    style = MaterialTheme.typography.titleMedium.copy(
                                                        fontWeight = FontWeight.Bold,
                                                    ),
                                                    color = colors.text,
                                                    modifier = Modifier.testTag(PlayerTestTags.CLOSED_EXAM_TITLE),
                                                )
                                            }
                                            if (metaLine.isNotBlank()) {
                                                Text(
                                                    text = metaLine,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = colors.textSecondary,
                                                    modifier = Modifier.testTag(PlayerTestTags.CLOSED_EXAM_META),
                                                )
                                            }
                                        }
                                    }

                                    if (statusBadge != null) {
                                        ClosedStatusPill(badge = statusBadge)
                                    }
                                }

                                HorizontalDivider(color = colors.border)
                            }

                            if (isWideCard) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    ClosedStatTile(
                                        icon = PlayerIcons.Calendar,
                                        label = stringResource(R.string.attempt_closed_submittedAtLabel),
                                        value = submittedAtText,
                                        testTag = PlayerTestTags.CLOSED_STAT_SUBMITTED_AT,
                                        modifier = Modifier.weight(1f),
                                    )
                                    ClosedStatTile(
                                        icon = PlayerIcons.Clock,
                                        label = stringResource(R.string.attempt_closed_durationLabel),
                                        value = durationText,
                                        testTag = PlayerTestTags.CLOSED_STAT_DURATION,
                                        modifier = Modifier.weight(1f),
                                    )
                                    ClosedStatTile(
                                        icon = PlayerIcons.CheckSquare,
                                        label = stringResource(R.string.attempt_closed_answeredLabel),
                                        value = answeredText,
                                        testTag = PlayerTestTags.CLOSED_STAT_ANSWERED,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            } else {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    ClosedStatTile(
                                        icon = PlayerIcons.Calendar,
                                        label = stringResource(R.string.attempt_closed_submittedAtLabel),
                                        value = submittedAtText,
                                        testTag = PlayerTestTags.CLOSED_STAT_SUBMITTED_AT,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    ClosedStatTile(
                                        icon = PlayerIcons.Clock,
                                        label = stringResource(R.string.attempt_closed_durationLabel),
                                        value = durationText,
                                        testTag = PlayerTestTags.CLOSED_STAT_DURATION,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    ClosedStatTile(
                                        icon = PlayerIcons.CheckSquare,
                                        label = stringResource(R.string.attempt_closed_answeredLabel),
                                        value = answeredText,
                                        testTag = PlayerTestTags.CLOSED_STAT_ANSWERED,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClosedHeroCopyAndActions(
    headingText: String,
    subtitleText: String,
    resolvedScore: ResolvedScore?,
    isVact: Boolean,
    isGradingTimedOut: Boolean,
    isReloadingGrading: Boolean,
    onViewResult: () -> Unit,
    onBackToMyExams: () -> Unit,
    onReloadGrading: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val locale = LocalAppLocale.current

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(statusColors.success.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = PlayerIcons.Check,
                    contentDescription = null,
                    tint = statusColors.success,
                    modifier = Modifier.size(22.dp),
                )
            }
            Text(
                text = headingText,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = colors.text,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .semantics {
                        heading()
                        liveRegion = LiveRegionMode.Assertive
                    }
                    .testTag(PlayerTestTags.CLOSED_HEADING),
            )
        }

        Text(
            text = subtitleText,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            modifier = Modifier
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(PlayerTestTags.CLOSED_SUBTITLE),
        )

        if (resolvedScore != null) {
            val scoreLabel = stringResource(
                if (isVact) R.string.result_vact_scoreLabel else R.string.result_total_title,
            )
            val scoreValue = ResultFormat.formatScore(resolvedScore.score, locale)
            val maxValue = resolvedScore.max?.let { ResultFormat.formatScore(it, locale) }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.Bottom,
                modifier = Modifier
                    .semantics(mergeDescendants = true) {}
                    .testTag(PlayerTestTags.CLOSED_SCORE),
            ) {
                Text(
                    text = scoreLabel,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textMuted,
                )
                Text(
                    text = scoreValue,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = colors.primaryText,
                )
                if (maxValue != null) {
                    Text(
                        text = "/$maxValue",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = colors.textMuted,
                    )
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(top = 4.dp),
        ) {
            Button(
                onClick = onViewResult,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primaryFill,
                    contentColor = colors.onPrimary,
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(PlayerTestTags.CLOSED_VIEW_RESULT),
            ) {
                Text(
                    text = stringResource(R.string.attempt_closed_viewResult),
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = PlayerIcons.ArrowForward,
                    contentDescription = null,
                    tint = colors.onPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
            OutlinedButton(
                onClick = onBackToMyExams,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = colors.bgSurface,
                    contentColor = colors.text,
                ),
                border = BorderStroke(1.dp, colors.borderStrong),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(PlayerTestTags.CLOSED_MY_EXAMS),
            ) {
                Text(
                    text = stringResource(R.string.attempt_closed_backToMyExams),
                    color = colors.text,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (isGradingTimedOut) {
                TextButton(
                    onClick = onReloadGrading,
                    enabled = !isReloadingGrading,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag(PlayerTestTags.CLOSED_RELOAD_GRADING),
                ) {
                    if (isReloadingGrading) {
                        CircularProgressIndicator(
                            color = colors.primaryText,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = stringResource(R.string.result_grading_reload),
                        color = colors.primaryText,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

private data class ClosedStatusBadgeUi(
    val label: String,
    val foreground: Color,
    val background: Color,
)

@Composable
private fun resolveClosedStatusBadge(state: AttemptStateResponse.State?): ClosedStatusBadgeUi? {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    return when (state) {
        AttemptStateResponse.State.SCORED -> ClosedStatusBadgeUi(
            label = stringResource(R.string.result_states_SCORED),
            foreground = statusColors.success,
            background = statusColors.successBg,
        )
        AttemptStateResponse.State.GRADING -> ClosedStatusBadgeUi(
            label = stringResource(R.string.result_states_GRADING),
            foreground = statusColors.info,
            background = statusColors.infoBg,
        )
        AttemptStateResponse.State.PENDING_REVIEW -> ClosedStatusBadgeUi(
            label = stringResource(R.string.result_states_PENDING_REVIEW),
            foreground = statusColors.warning,
            background = statusColors.warningBg,
        )
        AttemptStateResponse.State.GRADING_ERROR -> ClosedStatusBadgeUi(
            label = stringResource(R.string.result_states_GRADING_ERROR),
            foreground = colors.dangerText,
            background = colors.dangerBg,
        )
        else -> null
    }
}

@Composable
private fun ClosedStatusPill(badge: ClosedStatusBadgeUi) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = badge.background,
        modifier = Modifier
            .semantics(mergeDescendants = true) {}
            .testTag(PlayerTestTags.CLOSED_STATUS_BADGE),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(badge.foreground),
            )
            Text(
                text = badge.label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = badge.foreground,
            )
        }
    }
}

@Composable
private fun ClosedStatTile(
    icon: ImageVector,
    label: String,
    value: String,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    Row(
        modifier = modifier
            .semantics(mergeDescendants = true) {}
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(20.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = colors.text,
            )
        }
    }
}

@Composable
private fun buildClosedMetaLine(
    summary: ClosedSummaryUi?,
    subjectsByCode: Map<String, ChoiceSubjectView>,
): String {
    if (summary == null) return ""
    val parts = mutableListOf<String>()
    summary.examKindCode?.let { parts.add(it) }

    val subjectOrScope = resolveClosedSubjectOrScope(summary, subjectsByCode)
    if (!subjectOrScope.isNullOrBlank()) {
        parts.add(subjectOrScope)
    }

    summary.attemptNo?.let { no ->
        parts.add(stringResource(R.string.result_attemptNo, no))
    }
    return parts.joinToString(" · ")
}

@Composable
private fun resolveClosedSubjectOrScope(
    summary: ClosedSummaryUi,
    subjectsByCode: Map<String, ChoiceSubjectView>,
): String? {
    val singleComponent = summary.singleComponentCode
    if (singleComponent != null && isResolvableSubjectCode(singleComponent, subjectsByCode)) {
        return SubjectNames.resolveLocalized(singleComponent, subjectsByCode)
    }
    val partCode = summary.partCode
    if (!partCode.isNullOrBlank()) {
        if (isResolvableSubjectCode(partCode, subjectsByCode)) {
            return SubjectNames.resolveLocalized(partCode, subjectsByCode)
        }
        if (!summary.singlePartName.isNullOrBlank()) {
            return summary.singlePartName
        }
    }
    return when (summary.scope?.uppercase(Locale.US)) {
        "FULL" -> stringResource(R.string.result_scopes_FULL)
        "PART" -> summary.singlePartName ?: stringResource(R.string.result_scopes_PART)
        "SUBJECT" -> summary.singlePartName ?: stringResource(R.string.result_scopes_SUBJECT)
        else -> null
    }
}

private fun isResolvableSubjectCode(
    code: String,
    subjectsByCode: Map<String, ChoiceSubjectView>,
): Boolean {
    val trimmed = code.trim()
    if (trimmed.isEmpty()) return false
    return SubjectNames.knownCodeResOrNull(trimmed) != null ||
        subjectsByCode.containsKey(trimmed) ||
        subjectsByCode.containsKey(trimmed.uppercase(Locale.US))
}

private fun formatClosedSubmittedAt(timestamp: OffsetDateTime?): String? {
    val instant = timestamp?.toInstant() ?: return null
    return CLOSED_TIME_FORMATTER.format(instant.atZone(ResultFormat.HO_CHI_MINH_ZONE))
}

@Composable
private fun formatClosedDuration(duration: DurationParts?): String? = when (duration) {
    null -> null
    DurationParts.Zero -> stringResource(R.string.result_info_durationZero)
    is DurationParts.Seconds -> stringResource(R.string.result_info_durationSeconds, duration.seconds)
    is DurationParts.Minutes -> stringResource(R.string.result_info_durationMinutes, duration.minutes)
    is DurationParts.HoursMinutes -> stringResource(
        R.string.result_info_durationHoursMinutes,
        duration.hours,
        duration.minutes,
    )
}

@Composable
private fun AnswerSheetIllustration(modifier: Modifier = Modifier) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val sheetFill = colors.bgSurface
    val backSheetFill = colors.bgSurface.copy(alpha = 0.72f)
    val sheetBorder = colors.borderStrong
    val subtleBar = colors.bgSubtle
    val bubbleStroke = colors.borderStrong
    val accentGreen = statusColors.success
    val orbitColor = statusColors.success.copy(alpha = 0.30f)
    val checkColor = if (Thi360Theme.themeMode == ThemeMode.DARK) colors.bgPage else statusColors.onDanger

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        // Subtle dashed decorative orbit behind the answer sheets
        rotate(degrees = -16f, pivot = Offset(w * 0.50f, h * 0.50f)) {
            drawOval(
                color = orbitColor,
                topLeft = Offset(w * 0.05f, h * 0.16f),
                size = Size(w * 0.90f, h * 0.68f),
                style = Stroke(
                    width = 1.4.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f),
                ),
            )
        }

        val cardW = w * 0.52f
        val cardH = h * 0.78f

        // Back answer sheet
        rotate(degrees = 14f, pivot = Offset(w * 0.56f, h * 0.54f)) {
            val backLeft = w * 0.33f
            val backTop = h * 0.16f
            drawRoundRect(
                color = backSheetFill,
                topLeft = Offset(backLeft, backTop),
                size = Size(cardW, cardH),
                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
            )
            drawRoundRect(
                color = sheetBorder.copy(alpha = 0.7f),
                topLeft = Offset(backLeft, backTop),
                size = Size(cardW, cardH),
                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                style = Stroke(width = 1.dp.toPx()),
            )
        }

        // Front answer sheet
        rotate(degrees = -10f, pivot = Offset(w * 0.44f, h * 0.48f)) {
            val left = w * 0.18f
            val top = h * 0.09f
            drawRoundRect(
                color = sheetFill,
                topLeft = Offset(left, top),
                size = Size(cardW, cardH),
                cornerRadius = CornerRadius(9.dp.toPx(), 9.dp.toPx()),
            )
            drawRoundRect(
                color = sheetBorder,
                topLeft = Offset(left, top),
                size = Size(cardW, cardH),
                cornerRadius = CornerRadius(9.dp.toPx(), 9.dp.toPx()),
                style = Stroke(width = 1.2.dp.toPx()),
            )

            // Sheet header bar
            drawRoundRect(
                color = subtleBar,
                topLeft = Offset(left + cardW * 0.16f, top + cardH * 0.09f),
                size = Size(cardW * 0.58f, cardH * 0.07f),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            )

            // Five rows of four multiple-choice bubbles with filled selections
            val filledColumns = intArrayOf(0, 2, 1, 3, 0)
            val bubbleRadius = (cardW * 0.055f).coerceAtLeast(2.2.dp.toPx())
            val startY = top + cardH * 0.27f
            val rowStep = cardH * 0.135f
            val startX = left + cardW * 0.22f
            val colStep = cardW * 0.19f

            for (row in filledColumns.indices) {
                val cy = startY + row * rowStep
                for (col in 0 until 4) {
                    val cx = startX + col * colStep
                    if (col == filledColumns[row]) {
                        drawCircle(
                            color = accentGreen,
                            radius = bubbleRadius,
                            center = Offset(cx, cy),
                        )
                    } else {
                        drawCircle(
                            color = bubbleStroke,
                            radius = bubbleRadius,
                            center = Offset(cx, cy),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    }
                }
            }
        }

        // Circular green checkmark badge at bottom-right
        val badgeRadius = (h * 0.19f).coerceAtLeast(16.dp.toPx())
        val badgeCenter = Offset(w * 0.72f, h * 0.73f)
        drawCircle(
            color = sheetFill,
            radius = badgeRadius + 2.5.dp.toPx(),
            center = badgeCenter,
        )
        drawCircle(
            color = accentGreen,
            radius = badgeRadius,
            center = badgeCenter,
        )
        val checkPath = Path().apply {
            moveTo(badgeCenter.x - badgeRadius * 0.36f, badgeCenter.y + badgeRadius * 0.02f)
            lineTo(badgeCenter.x - badgeRadius * 0.08f, badgeCenter.y + badgeRadius * 0.30f)
            lineTo(badgeCenter.x + badgeRadius * 0.38f, badgeCenter.y - badgeRadius * 0.24f)
        }
        drawPath(
            path = checkPath,
            color = checkColor,
            style = Stroke(
                width = 2.8.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}
