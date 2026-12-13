package vn.unicom.thi360.attempt.domain.grading;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import vn.unicom.thi360.attempt.domain.grading.RubricScale.Scale;

/**
 * Pure validation rules for finalized essay criterion scores against a scaled rubric (R-6, E-17).
 * Not applied to draft saves.
 */
public final class EssayCriteriaRules {

    public static final String ESSAY_CRITERIA_INVALID = "ESSAY_CRITERIA_INVALID";
    public static final String ESSAY_CRITERIA_SUM_MISMATCH = "ESSAY_CRITERIA_SUM_MISMATCH";

    private EssayCriteriaRules() {}

    public record CriterionScore(String id, BigDecimal points) {}

    public static Optional<String> checkFinal(
            List<CriterionScore> scores,
            BigDecimal points,
            Scale scale,
            List<String> rubricIds) {
        Objects.requireNonNull(scale, "scale must not be null");
        Objects.requireNonNull(rubricIds, "rubricIds must not be null");
        if (scale.max().size() != rubricIds.size()) {
            throw new IllegalArgumentException("scale.max size must match rubricIds size");
        }
        if (rubricIds.isEmpty()) {
            return (scores == null || scores.isEmpty())
                    ? Optional.empty()
                    : Optional.of(ESSAY_CRITERIA_INVALID);
        }

        Map<String, BigDecimal> maxById = new LinkedHashMap<>(rubricIds.size());
        for (int i = 0; i < rubricIds.size(); i++) {
            String id = rubricIds.get(i);
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("rubricId must not be blank");
            }
            if (maxById.put(id, scale.max().get(i)) != null) {
                throw new IllegalArgumentException("duplicate rubricId: " + id);
            }
        }

        if (scores == null || scores.isEmpty() || points == null) {
            return Optional.of(ESSAY_CRITERIA_INVALID);
        }

        BigDecimal unit = scale.unit();
        Set<String> seen = new HashSet<>(rubricIds.size());
        BigDecimal sum = BigDecimal.ZERO;
        for (CriterionScore score : scores) {
            if (score == null || score.id() == null || score.id().isBlank() || score.points() == null) {
                return Optional.of(ESSAY_CRITERIA_INVALID);
            }
            BigDecimal max = maxById.get(score.id());
            if (max == null || !seen.add(score.id())) {
                return Optional.of(ESSAY_CRITERIA_INVALID);
            }
            BigDecimal value = score.points();
            if (value.signum() < 0 || value.compareTo(max) > 0 || !RubricScale.isMultipleOf(value, unit)) {
                return Optional.of(ESSAY_CRITERIA_INVALID);
            }
            sum = sum.add(value);
        }
        if (seen.size() != maxById.size()) {
            return Optional.of(ESSAY_CRITERIA_INVALID);
        }
        if (sum.compareTo(points) != 0) {
            return Optional.of(ESSAY_CRITERIA_SUM_MISMATCH);
        }
        return Optional.empty();
    }
}
