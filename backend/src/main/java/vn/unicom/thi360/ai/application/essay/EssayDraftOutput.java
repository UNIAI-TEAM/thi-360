package vn.unicom.thi360.ai.application.essay;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import vn.unicom.thi360.attempt.spi.DraftConfidence;
import vn.unicom.thi360.attempt.spi.DraftCriterion;
import vn.unicom.thi360.attempt.spi.DraftResult;

public record EssayDraftOutput(
        List<DraftCriterion> criteria,
        BigDecimal points,
        String summary,
        DraftConfidence confidence) {

    public EssayDraftOutput {
        criteria = criteria == null ? List.of() : List.copyOf(criteria);
        Objects.requireNonNull(points, "points must not be null");
        Objects.requireNonNull(summary, "summary must not be null");
        Objects.requireNonNull(confidence, "confidence must not be null");
    }

    public DraftResult toDraftResult() {
        return new DraftResult(criteria, points, summary, confidence);
    }

    public Map<String, Object> toContentMap() {
        List<Map<String, Object>> criteriaList = new ArrayList<>(criteria.size());
        for (DraftCriterion criterion : criteria) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", criterion.id());
            entry.put("points", criterion.points());
            entry.put("reason", criterion.reason());
            criteriaList.add(entry);
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("criteria", criteriaList);
        map.put("points", points);
        map.put("summary", summary);
        map.put("confidence", confidence.name());
        return map;
    }
}
