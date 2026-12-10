package vn.unicom.thi360.feature.analysis

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.time.OffsetDateTime
import vn.unicom.thi360.core.network.generated.model.CommentaryOutput
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.ai.AiBlockState

enum class AnalysisSectionTab {
    HISTORY,
    ANALYSIS,
}

enum class AnalysisRange(val wireValue: String) {
    D30("D30"),
    D90("D90"),
    ALL("ALL"),
    ;

    companion object {
        fun fromWire(raw: String?): AnalysisRange =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: D90
    }
}

enum class AnalysisLabelCode {
    NO_DATA,
    NOT_ENOUGH,
    STRENGTH,
    NEEDS_WORK,
    NEUTRAL,
    ;

    companion object {
        fun fromWire(raw: String?): AnalysisLabelCode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: NO_DATA
    }
}

enum class AnalysisPracticeStatus {
    PRACTICED,
    UNPRACTICED,
    NOT_ENOUGH_SAMPLE,
    ;

    companion object {
        fun fromWire(raw: String?): AnalysisPracticeStatus =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: UNPRACTICED
    }
}

enum class AnalysisFocusKind {
    SUBJECT,
    TOPIC,
    ;

    companion object {
        fun fromWire(raw: String?): AnalysisFocusKind =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: TOPIC
    }
}

enum class AnalysisSuggestionScope {
    SUBJECT,
    PART,
    FULL,
    ;

    companion object {
        fun fromWire(raw: String?): AnalysisSuggestionScope =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: FULL
    }
}

enum class AnalysisBasisOutcome {
    WRONG,
    PARTIAL,
    BLANK,
    CORRECT,
    ;

    companion object {
        fun fromWire(raw: String?): AnalysisBasisOutcome =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: WRONG
    }
}

enum class AnalysisCompetencyLevelCode {
    EXCELLENT,
    GOOD,
    FAIR,
    AVERAGE,
    WEAK,
    VERY_WEAK,
    NOT_ENOUGH,
    ;

    val isEvaluated: Boolean
        get() = this != NOT_ENOUGH

