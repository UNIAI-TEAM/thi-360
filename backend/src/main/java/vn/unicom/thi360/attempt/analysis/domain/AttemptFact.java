package vn.unicom.thi360.attempt.analysis.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.attempt.domain.AttemptState;

public record AttemptFact(
        UUID attemptId,
        UUID examId,
        int examVersionNo,
        String examName,
        String examKindCode,
        String scope,
        UUID subjectItemId,
        UUID grantId,
        AttemptState state,
        Instant finishedAt,
        BigDecimal displayScore,
        BigDecimal maxScore,
        BigDecimal scaleMax,
        Set<UUID> inScopeSubjectItemIds,
        List<AnswerFact> items) {

    public static final Comparator<AttemptFact> CHRONOLOGICAL_ORDER = Comparator
            .comparing(AttemptFact::finishedAt)
            .thenComparing(AttemptFact::attemptId);

    public AttemptFact {
        Objects.requireNonNull(attemptId, "attemptId must not be null");
        Objects.requireNonNull(examId, "examId must not be null");
        Objects.requireNonNull(examKindCode, "examKindCode must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(finishedAt, "finishedAt must not be null");
        items = items == null ? List.of() : List.copyOf(items);
        Set<UUID> subjects = new LinkedHashSet<>();
        if (inScopeSubjectItemIds != null) {
            subjects.addAll(inScopeSubjectItemIds);
        }
        if (subjectItemId != null) {
            subjects.add(subjectItemId);
        }
        for (AnswerFact item : items) {
            if (item.subjectItemId() != null) {
                subjects.add(item.subjectItemId());
            }
        }
        inScopeSubjectItemIds = Set.copyOf(subjects);
    }

    public boolean isFullScope() {
        return "FULL".equals(scope);
    }

    public boolean includesSubject(UUID targetSubjectItemId) {
        return targetSubjectItemId == null || inScopeSubjectItemIds.contains(targetSubjectItemId);
    }
}
