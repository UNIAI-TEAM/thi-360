package vn.unicom.thi360.attempt.correction;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.api.ConflictException;

/** An explicitly pinned second version may change grading keys, never the paper a learner answered. */
public final class PublishedScoringRule {
    private PublishedScoringRule() {}

    public static JsonNode apply(QuestionType type, JsonNode issued, JsonNode corrected) {
        if (!(issued.path("body") instanceof ObjectNode original) || !(corrected.path("body") instanceof ObjectNode proposal)) {
            throw mismatch();
        }
        ObjectNode body = original.deepCopy();
        switch (type) {
            case SINGLE_CHOICE, MULTIPLE_CHOICE -> {
                applyEntries(body, proposal, "options", "id", "correct");
                copyFields(body, proposal, List.of("scoringRule"));
            }
            case SHORT_ANSWER -> copyFields(body, proposal, List.of("answers"));
            case CLOZE -> applyEntries(body, proposal, "blanks", "id", "answers");
            case TRUE_FALSE -> {
                applyEntries(body, proposal, "statements", "id", "answer");
                copyFields(body, proposal, List.of("scoringMethod", "scoreTable"));
            }
            case MATCHING -> applyEntries(body, proposal, "pairs", "leftId", "rightId");
            case ESSAY, QUESTION_SET -> throw mismatch();
        }
        if (!body.equals(proposal) || body.equals(original)) throw mismatch();
        return body;
    }

    private static void applyEntries(ObjectNode target, ObjectNode source, String entries, String id, String field) {
        JsonNode before = target.path(entries);
        JsonNode after = source.path(entries);
        if (!before.isArray() || !after.isArray() || before.size() != after.size()) throw mismatch();
        for (int i = 0; i < before.size(); i++) {
            if (!(before.get(i) instanceof ObjectNode entry) || !(after.get(i) instanceof ObjectNode proposed)
                    || !entry.hasNonNull(id) || !entry.get(id).equals(proposed.get(id))) throw mismatch();
            copyFields(entry, proposed, List.of(field));
        }
    }

    private static void copyFields(ObjectNode target, ObjectNode source, List<String> fields) {
        for (String field : fields) {
            if (source.has(field)) target.set(field, source.get(field).deepCopy());
            else target.remove(field);
        }
    }

    private static ConflictException mismatch() {
        return new ConflictException("CORRECTION_RULE_MISMATCH");
    }
}
