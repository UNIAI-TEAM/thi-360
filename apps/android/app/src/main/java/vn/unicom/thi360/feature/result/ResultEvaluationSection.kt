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
import vn.unicom.thi360.core.network.generated.model.AttemptEvaluation
import vn.unicom.thi360.core.network.generated.model.AttemptEvaluationDifficultyStat
import vn.unicom.thi360.core.network.generated.model.AttemptEvaluationLevel
import vn.unicom.thi360.core.network.generated.model.AttemptEvaluationQuestionTypeStat
import vn.unicom.thi360.core.theme.LocalAppLocale
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.analysis.AnalysisCompetencyLevelCode
import vn.unicom.thi360.feature.analysis.AnalysisLevelPill
import vn.unicom.thi360.feature.analysis.AnalysisLevelViewModel
import vn.unicom.thi360.feature.analysis.AnalysisMapper
import vn.unicom.thi360.feature.analysis.difficultyFallbackLabel
import vn.unicom.thi360.feature.analysis.questionTypeDisplayText

@androidx.compose.runtime.Immutable
data class ResultEvaluationLevelModel(
    val code: AnalysisCompetencyLevelCode,
    val rate: Double? = null,
) {
    val isEvaluated: Boolean
        get() = code.isEvaluated && rate != null
}

@androidx.compose.runtime.Immutable
data class ResultEvaluationQuestionTypeRow(
    val questionType: String,
    val total: Int,
    val correct: Int,
    val partial: Int,
    val wrong: Int,
    val blank: Int,
    val rate: Double?,
    val level: ResultEvaluationLevelModel?,
)

@androidx.compose.runtime.Immutable
data class ResultEvaluationDifficultyRow(
    val levelCode: String,
    val levelItemId: String?,
    val nameVi: String,
    val nameEn: String,
    val total: Int,
    val correct: Int,
    val partial: Int,
    val wrong: Int,
    val blank: Int,
    val rate: Double?,
    val level: ResultEvaluationLevelModel?,
)

@androidx.compose.runtime.Immutable
data class ResultEvaluationModel(
    val level: ResultEvaluationLevelModel,
    val rate: Double?,
    val correct: Int,
    val partial: Int,
    val wrong: Int,
    val blank: Int,
    val pendingReview: Int,
    val questionTypeStats: List<ResultEvaluationQuestionTypeRow>,
    val difficultyStats: List<ResultEvaluationDifficultyRow>,
)

object ResultEvaluationMapper {
    fun map(dto: AttemptEvaluation?): ResultEvaluationModel? {
        if (dto == null) return null
        val level = mapLevel(dto.level) ?: return null
        return ResultEvaluationModel(
            level = level,
            rate = dto.rate,
            correct = dto.correct ?: 0,
            partial = dto.partial ?: 0,
            wrong = dto.wrong ?: 0,
            blank = dto.blank ?: 0,
            pendingReview = dto.pendingReview ?: 0,
            questionTypeStats = dto.questionTypeStats.orEmpty().mapNotNull(::mapQuestionTypeRow),
            difficultyStats = dto.difficultyStats.orEmpty().mapNotNull(::mapDifficultyRow),
        )
    }

    private fun mapLevel(dto: AttemptEvaluationLevel?): ResultEvaluationLevelModel? {
        val code = AnalysisCompetencyLevelCode.fromWire(dto?.code?.value) ?: return null
        if (code == AnalysisCompetencyLevelCode.NOT_ENOUGH) {
            return ResultEvaluationLevelModel(code = code)
        }
        return ResultEvaluationLevelModel(code = code, rate = dto?.rate)
    }

    private fun mapQuestionTypeRow(dto: AttemptEvaluationQuestionTypeStat): ResultEvaluationQuestionTypeRow? {
        val type = dto.questionType?.value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return ResultEvaluationQuestionTypeRow(
            questionType = type,
            total = dto.total ?: 0,
            correct = dto.correct ?: 0,
            partial = dto.partial ?: 0,
            wrong = dto.wrong ?: 0,
            blank = dto.blank ?: 0,
            rate = dto.rate,
            level = mapLevel(dto.level),
        )
    }

