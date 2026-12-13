package vn.unicom.thi360.exam.baseline;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.function.Consumer;

/** Two edit chains of a Literature exam through the real product code, each from a new exam of the template. */
final class LiteratureChains {
    private final AbstractBaselineIT it;
    private final String base;
    private final boolean withStored;
    private final ArrayNode steps;

    private LiteratureChains(AbstractBaselineIT it, String base, boolean withStored) {
        this.it = it;
        this.base = base;
        this.withStored = withStored;
        this.steps = it.mapper.createArrayNode();
    }

    static String caseId(String kind, int number) {
        return "literature-chain-" + number + "-" + kind;
    }

    static JsonNode run(AbstractBaselineIT it, String kind, int number, boolean withStored) throws Exception {
        BaselineCorpus.Case template = AbstractBaselineIT.literature().filter(each -> kind.equals(each.kind())
                && each.source().path("chain").asBoolean()).findFirst().orElseThrow();
        LiteratureChains chain = new LiteratureChains(it, it.createFromTemplate(template), withStored);
        chain.record("new");
        switch (number) {
            case 1 -> chain.addAndRemoveEssayRow();
            case 2 -> chain.reloadOverAnAddedRow();
            default -> throw new IllegalArgumentException("chain " + number);
        }
        return chain.steps;
    }

    private void addAndRemoveEssayRow() throws Exception {
        edit(structure -> LiteratureEdits.addRow(structure, "ESSAY", 1));
        record("added");
        edit(LiteratureEdits::removeLastRow);
        record("removed");
    }

    private void reloadOverAnAddedRow() throws Exception {
        edit(structure -> LiteratureEdits.addRow(structure, "SINGLE_CHOICE", 1));
        record("added");
        it.reload(base);
        record("reloaded");
    }

    private void edit(Consumer<ObjectNode> edit) throws Exception {
        JsonNode before = it.structure(base);
        ObjectNode edited = before.deepCopy();
        edit.accept(edited);
        it.save(base, before, edited);
    }

    private void record(String step) throws Exception {
        ObjectNode row = steps.addObject().put("step", step);
        row.set("overview", it.overview(base));
        row.set("verdict", it.verdict(it.check(base)));
        if (withStored) {
            row.set("stored", it.stored(base, false));
        }
    }
}
