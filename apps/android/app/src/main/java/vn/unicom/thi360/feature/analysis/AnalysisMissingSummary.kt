package vn.unicom.thi360.feature.analysis

import androidx.compose.runtime.Immutable

@Immutable
sealed interface MissingNeedPart {
    data class Questions(val count: Int) : MissingNeedPart
    data class Attempts(val count: Int) : MissingNeedPart
    data class Strands(val count: Int) : MissingNeedPart
    data object CoverageUnknown : MissingNeedPart
}

@Immutable
data class AnalysisMissingSummary(
    val sampleQuestions: Int,
    val requiredQuestions: Int,
    val sampleAttempts: Int,
    val needParts: List<MissingNeedPart>,
    val sortedStrands: List<AnalysisMissingStrandModel>,
    val strandsExpandedByDefault: Boolean,
)

internal fun buildMissingSummary(label: AnalysisLabelModel?): AnalysisMissingSummary? {
    if (label == null || label.code != AnalysisLabelCode.NOT_ENOUGH) return null
    val sortedStrands = label.missingStrands
        .filter { it.missingCount > 0 }
        .sortedByDescending { it.missingCount }
    val hasQuestionOrAttemptGap = label.missingQuestions > 0 || label.missingAttempts > 0
    val needParts = buildList {
        when {
            hasQuestionOrAttemptGap -> {
                if (label.missingQuestions > 0) add(MissingNeedPart.Questions(label.missingQuestions))
                if (label.missingAttempts > 0) add(MissingNeedPart.Attempts(label.missingAttempts))
                if (sortedStrands.isNotEmpty()) add(MissingNeedPart.Strands(sortedStrands.size))
            }
            label.coverageUnknown -> add(MissingNeedPart.CoverageUnknown)
            sortedStrands.isNotEmpty() -> add(MissingNeedPart.Strands(sortedStrands.size))
        }
    }
    return AnalysisMissingSummary(
        sampleQuestions = label.sampleQuestions,
        requiredQuestions = label.requiredQuestions,
        sampleAttempts = label.sampleAttempts,
        needParts = needParts,
        sortedStrands = sortedStrands,
        strandsExpandedByDefault = sortedStrands.isNotEmpty() && !hasQuestionOrAttemptGap && !label.coverageUnknown,
    )
}
