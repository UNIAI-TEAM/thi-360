package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;

/** FTM R-17: counts, points and scale that follow the Ngữ văn rows, on a PUT and on a template load. */
class LiteratureScaleTest {
    private static final String BASE = """
            {"parts":[{"id":"p1","order":1,"questionCount":50,"questionCountOnPaper":50,"maxPoints":50,"sections":[
              {"id":"s1","subjectCode":"VAN","questionCount":50,"blocks":[
                {"id":"a","questionType":"SINGLE_CHOICE","questionCount":50,"requiredPointsPerQuestion":1}]}]},
             {"id":"p2","order":2,"questionCount":30,"questionCountOnPaper":30,"maxPoints":30,"sections":[
              {"id":"s2","subjectCode":"VAN","questionCount":10,"blocks":[
                {"id":"b","questionType":"SINGLE_CHOICE","questionCount":10,"requiredPointsPerQuestion":1}]},
              {"id":"s3","subjectCode":"TOAN","questionCount":20,"blocks":[
                {"id":"c","questionType":"SINGLE_CHOICE","questionCount":20,"requiredPointsPerQuestion":1}]}]}]}
            """;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void numbersOfAddedRowsAreNotEdits() throws Exception {
        ObjectNode current = base();
        addRow(current, 0, 1);
        addRow(current, 1, 2);
        assertThat(keep(current, base())).usingRecursiveComparison().isEqualTo(document(base()));
        assertThat(ExamOverview.changes(document(current), document(base()), true)).isEmpty();
        assertThat(ExamOverview.changes(document(current), document(base()))).as("other kinds").isNotEmpty();
    }

    @Test
    void editsOfAnotherSubjectAreKeptOnTopOfTheLoadedRows() throws Exception {
        ObjectNode current = base();
        addRow(current, 1, 2);
        ObjectNode part = (ObjectNode) current.at("/parts/1");
        part.put("questionCount", 37).put("maxPoints", 37).put("durationMinutes", 45);
        ((ObjectNode) part.at("/sections/1")).put("questionCount", 25);
        ((ObjectNode) part.at("/sections/1/blocks/0")).put("questionCount", 25);
        ObjectNode loaded = base();
        addRow(loaded, 1, 4);
        ExamPart kept = keep(current, loaded).parts().get(1);
        assertThat(kept.durationMinutes()).isEqualTo(45);
        assertThat(kept.sections().get(0).questionCount()).isEqualTo(14);
        assertThat(kept.sections().get(1).questionCount()).isEqualTo(25);
        assertThat(kept.questionCount()).as("14 + 25").isEqualTo(39);
        assertThat(kept.maxPoints()).isEqualByComparingTo("39");
    }

    @Test
    void anEditedDurationOfALiteraturePartIsKept() throws Exception {
        ObjectNode current = base();
        addRow(current, 0, 1);
        ((ObjectNode) current.at("/parts/0")).put("durationMinutes", 70);
        ExamPart kept = keep(current, base()).parts().getFirst();
        assertThat(kept.durationMinutes()).isEqualTo(70);
        assertThat(kept.questionCount()).isEqualTo(50);
        assertThat(kept.maxPoints()).isEqualByComparingTo("50");
    }

    @Test
    void editsThatTheLoadedRowsCannotCarryEndAtTheLoadedNumbers() throws Exception {
        ObjectNode current = base();
        ((ObjectNode) current.at("/parts/1")).put("questionCount", 1).put("maxPoints", 1);
        ((ArrayNode) current.at("/parts/1/sections")).remove(1);
        ((ObjectNode) current.at("/parts/1/sections/0/blocks/0")).put("questionCount", 1);
        ObjectNode loaded = base();
        ((ArrayNode) loaded.at("/parts/1/sections/0/blocks")).removeAll();
        ExamPart kept = keep(current, loaded).parts().get(1);
        assertThat(kept.questionCount()).isZero();
        assertThat(kept.maxPoints()).isEqualByComparingTo("30");
    }

    @Test
    void clearedNumbersStayCleared() throws Exception {
        ObjectNode current = base();
        ObjectNode part = (ObjectNode) current.at("/parts/1");
        part.putNull("questionCount").putNull("maxPoints");
        ExamPart kept = keep(current, base()).parts().get(1);
        assertThat(kept.questionCount()).isNull();
        assertThat(kept.maxPoints()).isNull();
    }

