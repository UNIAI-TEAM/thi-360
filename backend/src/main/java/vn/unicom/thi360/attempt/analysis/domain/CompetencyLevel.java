package vn.unicom.thi360.attempt.analysis.domain;

import java.util.Optional;

public enum CompetencyLevel {
    EXCELLENT,
    GOOD,
    FAIR,
    AVERAGE,
    WEAK,
    VERY_WEAK;

    public static Optional<CompetencyLevel> of(int correct, int total) {
        if (total < 0) {
            throw new IllegalArgumentException("total must be non-negative: " + total);
        }
        if (total == 0) {
            if (correct != 0) {
                throw new IllegalArgumentException("correct must be 0 when total is 0: " + correct);
            }
            return Optional.empty();
        }
        if (correct < 0 || correct > total) {
            throw new IllegalArgumentException(
                    "correct must be in [0, total]: correct=" + correct + ", total=" + total);
        }
        long scaled = (long) correct * 100L;
        long totalLong = total;
        if (scaled >= 90L * totalLong) {
            return Optional.of(EXCELLENT);
        }
        if (scaled >= 80L * totalLong) {
            return Optional.of(GOOD);
        }
        if (scaled >= 65L * totalLong) {
            return Optional.of(FAIR);
        }
        if (scaled >= 50L * totalLong) {
            return Optional.of(AVERAGE);
        }
        if (scaled >= 30L * totalLong) {
            return Optional.of(WEAK);
        }
        return Optional.of(VERY_WEAK);
    }
}
