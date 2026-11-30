package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ExamStructureInvalidException;
import vn.unicom.thi360.exam.domain.ExamStructureOps;

/** FTM R-17: a PUT keeps the omitted Ngữ văn rows of the saved structure. */
class LiteratureRowsTest {
    private static final String STORED = """
            {"parts":[{"id":"p1","sections":[{"id":"s1","subjectCode":"VAN","blocks":[
              {"id":"a","questionType":"SINGLE_CHOICE","questionCount":5}]}]},
             {"id":"p2","sections":[{"id":"s2","subjectCode":"VAN","blocks":[
              {"id":"w1","questionType":"ESSAY","questionCount":1,"omitted":true},
              {"id":"w2","questionType":"ESSAY","questionCount":1,"omitted":true}]}]},
             {"id":"p3","sections":[{"id":"s3","subjectCode":"TOAN","blocks":[
              {"id":"t","questionType":"ESSAY","questionCount":1,"omitted":true}]}]}]}
            """;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void eachMissingOmittedRowIsReported() throws Exception {
        ObjectNode incoming = stored();
        rows(incoming, 1).remove(1);
        assertThatThrownBy(() -> require(stored(), incoming)).isInstanceOfSatisfying(ExamStructureInvalidException.class,
                failure -> assertThat(failure.details()).singleElement().satisfies(detail -> {
                    assertThat(detail.code()).isEqualTo("OMITTED_BLOCK_LOCKED");
                    assertThat(detail.field()).isEqualTo("parts[1].sections[0].blocks");
                }));
        rows(incoming, 1).removeAll();
        assertThatThrownBy(() -> require(stored(), incoming)).isInstanceOfSatisfying(ExamStructureInvalidException.class,
                failure -> assertThat(failure.details()).hasSize(2));
    }

    @Test
    void otherRowsAndOldGapsAreFree() throws Exception {
        assertThatCode(() -> require(stored(), stored())).doesNotThrowAnyException();
        ObjectNode incoming = stored();
        rows(incoming, 0).removeAll();
        rows(incoming, 2).removeAll();
        assertThatCode(() -> require(stored(), incoming)).as("a counted row, another subject").doesNotThrowAnyException();
        ObjectNode gap = stored();
        rows(gap, 1).remove(0);
        assertThatCode(() -> require(gap, gap)).as("missing before the edit").doesNotThrowAnyException();
        ObjectNode enabled = stored();
        ((ObjectNode) rows(enabled, 1).get(1)).put("omitted", false);
        assertThatCode(() -> require(stored(), enabled)).as("turned on: the check decides").doesNotThrowAnyException();
        ObjectNode afterwards = enabled.deepCopy();
        rows(afterwards, 1).remove(1);
        assertThatCode(() -> require(enabled, afterwards)).as("no longer omitted").doesNotThrowAnyException();
        assertThatCode(() -> LiteratureRows.requireOmittedKept(null, document(incoming))).doesNotThrowAnyException();
    }

    @Test
    void rowsSentWithNewIdsStandForTheSavedOnes() throws Exception {
        assertThatCode(() -> LiteratureRows.requireOmittedKept(document(stored()),
                ExamStructureOps.regenerateIds(document(stored())))).doesNotThrowAnyException();
        ObjectNode incoming = stored();
        rows(incoming, 1).remove(1);
        ExamStructureDocument copy = ExamStructureOps.regenerateIds(document(incoming));
        assertThatThrownBy(() -> LiteratureRows.requireOmittedKept(document(stored()), copy))
                .isInstanceOf(ExamStructureInvalidException.class);
    }

    private void require(ObjectNode stored, ObjectNode incoming) throws Exception {
        LiteratureRows.requireOmittedKept(document(stored), document(incoming));
    }

    private ObjectNode stored() throws Exception {
        return (ObjectNode) mapper.readTree(STORED);
    }

    private static ArrayNode rows(ObjectNode tree, int part) {
        return (ArrayNode) tree.at("/parts/" + part + "/sections/0/blocks");
    }

    private ExamStructureDocument document(ObjectNode tree) throws Exception {
        return mapper.treeToValue(tree, ExamStructureDocument.class);
    }
}
