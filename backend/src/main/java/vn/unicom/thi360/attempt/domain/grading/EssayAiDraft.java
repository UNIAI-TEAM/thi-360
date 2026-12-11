package vn.unicom.thi360.attempt.domain.grading;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

public record EssayAiDraft(
        List<CriterionDraft> criteria,
        BigDecimal points,
        String summary,
        Confidence confidence) {

    public EssayAiDraft {
        criteria = criteria == null ? List.of() : List.copyOf(criteria);
        Objects.requireNonNull(points, "points must not be null");
        Objects.requireNonNull(confidence, "confidence must not be null");
    }

    public record CriterionDraft(String id, BigDecimal points, String reason) {
        public CriterionDraft {
            Objects.requireNonNull(id, "id must not be null");
            Objects.requireNonNull(points, "points must not be null");
        }
    }

    public enum Confidence {
        HIGH,
        MEDIUM,
        LOW
    }
}
