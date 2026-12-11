package vn.unicom.thi360.exam.baseline;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;

/** Edits of a Literature exam as the web sends them. */
final class LiteratureEdits {
    private LiteratureEdits() {
    }

    /** Adds an active ESSAY row to the literature section and saves through the real product API. */
    static String addEssayRow(AbstractBaselineIT it, BaselineCorpus.Case each) throws Exception {
        String base = it.createFromTemplate(each);
        JsonNode before = it.structure(base);
        ObjectNode edited = before.deepCopy();
        addRow(edited, "ESSAY", 1);
        it.save(base, before, edited);
        return base;
    }

    static ObjectNode lastRow(JsonNode structure) {
        ArrayNode rows = (ArrayNode) AbstractBaselineIT.literatureSection(structure).path("blocks");
        return (ObjectNode) rows.get(rows.size() - 1);
    }

    static void addRow(ObjectNode structure, String type, int questions) {
        ObjectNode section = AbstractBaselineIT.literatureSection(structure);
        JsonNode last = lastRow(structure);
        BigDecimal each = last.hasNonNull("requiredPointsPerQuestion")
                ? last.path("requiredPointsPerQuestion").decimalValue() : BigDecimal.ONE;
        ((ArrayNode) section.path("blocks")).addObject().put("name", "Added row").put("questionType", type)
                .put("questionCount", questions).put("requiredPointsPerQuestion", each);
        AbstractBaselineIT.grow(structure, section, questions, each.multiply(BigDecimal.valueOf(questions)));
    }

    static void removeLastRow(ObjectNode structure) {
        ObjectNode section = AbstractBaselineIT.literatureSection(structure);
        ArrayNode rows = (ArrayNode) section.path("blocks");
        JsonNode removed = rows.remove(rows.size() - 1);
        int questions = AbstractBaselineIT.questions(removed);
        BigDecimal each = removed.hasNonNull("requiredPointsPerQuestion")
                ? removed.path("requiredPointsPerQuestion").decimalValue() : BigDecimal.ONE;
        AbstractBaselineIT.grow(structure, section, -questions, each.multiply(BigDecimal.valueOf(-questions)));
    }
}
