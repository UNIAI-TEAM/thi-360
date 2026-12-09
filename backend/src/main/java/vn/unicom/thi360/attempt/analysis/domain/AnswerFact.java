package vn.unicom.thi360.attempt.analysis.domain;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.attempt.domain.ItemOutcome;

public record AnswerFact(
        UUID itemId,
        UUID attemptId,
        UUID questionId,
        int questionVersionNo,
        UUID subjectItemId,
        ItemOutcome outcome,
        Instant answerReceivedAt,
        Instant attemptFinishedAt,
        List<UUID> issuedMapidIds) {

    public static final Comparator<AnswerFact> FIRST_ANSWER_ORDER = Comparator
            .comparing(AnswerFact::effectiveAnsweredAt)
            .thenComparing(AnswerFact::attemptFinishedAt)
            .thenComparing(AnswerFact::itemId);

    public AnswerFact {
        Objects.requireNonNull(itemId, "itemId must not be null");
        Objects.requireNonNull(attemptId, "attemptId must not be null");
        Objects.requireNonNull(questionId, "questionId must not be null");
        Objects.requireNonNull(outcome, "outcome must not be null");
        Objects.requireNonNull(attemptFinishedAt, "attemptFinishedAt must not be null");
        if (outcome == ItemOutcome.PENDING_REVIEW) {
            throw new IllegalArgumentException("PENDING_REVIEW items are not countable");
        }
        issuedMapidIds = issuedMapidIds == null ? List.of() : List.copyOf(issuedMapidIds);
    }

    public Instant effectiveAnsweredAt() {
        return answerReceivedAt != null ? answerReceivedAt : attemptFinishedAt;
    }

    public boolean isAnswered() {
        return outcome != ItemOutcome.BLANK;
    }
}
