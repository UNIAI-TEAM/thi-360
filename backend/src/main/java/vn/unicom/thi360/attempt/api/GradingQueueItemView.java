package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Schema(name = "GradingQueueItemView", description = "Một câu tự luận trong hàng chờ chấm (ẩn danh hoàn toàn thông tin học viên)")
public record GradingQueueItemView(
        UUID itemId,
        UUID attemptId,
        UUID examId,
        String examName,
        String examKindCode,
        String partCode,
        String partName,
        Integer displayNo,
        BigDecimal pointsMax,
        Instant submittedAt,
        GradingQueueState state,
        boolean regrading,
        UUID graderId,
        String graderName,
        boolean claimExpired,
        Instant claimedAt,
        Instant lastActivityAt,
        Instant finalizedAt,
        BigDecimal earnedPoints,
        @Schema(nullable = true) GradingAssigneeRef assignee,
        @Schema(nullable = true) Instant dueAt,
        @Schema(nullable = true) Boolean overdue,
        @Schema(nullable = true) QueueAiSummary ai) {

    public GradingQueueItemView(
            UUID itemId,
            UUID attemptId,
            UUID examId,
            String examName,
            String examKindCode,
            String partCode,
            String partName,
            Integer displayNo,
            BigDecimal pointsMax,
            Instant submittedAt,
            GradingQueueState state,
            boolean regrading,
            UUID graderId,
            String graderName,
            boolean claimExpired,
            Instant claimedAt,
            Instant lastActivityAt,
            Instant finalizedAt,
            BigDecimal earnedPoints) {
        this(
                itemId,
                attemptId,
                examId,
                examName,
                examKindCode,
                partCode,
                partName,
                displayNo,
                pointsMax,
                submittedAt,
                state,
                regrading,
                graderId,
                graderName,
                claimExpired,
                claimedAt,
                lastActivityAt,
                finalizedAt,
                earnedPoints,
                null,
                null,
                null,
                null);
    }

    @Schema(name = "GradingQueueAiSummary")
    public record QueueAiSummary(String state, BigDecimal points, String confidence) {}
}
