package vn.unicom.thi360.exam.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.UUID;

/** One row of the topic x difficulty table of a subject, kept apart from {@code topicQuotas} (plan P-2). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TopicMatrixRow(
        String id,
        String name,
        String gradeCode,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<UUID> nodeIds,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<UnresolvedNode> unresolved,
        List<Cell> cells,
        QuotaEnforcement enforcement) {
    public TopicMatrixRow {
        nodeIds = nodeIds == null ? List.of() : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(nodeIds));
        unresolved = unresolved == null ? List.of() : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(unresolved));
        cells = cells == null ? List.of() : List.copyOf(cells);
    }

    TopicMatrixRow withId(String newId) {
        return new TopicMatrixRow(newId, name, gradeCode, nodeIds, unresolved, cells, enforcement);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Cell(String difficultyCode, Integer count) {
    }
}
