package vn.unicom.thi360.feature.analysis

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import vn.unicom.thi360.R
import vn.unicom.thi360.core.theme.Thi360Theme

@Composable
fun AnalysisProgressChart(
    points: List<AnalysisProgressPointModel>,
    milestoneAttemptIds: Set<String>,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors
    val chartDesc = stringResource(R.string.analysis_progress_chartDescription, points.size)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = chartDesc }
            .testTag(AnalysisTestTags.PROGRESS_CHART),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.analysis_progress_chartTitle),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = colors.text,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.height(152.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                Text(
                    text = "100%",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                )
                Text(
                    text = "50%",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                )
                Text(
                    text = "0%",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                )
            }

            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .height(152.dp),
            ) {
                val topPad = 12.dp.toPx()
                val bottomPad = 12.dp.toPx()
                val leftPad = 12.dp.toPx()
                val rightPad = 12.dp.toPx()
                val plotHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)
                val plotWidth = (size.width - leftPad - rightPad).coerceAtLeast(1f)

                val gridStroke = 1.dp.toPx()
                val gridEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                listOf(0f, 0.5f, 1f).forEach { ratio ->
                    val y = topPad + plotHeight * (1f - ratio)
                    drawLine(
                        color = colors.border,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = gridStroke,
                        pathEffect = if (ratio == 0f) null else gridEffect,
                    )
                }

                if (points.isEmpty()) return@Canvas

                val stepX = if (points.size == 1) 0f else plotWidth / (points.size - 1).toFloat()
                val xCoords = points.indices.map { idx ->
                    if (points.size == 1) {
                        leftPad + plotWidth / 2f
                    } else {
                        leftPad + idx * stepX
                    }
                }

                // Draw milestone vertical guide lines first so plotted series sits cleanly on top.
                val milestoneLineEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                points.forEachIndexed { idx, point ->
                    if (point.attemptId in milestoneAttemptIds) {
                        val x = xCoords[idx]
                        drawLine(
                            color = statusColors.warning,
                            start = Offset(x, topPad),
                            end = Offset(x, topPad + plotHeight),
                            strokeWidth = 1.5.dp.toPx(),
                            pathEffect = milestoneLineEffect,
                        )
                    }
                }

                val plottedOffsets = mutableListOf<Pair<Int, Offset>>()
                points.forEachIndexed { idx, point ->
                    val acc = point.plottableAccuracy ?: return@forEachIndexed
                    val clamped = acc.coerceIn(0.0, 1.0).toFloat()
                    val y = topPad + plotHeight * (1f - clamped)
                    plottedOffsets.add(idx to Offset(xCoords[idx], y))
                }

                if (plottedOffsets.size >= 2) {
                    val linePath = Path().apply {
                        val first = plottedOffsets.first().second
                        moveTo(first.x, first.y)
                        for (i in 1 until plottedOffsets.size) {
                            val pt = plottedOffsets[i].second
                            lineTo(pt.x, pt.y)
                        }
                    }
                    drawPath(
                        path = linePath,
                        color = colors.primaryFill,
                        style = Stroke(
                            width = 2.5.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }

                val pointRadius = 5.dp.toPx()
                val innerRadius = 2.5.dp.toPx()
                val milestoneRingRadius = 8.5.dp.toPx()
                for ((idx, center) in plottedOffsets) {
                    val isMilestone = points[idx].attemptId in milestoneAttemptIds
                    if (isMilestone) {
                        drawCircle(
                            color = statusColors.warning,
                            radius = milestoneRingRadius,
                            center = center,
                            style = Stroke(width = 2.dp.toPx()),
                        )
                    }
                    drawCircle(
                        color = if (isMilestone) statusColors.warning else colors.primaryFill,
                        radius = pointRadius,
                        center = center,
                    )
                    drawCircle(
                        color = colors.bgSurface,
                        radius = innerRadius,
                        center = center,
                    )
                }
            }
        }

        if (points.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 40.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val maxLabels = 6
                val stride = if (points.size <= maxLabels) 1 else ((points.size - 1) / (maxLabels - 1)).coerceAtLeast(1)
                points.forEachIndexed { idx, point ->
                    val showLabel = idx == 0 || idx == points.lastIndex || idx % stride == 0
                    Text(
                        text = if (showLabel) AnalysisMapper.formatShortDate(point.finishedAt) else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (point.attemptId in milestoneAttemptIds) statusColors.warning else colors.textMuted,
                        fontWeight = if (point.attemptId in milestoneAttemptIds) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (milestoneAttemptIds.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusColors.warning),
                )
                Text(
                    text = stringResource(R.string.analysis_progress_milestoneLegend),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        }
    }
}
