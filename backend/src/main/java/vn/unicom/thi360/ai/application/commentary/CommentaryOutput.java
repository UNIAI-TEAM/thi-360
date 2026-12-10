package vn.unicom.thi360.ai.application.commentary;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record CommentaryOutput(
        String summary,
        List<PriorityItem> priorities,
        List<StrengthItem> strengths,
        NotEnoughDataNote notEnoughData,
        String trend) {

    public static final int SCHEMA_VERSION = 1;
    public static final int PROMPT_VERSION = 2;

    public CommentaryOutput {
        Objects.requireNonNull(summary, "summary must not be null");
        priorities = priorities == null ? List.of() : List.copyOf(priorities);
        strengths = strengths == null ? List.of() : List.copyOf(strengths);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PriorityItem(
            String targetKind,
            UUID targetId,
            String focus,
            String evidence,
            String observation,
            String whyPriority,
            String nextAction,
            String selfCheck,
            String practicePlan) {}

    public record StrengthItem(
            String targetKind,
            UUID targetId,
            String focus,
            String evidence,
            String keepUpAction) {}

    public record NotEnoughDataNote(String whatIsMissing, String recommendedNextStep) {}

    public Map<String, Object> toContentMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("summary", summary);
        map.put("priorities", priorities.stream().map(CommentaryOutput::toMap).toList());
        map.put("strengths", strengths.stream().map(CommentaryOutput::toMap).toList());
        if (notEnoughData != null) {
            Map<String, Object> ned = new LinkedHashMap<>();
            ned.put("whatIsMissing", notEnoughData.whatIsMissing());
            ned.put("recommendedNextStep", notEnoughData.recommendedNextStep());
            map.put("notEnoughData", ned);
        }
        if (trend != null) {
            map.put("trend", trend);
        }
        return map;
    }

    private static Map<String, Object> toMap(PriorityItem item) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("targetKind", item.targetKind());
        map.put("targetId", item.targetId().toString());
        map.put("focus", item.focus());
        map.put("evidence", item.evidence());
        map.put("observation", item.observation());
        map.put("whyPriority", item.whyPriority());
        map.put("nextAction", item.nextAction());
        map.put("selfCheck", item.selfCheck());
        if (item.practicePlan() != null) {
            map.put("practicePlan", item.practicePlan());
        }
        return map;
    }

    private static Map<String, Object> toMap(StrengthItem item) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("targetKind", item.targetKind());
        map.put("targetId", item.targetId().toString());
        map.put("focus", item.focus());
        map.put("evidence", item.evidence());
        map.put("keepUpAction", item.keepUpAction());
        return map;
    }
}
