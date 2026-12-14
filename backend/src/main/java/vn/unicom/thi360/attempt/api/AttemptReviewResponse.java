package vn.unicom.thi360.attempt.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Schema(
        name = "AttemptReviewResponse",
        description = "Xem lại bài làm gồm đáp án, lời giải và nhận xét tự luận đã chấm")
public record AttemptReviewResponse(
        UUID attemptId,
        AttemptState state,
        String selectedPartCode,
        List<ReviewPartView> parts,
        List<ReviewItemView> items,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(
                description = "Thông tin hiển thị quy tắc chấm trọn câu và nhãn kéo thả; không có với kỳ thi chấm thông thường",
                nullable = true)
        ScoringPresentation scoringPresentation) {

    @Schema(name = "AttemptReviewPart")
    public record ReviewPartView(
            UUID partId,
            String partCode,
            String partName,
            int ord,
            String state,
            boolean pendingReview,
            BigDecimal score,
            BigDecimal maxScore) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptReviewItem")
    public record ReviewItemView(
            UUID itemId,
            UUID partId,
            String partCode,
            UUID parentItemId,
            Integer displayNo,
            int ord,
            int unitCount,
            String sectionId,
            String componentCode,
            QuestionType questionType,
            String content,
            List<ReviewAttachmentView> attachments,
            ReviewQuestionBody body,
            AnswerValue studentAnswer,
            List<String> optionOrder,
            BigDecimal pointsMax,
            BigDecimal earnedPoints,
            ItemOutcome outcome,
            boolean flagged,
            ReviewGradingDetail gradingDetail,
            ReviewExpectedAnswer expectedAnswer,
            String solution,
            ReviewEssayFeedback essayFeedback,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(nullable = true)
            AttemptResultResponse.PreliminaryItemView preliminary) {

        public ReviewItemView(
                UUID itemId,
                UUID partId,
                String partCode,
                UUID parentItemId,
                Integer displayNo,
                int ord,
                int unitCount,
                String sectionId,
                String componentCode,
                QuestionType questionType,
                String content,
                List<ReviewAttachmentView> attachments,
                ReviewQuestionBody body,
                AnswerValue studentAnswer,
                List<String> optionOrder,
                BigDecimal pointsMax,
                BigDecimal earnedPoints,
                ItemOutcome outcome,
                boolean flagged,
                ReviewGradingDetail gradingDetail,
                ReviewExpectedAnswer expectedAnswer,
                String solution,
                ReviewEssayFeedback essayFeedback) {
            this(
                    itemId,
                    partId,
                    partCode,
                    parentItemId,
                    displayNo,
                    ord,
                    unitCount,
                    sectionId,
                    componentCode,
                    questionType,
                    content,
                    attachments,
                    body,
                    studentAnswer,
                    optionOrder,
                    pointsMax,
                    earnedPoints,
                    outcome,
                    flagged,
                    gradingDetail,
                    expectedAnswer,
                    solution,
                    essayFeedback,
                    null);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(
            name = "ReviewGradingDetail",
            description = "Chi tiết chấm điểm theo từng ý/ô/cặp của câu hỏi (không chứa nhận xét hay tiêu chí tự luận)")
    public record ReviewGradingDetail(
            String itemType,
            Integer childCount,
            String selectedOptionId,
            String scoringRule,
            Integer selectedCount,
            Integer correctSelectedCount,
            Integer wrongSelectedCount,
            Integer totalExpectedCount,
            Boolean normalizedMatch,
            Integer correctUnitCount,
            Integer wrongUnitCount,
            Integer blankUnitCount,
            List<ReviewClozeBlankResult> blankResults,
            String scoringMethod,
            Integer matchedCount,
            Integer statementCount,
            List<ReviewStatementResult> statementResults,
            Boolean reuseRight,
            Integer pairCount,
            List<ReviewMatchingPairResult> pairResults,
            Boolean blankEssay,
            Integer wordCount) {}

    @Schema(name = "ReviewClozeBlankResult")
    public record ReviewClozeBlankResult(
            String id, ItemOutcome outcome, BigDecimal pointsEarned, BigDecimal pointsMax) {}

    @Schema(name = "ReviewStatementResult")
    public record ReviewStatementResult(String id, boolean answered, boolean matched) {}

    @Schema(name = "ReviewMatchingPairResult")
    public record ReviewMatchingPairResult(
            String leftId,
            boolean matched,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(nullable = true)
            BigDecimal pointsEarned) {}

    @Schema(name = "AttemptReviewAttachment")
    public record ReviewAttachmentView(UUID id, String name, String mime, String downloadUrl) {}

    @Schema(name = "AttemptReviewQuestionBody")
    public record ReviewQuestionBody(
            String passage,
            List<ReviewOptionView> options,
            String scoringRule,
            String inputHint,
            String answerFormat,
            List<ReviewClozeBlankView> blanks,
            List<ReviewStatementView> statements,
            List<ReviewMatchingSideView> left,
            List<ReviewMatchingSideView> right,
            Boolean reuseRight,
            Integer wordLimit) {}

    @Schema(name = "AttemptReviewOption")
    public record ReviewOptionView(String id, String content) {}

    @Schema(name = "AttemptReviewClozeBlank")
    public record ReviewClozeBlankView(String id) {}

    @Schema(name = "AttemptReviewStatement")
    public record ReviewStatementView(String id, String content) {}

    @Schema(name = "AttemptReviewMatchingSide")
    public record ReviewMatchingSideView(String id, String content) {}

    @Schema(name = "AttemptReviewExpectedAnswer")
    public record ReviewExpectedAnswer(
            List<String> expectedOptionIds,
            List<String> acceptedTexts,
            List<ReviewClozeKey> clozeKeys,
            List<ReviewTrueFalseKey> trueFalseKeys,
            List<ReviewMatchingKey> matchingKeys) {}

    @Schema(name = "AttemptReviewClozeKey")
    public record ReviewClozeKey(String blankId, List<String> acceptedTexts) {}

    @Schema(name = "AttemptReviewTrueFalseKey")
    public record ReviewTrueFalseKey(String statementId, Boolean expected) {}

    @Schema(name = "AttemptReviewMatchingKey")
    public record ReviewMatchingKey(String leftId, String rightId) {}

    @Schema(name = "AttemptReviewEssayFeedback")
    public record ReviewEssayFeedback(
            BigDecimal points,
            String comment,
            List<ReviewEssayCriterionScore> criteria) {}

    @Schema(name = "AttemptReviewEssayCriterionScore")
    public record ReviewEssayCriterionScore(
            String id,
            BigDecimal points,
            String comment,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(nullable = true)
            BigDecimal max,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(nullable = true)
            String name) {

        public ReviewEssayCriterionScore(String id, BigDecimal points, String comment) {
            this(id, points, comment, null, null);
        }

        public ReviewEssayCriterionScore(String id, BigDecimal points, String comment, BigDecimal max) {
            this(id, points, comment, max, null);
        }
    }
}
