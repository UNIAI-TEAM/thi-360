package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ExamStructureOps;

/** FTM R-17: the count locks of a template leave Ngữ văn out and keep every other subject and lock. */
class ExamLiteratureRowLockTest {
    private static final String TEMPLATE = """
            {"parts":[{"id":"p1","name":"Reading","questionCount":30,"sections":[
              {"id":"van","subjectCode":"VAN","questionCount":20,"blocks":[
                {"id":"v1","templateGroupCode":"V1","questionType":"SINGLE_CHOICE","answerTypeLocked":true,"questionCount":12},
                {"id":"v2","templateGroupCode":"V2","questionType":"QUESTION_SET","childAnswerType":"SINGLE_CHOICE",
                 "setCount":2,"setSize":4}]},
              {"id":"toan","subjectCode":"TOAN","questionCount":10,"blocks":[
                {"id":"t1","templateGroupCode":"T1","questionType":"SINGLE_CHOICE","questionCount":10}]}]},
             {"id":"p2","name":"Writing","questionCount":2,"sections":[
              {"id":"write","subjectCode":"VAN","questionCount":2,"blocks":[
                {"id":"w1","name":"Essay 1","templateGroupCode":"W1","questionType":"ESSAY","questionCount":1},
                {"id":"w2","name":"Essay 2","templateGroupCode":"W2","questionType":"ESSAY","questionCount":1}]}]}]}
            """;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void addedRemovedAndResizedLiteratureRowsAreNotLocked() throws Exception {
        assertThat(codes(edit(tree -> addRow(tree, 0, 31)))).isEmpty();
        assertThat(codes(edit(tree -> {
            ((ArrayNode) tree.at("/parts/0/sections/0/blocks")).remove(1);
            counts(tree, 12, 22);
        }))).isEmpty();
        assertThat(codes(edit(tree -> {
            block(tree, 0).put("questionCount", 15);
            counts(tree, 23, 33);
        }))).isEmpty();
    }

    @Test
    void theSameEditsOnACopyWithNewIdsAreNotLocked() throws Exception {
        assertThat(codes(ExamStructureOps.regenerateIds(document(edit(tree -> addRow(tree, 0, 31)))))).isEmpty();
    }

    /** Each template is the counted rows of its parts; every non-empty choice of parts is edited on a copy with new ids. */
    @ParameterizedTest
    @CsvSource({"1,12", "2,9/6", "2,4/4", "3,9/6/5", "3,7/7/7", "4,9/6/5/8", "4,3/3/3/3",
            "1,30/E", "1,5+7+8/E/E", "3,9/6/5/E", "1,8+8+7+7/E"})
    void aCopyOfSeveralLiteraturePartsIsNotLocked(int counted, String shape) throws Exception {
        ObjectNode template = literature(shape.split("/"));
        for (int chosen = 0; chosen < 1 << counted; chosen++) {
            for (String change : List.of("add", "replace", "remove", "swap")) {
                ObjectNode edited = template.deepCopy();
                for (int part = 0; part < counted; part++) {
                    if ((chosen & 1 << part) == 0) continue;
                    ObjectNode section = (ObjectNode) edited.at("/parts/" + part + "/sections/0");
                    ArrayNode rows = (ArrayNode) section.path("blocks");
                    if ("remove".equals(change) && rows.size() > 1) rows.remove(0);
                    if ("replace".equals(change)) rows.remove(0);
                    if (!"remove".equals(change)) rows.addObject().put("id", "new" + part).put("questionType", "SINGLE_CHOICE")
                            .put("questionCount", "swap".equals(change) ? 10 - part : 1);
                    int total = 0;
                    for (var row : rows) total += row.path("questionCount").asInt();
                    section.put("questionCount", total);
                    ((ObjectNode) edited.at("/parts/" + part)).put("questionCount", total);
                }
                ExamStructureDocument copy = ExamStructureOps.regenerateIds(document(edited.toString()));
                assertThat(issues(template.toString(), copy)).as("%s %s of parts %s", shape, change, Integer.toBinaryString(chosen)).isEmpty();
            }
        }
    }

    @Test
    void nonLiteratureCountsAndAnswerTypeChangesAreNotLockedByTemplate() throws Exception {
        assertThat(codes(edit(tree -> addRow(tree, 0, 33)))).isEmpty();
        assertThat(codes(edit(tree -> ((ObjectNode) tree.at("/parts/0")).put("questionCount", 31)))).isEmpty();
        assertThat(codes(edit(tree -> addRow(tree, 1, 31)))).isEmpty();
        assertThat(codes(edit(tree -> {
            ((ArrayNode) tree.at("/parts/0/sections")).remove(0);
            ((ObjectNode) tree.at("/parts/0")).put("questionCount", 10);
        }))).isEmpty();
        assertThat(codes(edit(tree -> block(tree, 0).put("questionType", "SHORT_ANSWER")))).isEmpty();
        assertThat(codes(edit(tree -> block(tree, 1).put("childAnswerType", "TRUE_FALSE")))).isEmpty();
    }

