package vn.unicom.thi360.attempt.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Schema(name = "GradingItemDetailResponse", description = "Chi tiết câu tự luận cần chấm theo đúng phiên bản đã phát (ẩn danh học viên)")
public record GradingItemDetailResponse(
        UUID itemId,
        UUID attemptId,
        UUID examId,
        String examName,
        String examKindCode,
        String partCode,
        String partName,
        Integer displayNo,
        Instant submittedAt,
        boolean regrading,
        UUID questionId,
        int questionVersionNo,
        BigDecimal pointsMax,
        GradingQueueState state,
        String content,
        String passage,
        String answerHtml,
        int wordCount,
        Integer wordLimit,
        String gradingGuide,
        List<RubricCriterionView> rubric,
        String sampleAnswer,
        EssayGradeView activeGrade,
        List<EssayGradeView> history,
        @Schema(nullable = true) AssignmentView assignment,
        @Schema(nullable = true) AiDraftView aiDraft,
        @Schema(nullable = true) Boolean canRunAi,
        @Schema(nullable = true) RegradeStatusView regrade) {

    public GradingItemDetailResponse(
            UUID itemId,
            UUID attemptId,
            UUID examId,
            String examName,
            String examKindCode,
            String partCode,
            String partName,
            Integer displayNo,
            Instant submittedAt,
            boolean regrading,
            UUID questionId,
            int questionVersionNo,
            BigDecimal pointsMax,
            GradingQueueState state,
            String content,
            String passage,
            String answerHtml,
            int wordCount,
            Integer wordLimit,
            String gradingGuide,
            List<RubricCriterionView> rubric,
            String sampleAnswer,
            EssayGradeView activeGrade,
            List<EssayGradeView> history) {
        this(
                itemId,
                attemptId,
                examId,
                examName,
                examKindCode,
                partCode,
                partName,
                displayNo,
                submittedAt,
                regrading,
                questionId,
                questionVersionNo,
                pointsMax,
                state,
                content,
                passage,
                answerHtml,
                wordCount,
                wordLimit,
                gradingGuide,
                rubric,
                sampleAnswer,
                activeGrade,
                history,
                null,
                null,
                null,
                null);
    }

    @Schema(name = "GradingRubricCriterionView")
    public record RubricCriterionView(
            String id,
            String description,
            BigDecimal points,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(nullable = true)
            BigDecimal max) {

        public RubricCriterionView(String id, String description, BigDecimal points) {
            this(id, description, points, null);
        }
    }

    @Schema(name = "GradingAssignmentView")
    public record AssignmentView(
            @Schema(nullable = true) GradingAssigneeRef assignee,
            Instant dueAt,
            boolean overdue,
            String round,
            long version) {}

    @Schema(name = "GradingAiDraftCriterionView")
    public record AiDraftCriterionView(
            String id,
            String description,
            BigDecimal points,
            BigDecimal max,
            String reason) {}

    @Schema(name = "GradingAiDraftView")
    public record AiDraftView(
            String state,
            @Schema(nullable = true) String decision,
            @Schema(nullable = true) String failure,
            @Schema(nullable = true) List<AiDraftCriterionView> criteria,
            @Schema(nullable = true) BigDecimal points,
            @Schema(nullable = true) String summary,
            @Schema(nullable = true) String confidence,
            @Schema(nullable = true) Instant publishedAt) {}

    @Schema(name = "GradingLastRegradeRequestView")
    public record LastRegradeRequestView(
            String state,
            @Schema(nullable = true) String rejectReason) {}

    @Schema(name = "GradingRegradeStatusView")
    public record RegradeStatusView(
            @Schema(nullable = true) UUID openCaseId,
            @Schema(nullable = true) LastRegradeRequestView lastRequest) {}
}
