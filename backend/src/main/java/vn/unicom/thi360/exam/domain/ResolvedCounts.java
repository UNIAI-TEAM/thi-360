package vn.unicom.thi360.exam.domain;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Questions each group of one section takes ({@link BlockCounts#resolve}). {@code of} is null for an unknown group or
 * a count the structure leaves undetermined; {@code allocated} is their sum, null when any is undetermined.
 * {@code percentState} is set only for the {@link RowForm#PERCENT} form.
 */
public record ResolvedCounts(Map<String, Integer> counts, Integer allocated, RowForm form, PercentState percentState) {
    public ResolvedCounts {
        counts = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(counts));
    }

    public Integer of(String blockId) {
        return counts.get(blockId);
    }

    /** Sum of the {@code questionPercent} of the rows; the rows convert only when it is exactly 100. */
    public record PercentState(BigDecimal total) {
        public boolean complete() {
            return total.compareTo(BigDecimal.valueOf(100)) == 0;
        }
    }
}