    companion object {
        fun fromWire(raw: String?): AnalysisCompetencyLevelCode? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

enum class AnalysisMissingSubjectReason {
    NOT_ENOUGH,
    NOT_PRACTICED,
    ;

    companion object {
        fun fromWire(raw: String?): AnalysisMissingSubjectReason =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: NOT_ENOUGH
    }
}

enum class AnalysisStabilityCode {
    STEADY,
    VARIABLE,
    ERRATIC,
    NOT_ENOUGH,
    ;

    companion object {
        fun fromWire(raw: String?): AnalysisStabilityCode? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

enum class AnalysisTrendCode {
    IMPROVING,
    DECLINING,
    FLAT,
    NOT_ENOUGH,
    ;

    companion object {
        fun fromWire(raw: String?): AnalysisTrendCode? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

enum class AnalysisPracticePlanKind {
    PRACTICE,
    FILL_GAP,
    ;

    companion object {
        fun fromWire(raw: String?): AnalysisPracticePlanKind? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

@Immutable
data class AnalysisLevelViewModel(
    val code: AnalysisCompetencyLevelCode,
    val rate: Double? = null,
    val wilsonLower: Double? = null,
    val wilsonUpper: Double? = null,
) {
    val isEvaluated: Boolean
        get() = code.isEvaluated && rate != null
}

@Immutable
data class AnalysisMissingSubjectModel(
    val subjectItemId: String,
    val code: String,
    val nameVi: String,
    val nameEn: String,
    val reason: AnalysisMissingSubjectReason,
)

@Immutable
data class AnalysisExamLevelModel(
    val level: AnalysisLevelViewModel,
    val missingSubjects: List<AnalysisMissingSubjectModel> = emptyList(),
)

@Immutable
data class AnalysisMissingStrandRefModel(
    val strandKey: String,
    val name: String,
    val missingCount: Int,
)

@Immutable
data class AnalysisPracticePlanModel(
    val kind: AnalysisPracticePlanKind,
    val questionCount: Int? = null,
    val levelCode: String? = null,
    val questionTypes: List<String> = emptyList(),
    val missingQuestions: Int? = null,
    val missingAttempts: Int? = null,
    val missingStrands: List<AnalysisMissingStrandRefModel> = emptyList(),
    val coverageUnknown: Boolean = false,
)

@Immutable
data class AnalysisQuestionTypeStatModel(
    val questionType: String,
    val sampleQuestions: Int,
    val correct: Int,
    val partial: Int,
    val wrong: Int,
    val rate: Double? = null,
    val level: AnalysisLevelViewModel? = null,
    val label: AnalysisLabelModel? = null,
    val missingQuestions: Int = 0,
)

@Immutable
data class AnalysisDifficultyStatModel(
    val levelCode: String,
    val levelItemId: String? = null,
    val nameVi: String,
    val nameEn: String,
    val sampleQuestions: Int,
    val correct: Int,
    val rate: Double? = null,
    val level: AnalysisLevelViewModel? = null,
)

@Immutable
data class AnalysisStabilityModel(
    val code: AnalysisStabilityCode,
    val stdDevPoints: Double? = null,
    val attemptCount: Int = 0,
)

@Immutable
data class AnalysisTrendModel(
    val code: AnalysisTrendCode,
    val deltaPoints: Double? = null,
    val attemptCount: Int = 0,
)

@Immutable
data class AnalysisFilter(
    val kindCode: String? = null,
    val subjectItemId: String? = null,
    val range: AnalysisRange = AnalysisRange.D90,
)

@Immutable
data class AnalysisKindOption(
    val code: String,
    val nameVi: String,
    val nameEn: String,
    val latestFinishedAt: OffsetDateTime?,
)

@Immutable
data class AnalysisSubjectOption(
    val subjectItemId: String,
    val code: String,
    val nameVi: String,
    val nameEn: String,
)

@Immutable
data class AnalysisSummaryModel(
    val attemptCount: Int,
    val countableCount: Int,
    val answeredCount: Int,
    val correctCount: Int,
    val partialCount: Int,
    val wrongCount: Int,
    val blankCount: Int,
    val completionRate: Double?,
    val accuracyRate: Double?,
)

@Immutable
data class AnalysisMissingStrandModel(
    val strandKey: String,
    val name: String,
    val actualCount: Int,
    val requiredCount: Int,
    val missingCount: Int,
)

@Immutable
data class AnalysisLabelModel(
    val code: AnalysisLabelCode,
    val sampleQuestions: Int = 0,
    val requiredQuestions: Int = 0,
    val sampleAttempts: Int = 0,
    val requiredAttempts: Int = 0,
    val missingQuestions: Int = 0,
    val missingAttempts: Int = 0,
    val missingStrands: List<AnalysisMissingStrandModel> = emptyList(),
    val coverageUnknown: Boolean = false,
    val wilsonLower: Double? = null,
    val wilsonUpper: Double? = null,
)

@Immutable
data class AnalysisBasisItemModel(
    val itemId: String,
    val attemptId: String,
    val questionId: String,
    val outcome: AnalysisBasisOutcome,
    val answeredAt: OffsetDateTime?,
    val leafNamesVi: List<String>,
    val leafNamesEn: List<String>,
)

@Immutable
data class AnalysisSuggestionExamModel(
    val entitlementId: String,
    val examId: String,
    val title: String,
    val scope: AnalysisSuggestionScope,
    val remainingAttempts: Int,
    val expiresAt: OffsetDateTime?,
    val attemptsTaken: Int,
)

@Immutable
sealed interface AnalysisSuggestionsModel {
    @Immutable
    data class Exams(val items: List<AnalysisSuggestionExamModel>) : AnalysisSuggestionsModel

    @Immutable
    data class Storefront(val storefrontKind: String?) : AnalysisSuggestionsModel
}

@Immutable
data class AnalysisFocusItemModel(
    val kind: AnalysisFocusKind,
    val subjectItemId: String?,
    val subjectCode: String?,
    val subjectNameVi: String,
    val subjectNameEn: String,
    val subjectLabelCode: AnalysisLabelCode?,
    val topicItemId: String?,
    val topicCode: String?,
    val topicNameVi: String?,
    val topicNameEn: String?,
    val label: AnalysisLabelModel,
    val sampleQuestionCount: Int,
    val sampleAttemptCount: Int,
    val correctCount: Int,
    val partialCount: Int,
    val wrongCount: Int,
    val basisItems: List<AnalysisBasisItemModel>,
    val suggestions: AnalysisSuggestionsModel,
    val level: AnalysisLevelViewModel? = null,
    val practicePlan: AnalysisPracticePlanModel? = null,
) {
    val stableKey: String
        get() = "${kind.name}:${subjectItemId.orEmpty()}:${topicItemId.orEmpty()}"
}

@Immutable
data class AnalysisStrengthItemModel(
    val kind: AnalysisFocusKind,
    val subjectItemId: String?,
    val subjectCode: String?,
    val subjectNameVi: String,
    val subjectNameEn: String,
    val topicItemId: String?,
    val topicCode: String?,
    val topicNameVi: String?,
    val topicNameEn: String?,
    val label: AnalysisLabelModel,
    val sampleQuestionCount: Int,
    val sampleAttemptCount: Int,
    val correctCount: Int,
    val level: AnalysisLevelViewModel? = null,
) {
    val stableKey: String
        get() = "${kind.name}:${subjectItemId.orEmpty()}:${topicItemId.orEmpty()}"
}

@Immutable
data class AnalysisMilestoneModel(
    val targetKind: AnalysisFocusKind,
    val targetId: String,
    val targetCode: String,
    val targetNameVi: String,
    val targetNameEn: String,
    val fromLabel: AnalysisLabelCode,
    val toLabel: AnalysisLabelCode,
)

@Immutable
data class AnalysisProgressPointModel(
    val attemptId: String,
    val examId: String,
    val examName: String,
    val attemptScope: AnalysisSuggestionScope,
    val finishedAt: OffsetDateTime?,
    val countableCount: Int,
    val answeredCount: Int,
    val correctCount: Int,
    val partialCount: Int,
    val wrongCount: Int,
    val blankCount: Int,
    val completionRate: Double?,
    val accuracyRate: Double?,
    val noAnsweredItems: Boolean,
    val fullExamScore: BigDecimal?,
    val fullExamScaleMax: BigDecimal?,
    val milestones: List<AnalysisMilestoneModel>,
    val topicMilestones: List<AnalysisMilestoneModel>,
) {
    val plottableAccuracy: Double?
        get() = if (noAnsweredItems) null else accuracyRate
}

@Immutable
data class AnalysisFullScoreModel(
    val attemptId: String,
    val examId: String,
    val examName: String,
    val finishedAt: OffsetDateTime?,
    val displayScore: BigDecimal,
    val scaleMax: BigDecimal?,
)

@Immutable
data class AnalysisSubjectRowModel(
    val subjectItemId: String,
    val subjectCode: String,
    val subjectNameVi: String,
    val subjectNameEn: String,
    val mandatory: Boolean,
    val practiceStatus: AnalysisPracticeStatus,
    val attemptCount: Int,
    val countableCount: Int,
    val answeredCount: Int,
    val correctCount: Int,
    val partialCount: Int,
    val wrongCount: Int,
    val blankCount: Int,
    val completionRate: Double?,
    val accuracyRate: Double?,
    val sampleQuestionCount: Int,
    val sampleAttemptCount: Int,
    val label: AnalysisLabelModel,
    val level: AnalysisLevelViewModel? = null,
    val practicePlan: AnalysisPracticePlanModel? = null,
)

@Immutable
data class AnalysisTopicRowModel(
    val topicItemId: String,
    val topicCode: String,
    val topicNameVi: String,
    val topicNameEn: String,
    val chapterItemId: String?,
    val chapterNameVi: String,
    val chapterNameEn: String,
    val attemptCount: Int,
    val countableCount: Int,
    val answeredCount: Int,
    val correctCount: Int,
    val partialCount: Int,
    val wrongCount: Int,
    val blankCount: Int,
    val completionRate: Double?,
    val accuracyRate: Double?,
    val sampleQuestionCount: Int,
    val sampleAttemptCount: Int,
    val label: AnalysisLabelModel,
    val basisItems: List<AnalysisBasisItemModel>,
    val level: AnalysisLevelViewModel? = null,
    val practicePlan: AnalysisPracticePlanModel? = null,
)

@Immutable
sealed interface AnalysisNoticeModel {
    data object NoScoredAttempts : AnalysisNoticeModel

    @Immutable
    data class PartialSubjectsPracticed(
        val examKindCode: String,
        val practicedNamesVi: List<String>,
        val practicedNamesEn: List<String>,
    ) : AnalysisNoticeModel

    @Immutable
    data class NotEnoughData(val eligibleSubjectCount: Int) : AnalysisNoticeModel

    data object NoHighlightNeedsWork : AnalysisNoticeModel
}

@Immutable
data class AnalysisModel(
    val analysisRunId: String?,
    val ruleVersion: Int,
    val computedAt: OffsetDateTime?,
    val selectedKindCode: String?,
    val selectedSubjectItemId: String?,
    val selectedRange: AnalysisRange,
    val availableKinds: List<AnalysisKindOption>,
    val availableSubjects: List<AnalysisSubjectOption>,
    val summary: AnalysisSummaryModel,
    val scopeLabel: AnalysisLabelModel?,
    val crossSubjectPriorityEnabled: Boolean,
    val focusItems: List<AnalysisFocusItemModel>,
    val strengthItems: List<AnalysisStrengthItemModel>,
    val progress: List<AnalysisProgressPointModel>,
    val fullExamScores: List<AnalysisFullScoreModel>,
    val subjectStats: List<AnalysisSubjectRowModel>,
    val topicStats: List<AnalysisTopicRowModel>,
    val notices: List<AnalysisNoticeModel>,
    val level: AnalysisLevelViewModel? = null,
    val examLevel: AnalysisExamLevelModel? = null,
    val questionTypeStats: List<AnalysisQuestionTypeStatModel> = emptyList(),
    val difficultyStats: List<AnalysisDifficultyStatModel> = emptyList(),
    val stability: AnalysisStabilityModel? = null,
    val trend: AnalysisTrendModel? = null,
    val practicePlan: AnalysisPracticePlanModel? = null,
) {
    val isExamScope: Boolean
        get() = selectedSubjectItemId == null

    val selectedKind: AnalysisKindOption?
        get() = availableKinds.firstOrNull { it.code.equals(selectedKindCode, ignoreCase = true) }

    val selectedSubject: AnalysisSubjectOption?
        get() = selectedSubjectItemId?.let { id ->
            availableSubjects.firstOrNull { it.subjectItemId == id }
        }

    val isEmptyNoAttempts: Boolean
        get() = notices.any { it is AnalysisNoticeModel.NoScoredAttempts } ||
            (selectedKindCode == null && summary.attemptCount == 0)

    val fullAttemptCount: Int
        get() = progress.count { it.attemptScope == AnalysisSuggestionScope.FULL }
}

@Immutable
data class AnalysisUiState(
    val filter: AnalysisFilter = AnalysisFilter(),
    val loadState: LoadState<AnalysisModel> = LoadState.Loading,
    val isFilterRefreshing: Boolean = false,
    val isRetrying: Boolean = false,
    val commentaryState: AiBlockState<CommentaryOutput> = AiBlockState.Hidden,
    val commentaryFingerprint: String? = null,
    val selectedProgressTopicId: String? = null,
)
