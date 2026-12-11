package vn.unicom.thi360.attempt.spi;

import java.math.BigDecimal;
import java.util.Objects;

public record DraftCriterion(String id, BigDecimal points, String reason) {

    public DraftCriterion {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(points, "points must not be null");
    }
}
