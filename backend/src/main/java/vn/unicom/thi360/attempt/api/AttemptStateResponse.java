package vn.unicom.thi360.attempt.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import vn.unicom.thi360.attempt.domain.AbortReason;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.AttemptTiming;
import vn.unicom.thi360.attempt.domain.AudioEndReason;
import vn.unicom.thi360.attempt.domain.AudioPlayState;
import vn.unicom.thi360.attempt.domain.NavigationMode;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Trạng thái đầy đủ hoặc rút gọn của lượt thi cho giao diện làm bài (LT §7.1)")
public record AttemptStateResponse(
        @Schema(description = "Giờ máy chủ hiện tại", requiredMode = Schema.RequiredMode.REQUIRED)
        Instant serverNow,
        @Schema(description = "Id lượt thi", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID attemptId,
        @Schema(description = "Trạng thái lượt thi", requiredMode = Schema.RequiredMode.REQUIRED)
        AttemptState state,
        @Schema(description = "Lý do hủy khi state là ABORTED", nullable = true)
        AbortReason abortReason,
        @Schema(description = "Có thể bắt đầu lại (true khi ABORTED)", nullable = true)
        Boolean retryable,
        @Schema(nullable = true) UUID examId,
        @Schema(nullable = true) Integer examVersionNo,
        @Schema(nullable = true) String examName,
        @Schema(nullable = true) String examKindCode,
        @Schema(nullable = true) String scope,
        @Schema(nullable = true) String partCode,
        @Schema(nullable = true) AttemptTiming timing,
        @Schema(nullable = true) NavigationMode navigationMode,
        @Schema(nullable = true) Integer attemptNo,
        @Schema(nullable = true) Map<String, Object> choices,
        @Schema(nullable = true) Instant startedAt,
        @Schema(nullable = true) Instant deadlineAt,
        @Schema(nullable = true) Map<String, Object> lastPosition,
        @Schema(nullable = true) BigDecimal maxScore,
        @Schema(description = "Chính sách nghe khi đề có audio; không có khi STARTING hoặc ABORTED", nullable = true)
        AudioPolicyView audioPolicy,
        @Schema(description = "Trạng thái phát từng tệp audio của lượt thi; không có khi STARTING hoặc ABORTED", nullable = true)
        List<AttemptAudioPlayView> audioPlays,
        @Schema(description = "Các phần của lượt thi; không có khi STARTING hoặc ABORTED", nullable = true)
        List<AttemptPartStateView> parts,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(
                description = "Thông tin hiển thị quy tắc chấm trọn câu và nhãn kéo thả; không có khi STARTING, ABORTED hoặc kỳ thi chấm thông thường",
                nullable = true)
        ScoringPresentation scoringPresentation,
        @Schema(description = "Chỗ thiếu nguồn khi abortReason là GENERATION_FAILED và bộ sinh khoanh được (R-11); "
                + "không có trong mọi trường hợp khác", nullable = true)
        StartAttemptResponse.Shortage shortage) {

    public AttemptStateResponse {
        audioPlays = audioPlays == null ? null : List.copyOf(audioPlays);
        parts = parts == null ? null : List.copyOf(parts);
    }

    public AttemptStateResponse(
            Instant serverNow,
            UUID attemptId,
            AttemptState state,
            AbortReason abortReason,
            Boolean retryable,
            UUID examId,
            Integer examVersionNo,
            String examName,
            String examKindCode,
            String scope,
            String partCode,
            AttemptTiming timing,
            NavigationMode navigationMode,
            Integer attemptNo,
            Map<String, Object> choices,
            Instant startedAt,
            Instant deadlineAt,
            Map<String, Object> lastPosition,
            BigDecimal maxScore,
            AudioPolicyView audioPolicy,
            List<AttemptAudioPlayView> audioPlays,
            List<AttemptPartStateView> parts,
            ScoringPresentation scoringPresentation) {
        this(serverNow, attemptId, state, abortReason, retryable, examId, examVersionNo, examName, examKindCode,
                scope, partCode, timing, navigationMode, attemptNo, choices, startedAt, deadlineAt, lastPosition,
                maxScore, audioPolicy, audioPlays, parts, scoringPresentation, null);
    }

    public static AttemptStateResponse starting(UUID attemptId, Instant serverNow) {
        return new AttemptStateResponse(
                serverNow,
                attemptId,
                AttemptState.STARTING,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    public static AttemptStateResponse aborted(
            UUID attemptId, Instant serverNow, AbortReason abortReason) {
        return aborted(attemptId, serverNow, abortReason, null);
    }

    public static AttemptStateResponse aborted(
            UUID attemptId, Instant serverNow, AbortReason abortReason, StartAttemptResponse.Shortage shortage) {
        return new AttemptStateResponse(
                serverNow,
                attemptId,
                AttemptState.ABORTED,
                abortReason,
                Boolean.TRUE,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                shortage);
    }

    public record AudioPolicyView(int maxPlays, boolean seekable) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AttemptAudioPlayView(
            UUID assetId,
            UUID partId,
            long durationMs,
            int playsUsed,
            int playsLeft,
            AudioPlayState state,
            @Schema(nullable = true) AudioEndReason endReason,
            @Schema(nullable = true) UUID playId,
            long positionMs) {}

    public record AttemptAttachmentView(
            UUID assetId, String fileName, String mime, String url) {}

    @Schema(
            name = "AttemptDisplaySegmentView",
            description = "Phân đoạn hiển thị của phần thi đọc từ bản chụp phiên bản đã công bố (BS §17.3)")
    public record AttemptDisplaySegmentView(
            String code,
            String name,
            Integer fromPosition,
            Integer toPosition,
            Integer commandCount,
            BigDecimal maxPoints) {}

    public record AttemptPartStateView(
            UUID partId,
            String partCode,
            String partName,
            int ord,
            PartState state,
            Integer durationMinutes,
            Integer questionCount,
            BigDecimal maxPoints,
            Instant startedAt,
            Instant deadlineAt,
            Instant closedAt,
            Map<String, Object> choice,
            Instant choiceDeadlineAt,
            List<AttemptItemView> items,
            @JsonInclude(JsonInclude.Include.NON_EMPTY)
                    List<AttemptDisplaySegmentView> displaySegments) {
        public AttemptPartStateView {
            items = items == null ? List.of() : List.copyOf(items);
            displaySegments = displaySegments == null ? List.of() : List.copyOf(displaySegments);
        }

        public AttemptPartStateView(
                UUID partId,
                String partCode,
                String partName,
                int ord,
                PartState state,
                Integer durationMinutes,
                Integer questionCount,
                BigDecimal maxPoints,
                Instant startedAt,
                Instant deadlineAt,
                Instant closedAt,
                Map<String, Object> choice,
                Instant choiceDeadlineAt,
                List<AttemptItemView> items) {
            this(
                    partId,
                    partCode,
                    partName,
                    ord,
                    state,
                    durationMinutes,
                    questionCount,
                    maxPoints,
                    startedAt,
                    deadlineAt,
                    closedAt,
                    choice,
                    choiceDeadlineAt,
                    items,
                    List.of());
        }
    }

    public record AttemptItemView(
            UUID itemId,
            UUID parentItemId,
            Integer displayNo,
            int unitCount,
            QuestionType questionType,
            BigDecimal points,
            String sectionId,
            String componentCode,
            String blockId,
            List<String> optionOrder,
            boolean flagged,
            long answerSeq,
            AnswerValue answer,
            String content,
            AttemptQuestionBody questionBody,
            List<AttemptAttachmentView> attachments) {
        public AttemptItemView {
            optionOrder = optionOrder == null ? List.of() : List.copyOf(optionOrder);
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
        }
    }
}
