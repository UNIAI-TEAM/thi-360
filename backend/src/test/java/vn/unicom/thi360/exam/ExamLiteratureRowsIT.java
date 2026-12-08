package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import vn.unicom.thi360.identity.spi.Permissions;

/** FTM R-17: Ngữ văn rows can be added and removed in its eight kinds; counts and scale follow, nothing else unlocks. */
class ExamLiteratureRowsIT extends AbstractSubjectLimitsIT {
    private static final Set<String> STRUCTURAL = Set.of("PART_TOTAL_MISMATCH", "SECTION_TOTAL_MISMATCH",
            "PATH_TOTAL_MISMATCH", "PART_POINTS_MISMATCH", "POINTS_TOTAL_MISMATCH", "STRUCTURE_COUNT_LOCKED",
            "BLOCK_COUNT_LOCKED", "OMITTED_BLOCK_LOCKED", "SET_SIZE_MISMATCH", "GROUP_ANSWER_TYPE_MISSING",
            "SCALE_INCLUDES_EXCLUDED_PART", "PART_EMPTY", "SECTION_ROW_DIFFICULTY_MISMATCH");
    private static final String OPTIONS = "\"options\":[{\"id\":\"a\",\"content\":\"A\",\"correct\":true},{\"id\":\"b\",\"content\":\"B\"}]";

    @Autowired private EntityManager entityManager;

    /** Kind, scale of its VAN template and points of one question of its last counted row. */
    @ParameterizedTest
    @CsvSource({"HSA,50,1", "QDA,50,1", "SP2E,6,0.2", "SPT,3,0.3", "HSCA,20,1", "VSAT,120,6", "BCA,25,25", "THPTQG,10,4"})
    void addedSingleRowMovesTheCountsAndTheScale(String kind, BigDecimal scale, BigDecimal each) throws Exception {
        String base = create(kind, "SUBJECT", null, "VAN", null);
        assertScale(base, scale);
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        assertThat(addRow(edited, 1, null).path("requiredPointsPerQuestion").decimalValue()).isEqualByComparingTo(each);
        save(base, before, edited);
        assertScale(base, scale.add(each));
        assertNoStructuralIssue(base);
    }

    @ParameterizedTest
    @ValueSource(strings = {"HSA", "QDA", "BCA", "SP2E", "SPT", "HSCA", "VSAT"})
    void addedRowsAreGeneratedWithTheirTypeAndTheExamPublishes(String kind) throws Exception {
        String base = create(kind, "SUBJECT", null, "VAN", null);
        JsonNode before = structure(base);
        fillSource(addRow(before.deepCopy(), 2, null).path("requiredPointsPerQuestion").decimalValue());
        JsonNode template = check(base);
        assertThat(template.path("status").asText()).as(issues(template).toString()).isEqualTo("VALID");
        int questions = section(before, "VAN").path("questionCount").asInt();
        ObjectNode edited = before.deepCopy();
        String single = addRow(edited, 2, null).path("name").asText();
        String set = addRow(edited, 5, 5).path("name").asText();
        save(base, before, edited);

        JsonNode result = check(base);
        assertThat(result.path("status").asText()).as(issues(result).toString()).isEqualTo("VALID");
        JsonNode saved = structure(base);
        assertThat(section(saved, "VAN").path("questionCount").asInt()).isEqualTo(questions + 7);
        JsonNode paper = preview(base);
        assertThat(items(paper, blockId(saved, single))).hasSize(2)
                .allSatisfy(item -> assertThat(item.path("kind").asText()).isEqualTo("QUESTION"));
        assertThat(items(paper, blockId(saved, set))).hasSize(1).allSatisfy(item -> {
            assertThat(item.path("kind").asText()).isEqualTo("SET");
            assertThat(item.path("children")).hasSize(5);
        });
        publish(base);
    }

