package vn.unicom.thi360.attempt.analysis.api;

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
        List<PracticeAnalysisNotice> notices) {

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
            PracticeAnalysisSuggestions suggestions) {}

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
            int correctCount) {}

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
            List<PracticeAnalysisStrand> strands) {}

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
            List<PracticeAnalysisBasisItem> basisItems) {}

    public record PracticeAnalysisNotice(String code, Map<String, Object> params) {}
}
