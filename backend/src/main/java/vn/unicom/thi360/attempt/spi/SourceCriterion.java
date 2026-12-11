package vn.unicom.thi360.attempt.spi;

import java.math.BigDecimal;
import java.util.Objects;

public record SourceCriterion(String id, String description, BigDecimal max) {

    public SourceCriterion {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(max, "max must not be null");
    }
}
