package vn.unicom.thi360.exam.baseline;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** The stored structure, its hash and its fingerprint, of frozen structures and of every listed template. */
class StructureByteStabilityIT extends AbstractBaselineIT {

    @ParameterizedTest(name = "{0}")
    @MethodSource("structures")
    void aFrozenStructureIsStoredWithTheSameBytes(BaselineCorpus.Case each) throws Exception {
        String base = saveStructure(each);
        ObjectNode actual = stored(base, true);
        actual.set("overview", overview(base));
        verify(BaselineGroup.STRUCTURE, each.id(), actual);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("templates")
    void anExamOfTheTemplateIsStoredWithTheSameBytes(BaselineCorpus.Case each) throws Exception {
        String base = createFromTemplate(each);
        ObjectNode actual = stored(base, false);
        actual.set("overview", overview(base));
        verify(BaselineGroup.STRUCTURE, each.id(), actual);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("literature")
    void aLiteratureExamWithAddedEssayRowIsStoredWithTheSameBytes(BaselineCorpus.Case each) throws Exception {
        String base = LiteratureEdits.addEssayRow(this, each);
        ObjectNode actual = stored(base, false);
        actual.set("overview", overview(base));
        verify(BaselineGroup.STRUCTURE, each.id() + "-essay-added", actual);
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("chains")
    void aLiteratureChainIsStoredWithTheSameBytes(String kind, int number) throws Exception {
        verify(BaselineGroup.STRUCTURE, LiteratureChains.caseId(kind, number), LiteratureChains.run(this, kind, number, true));
    }

    /** A structure read and written again by the codec keeps its bytes, whatever the topic quota limit it was saved with. */
    @Test
    void aLegacyStructureWithTenTopicQuotasIsKeptUnderItsOwnLimit() throws Exception {
        JsonNode file = corpus("legacy/topic-quotas-10.json");
        JsonNode parts = mapper.createObjectNode().set("parts", file.path("parts"));
        BaselineAdapter.validate(mapper, parts, 10);
        ObjectNode actual = mapper.createObjectNode();
        actual.put("structureHash", BaselineAdapter.structureHash(mapper, parts, file.path("examQuotas")));
        actual.set("written", BaselineAdapter.written(mapper, parts, file.path("examQuotas")));
        verify(BaselineGroup.STRUCTURE, "legacy-topic-quotas-10", actual);
    }
}
