package vn.unicom.thi360.attempt.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EndReason;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(
        name = "AttemptResultResponse",
        description = "Kết quả lượt thi của học viên (LT §10.1, F14–F16, F20; không chứa đáp án hay hướng dẫn chấm)")
public record AttemptResultResponse(
        UUID attemptId,
        @Schema(description = "Official grade revision shown for this attempt", nullable = true) UUID officialRevisionId,
        UUID examId,
        int examVersionNo,
        String examName,
        String examKindCode,
        String scope,
        String partCode,
        String partName,
        String subjectCode,
        Map<String, AttemptChoiceSummary> choices,
        Integer attemptNo,
        AttemptState state,
        boolean regrading,
        String regradingLabel,
        String pendingReviewLabel,
        String statusMessage,
        EndReason endReason,
        Instant startedAt,
        Instant finishedAt,
        Instant gradedAt,
        String practiceScoring,
        BigDecimal rawScore,
        BigDecimal displayScore,
        BigDecimal rawMaxScore,
        BigDecimal scaleMax,
        String scoreLabel,
        @Schema(description = "Ghi chú cố định dưới điểm luyện tập V-ACT (BS §3)", nullable = true)
                String practiceScoreNote,
        boolean reviewAvailable,
        String faultFlag,
        String faultReason,
        boolean compensated,
        String faultMessage,
        UnitStatsView statistics,
        List<PartResultView> parts,
        List<SubjectResultView> subjects,
        List<VactComponentView> vactComponents,
        List<SegmentResultView> segments,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(
                description = "Thông tin hiển thị quy tắc chấm trọn câu và nhãn kéo thả; không có với kỳ thi chấm thông thường",
                nullable = true)
        ScoringPresentation scoringPresentation,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(
                description = "Đánh giá năng lực cho riêng lượt thi này (R-17); vắng mặt khi lượt lỗi hoặc chưa có câu đã chấm",
                nullable = true)
        AttemptEvaluationView evaluation,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(
                description = "Điểm sơ bộ của AI cho các câu tự luận còn chờ chấm (R-3)",
                nullable = true)
        PreliminaryResultView preliminary,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(
                description = "Còn câu tự luận đang có tác vụ AI chấm nháp chạy nền (R-8)",
                nullable = true)
        Boolean essayAiPending,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(
                description = "Trạng thái và điều kiện gửi phúc khảo của lượt thi (R-14)",
                nullable = true)
        AppealStatusView appeal) {

    public AttemptResultResponse(
            UUID attemptId,
            UUID officialRevisionId,
            UUID examId,
            int examVersionNo,
            String examName,
            String examKindCode,
            String scope,
            String partCode,
            String partName,
            String subjectCode,
            Map<String, AttemptChoiceSummary> choices,
            Integer attemptNo,
            AttemptState state,
            boolean regrading,
            String regradingLabel,
            String pendingReviewLabel,
            String statusMessage,
            EndReason endReason,
            Instant startedAt,
            Instant finishedAt,
            Instant gradedAt,
            String practiceScoring,
            BigDecimal rawScore,
            BigDecimal displayScore,
            BigDecimal rawMaxScore,
            BigDecimal scaleMax,
            String scoreLabel,
            String practiceScoreNote,
            boolean reviewAvailable,
            String faultFlag,
            String faultReason,
            boolean compensated,
            String faultMessage,
            UnitStatsView statistics,
            List<PartResultView> parts,
            List<SubjectResultView> subjects,
            List<VactComponentView> vactComponents,
            List<SegmentResultView> segments,
            ScoringPresentation scoringPresentation,
            AttemptEvaluationView evaluation) {
        this(
                attemptId,
                officialRevisionId,
                examId,
                examVersionNo,
                examName,
                examKindCode,
                scope,
                partCode,
                partName,
                subjectCode,
                choices,
                attemptNo,
                state,
                regrading,
                regradingLabel,
                pendingReviewLabel,
                statusMessage,
                endReason,
                startedAt,
                finishedAt,
                gradedAt,
                practiceScoring,
                rawScore,
                displayScore,
                rawMaxScore,
                scaleMax,
                scoreLabel,
                practiceScoreNote,
                reviewAvailable,
                faultFlag,
                faultReason,
                compensated,
                faultMessage,
                statistics,
                parts,
                subjects,
                vactComponents,
                segments,
                scoringPresentation,
                evaluation,
                null,
                null,
                null);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptResultUnitStats")
    public record UnitStatsView(
            int correctCount,
            int partialCount,
            int wrongCount,
            int blankCount,
            int pendingReviewCount,
            int totalCount) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptResultPart")
    public record PartResultView(
            UUID partId,
            String partCode,
            String partName,
            int ord,
            boolean skipped,
            boolean pendingReview,
            BigDecimal score,
            BigDecimal maxScore,
            UnitStatsView stats) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptResultSubject")
    public record SubjectResultView(
            String code,
            String name,
            boolean pendingReview,
            BigDecimal score,
            BigDecimal maxScore,
            UnitStatsView stats) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptResultVactSubsection")
    public record VactSubsectionView(
            String sectionId,
            String label,
            int questionCount,
            int correctCount,
            int partialCount,
            int wrongCount,
            int blankCount,
            int totalCount,
            @Schema(description = "Tỷ lệ đúng (0–100%)")
                    BigDecimal correctRate) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptResultVactComponent")
    public record VactComponentView(
            String componentCode,
            String name,
            int correctCount,
            int partialCount,
            int wrongCount,
            int blankCount,
            int totalCount,
            @Schema(description = "Tỷ lệ đúng (0–100%)")
                    BigDecimal correctRate,
            List<VactSubsectionView> subsections) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(
            name = "AttemptResultSegment",
            description = "Kết quả theo phân đoạn hiển thị của bài thi (BS §17.3, AT-7)")
    public record SegmentResultView(
            String code,
            String name,
            String partCode,
            int fromPosition,
            int toPosition,
            boolean pendingReview,
            BigDecimal score,
            BigDecimal maxPoints,
            UnitStatsView stats) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptEvaluationLevel")
    public record AttemptLevelView(
            @Schema(allowableValues = {
                "EXCELLENT", "GOOD", "FAIR", "AVERAGE", "WEAK", "VERY_WEAK", "NOT_ENOUGH"
            })
            String code,
            @Schema(minimum = "0", maximum = "1")
            Double rate) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptEvaluationQuestionTypeStat")
    public record AttemptQuestionTypeStatView(
            @Schema(allowableValues = {
                "SINGLE_CHOICE", "MULTIPLE_CHOICE", "TRUE_FALSE",
                "SHORT_ANSWER", "CLOZE", "MATCHING", "ESSAY"
            })
            String questionType,
            int total,
            int correct,
            int partial,
            int wrong,
            int blank,
            @Schema(minimum = "0", maximum = "1")
            double rate,
            AttemptLevelView level) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptEvaluationDifficultyStat")
    public record AttemptDifficultyStatView(
            @Schema(allowableValues = {"NB", "TH", "VD", "VDC", "UNASSIGNED"})
            String levelCode,
            UUID levelItemId,
            String nameVi,
            String nameEn,
            int total,
            int correct,
            int partial,
            int wrong,
            int blank,
            @Schema(minimum = "0", maximum = "1")
            double rate,
            AttemptLevelView level) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(
            name = "AttemptEvaluation",
            description = "Đánh giá năng lực cho riêng lượt thi này (R-17, R-18; không có nhãn Wilson hay cận Wilson)")
    public record AttemptEvaluationView(
            AttemptLevelView level,
            @Schema(minimum = "0", maximum = "1")
            double rate,
            int correct,
            int partial,
            int wrong,
            int blank,
            int pendingReview,
            List<AttemptQuestionTypeStatView> questionTypeStats,
            List<AttemptDifficultyStatView> difficultyStats) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptPreliminaryCriterion")
    public record PreliminaryCriterionView(
            String id,
            String name,
            BigDecimal points,
            BigDecimal max,
            String reason) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptPreliminaryItem")
    public record PreliminaryItemView(
            UUID itemId,
            Integer number,
            BigDecimal points,
            BigDecimal max,
            List<PreliminaryCriterionView> criteria,
            String summary) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptPreliminaryTotal")
    public record PreliminaryTotalView(
            BigDecimal rawScore,
            BigDecimal displayScore,
            BigDecimal scaleMax) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptPreliminaryResult")
    public record PreliminaryResultView(
            List<PreliminaryItemView> items,
            @Schema(nullable = true) PreliminaryTotalView total) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptOpenAppeal")
    public record OpenAppealView(String state) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptLastAppeal")
    public record LastAppealView(
            String state,
            @Schema(nullable = true) String rejectReason,
            @Schema(nullable = true) BigDecimal before,
            @Schema(nullable = true) BigDecimal after) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptAppealStatus")
    public record AppealStatusView(
            boolean canSubmit,
            @Schema(nullable = true) Instant windowEndsAt,
            int remaining,
            @Schema(nullable = true) OpenAppealView openCase,
            @Schema(nullable = true) LastAppealView last) {}
}
