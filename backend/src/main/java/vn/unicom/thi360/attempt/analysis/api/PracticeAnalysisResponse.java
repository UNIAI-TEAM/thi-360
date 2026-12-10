package vn.unicom.thi360.attempt.analysis.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Schema(description = "Kết quả phân tích luyện thi của học viên theo kỳ thi, phạm vi và khoảng thời gian (R-8, R-9)")
public record PracticeAnalysisResponse(
        UUID analysisRunId,
        int ruleVersion,
        Instant computedAt,
        Instant rangeFrom,
        PracticeAnalysisFilters filters,
        PracticeAnalysisSummary summary,
        PracticeAnalysisLabel scopeLabel,
        boolean crossSubjectPriorityEnabled,
        List<PracticeAnalysisFocusItem> focusItems,
        List<PracticeAnalysisStrengthItem> strengthItems,
        List<PracticeAnalysisProgressPoint> progress,
        List<PracticeAnalysisFullScore> fullExamScores,
        List<PracticeAnalysisSubjectRow> subjectStats,
        List<PracticeAnalysisTopicRow> topicStats,
        List<PracticeAnalysisNotice> notices,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        PracticeAnalysisLevelView level,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        PracticeAnalysisExamLevel examLevel,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        List<PracticeAnalysisQuestionTypeStat> questionTypeStats,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        List<PracticeAnalysisDifficultyStat> difficultyStats,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        PracticeAnalysisStability stability,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        PracticeAnalysisTrend trend,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        PracticeAnalysisPracticePlan practicePlan) {

    public record PracticeAnalysisFilters(
            String selectedKindCode,
            UUID selectedSubjectItemId,
            String selectedRange,
            List<PracticeAnalysisKindOption> availableKinds,
            List<PracticeAnalysisSubjectOption> availableSubjects) {}

    public record PracticeAnalysisKindOption(
            String code,
            String nameVi,
            String nameEn,
            Instant latestFinishedAt) {}

    public record PracticeAnalysisSubjectOption(
            UUID subjectItemId,
            String code,
            String nameVi,
            String nameEn) {}

    public record PracticeAnalysisSummary(
            int attemptCount,
            int countableCount,
            int answeredCount,
            int correctCount,
            int partialCount,
            int wrongCount,
            int blankCount,
            Double completionRate,
            Double accuracyRate) {}

    public record PracticeAnalysisMissingStrand(
            String strandKey,
            String name,
            int actualCount,
            int requiredCount,
            int missingCount) {}

    public record PracticeAnalysisLabel(
            String code,
            int sampleQuestions,
            int requiredQuestions,
            int sampleAttempts,
            int requiredAttempts,
            int missingQuestions,
            int missingAttempts,
            List<PracticeAnalysisMissingStrand> missingStrands,
            boolean coverageUnknown,
            Double wilsonLower,
            Double wilsonUpper) {}

    public record PracticeAnalysisStrand(
            String strandKey,
            String name,
            String source,
            int sampleCount,
            int requiredCount,
            boolean covered) {}

    public record PracticeAnalysisBasisItem(
            UUID itemId,
            UUID attemptId,
            UUID questionId,
            String outcome,
            Instant answeredAt,
            List<String> leafNamesVi,
            List<String> leafNamesEn) {}

    public record PracticeAnalysisSuggestion(
            UUID entitlementId,
            UUID examId,
            String title,
            @Schema(allowableValues = {"SUBJECT", "PART", "FULL"})
            String scope,
            int remainingAttempts,
            Instant expiresAt,
            int attemptsTaken) {}

    public record PracticeAnalysisSuggestions(
            @Schema(allowableValues = {"EXAMS", "STOREFRONT"})
            String kind,
            List<PracticeAnalysisSuggestion> items,
            String storefrontKind) {}

    public record PracticeAnalysisFocusItem(
            String kind,
            UUID subjectItemId,
            String subjectCode,
            String subjectNameVi,
            String subjectNameEn,
            String subjectLabelCode,
            UUID topicItemId,
            String topicCode,
            String topicNameVi,
            String topicNameEn,
            PracticeAnalysisLabel label,
            int sampleQuestionCount,
            int sampleAttemptCount,
            int correctCount,
            int partialCount,
            int wrongCount,
            List<PracticeAnalysisBasisItem> basisItems,
            PracticeAnalysisSuggestions suggestions,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            PracticeAnalysisLevelView level,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            PracticeAnalysisPracticePlan practicePlan) {}

    public record PracticeAnalysisStrengthItem(
            String kind,
            UUID subjectItemId,
            String subjectCode,
            String subjectNameVi,
            String subjectNameEn,
            UUID topicItemId,
            String topicCode,
            String topicNameVi,
            String topicNameEn,
            PracticeAnalysisLabel label,
            int sampleQuestionCount,
            int sampleAttemptCount,
            int correctCount,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            PracticeAnalysisLevelView level) {}

    public record PracticeAnalysisMilestone(
            String targetKind,
            UUID targetId,
            String targetCode,
            String targetNameVi,
            String targetNameEn,
            String fromLabel,
            String toLabel) {}

    public record PracticeAnalysisProgressPoint(
            UUID attemptId,
            UUID examId,
            String examName,
            String attemptScope,
            Instant finishedAt,
            int countableCount,
            int answeredCount,
            int correctCount,
            int partialCount,
            int wrongCount,
            int blankCount,
            Double completionRate,
            Double accuracyRate,
            boolean noAnsweredItems,
            BigDecimal fullExamScore,
            BigDecimal fullExamScaleMax,
            List<PracticeAnalysisMilestone> milestones,
            List<PracticeAnalysisMilestone> topicMilestones) {}

    public record PracticeAnalysisFullScore(
            UUID attemptId,
            UUID examId,
            String examName,
            Instant finishedAt,
            BigDecimal displayScore,
            BigDecimal scaleMax) {}

    public record PracticeAnalysisSubjectRow(
            UUID subjectItemId,
            String subjectCode,
            String subjectNameVi,
            String subjectNameEn,
            boolean mandatory,
            String practiceStatus,
            int attemptCount,
            int countableCount,
            int answeredCount,
            int correctCount,
            int partialCount,
            int wrongCount,
            int blankCount,
            Double completionRate,
            Double accuracyRate,
            int sampleQuestionCount,
            int sampleAttemptCount,
            PracticeAnalysisLabel label,
            List<PracticeAnalysisStrand> strands,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            PracticeAnalysisLevelView level,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            PracticeAnalysisPracticePlan practicePlan) {}

    public record PracticeAnalysisTopicRow(
            UUID topicItemId,
            String topicCode,
            String topicNameVi,
            String topicNameEn,
            UUID chapterItemId,
            String chapterNameVi,
            String chapterNameEn,
            int attemptCount,
            int countableCount,
            int answeredCount,
            int correctCount,
            int partialCount,
            int wrongCount,
            int blankCount,
            Double completionRate,
            Double accuracyRate,
            int sampleQuestionCount,
            int sampleAttemptCount,
            PracticeAnalysisLabel label,
            List<PracticeAnalysisBasisItem> basisItems,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            PracticeAnalysisLevelView level,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            PracticeAnalysisPracticePlan practicePlan) {}

    public record PracticeAnalysisNotice(String code, Map<String, Object> params) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PracticeAnalysisLevelView(
            @Schema(allowableValues = {
                "EXCELLENT", "GOOD", "FAIR", "AVERAGE", "WEAK", "VERY_WEAK", "NOT_ENOUGH"
            })
            String code,
            @Schema(minimum = "0", maximum = "1")
            Double rate,
            @Schema(minimum = "0", maximum = "1")
            Double wilsonLower,
            @Schema(minimum = "0", maximum = "1")
            Double wilsonUpper) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PracticeAnalysisMissingSubject(
            UUID subjectItemId,
            String code,
            String nameVi,
            String nameEn,
            @Schema(allowableValues = {"NOT_ENOUGH", "NOT_PRACTICED"})
            String reason) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PracticeAnalysisExamLevel(
            PracticeAnalysisLevelView level,
            List<PracticeAnalysisMissingSubject> missingSubjects) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PracticeAnalysisQuestionTypeStat(
            @Schema(allowableValues = {
                "SINGLE_CHOICE", "MULTIPLE_CHOICE", "TRUE_FALSE",
                "SHORT_ANSWER", "CLOZE", "MATCHING", "ESSAY"
            })
            String questionType,
            int sampleQuestions,
            int correct,
            int partial,
            int wrong,
            @Schema(minimum = "0", maximum = "1")
            Double rate,
            PracticeAnalysisLevelView level,
            PracticeAnalysisLabel label,
            int missingQuestions) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PracticeAnalysisDifficultyStat(
            @Schema(allowableValues = {"NB", "TH", "VD", "VDC", "UNASSIGNED"})
            String levelCode,
            UUID levelItemId,
            String nameVi,
            String nameEn,
            int sampleQuestions,
            int correct,
            @Schema(minimum = "0", maximum = "1")
            double rate,
            PracticeAnalysisLevelView level) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PracticeAnalysisStability(
            @Schema(allowableValues = {"STEADY", "VARIABLE", "ERRATIC", "NOT_ENOUGH"})
            String code,
            @Schema(minimum = "0", maximum = "50")
            Double stdDevPoints,
            int attemptCount) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PracticeAnalysisTrend(
            @Schema(allowableValues = {"IMPROVING", "DECLINING", "FLAT", "NOT_ENOUGH"})
            String code,
            @Schema(minimum = "-100", maximum = "100")
            Double deltaPoints,
            int attemptCount) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PracticeAnalysisMissingStrandRef(
            String strandKey,
            String name,
            int missingCount) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PracticeAnalysisPracticePlan(
            @Schema(allowableValues = {"PRACTICE", "FILL_GAP"})
            String kind,
            Integer questionCount,
            @Schema(allowableValues = {"NB", "TH", "VD", "VDC"})
            String levelCode,
            @ArraySchema(schema = @Schema(
                    implementation = String.class,
                    allowableValues = {
                        "SINGLE_CHOICE", "MULTIPLE_CHOICE", "TRUE_FALSE",
                        "SHORT_ANSWER", "CLOZE", "MATCHING", "ESSAY"
                    }))
            List<String> questionTypes,
            Integer missingQuestions,
            Integer missingAttempts,
            List<PracticeAnalysisMissingStrandRef> missingStrands,
            boolean coverageUnknown) {}
}