    @Test
    void essayRowsCanBeRemovedOrResizedWithoutTemplateLock() throws Exception {
        String resized = edit(tree -> {
            ((ObjectNode) tree.at("/parts/1/sections/0/blocks/0")).put("questionCount", 2);
            ((ObjectNode) tree.at("/parts/1/sections/0")).put("questionCount", 3);
            ((ObjectNode) tree.at("/parts/1")).put("questionCount", 3);
        });
        assertThat(codes(resized)).isEmpty();
        String removed = edit(tree -> {
            ((ArrayNode) tree.at("/parts/1/sections/0/blocks")).remove(1);
            ((ObjectNode) tree.at("/parts/1/sections/0")).put("questionCount", 1);
            ((ObjectNode) tree.at("/parts/1")).put("questionCount", 1);
        });
        assertThat(codes(removed)).isEmpty();
        assertThat(codes(ExamStructureOps.regenerateIds(document(removed)))).isEmpty();
        assertThat(codes(ExamStructureOps.regenerateIds(document(TEMPLATE)))).isEmpty();
    }

    /** One Ngữ văn part per element: "5+7" is two SINGLE_CHOICE rows with those counts, "E" an ESSAY row of 1 question. */
    private ObjectNode literature(String... parts) {
        ObjectNode tree = mapper.createObjectNode();
        ArrayNode all = tree.putArray("parts");
        for (int p = 0; p < parts.length; p++) {
            ObjectNode part = all.addObject().put("id", "p" + p).put("order", p + 1);
            ObjectNode section = part.putArray("sections").addObject().put("id", "s" + p).put("subjectCode", "VAN");
            ArrayNode rows = section.putArray("blocks");
            int total = 0;
            for (String count : parts[p].split("\\+")) {
                boolean essay = "E".equals(count);
                int questions = essay ? 1 : Integer.parseInt(count);
                rows.addObject().put("id", "b" + p + "-" + rows.size()).put("templateGroupCode", "G" + p + "-" + rows.size())
                        .put("questionType", essay ? "ESSAY" : "SINGLE_CHOICE")
                        .put("questionCount", questions);
                total += questions;
            }
            section.put("questionCount", total);
            part.put("questionCount", total);
        }
        return tree;
    }

    private String edit(Consumer<ObjectNode> change) throws Exception {
        ObjectNode tree = (ObjectNode) mapper.readTree(TEMPLATE);
        change.accept(tree);
        return tree.toString();
    }

    private static ObjectNode block(ObjectNode tree, int index) {
        return (ObjectNode) tree.at("/parts/0/sections/0/blocks").get(index);
    }

    /** Adds a row of one question to a section of the first part, which then declares {@code part} questions. */
    private static void addRow(ObjectNode tree, int section, int part) {
        ObjectNode target = (ObjectNode) tree.at("/parts/0/sections").get(section);
        ((ArrayNode) target.path("blocks")).addObject().put("id", "new").put("questionType", "SINGLE_CHOICE")
                .put("questionCount", 1);
        target.put("questionCount", target.path("questionCount").asInt() + 1);
        ((ObjectNode) tree.at("/parts/0")).put("questionCount", part);
    }

    private static void counts(ObjectNode tree, int section, int part) {
        ((ObjectNode) tree.at("/parts/0/sections/0")).put("questionCount", section);
        ((ObjectNode) tree.at("/parts/0")).put("questionCount", part);
    }

    private ExamStructureDocument document(String json) throws Exception {
        return mapper.readValue(json, ExamStructureDocument.class);
    }

    private List<String> codes(String json) throws Exception {
        return codes(document(json));
    }

    private List<String> codes(ExamStructureDocument document) throws Exception {
        return issues(document).stream().map(issue -> issue.path("code").asText()).distinct().toList();
    }

    private List<ObjectNode> issues(ExamStructureDocument current) throws Exception {
        return issues(TEMPLATE, current);
    }

    private List<ObjectNode> issues(String template, ExamStructureDocument current) throws Exception {
        Exam exam = new Exam(UUID.randomUUID(), "EXAM", "Exam", UUID.randomUUID(), "SUBJECT", "SHARED", 60, null, "RAW",
                Instant.EPOCH, UUID.randomUUID());
        return new ExamCheckRules(mapper, exam, current, Map.of(), Map.of()).common().stream()
                .filter(issue -> "ERROR".equals(issue.path("severity").asText()))
                .toList();
    }
}