    @Test
    void theScaleThatFollowedTheRowsFollowsTheLoadedOnes() throws Exception {
        ObjectNode current = base();
        addRow(current, 0, 1);
        assertThat(reload("81", current, base())).isEqualByComparingTo("-1");
        assertThat(reload("90", current, base())).as("typed by hand").isZero();
        assertThat(reload("80", base(), current)).as("rows were not edited").isZero();
        assertThat(LiteratureScale.reload(exam("81"), "VACT", document(base()), document(current), document(base()), null))
                .isZero();
    }

    @Test
    void equalPointsOfAnOptionAreEqualInAnyScale() throws Exception {
        ObjectNode before = base();
        ObjectNode part = ((ArrayNode) before.path("parts")).addObject().put("id", "p3");
        part.putObject("participation").put("mode", "CHOICE").put("choose", 1);
        ObjectNode option = part.putArray("options").addObject().put("id", "o").put("kind", "SUBJECT_CHOICE").put("chooseSubjects", 1);
        option.putArray("countsByPick").add(10);
        ArrayNode sections = option.putArray("sections");
        for (String points : List.of("1", "1.0")) {
            sections.addObject().put("subjectCode", "X" + points).putArray("blocks").addObject().put("questionType", "SINGLE_CHOICE")
                    .put("questionCount", 10).put("requiredPointsPerQuestion", new BigDecimal(points));
        }
        ObjectNode after = before.deepCopy();
        addRow(after, 0, 1);
        assertThat(LiteratureScale.change(exam("90"), "HSA", document(before), document(after), null)).isEqualByComparingTo("1");
    }

    @Test
    void addingAndRemovingEssayRowsMovesTheScaleWhenMatched() throws Exception {
        ObjectNode two = essays(2);
        assertThat(change("50", two, addEssay(two, 30))).isEqualByComparingTo("30");
        ObjectNode edited = two.deepCopy();
        ((ObjectNode) edited.at("/parts/0/sections/0/blocks/0")).put("requiredPointsPerQuestion", 30);
        assertThat(change("50", two, edited)).as("edited essay points").isEqualByComparingTo("5");
        ObjectNode removedAll = essays(1);
        ((ArrayNode) removedAll.at("/parts/0/sections/0/blocks")).remove(0);
        assertThat(change("25", essays(1), removedAll)).as("scale is not brought down to zero").isZero();
    }

    @Test
    void remainderRowAndSectionCountChangesMoveScaleAccordingly() throws Exception {
        ObjectNode before = essays(2);
        ObjectNode section = (ObjectNode) before.at("/parts/0/sections/0");
        section.put("questionCount", 4);
        ((ObjectNode) section.at("/blocks/1")).put("questionType", "SINGLE_CHOICE").remove("questionCount");
        assertThat(change("100", before, questions(before, 3))).as("section shrinks by 1").isEqualByComparingTo("-25");
        assertThat(change("100", before, questions(before, 5))).as("section grows by 1").isEqualByComparingTo("25");
    }

    @Test
    void pointsThatFollowTheRowsAreNotKeptAsAnEdit() throws Exception {
        assertThat(keptPoints(addEssay(essays(2), 30), 80)).as("added").isEqualByComparingTo("50");
        ObjectNode copy = addEssay(essays(2), 30);
        for (int i = 0; i < 3; i++) ((ObjectNode) copy.at("/parts/0/sections/0/blocks/" + i)).put("id", "copy" + i);
        assertThat(keptPoints(copy, 80)).as("a copy has its own ids").isEqualByComparingTo("50");
    }

    @Test
    void typedPointsOfAPartThatDoesNotMatchItsRowsAreKeptAsTheyAre() throws Exception {
        assertThat(keptPoints(addEssay(essays(2), 30), 60)).isEqualByComparingTo("60");
    }

    @Test
    void theScaleOfALinearExamIsTakenBackOnReload() throws Exception {
        ObjectNode two = essays(2);
        assertThat(reloadEssays("80", addEssay(two, 30))).as("added essay row").isEqualByComparingTo("-30");
        assertThat(reloadEssays("60", addEssay(two, 30))).as("typed by hand").isZero();
    }

    private static BigDecimal change(String scale, ObjectNode before, ObjectNode after) throws Exception {
        return LiteratureScale.change(exam(scale), "BCA", read(before), read(after), null);
    }

