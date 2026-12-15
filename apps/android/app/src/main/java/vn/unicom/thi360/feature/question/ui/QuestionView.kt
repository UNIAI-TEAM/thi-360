package vn.unicom.thi360.feature.question.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import vn.unicom.thi360.R
import vn.unicom.thi360.core.network.generated.model.AnswerValue
import vn.unicom.thi360.core.network.generated.model.ClozeAnswer
import vn.unicom.thi360.core.network.generated.model.EssayAnswer
import vn.unicom.thi360.core.network.generated.model.MatchingAnswer
import vn.unicom.thi360.core.network.generated.model.MultipleChoiceAnswer
import vn.unicom.thi360.core.network.generated.model.ShortAnswerValue
import vn.unicom.thi360.core.network.generated.model.SingleChoiceAnswer
import vn.unicom.thi360.core.network.generated.model.TrueFalseAnswer
import vn.unicom.thi360.core.theme.LocalAppLocale
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.question.logic.OptionOrdering
import vn.unicom.thi360.feature.question.model.QuestionItem
import vn.unicom.thi360.feature.question.model.QuestionMode
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine

@Composable
fun QuestionView(
    item: QuestionItem,
    answer: AnswerValue?,
    mode: QuestionMode,
    flagged: Boolean = false,
    onAnswer: (AnswerValue) -> Unit = {},
    onFlag: (() -> Unit)? = null,
    assets: AttemptAssetSource? = null,
    formulaEngine: FormulaEngine? = null,
    attachments: (@Composable () -> Unit)? = null,
    essayEditorReady: Boolean = true,
    modifier: Modifier = Modifier,
) {
    when (item) {
        is QuestionItem.SingleChoice -> SingleChoiceQuestionView(
            item = item,
            answer = answer as? SingleChoiceAnswer,
            mode = mode,
            flagged = flagged,
            onAnswer = onAnswer,
            onFlag = onFlag,
            assets = assets,
            formulaEngine = formulaEngine,
            attachments = attachments,
            modifier = modifier,
        )
        is QuestionItem.MultipleChoice -> MultipleChoiceQuestionView(
            item = item,
            answer = answer as? MultipleChoiceAnswer,
            mode = mode,
            flagged = flagged,
            onAnswer = onAnswer,
            onFlag = onFlag,
            assets = assets,
            formulaEngine = formulaEngine,
            attachments = attachments,
            modifier = modifier,
        )
        is QuestionItem.ShortAnswer -> ShortAnswerQuestionView(
            item = item,
            answer = answer as? ShortAnswerValue,
            mode = mode,
            flagged = flagged,
            onAnswer = onAnswer,
            onFlag = onFlag,
            assets = assets,
            formulaEngine = formulaEngine,
            attachments = attachments,
            modifier = modifier,
        )
        is QuestionItem.Cloze -> ClozeQuestionView(
            item = item,
            answer = answer as? ClozeAnswer,
            mode = mode,
            flagged = flagged,
            onAnswer = onAnswer,
            onFlag = onFlag,
            assets = assets,
            formulaEngine = formulaEngine,
            attachments = attachments,
            modifier = modifier,
        )
        is QuestionItem.TrueFalse -> TrueFalseQuestionView(
            item = item,
            answer = answer as? TrueFalseAnswer,
            mode = mode,
            flagged = flagged,
            onAnswer = onAnswer,
            onFlag = onFlag,
            assets = assets,
            formulaEngine = formulaEngine,
            attachments = attachments,
            modifier = modifier,
        )
        is QuestionItem.Matching -> MatchingQuestionView(
            item = item,
            answer = answer as? MatchingAnswer,
            mode = mode,
            flagged = flagged,
            onAnswer = onAnswer,
            onFlag = onFlag,
            assets = assets,
            formulaEngine = formulaEngine,
            attachments = attachments,
            modifier = modifier,
        )
        is QuestionItem.Essay -> EssayQuestionView(
            item = item,
            answer = answer as? EssayAnswer,
            mode = mode,
            flagged = flagged,
            onAnswer = onAnswer,
            onFlag = onFlag,
            assets = assets,
            formulaEngine = formulaEngine,
            attachments = attachments,
            essayEditorReady = essayEditorReady,
            modifier = modifier,
        )
        is QuestionItem.QuestionSet -> QuestionSetView(
            item = item,
            answers = emptyMap(),
            mode = mode,
            flaggedIds = emptySet(),
            onAnswer = { _, value -> onAnswer(value) },
            onFlag = null,
            assets = assets,
            formulaEngine = formulaEngine,
            attachments = attachments,
            modifier = modifier,
        )
        is QuestionItem.Unsupported -> UnsupportedQuestionView(
            item = item,
            modifier = modifier,
        )
    }
}

@Composable
private fun UnsupportedQuestionView(
    item: QuestionItem.Unsupported,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val locale = LocalAppLocale.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.primaryContainer,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (item.displayNo > 0) {
                Text(
                    text = stringResource(
                        R.string.unknown_question_heading,
                        OptionOrdering.formatInteger(item.displayNo, locale),
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.text,
                )
            }
            Text(
                text = stringResource(R.string.unknown_question_message),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        }
    }
}
