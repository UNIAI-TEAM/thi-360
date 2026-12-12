package vn.unicom.thi360.feature.result

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import vn.unicom.thi360.R
import vn.unicom.thi360.core.network.generated.model.AttemptPreliminaryItem
import vn.unicom.thi360.core.network.generated.model.AttemptPreliminaryTotal
import vn.unicom.thi360.core.network.generated.model.AttemptResultResponse
import vn.unicom.thi360.core.theme.LocalAppLocale
import vn.unicom.thi360.core.theme.Thi360Theme

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ResultPreliminaryTotalBox(
    result: AttemptResultResponse,
    total: AttemptPreliminaryTotal,
) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val locale = LocalAppLocale.current
    val score = total.displayScore ?: total.rawScore ?: return
    val max = total.scaleMax ?: result.scaleMax ?: result.rawMaxScore
    val scoreFormatted = ResultFormat.formatScore(score, locale)
    val scoreDisplay = if (max != null) {
        "$scoreFormatted/${ResultFormat.formatScore(max, locale)}"
    } else {
        scoreFormatted
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = statusColors.infoBg,
        border = BorderStroke(1.dp, statusColors.info.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(ResultTestTags.PRELIMINARY_TOTAL_BOX),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ResultPill(
                    text = stringResource(R.string.result_preliminary_badge),
                    containerColor = colors.bgSurface,
                    contentColor = statusColors.info,
                    modifier = Modifier.testTag(ResultTestTags.PRELIMINARY_AI_BADGE),
                )
            }
            Text(
                text = stringResource(R.string.result_preliminary_totalLabel, scoreDisplay),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = colors.primaryText,
                modifier = Modifier.testTag(ResultTestTags.PRELIMINARY_TOTAL_VALUE),
            )
            Text(
                text = stringResource(R.string.result_preliminary_disclaimer),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ResultPreliminaryItemsSection(
    items: List<AttemptPreliminaryItem>,
) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val locale = LocalAppLocale.current

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, statusColors.info.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(ResultTestTags.PRELIMINARY_SECTION),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.result_preliminary_sectionTitle),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                    modifier = Modifier.semantics { heading() },
                )
                ResultPill(
                    text = stringResource(R.string.result_preliminary_badge),
                    containerColor = statusColors.infoBg,
                    contentColor = statusColors.info,
                )
            }
            Text(
                text = stringResource(R.string.result_preliminary_disclaimer),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )

            items.forEachIndexed { index, item ->
                val itemKey = item.itemId?.toString() ?: (item.number ?: index).toString()
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.bgSubtle,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(ResultTestTags.preliminaryItem(itemKey)),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.result_preliminary_itemTitle,
                                    item.number ?: (index + 1),
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.text,
                            )
                            val scoreText = if (item.points != null && item.max != null) {
                                stringResource(
                                    R.string.result_preliminary_itemScore,
                                    ResultFormat.formatScore(item.points, locale),
                                    ResultFormat.formatScore(item.max, locale),
                                )
                            } else if (item.points != null) {
                                ResultFormat.formatScore(item.points, locale)
                            } else {
                                "—"
                            }
                            Text(
                                text = scoreText,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = statusColors.info,
                            )
                        }

                        val criteria = item.criteria.orEmpty()
                        if (criteria.isNotEmpty()) {
                            HorizontalDivider(color = colors.border)
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                criteria.forEachIndexed { cIdx, criterion ->
                                    val cName = criterion.name?.takeIf { it.isNotBlank() }
                                        ?: criterion.id?.takeIf { it.isNotBlank() }
                                        ?: stringResource(R.string.review_essayCriteria_criterionFallback, cIdx + 1)
                                    val cScore = if (criterion.points != null && criterion.max != null) {
                                        stringResource(
                                            R.string.result_preliminary_criterionScoreWithMax,
                                            ResultFormat.formatScore(criterion.points, locale),
                                            ResultFormat.formatScore(criterion.max, locale),
                                        )
                                    } else if (criterion.points != null) {
                                        ResultFormat.formatScore(criterion.points, locale)
                                    } else {
                                        "—"
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.Top,
                                        ) {
                                            Text(
                                                text = cName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.text,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(
                                                text = cScore,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.primaryText,
                                            )
                                        }
                                        criterion.reason?.trim()?.takeIf { it.isNotEmpty() }?.let { reason ->
                                            Text(
                                                text = reason,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textSecondary,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        item.summary?.trim()?.takeIf { it.isNotEmpty() }?.let { summary ->
                            HorizontalDivider(color = colors.border)
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stringResource(R.string.result_preliminary_summaryLabel),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textMuted,
                                )
                                Text(
                                    text = summary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.text,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
