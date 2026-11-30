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

    /** ES-D-9 (T-1): BCA, Phần 1 chỉ có Văn một dòng tự luận 25 điểm; lược dòng duy nhất thì thang giữ 25, không về 0. */
    @Test
    void theScaleIsNotBroughtDownToZeroWhenTheOnlyRowIsOmitted() throws Exception {
        ObjectNode before = essays(1);
        ObjectNode after = omit(before, 0, true);
        assertThat(LiteratureScale.change(exam("25"), "BCA", document(before), document(after), null)).isZero();
        assertThat(LiteratureScale.change(exam("25"), "BCA", document(after), document(before), null))
                .as("bật lại khi đang lệch: không cộng").isZero();
    }

    /** ES-D-10 (R2-14): phần hai dòng 25 điểm; bật, tắt theo thứ tự nào, lưu lúc nào thang cũng giữ 50, như web. */
    @Test
    void twoRowsOmittedThenTurnedBackOnGiveTheSameScaleAsTheWeb() throws Exception {
        int[][] orders = {{0, 1, 0, 1}, {0, 1, 1, 0}};
        for (int[] order : orders) {
            assertThat(scales(order, true)).as("lưu từng bước").containsExactly("50", "50", "50", "50");
            assertThat(scales(order, false)).as("một lần lưu").containsExactly("50", "50", "50", "50");
        }
    }

    /** ES-D-10: only the rows counted on both sides move the scale. */
    @Test
    void rowsOmittedOnEitherSideMoveNothingWhileOthersDo() throws Exception {
        ObjectNode two = essays(2);
        assertThat(change("50", two, omit(two, 0, true))).isZero();
        assertThat(change("50", two, addEssay(omit(two, 0, true), 30))).isEqualByComparingTo("30");
        ObjectNode edited = omit(two, 0, true);
        ((ObjectNode) edited.at("/parts/0/sections/0/blocks/0")).put("requiredPointsPerQuestion", 30);
        assertThat(change("50", two, edited)).as("edited and omitted at once").isZero();
        ObjectNode off = omit(addEssay(two, 7), 2, true);
        assertThat(change("50", off, omit(off, 2, false))).as("outside the scale and turned back on").isZero();
        ObjectNode unset = omit(off, 2, false);
        ((ObjectNode) unset.at("/parts/0/sections/0/blocks/2")).remove("requiredPointsPerQuestion");
        assertThat(change("50", off, addEssay(unset, 10))).as("no points on the row turned on").isEqualByComparingTo("10");
        ObjectNode swapped = omit(off, 2, false);
        ((ArrayNode) swapped.at("/parts/0/sections/0/blocks")).remove(1);
        ((ArrayNode) swapped.at("/parts/0/sections/0/blocks")).remove(0);
        assertThat(change("50", off, swapped)).as("the scale is not brought down to zero").isZero();
    }

    /**
     * ES-D-11: the web takes the questions of an omitted row out of the section, so the remainder stays and nothing
     * moves. A caller that leaves the section count alone gives the remainder more questions: that is an edit.
     */
    @Test
    void theRemainderOfAnOmittedRowMovesNothing() throws Exception {
        ObjectNode before = essays(2);
        ObjectNode section = (ObjectNode) before.at("/parts/0/sections/0");
        section.put("questionCount", 4);
        ((ObjectNode) section.at("/blocks/1")).put("questionType", "SINGLE_CHOICE").remove("questionCount");
        assertThat(change("100", before, questions(omit(before, 0, true), 3))).as("as the web sends it").isZero();
        assertThat(change("100", before, omit(before, 0, true))).as("section count left alone").isEqualByComparingTo("25");
    }

    /** T-6, ES-D-11: a row that came to take the remainder in the same edit does not take those of the omitted row. */
    @Test
    void aRowTurnedIntoTheRemainderInTheSameEditMovesNothing() throws Exception {
        ObjectNode before = addEssay(addEssay(essays(1), 2), 4);
        ((ObjectNode) before.at("/parts/0/sections/0")).put("questionCount", 3);
        ((ObjectNode) before.at("/parts/0/sections/0/blocks/1")).put("questionType", "SINGLE_CHOICE");
        ObjectNode rest = before.deepCopy();
        ((ObjectNode) rest.at("/parts/0/sections/0/blocks/1")).remove("questionCount");
        assertThat(change("31", before, rest)).isZero();
        ObjectNode off = omit(rest, 2, true);
        assertThat(change("31", before, questions(off, 2))).as("as the web sends it, in either order").isZero();
        assertThat(change("31", before, off)).as("section count left alone: two questions of 2").isEqualByComparingTo("2");
        ObjectNode stored = questions(off, 2);
        assertThat(change("31", stored, questions(omit(stored, 2, false), 3))).as("turned back on after the save").isZero();
    }

    /**
     * ES-D-11, the rows of 5 x 0.8, 3 x 1, 1 x 2, 1 x 4: X edits b, gives p the remainder and omits v; Y omits v, gives
     * p the remainder and edits b. They differ in the section count only.
     */
    @Test
    void theOrderOfAnEditAndASwitchIsToldByTheSectionCount() throws Exception {
        ObjectNode before = thptqg(3, 1, false, 10);
        assertThat(scaleOf("13", before, thptqg(2, null, true, 8))).as("X").isEqualByComparingTo("12");
        assertThat(scaleOf("13", before, thptqg(2, null, true, 9))).as("Y").isEqualByComparingTo("14");
    }

    /** ES-D-11, siblings of T-6: the row stops or starts taking the remainder in the same edit as the switch. */
    @Test
    void aRowThatStopsOrStartsTakingTheRemainderBesideASwitchMovesNothing() throws Exception {
        ObjectNode rest = thptqg(3, null, false, 10);
        assertThat(scaleOf("13", rest, thptqg(3, 1, true, 9))).as("no remainder any more, omitted").isEqualByComparingTo("13");
        ObjectNode off = thptqg(3, 1, true, 9);
        assertThat(scaleOf("9", off, thptqg(3, null, false, 10))).as("turned on, remainder").isEqualByComparingTo("9");
        assertThat(scaleOf("9", off, thptqg(3, null, true, 9))).as("and omitted again").isEqualByComparingTo("9");
    }

    /** ES-D-11, known limit: saved before it with the section count left alone; turned back on it adds the row's question. */
    @Test
    void anOmissionSavedBeforeTheSectionCountFollowedIsNotConverted() throws Exception {
        ObjectNode old = thptqg(3, null, true, 10);
        assertThat(scaleOf("13", old, thptqg(3, null, false, 11))).as("as the web sends it").isEqualByComparingTo("13");
    }

    /**
     * R2-21: the row that takes the remainder leaves its questions in the section count when it is omitted, so it counts
     * on both sides as if it were not; only real edits move the scale, in one save or over many.
     */
    @Test
    void omittingTheRemainderRowItselfMovesNothingWhateverElseIsEdited() throws Exception {
        ObjectNode saved = thptqg(3, null, false, 10);
        ObjectNode off = omit(saved, 2, true);
        assertThat(scaleOf("13", saved, off)).as("off").isEqualByComparingTo("13");
        assertThat(scaleOf("13", off, saved)).as("saved, on").isEqualByComparingTo("13");
        ObjectNode edited = omit(thptqg(2, null, false, 10), 2, true);
        assertThat(scaleOf("13", saved, edited)).as("b edited: p has 2, then off").isEqualByComparingTo("14");
        assertThat(scaleOf("13", edited, thptqg(2, null, false, 10))).as("saved, on").isEqualByComparingTo("13");
        assertThat(scaleOf("13", saved, omit(thptqg(2, null, false, 9), 2, true))).as("off, b edited").isEqualByComparingTo("12");
        assertThat(scaleOf("13", saved, omit(thptqg(3, null, true, 9), 2, true))).as("off beside another").isEqualByComparingTo("13");
        assertThat(scaleOf("13", thptqg(3, 1, false, 10), off)).as("made the remainder, off").isEqualByComparingTo("13");
        assertThat(scaleOf("13", omit(thptqg(3, 1, false, 9), 2, true), saved)).as("saved off, made the remainder, on")
                .isEqualByComparingTo("13");
        ObjectNode copy = edited.deepCopy();
        for (int i = 0; i < 4; i++) ((ObjectNode) copy.at("/parts/0/sections/0/blocks/" + i)).put("id", "copy" + i);
        assertThat(scaleOf("13", saved, copy)).as("ids of a copy").isEqualByComparingTo("14");
    }

    /** R2-21: without its questions in the section count what the omitted row would take cannot be told. */
    @Test
    void anOmittedRemainderRowWithNothingLeftForIt() throws Exception {
        ObjectNode saved = thptqg(3, null, false, 10);
        assertThat(scaleOf("13", saved, omit(thptqg(3, null, false, 9), 2, true))).as("taken out").isEqualByComparingTo("13");
        assertThat(scaleOf("13", saved, omit(thptqg(20, null, false, 10), 2, true))).as("others are over").isEqualByComparingTo("13");
        ObjectNode none = omit(thptqg(3, null, false, 9), 2, true);
        assertThat(scaleOf("11", none, omit(thptqg(4, null, false, 10), 2, true))).as("saved like that: other rows move it")
                .isEqualByComparingTo("12");
    }

    /** ES-D-8 after ES-D-10: a saved omission leaves the scale off, so later edits leave it alone until it matches. */
    @Test
    void afterASavedOmissionTheScaleWaitsUntilItMatchesAgain() throws Exception {
        ObjectNode off = omit(essays(2), 0, true);
        assertThat(change("50", off, addEssay(off, 30))).isZero();
        ObjectNode added = addEssay(off, 30);
        assertThat(change("55", added, addEssay(added, 10))).as("corrected by hand").isEqualByComparingTo("10");
        ObjectNode on = omit(off, 0, false);
        assertThat(change("50", on, addEssay(on, 10))).as("turned back on").isEqualByComparingTo("10");
        ObjectNode same = addEssay(off, 25);
        assertThat(change("50", same, addEssay(same, 10))).as("equal by chance").isEqualByComparingTo("10");
        ObjectNode three = omit(essays(3), 0, true);
        ObjectNode removed = three.deepCopy();
        ((ArrayNode) removed.at("/parts/0/sections/0/blocks")).remove(1);
        assertThat(change("75", three, removed)).isZero();
    }

    /** R2-13: what the rows, the switch and the scale rule left behind is no edit of the points of the part. */
    @Test
    void pointsThatFollowTheRowsAreNotKeptAsAnEdit() throws Exception {
        ObjectNode off = omit(essays(2), 0, true);
        assertThat(keptPoints(off, 50)).as("omitted").isEqualByComparingTo("50");
        assertThat(keptPoints(omit(off, 1, true), 50)).as("all omitted").isEqualByComparingTo("50");
        assertThat(keptPoints(addEssay(off, 30), 80)).as("omitted and added in one save").isEqualByComparingTo("50");
        assertThat(keptPoints(addEssay(off, 30), 50)).as("omitted, saved, added").isEqualByComparingTo("50");
        assertThat(keptPoints(addEssay(off, 25), 50)).as("omitted, saved, added, equal by chance").isEqualByComparingTo("50");
        assertThat(keptPoints(addEssay(off, 30), 55)).as("corrected by hand").isEqualByComparingTo("50");
        assertThat(keptPoints(addEssay(essays(2), 30), 50)).as("omitted, saved, added, saved, turned back on")
                .isEqualByComparingTo("50");
        assertThat(keptPoints(addEssay(essays(2), 30), 80)).as("added").isEqualByComparingTo("50");
        ObjectNode copy = addEssay(off, 30);
        for (int i = 0; i < 3; i++) ((ObjectNode) copy.at("/parts/0/sections/0/blocks/" + i)).put("id", "copy" + i);
        assertThat(keptPoints(copy, 80)).as("a copy has its own ids").isEqualByComparingTo("50");
    }

    @Test
    void typedPointsOfAPartThatDoesNotMatchItsRowsAreKeptAsTheyAre() throws Exception {
        assertThat(keptPoints(omit(essays(2), 0, true), 20)).isEqualByComparingTo("20");
        assertThat(keptPoints(addEssay(essays(2), 30), 60)).isEqualByComparingTo("60");
        // Known limit: added (80), saved, omitted, saved, added again: nothing tells 80 from a number typed by hand.
        assertThat(keptPoints(addEssay(addEssay(omit(essays(2), 0, true), 30), 10), 80)).isEqualByComparingTo("80");
    }

    @Test
    void theScaleOfALinearExamIsTakenBackWhateverWasOmitted() throws Exception {
        ObjectNode two = essays(2);
        ObjectNode off = omit(two, 0, true);
        assertThat(reloadEssays("50", off)).as("omitted").isZero();
        assertThat(reloadEssays("80", addEssay(off, 30))).as("omitted and added in one save").isEqualByComparingTo("-30");
        assertThat(reloadEssays("50", addEssay(off, 30))).as("omitted, saved, added").isZero();
        assertThat(reloadEssays("55", addEssay(off, 30))).as("corrected by hand").isEqualByComparingTo("-5");
        assertThat(reloadEssays("50", addEssay(two, 30))).as("turned back on").isZero();
        assertThat(reloadEssays("60", addEssay(off, 30))).as("typed by hand").isZero();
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

    private static BigDecimal scaleOf(String scale, ObjectNode before, ObjectNode after) throws Exception {
        return new BigDecimal(scale).add(LiteratureScale.change(exam(scale), "THPTQG", read(before), read(after), null));
    }

    private ObjectNode thptqg(int b, Integer p, boolean omitted, int questions) {
        ObjectNode tree = mapper.createObjectNode();
        ObjectNode part = tree.putArray("parts").addObject().put("id", "p1").put("order", 1).put("questionCount", questions)
                .put("questionCountOnPaper", questions).put("maxPoints", 13);
        ArrayNode blocks = part.putArray("sections").addObject().put("id", "s1").put("subjectCode", "VAN")
                .put("questionCount", questions).putArray("blocks");
        blocks.addObject().put("id", "a").put("questionType", "QUESTION_SET").put("setCount", 1).put("setSize", 5)
                .put("questionCount", 5).put("requiredPointsPerQuestion", new BigDecimal("0.8"));
        blocks.addObject().put("id", "b").put("questionType", "SINGLE_CHOICE").put("questionCount", b)
                .put("requiredPointsPerQuestion", 1);
        blocks.addObject().put("id", "p").put("questionType", "ESSAY").put("questionCount", p).put("requiredPointsPerQuestion", 2);
        blocks.addObject().put("id", "v").put("questionType", "ESSAY").put("questionCount", 1)
                .put("requiredPointsPerQuestion", 4).put("omitted", omitted);
        return tree;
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

    /** Thang sau mỗi bước (lược hai bước đầu, bật lại hai bước sau); {@code saveEachStep} = lưu sau mỗi bước. */
    private List<String> scales(int[] rows, boolean saveEachStep) throws Exception {
        ObjectNode stored = essays(2);
        Exam exam = exam("50");
        ObjectNode now = stored;
        List<String> seen = new java.util.ArrayList<>();
        for (int step = 0; step < rows.length; step++) {
            now = omit(now, rows[step], step < 2);
            BigDecimal change = LiteratureScale.change(exam, "BCA", document(stored), document(now), null);
            if (saveEachStep) {
                exam.shiftScale(change);
                stored = now;
                seen.add(exam.getReferenceMax().stripTrailingZeros().toPlainString());
            } else {
                seen.add(exam.getReferenceMax().add(change).stripTrailingZeros().toPlainString());
            }
        }
        return seen;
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

    private static ObjectNode omit(ObjectNode tree, int row, boolean omitted) {
        ObjectNode copy = tree.deepCopy();
        ((ObjectNode) copy.at("/parts/0/sections/0/blocks/" + row)).put("omitted", omitted);
        return copy;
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