    private BigDecimal reloadEssays(String scale, ObjectNode current) throws Exception {
        return LiteratureScale.reload(exam(scale), "BCA", read(essays(2)), read(current), read(essays(2)), null);
    }

    /** Points of the part after loading the two-row template again with the edited numbers kept. */
    private BigDecimal keptPoints(ObjectNode current, int points) throws Exception {
        ObjectNode edited = current.deepCopy();
        ((ObjectNode) edited.at("/parts/0")).put("maxPoints", points);
        ExamStructureDocument template = read(essays(2));
        var changes = ExamOverview.changes(read(edited), template, true);
        return ExamOverview.applyChanges(template, ExamOverview.presentIn(template, changes)).parts().getFirst().maxPoints();
    }

    private static ObjectNode questions(ObjectNode tree, int count) {
        ObjectNode copy = tree.deepCopy();
        ((ObjectNode) copy.at("/parts/0/sections/0")).put("questionCount", count);
        ((ObjectNode) copy.at("/parts/0")).put("questionCount", count).put("questionCountOnPaper", count);
        return copy;
    }

    private static ObjectNode addEssay(ObjectNode tree, int points) {
        ObjectNode copy = tree.deepCopy();
        ArrayNode blocks = (ArrayNode) copy.at("/parts/0/sections/0/blocks");
        blocks.addObject().put("id", "n" + blocks.size()).put("questionType", "ESSAY").put("questionCount", 1)
                .put("requiredPointsPerQuestion", points);
        return copy;
    }

    private static ExamStructureDocument read(ObjectNode tree) throws Exception {
        return new ObjectMapper().readValue(tree.toString(), ExamStructureDocument.class);
    }

    private ObjectNode essays(int rows) {
        ObjectNode tree = mapper.createObjectNode();
        ObjectNode part = tree.putArray("parts").addObject().put("id", "p1").put("order", 1).put("questionCount", rows)
                .put("questionCountOnPaper", rows).put("maxPoints", 25 * rows);
        ObjectNode section = part.putArray("sections").addObject().put("id", "s1").put("subjectCode", "VAN").put("questionCount", rows);
        ArrayNode blocks = section.putArray("blocks");
        for (int i = 0; i < rows; i++) {
            blocks.addObject().put("id", "e" + i).put("templateGroupCode", "T" + i).put("questionType", "ESSAY").put("questionCount", 1).put("requiredPointsPerQuestion", 25);
        }
        return tree;
    }

    private ExamStructureDocument keep(ObjectNode current, ObjectNode loaded) throws Exception {
        var changes = ExamOverview.changes(document(current), document(base()), true);
        ExamStructureDocument document = document(loaded);
        return ExamOverview.applyChanges(document, ExamOverview.presentIn(document, changes));
    }

    private BigDecimal reload(String scale, ObjectNode current, ObjectNode loaded) throws Exception {
        return LiteratureScale.reload(exam(scale), "HSA", document(base()), document(current), document(loaded), null);
    }

    private static Exam exam(String scale) {
        Exam exam = new Exam(UUID.randomUUID(), "EXAM", "Exam", UUID.randomUUID(), "FULL", "SHARED", 60,
                new BigDecimal(scale), "LINEAR", Instant.EPOCH, UUID.randomUUID());
        exam.applyScoringProfile(new BigDecimal(scale), "LINEAR");
        return exam;
    }

    private ObjectNode base() throws Exception {
        return (ObjectNode) mapper.readTree(BASE);
    }

    private static void addRow(ObjectNode tree, int part, int questions) {
        ObjectNode owner = (ObjectNode) tree.at("/parts/" + part);
        ObjectNode section = (ObjectNode) owner.at("/sections/0");
        ((ArrayNode) section.path("blocks")).addObject().put("id", "new" + part).put("questionType", "SINGLE_CHOICE")
                .put("questionCount", questions).put("requiredPointsPerQuestion", 1);
        for (String field : List.of("questionCount", "questionCountOnPaper", "maxPoints")) {
            owner.put(field, owner.path(field).asInt() + questions);
        }
        section.put("questionCount", section.path("questionCount").asInt() + questions);
    }

    private ExamStructureDocument document(ObjectNode tree) throws Exception {
        return mapper.readValue(tree.toString(), ExamStructureDocument.class);
    }
}
