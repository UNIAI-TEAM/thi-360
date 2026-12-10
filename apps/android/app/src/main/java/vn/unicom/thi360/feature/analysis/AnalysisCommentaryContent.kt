package vn.unicom.thi360.feature.analysis

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import vn.unicom.thi360.R
import vn.unicom.thi360.core.network.generated.model.CommentaryOutput
import vn.unicom.thi360.core.network.generated.model.NotEnoughDataNote
import vn.unicom.thi360.core.network.generated.model.PriorityItem
import vn.unicom.thi360.core.network.generated.model.StrengthItem
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.ai.AiText
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine

@Composable
fun AnalysisCommentaryContent(
    content: CommentaryOutput,
    expanded: Boolean,
    formulaEngine: FormulaEngine? = null,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val summary = content.summary?.trim()?.takeIf { it.isNotEmpty() }
    val trend = content.trend?.trim()?.takeIf { it.isNotEmpty() }
    val priorities = content.priorities.orEmpty()
    val strengths = content.strengths.orEmpty()
    val notEnoughData = content.notEnoughData

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(AnalysisTestTags.COMMENTARY_CONTENT),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (summary != null) {
            AiText(
                text = summary,
                formulaEngine = formulaEngine,
            )
        }

        if (!expanded) return

        if (trend != null) {
            Column(
                modifier = Modifier.testTag(AnalysisTestTags.COMMENTARY_TREND),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.analysis_commentary_trendHeading),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.bgPage,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                    ) {
                        AiText(
                            text = trend,
                            formulaEngine = formulaEngine,
                        )
                    }
                }
            }
        }

        if (priorities.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.analysis_commentary_prioritiesHeading),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                )
                priorities.forEach { priority ->
                    CommentaryPriorityCard(
                        item = priority,
                        formulaEngine = formulaEngine,
                    )
                }
            }
        }

        if (strengths.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.analysis_commentary_strengthsHeading),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                )
                strengths.forEach { strength ->
                    CommentaryStrengthCard(
                        item = strength,
                        formulaEngine = formulaEngine,
                    )
                }
            }
        }

        if (notEnoughData != null) {
            CommentaryNotEnoughCard(
                note = notEnoughData,
                formulaEngine = formulaEngine,
            )
        }
    }
}

@Composable
private fun CommentaryPriorityCard(
    item: PriorityItem,
    formulaEngine: FormulaEngine?,
) {
    val rows = buildList {
        item.focus?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(stringResource(R.string.analysis_commentary_field_focus) to it)
        }
        item.evidence?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(stringResource(R.string.analysis_commentary_field_evidence) to it)
        }
        item.observation?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(stringResource(R.string.analysis_commentary_field_observation) to it)
        }
        item.whyPriority?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(stringResource(R.string.analysis_commentary_field_whyPriority) to it)
        }
        item.nextAction?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(stringResource(R.string.analysis_commentary_field_nextAction) to it)
        }
        item.practicePlan?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(stringResource(R.string.analysis_commentary_field_practicePlan) to it)
        }
        item.selfCheck?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(stringResource(R.string.analysis_commentary_field_selfCheck) to it)
        }
    }
    if (rows.isEmpty()) return
    CommentaryFieldsCard(rows = rows, formulaEngine = formulaEngine)
}

@Composable
private fun CommentaryStrengthCard(
    item: StrengthItem,
    formulaEngine: FormulaEngine?,
) {
    val rows = buildList {
        item.focus?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(stringResource(R.string.analysis_commentary_field_focus) to it)
        }
        item.evidence?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(stringResource(R.string.analysis_commentary_field_evidence) to it)
        }
        item.keepUpAction?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(stringResource(R.string.analysis_commentary_field_keepUp) to it)
        }
    }
    if (rows.isEmpty()) return
    CommentaryFieldsCard(rows = rows, formulaEngine = formulaEngine)
}

@Composable
private fun CommentaryNotEnoughCard(
    note: NotEnoughDataNote,
    formulaEngine: FormulaEngine?,
) {
    val rows = buildList {
        note.whatIsMissing?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(stringResource(R.string.analysis_commentary_field_missing) to it)
        }
        note.recommendedNextStep?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(stringResource(R.string.analysis_commentary_field_recommendedNext) to it)
        }
    }
    if (rows.isEmpty()) return
    CommentaryFieldsCard(rows = rows, formulaEngine = formulaEngine)
}

@Composable
private fun CommentaryFieldsCard(
    rows: List<Pair<String, String>>,
    formulaEngine: FormulaEngine?,
) {
    val colors = Thi360Theme.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.bgPage,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            rows.forEachIndexed { idx, (label, value) ->
                if (idx > 0) {
                    HorizontalDivider(color = colors.border)
                }
                CommentaryFieldRow(label = label, value = value, formulaEngine = formulaEngine)
            }
        }
    }
}

@Composable
private fun CommentaryFieldRow(
    label: String,
    value: String,
    formulaEngine: FormulaEngine?,
) {
    val colors = Thi360Theme.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.textSecondary,
        )
        AiText(
            text = value,
            formulaEngine = formulaEngine,
        )
    }
}