    /** ES-Q-4: THPTQG Ngữ văn is edited like the others, and the ban of its template on publishing stays. */
    @Test
    void addedRowsOfThptqgAreGeneratedAndOnlyTheTemplateBanIsLeft() throws Exception {
        String base = create("THPTQG", "SUBJECT", null, "VAN", null);
        JsonNode before = structure(base);
        fillSource(addRow(before.deepCopy(), 2, null).path("requiredPointsPerQuestion").decimalValue());
        assertThat(errors(check(base))).containsExactly("TEMPLATE_NOT_PUBLISHABLE");
        ObjectNode edited = before.deepCopy();
        String single = addRow(edited, 2, null).path("name").asText();
        String set = addRow(edited, 5, 5).path("name").asText();
        save(base, before, edited);

        JsonNode result = check(base);
        assertThat(errors(result)).as(issues(result).toString()).containsExactly("TEMPLATE_NOT_PUBLISHABLE");
        JsonNode saved = structure(base);
        JsonNode paper = preview(base);
        assertThat(items(paper, blockId(saved, single))).hasSize(2);
        assertThat(items(paper, blockId(saved, set))).hasSize(1).allSatisfy(item -> assertThat(item.path("children")).hasSize(5));
        ObjectNode body = mapper.createObjectNode().put("expectedRevision", exam(base).path("revision").asLong());
        body.putArray("pathIds").add("default");
        JsonNode refused = mapper.readTree(mockMvc.perform(post(base + "/publish").with(asUser(Permissions.EXAM_PUBLISH))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                .andExpect(status().is4xxClientError()).andReturn().getResponse().getContentAsString());
        assertThat(refused.path("code").asText()).isEqualTo("PATH_NOT_VALID");
    }

    @Test
    void aRemovedRowMovesTheCountsAndTheScaleAndTheExamPublishes() throws Exception {
        String base = create("HSA", "SUBJECT", null, "VAN", null);
        fillSource(BigDecimal.ONE);
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ArrayNode rows = (ArrayNode) section(edited, "VAN").path("blocks");
        int removed = rows.get(0).path("questionCount").asInt();
        rows.remove(0);
        grow(edited, section(edited, "VAN"), -removed, new BigDecimal(-removed));
        save(base, before, edited);
        assertScale(base, new BigDecimal(50 - removed));
        publish(base);
    }

    @ParameterizedTest
    @CsvSource({"FULL,", "PART,VAN"})
    void theWholeHsaExamAndItsLiteraturePartFollowTheSameRule(String scope, String part) throws Exception {
        String base = create("HSA", scope, part, null, null);
        BigDecimal scale = exam(base).path("maxScore").decimalValue();
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        addRow(edited, 3, null);
        save(base, before, edited);
        assertScale(base, scale.add(new BigDecimal(3)));
        assertNoStructuralIssue(base);
    }

    @ParameterizedTest
    @ValueSource(strings = {"QDA", "BCA"})
    void wholeExamsWithCombinationsFollowTheSameRule(String kind) throws Exception {
        String base = create(kind, "FULL", null, null, null);
        BigDecimal scale = exam(base).path("maxScore").decimalValue();
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        BigDecimal each = addRow(edited, 1, null).path("requiredPointsPerQuestion").decimalValue();
        save(base, before, edited);
        assertScale(base, scale.add(each));
        assertNoStructuralIssue(base);
    }

    @ParameterizedTest
    @CsvSource({"50,51", "10,10"})
    void aLinearExamMovesItsReferenceAndTheScaleThatEqualsIt(String scale, String expected) throws Exception {
        String base = create("HSA", "SUBJECT", null, "VAN", null);
        entityManager.flush();
        entityManager.clear();
        jdbc.update("UPDATE exam.exam SET practice_scoring = 'LINEAR', reference_max = 50, max_score = ? WHERE id = ?",
                new BigDecimal(scale), id(base));
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        addRow(edited, 1, null);
        save(base, before, edited);
        assertThat(exam(base).path("referenceMax").decimalValue()).isEqualByComparingTo("51");
        assertScale(base, new BigDecimal(expected));
    }

    /** ES-D-9 (T-1): as the web sends it, the counts go to zero and the points of the part stay; so does the scale. */
    @Test
    void omittingTheOnlyRowKeepsTheScaleAndTheDraftIsSaved() throws Exception {
        String base = create("BCA", "SUBJECT", null, "VAN", null);
        assertScale(base, new BigDecimal("25"));
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ObjectNode section = section(edited, "VAN");
        assertThat(section.path("blocks")).hasSize(1);
        ((ObjectNode) section.path("blocks").get(0)).put("omitted", true);
        grow(edited, section, -section.path("questionCount").asInt(), BigDecimal.ZERO);
        save(base, before, edited);
        assertScale(base, new BigDecimal("25"));
        assertThat(codes(check(base))).contains("PART_POINTS_MISMATCH");

        save(base, structure(base), before.deepCopy());
        assertScale(base, new BigDecimal("25"));
        assertNoStructuralIssue(base);
    }

    /** ES-D-10 (R2-14): as the web sends it, the counts follow the switch; the points of the part and the scale stay. */
    @Test
    void turningRowsOffAndOnOverManySavesNeverMovesThePointsOrTheScale() throws Exception {
        String base = create("BCA", "SUBJECT", null, "VAN", null);
        addEssay(base, 25);
        assertPointsAndScale(base, 50);
        toggle(base, true, 0);
        assertPointsAndScale(base, 50);
        assertThat(codes(check(base))).contains("PART_POINTS_MISMATCH");
        toggle(base, true, 1);
        assertPointsAndScale(base, 50);
        toggle(base, false, 0, 1);
        assertPointsAndScale(base, 50);
        assertNoStructuralIssue(base);
    }

    /**
     * T-6, ES-D-11, as the web sends it: "Viết đoạn văn" takes the remainder and "Viết bài văn" is omitted in one save, the
     * section goes from 7 to 6 questions; points and scale stay at 10 there and when the row is back on.
     */
    @Test
    void omittingARowBesideTheRemainderTakesItsQuestionsOutAndMovesNoPoints() throws Exception {
        String base = create("THPTQG", "SUBJECT", null, "VAN", null);
        JsonNode before = structure(base);
        assertThat(section(before, "VAN").path("questionCount").asInt()).isEqualTo(7);
        ObjectNode edited = before.deepCopy();
        ObjectNode section = section(edited, "VAN");
        int last = section.path("blocks").size() - 1;
        ((ObjectNode) section.path("blocks").get(last - 1)).putNull("questionCount");
        omitted(edited, section, last, true);
        save(base, before, edited);
        assertPointsAndScale(base, 10);
        assertThat(section(structure(base), "VAN").path("questionCount").asInt()).isEqualTo(6);
        // UNI-1744 v2 (#418): Ngữ văn THPTQG dùng PART_TOTAL = 10 cho ô ESSAY, nên tắt 1 dòng chia đều 10/6 cho 6 câu
        // còn lại (tổng điểm vẫn = 10, không lệch PART_POINTS_MISMATCH) và đánh dấu ô cần kiểm tra lại ở bước 3.
        JsonNode off = check(base);
        assertThat(off.path("totalPoints").decimalValue()).isEqualByComparingTo("10");
        assertThat(codes(off)).contains("OMITTED_GROUPS_PRESENT")
                .doesNotContain("PART_POINTS_MISMATCH", "SECTION_TOTAL_MISMATCH", "PART_TOTAL_MISMATCH");
        assertThat(scoringCell(base, "VAN", "ESSAY").path("needsReview").asBoolean()).isTrue();
        toggle(base, false, last);
        assertPointsAndScale(base, 10);
        assertThat(section(structure(base), "VAN").path("questionCount").asInt()).isEqualTo(7);
        assertNoStructuralIssue(base);
    }

    /** ES-D-11, known limit: a caller that omits the row and leaves the section count alone adds to the remainder. */
    @Test
    void omittingARowBesideTheRemainderWithTheSectionCountLeftAloneMovesTheScale() throws Exception {
        String base = create("THPTQG", "SUBJECT", null, "VAN", null);
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ArrayNode rows = (ArrayNode) section(edited, "VAN").path("blocks");
        ((ObjectNode) rows.get(rows.size() - 2)).putNull("questionCount");
        ((ObjectNode) rows.get(rows.size() - 1)).put("omitted", true);
        save(base, before, edited);
        assertScale(base, new BigDecimal("12"));
    }

    /**
     * ES-D-11, the rows of the template and one of 3 x 1 (10 questions, 13 points): X edits that row, gives the remainder
     * out and omits the last row; Y omits it first and edits last. They differ in the section count only.
     */
    @ParameterizedTest
    @CsvSource({"X,8,12", "Y,9,14"})
    void theOrderOfAnEditAndASwitchIsToldByTheSectionCount(String order, int questions, int expected) throws Exception {
        String base = remainderBase();
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ObjectNode section = section(edited, "VAN");
        ArrayNode rows = (ArrayNode) section.path("blocks");
        int last = rows.size() - 1;
        ((ObjectNode) rows.get(last - 2)).putNull("questionCount");
        ((ObjectNode) rows.get(last)).put("questionCount", 2);
        ((ObjectNode) rows.get(last - 1)).put("omitted", true);
        grow(edited, section, questions - 10, new BigDecimal(expected - 13));
        save(base, before, edited);
        assertPointsAndScale(base, expected);
    }

    /** ES-D-11, siblings of T-6: 13 stays 13 and, saved with the row omitted, 9 stays 9. */
    @Test
    void aRowThatStopsOrStartsTakingTheRemainderBesideASwitchMovesNothing() throws Exception {
        String base = remainderBase();
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ObjectNode section = section(edited, "VAN");
        ArrayNode rows = (ArrayNode) section.path("blocks");
        int last = rows.size() - 1;
        ((ObjectNode) rows.get(last - 2)).putNull("questionCount");
        save(base, before, edited);
        assertPointsAndScale(base, 13);
        before = structure(base);
        edited = before.deepCopy();
        section = section(edited, "VAN");
        ((ObjectNode) section.path("blocks").get(last - 2)).put("questionCount", 1);
        omitted(edited, section, last - 1, true);
        save(base, before, edited);
        assertPointsAndScale(base, 13);

        before = structure(base);
        edited = before.deepCopy();
        ((ObjectNode) edited.at("/parts/0")).put("maxPoints", 9);
        save(base, before, edited);
        patchExam(base, "\"maxScore\":9");
        before = structure(base);
        edited = before.deepCopy();
        section = section(edited, "VAN");
        ((ObjectNode) section.path("blocks").get(last - 2)).putNull("questionCount");
        omitted(edited, section, last - 1, false);
        save(base, before, edited);
        assertPointsAndScale(base, 9);
    }

    /**
     * R2-21, as the web sends it: BCA of two rows of 25, one takes the remainder; off and on again over many saves the
     * section keeps 2 questions, so the exam ends where it began and publishes with both. While it is off the check reports it.
     */
    @Test
    void turningTheRemainderRowItselfOffAndOnOverManySavesEndsWhereItBegan() throws Exception {
        String base = create("BCA", "SUBJECT", null, "VAN", null);
        addEssay(base, 25);
        JsonNode plain = structure(base);
        ObjectNode edited = plain.deepCopy();
        ((ObjectNode) section(edited, "VAN").path("blocks").get(0)).putNull("questionCount");
        save(base, plain, edited);
        JsonNode begin = structure(base);
        fillSource(new BigDecimal(25));
        for (int round = 0; round < 2; round++) {
            omitRemainder(base, true);
            assertPointsAndScale(base, 50);
            assertThat(section(structure(base), "VAN").path("questionCount").asInt()).isEqualTo(2);
            JsonNode off = check(base);
            assertThat(off.path("status").asText()).isEqualTo("INVALID");
            assertThat(codes(off)).contains("PART_POINTS_MISMATCH", "POINTS_TOTAL_MISMATCH", "SECTION_TOTAL_MISMATCH");
            omitRemainder(base, false);
            assertPointsAndScale(base, 50);
        }
        assertThat(withoutEmptyLocks(structure(base).deepCopy())).isEqualTo(withoutEmptyLocks(begin.deepCopy()));
        JsonNode result = check(base);
        assertThat(result.path("status").asText()).as(issues(result).toString()).isEqualTo("VALID");
        int questions = 0;
        for (JsonNode part : preview(base).path("parts")) for (JsonNode block : part.path("blocks")) questions += block.path("items").size();
        assertThat(questions).isEqualTo(2);
        publish(base);
    }

    /** R2-21, THPTQG of 10 questions and 13 points: b edited (14), the remainder row off, saved, on: 14, no structural issue. */
    @Test
    void turningTheRemainderRowOffBesideAnEditKeepsWhatTheEditMoved() throws Exception {
        String base = remainderBase();
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ArrayNode rows = (ArrayNode) section(edited, "VAN").path("blocks");
        int last = rows.size() - 1;
        ((ObjectNode) rows.get(last - 2)).putNull("questionCount");
        save(base, before, edited);
        assertPointsAndScale(base, 13);
        before = structure(base);
        edited = before.deepCopy();
        rows = (ArrayNode) section(edited, "VAN").path("blocks");
        ((ObjectNode) rows.get(last)).put("questionCount", 2);
        ((ObjectNode) rows.get(last - 2)).put("omitted", true);
        ((ObjectNode) edited.at("/parts/0")).put("maxPoints", 14);
        save(base, before, edited);
        assertPointsAndScale(base, 14);
        before = structure(base);
        edited = before.deepCopy();
        ((ObjectNode) section(edited, "VAN").path("blocks").get(last - 2)).put("omitted", false);
        save(base, before, edited);
        assertPointsAndScale(base, 14);
        assertThat(section(structure(base), "VAN").path("questionCount").asInt()).isEqualTo(10);
        // UNI-1744 v2 (#418): ô ESSAY của Ngữ văn THPTQG giữ PART_TOTAL = 10 (8 câu ESSAY chia đều 10 + 2 câu
        // SINGLE_CHOICE = 12 so với thang 14) cho tới khi người soạn cập nhật tổng điểm phần ở bước 3.
        JsonNode beforeScoring = check(base);
        assertThat(issues(beforeScoring).stream()
                .filter(issue -> STRUCTURAL.contains(issue.path("code").asText())
                        && "ERROR".equals(issue.path("severity").asText())
                        && !"PART_POINTS_MISMATCH".equals(issue.path("code").asText())
                        && !"POINTS_TOTAL_MISMATCH".equals(issue.path("code").asText()))
                .toList()).isEmpty();
        assertThat(beforeScoring.path("totalPoints").decimalValue()).isEqualByComparingTo("12");
        assertThat(codes(beforeScoring)).contains("PART_POINTS_MISMATCH", "POINTS_TOTAL_MISMATCH");
        updatePartTotal(base, "VAN", "ESSAY", new BigDecimal("12"));
        assertNoStructuralIssue(base);
    }

    private void omitRemainder(String base, boolean omitted) throws Exception {
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ((ObjectNode) section(edited, "VAN").path("blocks").get(0)).put("omitted", omitted);
        save(base, before, edited);
    }

    /** ES-D-11, known limit: saved by an older version (section count left alone), turned back on: 8 questions, 12 for 10. */
    @Test
    void anOmissionSavedBeforeTheSectionCountFollowedIsNotConverted() throws Exception {
        String base = create("THPTQG", "SUBJECT", null, "VAN", null);
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ArrayNode rows = (ArrayNode) section(edited, "VAN").path("blocks");
        int last = rows.size() - 1;
        ((ObjectNode) rows.get(last - 1)).putNull("questionCount");
        ((ObjectNode) rows.get(last)).put("omitted", true);
        save(base, before, edited);
        patchExam(base, "\"maxScore\":10");
        toggle(base, false, last);
        assertPointsAndScale(base, 10);
        assertThat(section(structure(base), "VAN").path("questionCount").asInt()).isEqualTo(8);
        // UNI-1744 v2 (#418): ô ESSAY của Ngữ văn THPTQG dùng PART_TOTAL = 10 nên 8 câu được chia đều 10/8 = 1,25 điểm
        // (tổng vẫn = 10, không phát PART_POINTS_MISMATCH/POINTS_TOTAL_MISMATCH) và ô mang cờ cần kiểm tra lại.
        JsonNode checked = check(base);
        assertThat(checked.path("totalPoints").decimalValue()).isEqualByComparingTo("10");
        assertThat(codes(checked)).doesNotContain("PART_POINTS_MISMATCH", "POINTS_TOTAL_MISMATCH",
                "SECTION_TOTAL_MISMATCH");
        assertThat(section(structure(base), "VAN").path("blocks"))
                .allSatisfy(block -> assertThat(block.path("requiredPointsPerQuestion").decimalValue())
                        .isEqualByComparingTo("1.25"));
        assertThat(scoringCell(base, "VAN", "ESSAY").path("needsReview").asBoolean()).isTrue();
    }

    /** ES-D-10: the writing rows of SPT are outside its scale of 3; the administrator adds their points by hand. */
    @Test
    void aRowTurnedBackOnStaysOutOfTheScale() throws Exception {
        String base = create("SPT", "SUBJECT", null, "VAN", null);
        assertScale(base, new BigDecimal("3"));
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ObjectNode section = (ObjectNode) edited.at("/parts/1/sections/0");
        ((ObjectNode) section.at("/blocks/0")).put("omitted", false).put("requiredPointsPerQuestion", 7);
        grow(edited, section, 1, BigDecimal.ZERO);
        save(base, before, edited);
        assertScale(base, new BigDecimal("3"));
        assertThat(codes(check(base))).contains("POINTS_TOTAL_MISMATCH");
    }

    /** ES-D-8 after ES-D-10: in one save the added row moves the scale; after a saved omission it waits for a match. */
    @Test
    void afterASavedOmissionAddedRowsMoveTheScaleOnlyOnceItMatchesAgain() throws Exception {
        // UNI-1744 v2 (#418): mọi dòng ESSAY trong cùng phần chia sẻ quy tắc của ô (25 điểm/câu), nên thêm dòng 2 câu
        // (50 điểm) để giữ mức điểm khác biệt với dòng gốc (25 điểm).
        String base = create("BCA", "SUBJECT", null, "VAN", null);
        addEssay(base, 25);
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ObjectNode section = section(edited, "VAN");
        omitted(edited, section, 0, true);
        essay(edited, section, 2, 25, new BigDecimal(50));
        save(base, before, edited);
        assertPointsAndScale(base, 100);

        base = create("BCA", "SUBJECT", null, "VAN", null);
        addEssay(base, 25);
        toggle(base, true, 0);
        before = structure(base);
        edited = before.deepCopy();
        essay(edited, section(edited, "VAN"), 2, 25, BigDecimal.ZERO);
        save(base, before, edited);
        assertPointsAndScale(base, 50);
        before = structure(base);
        edited = before.deepCopy();
        ((ObjectNode) edited.at("/parts/0")).put("maxPoints", 75);
        save(base, before, edited);
        patchExam(base, "\"maxScore\":75");
        addEssay(base, 25);
        assertPointsAndScale(base, 100);
        assertNoStructuralIssue(base);
    }

    /** UNI-3086: dòng mới thuộc ô biểu điểm đã có lấy điểm đã phản chiếu của ô khi dịch thang, không lấy điểm gửi lên. */
    @Test
    void addedRowInExistingCellMovesScaleByMirroredCellPoints() throws Exception {
        String base = create("BCA", "SUBJECT", null, "VAN", null);
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        essay(edited, section(edited, "VAN"), 1, 30, new BigDecimal(25));
        save(base, before, edited);
        assertPointsAndScale(base, 50);
        assertThat(section(structure(base), "VAN").path("blocks"))
                .allSatisfy(block -> assertThat(block.path("requiredPointsPerQuestion").decimalValue())
                        .isEqualByComparingTo("25"));

        before = structure(base);
        edited = before.deepCopy();
        ObjectNode section = section(edited, "VAN");
        ((ArrayNode) section.path("blocks")).addObject().put("name", "Plain " + UUID.randomUUID())
                .put("questionType", "ESSAY").put("questionCount", 1).putNull("requiredPointsPerQuestion");
        grow(edited, section, 1, new BigDecimal(25));
        save(base, before, edited);
        assertPointsAndScale(base, 75);
        assertNoStructuralIssue(base);
    }

    @Test
    void aScaleThatDidNotMatchBeforeTheEditIsKept() throws Exception {
        String base = create("HSA", "SUBJECT", null, "VAN", null);
        patchExam(base, "\"maxScore\":60");
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        addRow(edited, 1, null);
        save(base, before, edited);
        assertScale(base, new BigDecimal("60"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"HSA", "QDA", "BCA", "SPT", "SP2E", "THPTQG", "HSCA", "VSAT"})
    void anUneditedPutChangesNothing(String kind) throws Exception {
        String base = create(kind, "SUBJECT", null, "VAN", null);
        JsonNode before = structure(base);
        JsonNode exam = exam(base);
        save(base, before, before.deepCopy());
        assertThat(withoutEmptyLocks(structure(base))).isEqualTo(withoutEmptyLocks(before));
        assertThat(exam(base).path("maxScore")).isEqualTo(exam.path("maxScore"));
        assertThat(exam(base).path("referenceMax")).isEqualTo(exam.path("referenceMax"));
        assertThat(exam(base).path("questionCount")).isEqualTo(exam.path("questionCount"));
    }

    /** AC-B4 on a copy, whose parts all look alike: a row more in every part that is counted. */
    @ParameterizedTest
    @ValueSource(strings = {"HSCA", "SP2E", "SPT", "VSAT"})
    void aCopyTakesRowsInEveryLiteraturePart(String kind) throws Exception {
        String base = copy(create(kind, "SUBJECT", null, "VAN", null));
        BigDecimal scale = exam(base).path("maxScore").decimalValue();
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        BigDecimal added = BigDecimal.ZERO;
        for (JsonNode part : edited.path("parts")) {
            ObjectNode section = (ObjectNode) part.path("sections").get(0);
            if (section.path("questionCount").asInt() > 0) {
                added = added.add(addRow(edited, section, 1, null).path("requiredPointsPerQuestion").decimalValue());
            }
        }
        save(base, before, edited);
        assertScale(base, scale.add(added));
        assertNoStructuralIssue(base);
    }

    @ParameterizedTest
    @CsvSource({"HSCA,1", "SP2E,1", "SPT,1", "VSAT,3"})
    void anOmittedRowCannotBeRemovedUnlessItWasMissing(String kind, int part) throws Exception {
        String base = create(kind, "SUBJECT", null, "VAN", null);
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ((ArrayNode) edited.at("/parts/" + part + "/sections/0/blocks")).remove(0);
        ObjectNode body = mapper.createObjectNode().put("expectedRevision", before.path("revision").asLong());
        body.set("parts", edited.path("parts"));
        JsonNode refused = json(put(base + "/structure").with(asUser(Permissions.EXAM_MODIFY))
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()), 422);
        assertThat(refused.findValuesAsText("code")).contains("EXAM_STRUCTURE_INVALID", "OMITTED_BLOCK_LOCKED");

        entityManager.flush();
        entityManager.clear();
        jdbc.update("UPDATE exam.exam_structure SET parts = parts #- ARRAY['parts', ?, 'sections', '0', 'blocks', '0'] "
                + "WHERE exam_id = ?", String.valueOf(part), id(base));
        before = structure(base);
        edited = before.deepCopy();
        addRow(edited, 1, null);
        save(base, before, edited);
        assertThat(codes(check(base))).doesNotContain("OMITTED_BLOCK_LOCKED");
    }

    @ParameterizedTest
    @CsvSource({"RAW,50,50", "LINEAR,50,50", "LINEAR,60,60"})
    void loadingTheTemplateAgainTakesTheRowsBackOutOfCountsAndScale(String scoring, BigDecimal scale, BigDecimal expected)
            throws Exception {
        String base = create("HSA", "SUBJECT", null, "VAN", null);
        entityManager.flush();
        entityManager.clear();
        if ("LINEAR".equals(scoring)) {
            jdbc.update("UPDATE exam.exam SET practice_scoring = 'LINEAR', reference_max = ?, max_score = ? WHERE id = ?",
                    scale, scale, id(base));
        }
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        addRow(edited, 1, null);
        ((ObjectNode) edited.at("/parts/0")).put("durationMinutes", 55);
        save(base, before, edited);
        JsonNode loaded = load(base, "KEEP_EDITED");
        JsonNode part = loaded.path("parts").get(0);
        assertThat(part.path("durationMinutes").asInt()).isEqualTo(55);
        assertThat(part.path("questionCount").asInt()).isEqualTo(50);
        assertThat(part.path("questionCountOnPaper").asInt()).isEqualTo(50);
        assertThat(part.path("maxPoints").decimalValue()).isEqualByComparingTo("50");
        assertThat(section(loaded, "VAN").path("questionCount").asInt()).isEqualTo(50);
        assertScale(base, expected);
        if ("LINEAR".equals(scoring)) {
            assertThat(exam(base).path("referenceMax").decimalValue()).isEqualByComparingTo(expected);
        }
    }

    /** R2-13: the base saves an omitted row with the counts, points and scale of the template; those are no edits. */
    @ParameterizedTest
    @CsvSource({"BCA,25,25", "THPTQG,4,10"})
    void loadingTheTemplateAgainDoesNotAddThePointsOfAnOmittedRow(String kind, BigDecimal each, BigDecimal points)
            throws Exception {
        String base = create(kind, "SUBJECT", null, "VAN", null);
        JsonNode before = structure(base);
        assertThat(before.at("/parts/0/maxPoints").decimalValue()).isEqualByComparingTo(points);
        ObjectNode edited = before.deepCopy();
        ObjectNode row = null;
        for (JsonNode block : section(edited, "VAN").path("blocks")) {
            if (block.path("requiredPointsPerQuestion").decimalValue().compareTo(each) == 0) row = (ObjectNode) block;
        }
        row.put("omitted", true);
        save(base, before, edited);
        entityManager.flush();
        entityManager.clear();
        jdbc.update("UPDATE exam.exam SET max_score = ? WHERE id = ?", points, id(base));
        assertThat(structure(base).at("/parts/0/maxPoints").decimalValue()).isEqualByComparingTo(points);
        JsonNode loaded = load(base, "KEEP_EDITED");
        assertThat(loaded.at("/parts/0/maxPoints").decimalValue()).isEqualByComparingTo(points);
        assertScale(base, points);
        assertNoStructuralIssue(base);
    }

    /** R2-13 with ES-D-10: one row omitted and another added, in one save or in two, loads back to the template. */
    @ParameterizedTest
    @CsvSource({"RAW,true,75", "RAW,false,25", "LINEAR,true,75", "LINEAR,false,25"})
    void loadingTheTemplateAgainAfterOneRowWasOmittedAndAnotherAdded(String scoring, boolean oneSave, int points)
            throws Exception {
        String base = create("BCA", "SUBJECT", null, "VAN", null);
        if ("LINEAR".equals(scoring)) {
            entityManager.flush();
            entityManager.clear();
            jdbc.update("UPDATE exam.exam SET practice_scoring = 'LINEAR', reference_max = 25, max_score = 25 WHERE id = ?", id(base));
        }
        if (!oneSave) toggle(base, true, 0);
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ObjectNode section = section(edited, "VAN");
        if (oneSave) omitted(edited, section, 0, true);
        essay(edited, section, 2, 25, new BigDecimal(points - 25));
        save(base, before, edited);
        assertPointsAndScale(base, points);
        JsonNode loaded = load(base, "KEEP_EDITED");
        assertThat(loaded.at("/parts/0/questionCount").asInt()).isEqualTo(1);
        assertPointsAndScale(base, 25);
        if ("LINEAR".equals(scoring)) {
            assertThat(exam(base).path("referenceMax").decimalValue()).isEqualByComparingTo("25");
        }
        assertNoStructuralIssue(base);
    }

    @Test
    void loadingTheTemplateAgainKeepsTheEditedNumbersOfAnotherSubject() throws Exception {
        String base = create("HSA", "FULL", null, null, null);
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        addRow(edited, 1, null);
        ObjectNode section = section(edited, "TOAN");
        section.put("questionCount", 45);
        int van = -1;
        int math = -1;
        for (int i = 0; i < edited.path("parts").size(); i++) {
            for (JsonNode candidate : edited.path("parts").get(i).path("sections")) {
                if (candidate == section) math = i;
                if ("VAN".equals(candidate.path("subjectCode").asText())) van = i;
            }
        }
        ((ObjectNode) edited.path("parts").get(math)).put("questionCount", 45);
        save(base, before, edited);
        JsonNode loaded = load(base, "KEEP_EDITED");
        assertThat(loaded.at("/parts/" + math + "/questionCount").asInt()).isEqualTo(45);
        assertThat(section(loaded, "TOAN").path("questionCount").asInt()).isEqualTo(45);
        assertThat(loaded.at("/parts/" + van + "/questionCount").asInt()).isEqualTo(50);
        assertThat(section(loaded, "VAN").path("questionCount").asInt()).isEqualTo(50);
    }

    @Test
    void anotherSubjectOfAnHscaTemplateIsNoLongerLocked() throws Exception {
        // uniworkos 1769: H-SCA templates no longer fix their row counts; an added row is a normal edit.
        String base = create("HSCA", "SUBJECT", null, "TOAN", null);
        BigDecimal scale = exam(base).path("maxScore").decimalValue();
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        addRow(edited, "TOAN", 1, null);
        save(base, before, edited);
        assertScale(base, scale);
        assertThat(codes(check(base))).doesNotContain("BLOCK_COUNT_LOCKED");
    }

    /** A PUT writes the default {@code answerTypeLocked: false} out; that is the same structure. */
    private static JsonNode withoutEmptyLocks(JsonNode structure) {
        for (JsonNode row : structure.findParents("answerTypeLocked")) {
            if (!row.path("answerTypeLocked").asBoolean()) ((ObjectNode) row).remove("answerTypeLocked");
        }
        return structure.path("parts");
    }

    private static UUID id(String base) {
        return UUID.fromString(base.substring(base.lastIndexOf('/') + 1));
    }

    private String copy(String base) throws Exception {
        JsonNode copy = json(post(base + "/duplicate").with(asUser(Permissions.EXAM_MODIFY))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Copy\"}"), 201);
        return "/api/v1/admin/exams/" + copy.path("id").asText();
    }

