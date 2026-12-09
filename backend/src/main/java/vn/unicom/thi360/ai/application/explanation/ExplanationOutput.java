package vn.unicom.thi360.ai.application.explanation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.PartStatus;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.Outcome;

public record ExplanationOutput(
        Outcome outcome,
        String whyCorrect,
        String whyChosenWrong,
        List<PartExplanation> parts,
        String basis,
        String howToStart,
        String howToSolve,
        ContentConflict contentConflict) {

    public record PartExplanation(String label, PartStatus status, String note) {
        public PartExplanation {
            Objects.requireNonNull(label, "label must not be null");
            Objects.requireNonNull(status, "status must not be null");
            Objects.requireNonNull(note, "note must not be null");
        }
    }

    public record ContentConflict(boolean present, String description) {}

    public ExplanationOutput {
        Objects.requireNonNull(outcome, "outcome must not be null");
        parts = parts == null ? List.of() : List.copyOf(parts);
        Objects.requireNonNull(contentConflict, "contentConflict must not be null");
    }

    public Map<String, Object> toContentMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("outcome", outcome.name());
        if (whyCorrect != null) {
            map.put("whyCorrect", whyCorrect);
        }
        if (whyChosenWrong != null) {
            map.put("whyChosenWrong", whyChosenWrong);
        }
        if (!parts.isEmpty()) {
            List<Map<String, Object>> partMaps = new ArrayList<>(parts.size());
            for (PartExplanation part : parts) {
                Map<String, Object> partMap = new LinkedHashMap<>();
                partMap.put("label", part.label());
                partMap.put("status", part.status().name());
                partMap.put("note", part.note());
                partMaps.add(partMap);
            }
            map.put("parts", partMaps);
        }
        if (basis != null) {
            map.put("basis", basis);
        }
        if (howToStart != null) {
            map.put("howToStart", howToStart);
        }
        if (howToSolve != null) {
            map.put("howToSolve", howToSolve);
        }
        Map<String, Object> conflict = new LinkedHashMap<>();
        conflict.put("present", contentConflict.present());
        if (contentConflict.present() && contentConflict.description() != null) {
            conflict.put("description", contentConflict.description());
        }
        map.put("contentConflict", conflict);
        return map;
    }
}
