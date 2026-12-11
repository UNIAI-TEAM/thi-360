package vn.unicom.thi360.attempt.spi;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

public record DraftResult(
        List<DraftCriterion> criteria,
        BigDecimal points,
        String summary,
        DraftConfidence confidence) {

    public DraftResult {
        criteria = criteria == null ? List.of() : List.copyOf(criteria);
        Objects.requireNonNull(points, "points must not be null");
        Objects.requireNonNull(confidence, "confidence must not be null");
    }
}