    private JsonNode load(String base, String policy) throws Exception {
        ObjectNode body = mapper.createObjectNode().put("templateCode", exam(base).path("templateCode").asText())
                .put("confirmReplace", true).put("overviewPolicy", policy)
                .put("expectedRevision", structure(base).path("revision").asLong());
        return json(post(base + "/structure/template").with(asUser(Permissions.EXAM_MODIFY))
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()), 200);
    }

    private void assertNoStructuralIssue(String base) throws Exception {
        assertThat(issues(check(base)).stream().filter(issue -> STRUCTURAL.contains(issue.path("code").asText())
                && "ERROR".equals(issue.path("severity").asText())).toList()).isEmpty();
    }

    private static List<String> errors(JsonNode result) {
        return issues(result).stream().filter(issue -> "ERROR".equals(issue.path("severity").asText()))
                .map(issue -> issue.path("code").asText()).toList();
    }

    private void assertScale(String base, BigDecimal expected) throws Exception {
        assertThat(exam(base).path("maxScore").decimalValue()).isEqualByComparingTo(expected);
    }

    private JsonNode exam(String base) throws Exception {
        return json(get(base).with(asUser(Permissions.EXAM_VIEW)), 200);
    }

    private void patchExam(String base, String fields) throws Exception {
        json(patch(base).with(asUser(Permissions.EXAM_MODIFY)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedRevision\":" + exam(base).path("revision").asLong() + "," + fields + "}"), 200);
    }

    private static ObjectNode addRow(ObjectNode structure, int questions, Integer setSize) {
        return addRow(structure, "VAN", questions, setSize);
    }

    /** As the web does: a row at the end of the first section; the counts and points of section and part follow. */
    private static ObjectNode addRow(ObjectNode structure, String subject, int questions, Integer setSize) {
        return addRow(structure, section(structure, subject), questions, setSize);
    }

    private static ObjectNode addRow(ObjectNode structure, ObjectNode section, int questions, Integer setSize) {
        ArrayNode rows = (ArrayNode) section.path("blocks");
        JsonNode last = null;
        for (JsonNode row : rows) if (!row.path("omitted").asBoolean()) last = row;
        BigDecimal each = last.path("requiredPointsPerQuestion").decimalValue();
        ObjectNode row = rows.addObject().put("name", "Added " + UUID.randomUUID())
                .put("questionType", setSize == null ? "SINGLE_CHOICE" : "QUESTION_SET")
                .put("questionCount", questions).put("requiredPointsPerQuestion", each);
        if (setSize != null) {
            row.put("childAnswerType", "SINGLE_CHOICE").put("setCount", questions / setSize).put("setSize", setSize);
        }
        grow(structure, section, questions, each.multiply(BigDecimal.valueOf(questions)));
        return row;
    }

    private void addEssay(String base, int points) throws Exception {
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        essay(edited, section(edited, "VAN"), points, BigDecimal.valueOf(points));
        save(base, before, edited);
    }

    /** {@code partPoints} is what the web adds to the part. */
    private static void essay(ObjectNode structure, ObjectNode section, int points, BigDecimal partPoints) {
        essay(structure, section, 1, points, partPoints);
    }

    private static void essay(ObjectNode structure, ObjectNode section, int questions, int points, BigDecimal partPoints) {
        ((ArrayNode) section.path("blocks")).addObject().put("name", "Essay " + UUID.randomUUID()).put("questionType", "ESSAY")
                .put("questionCount", questions).put("requiredPointsPerQuestion", points);
        grow(structure, section, questions, partPoints);
    }

    /** The THPTQG subject with a row of 3 x 1 at the end: 10 questions, 13 points. */
    private String remainderBase() throws Exception {
        String base = create("THPTQG", "SUBJECT", null, "VAN", null);
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ObjectNode section = section(edited, "VAN");
        ((ArrayNode) section.path("blocks")).addObject().put("name", "Row " + UUID.randomUUID())
                .put("questionType", "SINGLE_CHOICE").put("questionCount", 3).put("requiredPointsPerQuestion", 1);
        grow(edited, section, 3, new BigDecimal(3));
        save(base, before, edited);
        assertPointsAndScale(base, 13);
        return base;
    }

    private void toggle(String base, boolean omitted, int... rows) throws Exception {
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        for (int row : rows) omitted(edited, section(edited, "VAN"), row, omitted);
        save(base, before, edited);
    }

    private static void omitted(ObjectNode structure, ObjectNode section, int row, boolean omitted) {
        ((ObjectNode) section.path("blocks").get(row)).put("omitted", omitted);
        grow(structure, section, omitted ? -1 : 1, BigDecimal.ZERO);
    }

    private void assertPointsAndScale(String base, int expected) throws Exception {
        assertThat(structure(base).at("/parts/0/maxPoints").decimalValue()).isEqualByComparingTo(String.valueOf(expected));
        assertScale(base, new BigDecimal(expected));
    }

    private static void grow(ObjectNode structure, ObjectNode section, int questions, BigDecimal points) {
        add(section, "questionCount", questions);
        for (JsonNode part : structure.path("parts")) {
            for (JsonNode candidate : part.path("sections")) {
                if (candidate != section) continue;
                for (String field : List.of("questionCount", "questionCountOnPaper", "questionCountRequired")) {
                    add((ObjectNode) part, field, questions);
                }
                if (part.hasNonNull("maxPoints")) {
                    ((ObjectNode) part).put("maxPoints", part.path("maxPoints").decimalValue().add(points));
                }
            }
        }
    }

    private static void add(ObjectNode node, String field, int delta) {
        if (node.hasNonNull(field)) node.put(field, node.path(field).asInt() + delta);
    }

    private static String blockId(JsonNode structure, String name) {
        for (JsonNode row : section(structure, "VAN").path("blocks")) {
            if (name.equals(row.path("name").asText())) return row.path("id").asText();
        }
        throw new AssertionError("no row " + name);
    }

    private JsonNode preview(String base) throws Exception {
        JsonNode response = json(post(base + "/preview").with(asUser(Permissions.EXAM_VIEW))
                .contentType(MediaType.APPLICATION_JSON).content("{\"target\":{\"kind\":\"EXAM\"},\"seed\":7}"), 200);
        assertThat(response.path("status").asText()).as(response.path("issues").toString()).isEqualTo("GENERATED");
        return response.path("paper");
    }

    private static List<JsonNode> items(JsonNode paper, String blockId) {
        List<JsonNode> items = new ArrayList<>();
        for (JsonNode part : paper.path("parts")) for (JsonNode block : part.path("blocks")) {
            if (blockId.equals(block.path("blockId").asText())) block.path("items").forEach(items::add);
        }
        return items;
    }

    private JsonNode scoring(String base) throws Exception {
        return json(get(base + "/scoring").with(asUser(Permissions.EXAM_VIEW)), 200);
    }

    private JsonNode scoringCell(String base, String subjectCode, String questionType) throws Exception {
        for (JsonNode cell : scoring(base).path("cells")) {
            if (subjectCode.equals(cell.path("subjectCode").asText())
                    && questionType.equals(cell.path("questionType").asText())) {
                return cell;
            }
        }
        throw new AssertionError("no scoring cell " + subjectCode + "/" + questionType);
    }

    /** UNI-1744 v2 (#418): xác nhận các ô cần kiểm tra lại sau khi bước 2 đổi số câu trước khi công bố. */
    private void confirmScoringReview(String base) throws Exception {
        JsonNode sheet = scoring(base);
        ArrayNode reviewed = mapper.createArrayNode();
        for (JsonNode cell : sheet.path("cells")) {
            if (cell.path("needsReview").asBoolean()) {
                reviewed.add(cell.path("cellKey").asText());
            }
        }
        if (reviewed.isEmpty()) return;
        ObjectNode body = mapper.createObjectNode();
        body.put("expectedRevision", sheet.path("revision").asLong());
        body.set("examRule", sheet.path("examRule"));
        body.set("overrides", sheet.path("overrides"));
        body.set("reviewedCellKeys", reviewed);
        body.set("settings", sheet.path("settings"));
        json(put(base + "/scoring").with(asUser(Permissions.EXAM_MODIFY))
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()), 200);
    }

    private void updatePartTotal(String base, String subjectCode, String questionType, BigDecimal partTotal)
            throws Exception {
        JsonNode sheet = scoring(base);
        JsonNode cell = scoringCell(base, subjectCode, questionType);
        ArrayNode overrides = sheet.path("overrides").deepCopy();
        boolean updated = false;
        for (JsonNode ov : overrides) {
            if ("PART".equals(ov.path("scope").asText())
                    && cell.path("partId").asText().equals(ov.path("partId").asText())
                    && subjectCode.equals(ov.path("subjectCode").asText())
                    && questionType.equals(ov.path("questionType").asText())) {
                ((ObjectNode) ov).put("inputMode", "PART_TOTAL").put("partTotal", partTotal);
                updated = true;
            }
        }
        assertThat(updated).as("expected PART override for " + subjectCode + "/" + questionType).isTrue();
        ArrayNode reviewed = mapper.createArrayNode();
        for (JsonNode each : sheet.path("cells")) {
            if (each.path("needsReview").asBoolean()) reviewed.add(each.path("cellKey").asText());
        }
        ObjectNode body = mapper.createObjectNode();
        body.put("expectedRevision", sheet.path("revision").asLong());
        body.set("examRule", sheet.path("examRule"));
        body.set("overrides", overrides);
        body.set("reviewedCellKeys", reviewed);
        body.set("settings", sheet.path("settings"));
        json(put(base + "/scoring").with(asUser(Permissions.EXAM_MODIFY))
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()), 200);
    }

    private void publish(String base) throws Exception {
        confirmScoringReview(base);
        UUID exam = id(base);
        ExamListingFixture.fill(jdbc, exam);
        entityManager.flush();
        entityManager.clear();
        JsonNode result = check(base);
        assertThat(result.path("status").asText()).as(issues(result).toString()).isEqualTo("VALID");
        ObjectNode body = mapper.createObjectNode().put("expectedRevision",
                jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, exam));
        body.putArray("pathIds").add("default");
        mockMvc.perform(post(base + "/publish").with(asUser(Permissions.EXAM_PUBLISH))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body.toString())).andExpect(status().isOk());
    }

    /** Single-choice and five-question sets of Ngữ văn for the added rows; the rest of a paper draws on the dev data. */
    private void fillSource(BigDecimal points) {
        UUID van = jdbc.queryForObject("SELECT i.id FROM catalog.catalog_item i JOIN catalog.catalog_group g ON g.id = i.group_id "
                + "WHERE g.code = 'SUBJECT' AND i.code = 'VAN'", UUID.class);
        for (int i = 0; i < 10; i++) {
            UUID id = UUID.randomUUID();
            insert(id, "SINGLE_CHOICE", van, points, "{\"content\":\"q\",\"points\":" + points + ",\"body\":{\"type\":\"SINGLE_CHOICE\"," + OPTIONS + "}}");
        }
        for (int i = 0; i < 3; i++) set(van, points);
    }

    private void insert(UUID id, String type, UUID subject, BigDecimal points, String snapshot) {
        jdbc.update("insert into questionbank.question(id, code, type, status, subject_item_id, current_version_no, points) "
                + "values (?,?,?,'READY',?,1,?)", id, "LR-" + id, type, subject, points);
        version(id, snapshot);
    }

    private void version(UUID id, String snapshot) {
        jdbc.update("insert into questionbank.question_version(question_id,version_no,snapshot) values (?,1,cast(? as jsonb))",
                id, snapshot);
    }

    private void set(UUID subject, BigDecimal points) {
        BigDecimal total = points.multiply(BigDecimal.valueOf(5));
        UUID parent = UUID.randomUUID();
        List<String> children = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            children.add("{\"id\":\"" + UUID.randomUUID() + "\",\"body\":{\"type\":\"SINGLE_CHOICE\"," + OPTIONS + "}}");
        }
        insert(parent, "QUESTION_SET", subject, total, "{\"content\":\"set\",\"points\":" + total + ",\"body\":{\"type\":\"QUESTION_SET\","
                + "\"passage\":\"p\",\"children\":[" + String.join(",", children) + "]}}");
        for (int i = 0; i < 5; i++) {
            UUID child = UUID.fromString(children.get(i).substring(7, 43));
            jdbc.update("insert into questionbank.question(id, code, type, status, parent_id, position, points) "
                    + "values (?,?,'SINGLE_CHOICE','READY',?,?,?)", child, "LR-" + child, parent, i, points);
            version(child, "{\"content\":\"child\",\"points\":" + points + ",\"body\":{\"type\":\"SINGLE_CHOICE\"," + OPTIONS + "}}");
        }
    }
}