    private fun mapDifficultyRow(dto: AttemptEvaluationDifficultyStat): ResultEvaluationDifficultyRow? {
        val code = dto.levelCode?.value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return ResultEvaluationDifficultyRow(
            levelCode = code,
            levelItemId = dto.levelItemId?.toString(),
            nameVi = dto.nameVi?.trim().orEmpty().ifEmpty { code },
            nameEn = dto.nameEn?.trim().orEmpty().ifEmpty { dto.nameVi?.trim().orEmpty().ifEmpty { code } },
            total = dto.total ?: 0,
            correct = dto.correct ?: 0,
            partial = dto.partial ?: 0,
            wrong = dto.wrong ?: 0,
            blank = dto.blank ?: 0,
            rate = dto.rate,
            level = mapLevel(dto.level),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ResultEvaluationCard(
    evaluation: ResultEvaluationModel,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val locale = LocalAppLocale.current

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag(ResultTestTags.EVALUATION_CARD),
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
                    text = stringResource(R.string.result_evaluation_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                    modifier = Modifier.semantics { heading() },
                )
                AnalysisLevelPill(
                    level = AnalysisLevelViewModel(
                        code = evaluation.level.code,
                        rate = evaluation.level.rate ?: evaluation.rate,
                    ),
                    showInterval = false,
                    modifier = Modifier.testTag(ResultTestTags.EVALUATION_LEVEL_CHIP),
                )
            }

            if (evaluation.pendingReview > 0) {
                val statusColors = Thi360Theme.statusColors
                ResultPill(
                    text = stringResource(R.string.result_evaluation_provisionalNote, evaluation.pendingReview),
                    containerColor = statusColors.warningBg,
                    contentColor = statusColors.warning,
                    modifier = Modifier.testTag(ResultTestTags.EVALUATION_PROVISIONAL_NOTE),
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                EvaluationStatPair(
                    stringResource(R.string.result_stats_correct),
                    ResultFormat.formatCount(evaluation.correct, locale),
                )
                EvaluationStatPair(
                    stringResource(R.string.result_stats_partial),
                    ResultFormat.formatCount(evaluation.partial, locale),
                )
                EvaluationStatPair(
                    stringResource(R.string.result_stats_wrong),
                    ResultFormat.formatCount(evaluation.wrong, locale),
                )
                EvaluationStatPair(
                    stringResource(R.string.result_stats_blank),
                    ResultFormat.formatCount(evaluation.blank, locale),
                )
            }

            if (evaluation.questionTypeStats.isNotEmpty()) {
                HorizontalDivider(color = colors.border)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(ResultTestTags.EVALUATION_QUESTION_TYPES),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.result_evaluation_byQuestionType),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                    )
                    evaluation.questionTypeStats.forEachIndexed { idx, row ->
                        if (idx > 0) {
                            HorizontalDivider(color = colors.border)
                        }
                        EvaluationBreakdownRow(
                            title = questionTypeDisplayText(row.questionType),
                            total = row.total,
                            correct = row.correct,
                            partial = row.partial,
                            wrong = row.wrong,
                            blank = row.blank,
                            rate = row.rate,
                            level = row.level,
                            modifier = Modifier.testTag(ResultTestTags.evaluationQuestionTypeRow(row.questionType)),
                        )
                    }
                }
            }

            if (evaluation.difficultyStats.isNotEmpty()) {
                HorizontalDivider(color = colors.border)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(ResultTestTags.EVALUATION_DIFFICULTIES),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.result_evaluation_byDifficulty),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                    )
                    evaluation.difficultyStats.forEachIndexed { idx, row ->
                        if (idx > 0) {
                            HorizontalDivider(color = colors.border)
                        }
                        val title = AnalysisMapper.pickLocalized(
                            row.nameVi,
                            row.nameEn,
                            difficultyFallbackLabel(row.levelCode),
                            locale,
                        )
                        EvaluationBreakdownRow(
                            title = title,
                            total = row.total,
                            correct = row.correct,
                            partial = row.partial,
                            wrong = row.wrong,
                            blank = row.blank,
                            rate = row.rate,
                            level = row.level,
                            modifier = Modifier.testTag(ResultTestTags.evaluationDifficultyRow(row.levelCode)),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EvaluationBreakdownRow(
    title: String,
    total: Int,
    correct: Int,
    partial: Int,
    wrong: Int,
    blank: Int,
    rate: Double?,
    level: ResultEvaluationLevelModel?,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val locale = LocalAppLocale.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
            )
            level?.takeIf { it.isEvaluated }?.let { evaluated ->
                AnalysisLevelPill(
                    level = AnalysisLevelViewModel(code = evaluated.code, rate = evaluated.rate),
                    showInterval = false,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            EvaluationStatPair(
                stringResource(R.string.result_evaluation_colTotal),
                ResultFormat.formatCount(total, locale),
            )
            EvaluationStatPair(
                stringResource(R.string.result_stats_correct),
                ResultFormat.formatCount(correct, locale),
            )
            EvaluationStatPair(
                stringResource(R.string.result_stats_partial),
                ResultFormat.formatCount(partial, locale),
            )
            EvaluationStatPair(
                stringResource(R.string.result_stats_wrong),
                ResultFormat.formatCount(wrong, locale),
            )
            EvaluationStatPair(
                stringResource(R.string.result_stats_blank),
                ResultFormat.formatCount(blank, locale),
            )
            EvaluationStatPair(
                stringResource(R.string.result_evaluation_colRate),
                AnalysisMapper.formatWholePercent(rate),
            )
        }
    }
}

@Composable
private fun EvaluationStatPair(label: String, value: String) {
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
