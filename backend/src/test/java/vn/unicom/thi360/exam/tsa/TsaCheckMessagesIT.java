package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.unicom.thi360.exam.tsa.TsaCheckSupport.errors;
import static vn.unicom.thi360.exam.tsa.TsaCheckSupport.issues;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.domain.ChildCondition;
import vn.unicom.thi360.exam.domain.CountRange;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** T11 AC-1 (TSA AC 11, 17, 22, 23, 27: vi word for word, en complete) and AC-5 (TSA AC 51). */
@Transactional
class TsaCheckMessagesIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;

    private TsaSourceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new TsaSourceFixture(jdbc, mapper, "TsaCheckMessagesIT");
    }

    /**
     * TSA AC 11: no READY question fits position 26 (its node holds drag-and-drop questions at another level only);
     * one blocking error at row 26 naming type, grade, level, topic, with none of the other-level questions counted.
     */
    @Test
    void positionWithoutSourceNamesTypeGradeLevelAndTopic() throws Exception {
        UUID examId = mathExam(26, "Hàm số");
        for (int i = 0; i < 3; i++) {
            fixture.single("TOAN").type(QuestionType.MATCHING).matching(3, 3).grade("G12").level("NB").knowledge(lastNode).insert();
        }
        JsonNode result = check(examId);

        assertThat(result.path("status").asText()).isEqualTo("INVALID");
        List<JsonNode> errors = errors(result);
        assertThat(errors).as(result.toPrettyString()).hasSize(1);
        JsonNode issue = errors.getFirst();
        assertThat(issue.path("code").asText()).isEqualTo("ROW_SHORTAGE");
        assertThat(issue.path("required").asInt()).isEqualTo(1);
        assertThat(issue.path("available").asInt()).as("questions at another level are no source").isZero();
        assertThat(issue.path("target").path("sectionId").asText()).isEqualTo("tsa-toan");
        assertThat(issue.path("target").path("blockId").asText()).isEqualTo("pos-26");
        assertThat(issue.path("message").path("vi").asText()).isEqualTo(
                "Toán học · Vị trí 26 cần câu kéo thả, lớp 12, mức Thông hiểu, chủ đề Hàm số. Chưa tìm được câu phù hợp.");
    }

    /**
     * TSA custom maths: rows without a matrix of their own under the subject's grade matrix. The bank's drag-and-drop
     * questions are grade 11, the subject takes grade 12 only: none is a source for the drag-and-drop row.
     */
    @Test
    void customRowCountsOnlyQuestionsTheSubjectMatrixTakes() throws Exception {
        UUID node = fixture.knowledgeRoot("TOAN_CUSTOM", "Toán tùy chỉnh");
        for (int i = 0; i < 2; i++) {
            fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).grade("G12").level("TH").knowledge(node).insert();
            fixture.single("TOAN").type(QuestionType.MATCHING).matching(3, 3).grade("G11").level("TH").knowledge(node).insert();
        }
        var subjectMatrix = new vn.unicom.thi360.exam.domain.BlockMatrix(vn.unicom.thi360.exam.domain.MatrixMode.SEPARATE,
                vn.unicom.thi360.exam.domain.MatrixUnit.COUNT, List.of(),
                List.of(new vn.unicom.thi360.exam.domain.MatrixDimensionValue("G12", BigDecimal.valueOf(3))), List.of(), List.of());
        ExamSection section = TsaStructureFixtures.mathSection("tsa-toan", 3, subjectMatrix, null, MapidMode.MATRIX,
                List.of(new MapidRule("src-subject", MapidRuleType.SOURCE, null, List.of(node), null, null, null)),
                vn.unicom.thi360.exam.domain.SectionLayout.CUSTOM, List.of(
                        TsaStructureFixtures.singleBlock("tsa-toan-sc", "Một lựa chọn", QuestionType.SINGLE_CHOICE, 2),
                        TsaStructureFixtures.singleBlock("tsa-toan-mc", "Kéo thả", QuestionType.MATCHING, 1)));
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 90, BigDecimal.valueOf(3));
        TsaCheckSupport.save(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), jdbc, entityManager, examId,
                TsaCheckSupport.onePart("Tư duy Toán học", section));

        JsonNode result = check(examId);
        List<JsonNode> errors = errors(result);
        assertThat(errors).as(result.toPrettyString()).hasSize(1);
        JsonNode issue = errors.getFirst();
        assertThat(issue.path("code").asText()).isEqualTo("ROW_SHORTAGE");
        assertThat(issue.path("target").path("blockId").asText()).isEqualTo("tsa-toan-mc");
        assertThat(issue.path("required").asInt()).isEqualTo(1);
        assertThat(issue.path("available").asInt()).as("grade 11 is no source under a grade 12 subject").isZero();
        assertThat(issue.path("message").path("vi").asText()).isEqualTo("Toán học · Dòng 2 cần 1 câu, hiện có 0 câu phù hợp.");
    }

    @Test
    void positionMessageInEnglishCarriesNoVietnamese() throws Exception {
        UUID examId = mathExam(26, "Functions");
        JsonNode issue = errors(check(examId)).getFirst();
        String en = issue.path("message").path("en").asText();
        assertThat(en).isEqualTo("Mathematics · Position 26 needs a drag and drop question, grade 12, Understanding level,"
                + " topic Functions. No matching question was found.");
        assertThat(TsaCheckSupport.VIETNAMESE.matcher(en).find()).isFalse();
    }

    /**
     * TSA AC 17: set C (child 10 single choice) is named at position 10 by skill; one set left is a row shortage. The
     * row reads only the node of this test, so the reading sets other data puts in the bank never count.
     */
    @Test
    void readingSetRejectedAtSkillPositionThenShortOfPassages() throws Exception {
        UUID node = fixture.knowledgeRoot("VAN_AC17", "Đọc hiểu AC 17");
        TsaSourceFixture.InsertedSet first = readingSet(node, QuestionType.MATCHING);
        TsaSourceFixture.InsertedSet second = readingSet(node, QuestionType.MATCHING);
        TsaSourceFixture.InsertedSet wrong = readingSet(node, QuestionType.SINGLE_CHOICE);
        TsaSourceFixture.InsertedSet foreign = readingSet(node, QuestionType.MULTIPLE_CHOICE);
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "VAN", 30, BigDecimal.valueOf(20));
        TsaCheckSupport.save(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), jdbc, entityManager, examId, TsaCheckSupport.onePart("Tư duy Đọc hiểu",
                TsaStructureFixtures.readingSection("tsa-van", 20, MapidMode.MATRIX,
                        List.of(new MapidRule("src-van", MapidRuleType.SOURCE, null, List.of(node), null, null, null)),
                        List.of(TsaStructureFixtures.readingSetBlock("tsa-van-set", "Đọc hiểu", 2, 10)))));

        JsonNode passing = check(examId);
        assertThat(passing.path("status").asText()).as(passing.toPrettyString()).isEqualTo("VALID");
        List<JsonNode> rejected = issues(passing, "SET_REJECTED_AT_POSITION");
        assertThat(rejected).as("sets C and D of this test, each at one position").hasSize(2);
        JsonNode warning = rejected.stream().filter(issue -> issue.path("questionCodes").path(0).asText().equals(wrong.code()))
                .findFirst().orElseThrow();
        assertThat(warning.path("severity").asText()).isEqualTo("WARNING");
        assertThat(warning.path("target").path("blockId").asText()).isEqualTo("tsa-van-set");
        assertThat(warning.path("target").path("position").asInt()).isEqualTo(10);
        assertThat(warning.path("message").path("vi").asText()).isEqualTo("Đọc hiểu · Chùm " + wrong.code()
                + " bị loại ở vị trí 10 – Hoàn thành đoạn tóm tắt: cần Kéo thả, gặp Một lựa chọn.");
        assertThat(warning.path("message").path("en").asText()).isEqualTo("Reading Comprehension · Set " + wrong.code()
                + " is rejected at position 10 – Hoàn thành đoạn tóm tắt: needs Drag and drop, found Single choice.");
        // A type the kind has no label of its own for is named by the question type, never by its code.
        JsonNode other = rejected.stream().filter(issue -> issue.path("questionCodes").path(0).asText().equals(foreign.code()))
                .findFirst().orElseThrow();
        assertThat(other.path("message").path("vi").asText()).endsWith("gặp Trắc nghiệm nhiều đáp án.")
                .doesNotContain("MULTIPLE_CHOICE", "SINGLE_CHOICE", "MATCHING");
        assertThat(other.path("message").path("en").asText()).endsWith("found Multiple choice.")
                .doesNotContain("MULTIPLE_CHOICE", "SINGLE_CHOICE", "MATCHING");

        fixture.retireQuestions(List.of(second.id()));
        JsonNode short1 = check(examId);
        List<JsonNode> errors = errors(short1);
        assertThat(errors).as(short1.toPrettyString()).hasSize(1);
        assertThat(errors.getFirst().path("code").asText()).isEqualTo("ROW_SHORTAGE");
        assertThat(errors.getFirst().path("target").path("blockId").asText()).isEqualTo("tsa-van-set");
        assertThat(errors.getFirst().path("message").path("vi").asText())
                .isEqualTo("Đọc hiểu cần 2 bài đọc khác nhau × 10 câu con. Hiện có 1 chùm đáp ứng đủ các vị trí.");
        assertThat(first.id()).isNotNull();
    }

    /** A stored set row whose child condition starts at position 0 is a structure error of the check, not a 500. */
    @Test
    void storedOutOfRangeChildConditionIsAStructureErrorNotAServerError() throws Exception {
        readingSet(fixture.knowledgeRoot("VAN", "Đọc hiểu"), QuestionType.SINGLE_CHOICE);
        List<ChildCondition> conditions = new ArrayList<>(TsaStructureFixtures.readingChildConditions());
        conditions.set(0, new ChildCondition(0, 1, List.of(), QuestionType.SINGLE_CHOICE, null, "TH", "Ý chính"));
        QuestionBlock block = new QuestionBlock("tsa-van-set", "Đọc hiểu", QuestionType.QUESTION_SET, 20, 2, 10,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                conditions, null, null, null, null, null, null, null, null, null, null);
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "VAN", 30, BigDecimal.valueOf(20));
        TsaCheckSupport.store(jdbc, mapper, entityManager, examId, TsaCheckSupport.onePart("Tư duy Đọc hiểu",
                TsaStructureFixtures.readingSection("tsa-van", 20, null, List.of(), List.of(block))));

        JsonNode result = check(examId);
        assertThat(result.path("status").asText()).as(result.toPrettyString()).isEqualTo("INVALID");
        assertThat(errors(result)).isNotEmpty();
        assertThat(issues(result, "SET_REJECTED_AT_POSITION")).isEmpty();
    }

    /** TSA AC 22: three sets of 5 cannot make 14 with 3 sets of 4–5; the error names sets, sizes and total. */
    @Test
    void physicsSetsThatCannotMakeTheTotalNameCountSizeAndTotal() throws Exception {
        UUID node = fixture.knowledgeRoot("LY", "Vật lí");
        for (int i = 0; i < 3; i++) scienceSet("LY", node, 5, AnswerFormat.DECIMAL, "G12", "TH");
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "LY", 60, BigDecimal.valueOf(14));
        TsaCheckSupport.save(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), jdbc, entityManager, examId,
                TsaCheckSupport.onePart("Tư duy Khoa học", scienceSection("LY", 14, List.of(node), List.of())));

        JsonNode result = check(examId);
        List<JsonNode> errors = errors(result);
        assertThat(errors).as(result.toPrettyString()).hasSize(1);
        JsonNode issue = errors.getFirst();
        assertThat(issue.path("code").asText()).isEqualTo("ROW_SHORTAGE");
        assertThat(issue.path("target").path("sectionId").asText()).isEqualTo("tsa-ly");
        assertThat(issue.path("message").path("vi").asText())
                .isEqualTo("Vật lí cần 3 chùm × 4–5 câu con, tổng 14 câu. Chưa ghép được từ các chùm hiện có.");
        String en = issue.path("message").path("en").asText();
        assertThat(en).startsWith("Physics needs 3 set(s) × 4–5 sub-questions, 14 questions in total.");
        assertThat(TsaCheckSupport.VIETNAMESE.matcher(en).find()).isFalse();
    }

    /**
     * Spec R-5 (TSA AC 105): Lý takes 2–3 sets in all. A row of 2–3 sets × 3–5 for 9 questions can only take three sets
     * of 3 and a row of one set of 5 takes the set of 5: each row has its sets, the subject has 4. One error at the
     * subject naming its set limits and total.
     */
    @Test
    void physicsRowsThatTogetherTakeTooManySetsNameTheSubjectLimit() throws Exception {
        UUID node = fixture.knowledgeRoot("LY", "Vật lí");
        for (int i = 0; i < 3; i++) scienceSet("LY", node, 3, AnswerFormat.DECIMAL, "G12", "TH");
        scienceSet("LY", node, 5, AnswerFormat.DECIMAL, "G12", "TH");
        QuestionBlock ranged = new QuestionBlock("tsa-ly-ranged", "Chùm 1", QuestionType.QUESTION_SET, 9, null, null,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                null, null, null, null, null, null, null, new CountRange(2, 3), new CountRange(3, 5), null, null);
        QuestionBlock fixed = new QuestionBlock("tsa-ly-fixed", "Chùm 2", QuestionType.QUESTION_SET, null, 1, 5,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null);
        ExamSection section = new ExamSection("tsa-ly", "LY", 14, null, TsaStructureFixtures.scienceDefaultAnswerQuotas(),
                null, null, List.of(ranged, fixed), List.of(), null, MapidMode.MATRIX,
                List.of(new MapidRule("src-subject", MapidRuleType.SOURCE, null, List.of(node), null, null, null)),
                null, null, List.of());
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "LY", 60, BigDecimal.valueOf(14));
        TsaCheckSupport.save(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), jdbc, entityManager, examId,
                TsaCheckSupport.onePart("Tư duy Khoa học", section));

        JsonNode result = check(examId);
        List<JsonNode> errors = errors(result);
        assertThat(errors).as(result.toPrettyString()).hasSize(1);
        JsonNode issue = errors.getFirst();
        assertThat(issue.path("code").asText()).isEqualTo("SET_TOTAL_SHORTAGE");
        assertThat(issue.path("target").path("sectionId").asText()).isEqualTo("tsa-ly");
        assertThat(issue.path("target").has("blockId")).isFalse();
        assertThat(issue.path("required").asInt()).isEqualTo(14);
        assertThat(issue.path("message").path("vi").asText())
                .isEqualTo("Vật lí cần 2–3 chùm × 3–5 câu con, tổng 14 câu. Chưa ghép được từ các chùm hiện có.");
        String en = issue.path("message").path("en").asText();
        assertThat(en).startsWith("Physics needs 2–3 set(s) × 3–5 sub-questions, 14 questions in total.");
        assertThat(TsaCheckSupport.VIETNAMESE.matcher(en).find()).isFalse();
    }

    /** TSA AC 23: Hóa has no numeric-answer question; the error points at Hóa and names the "at least" item. */
    @Test
    void chemistryWithoutNumericAnswerNamesTheAtLeastItem() throws Exception {
        UUID node = fixture.knowledgeRoot("HOA", "Hóa học");
        for (int size : new int[] {5, 4, 4}) scienceSet("HOA", node, size, null, "G12", "TH");
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 60, BigDecimal.valueOf(13));
        TsaCheckSupport.save(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), jdbc, entityManager, examId,
                TsaCheckSupport.onePart("Tư duy Khoa học", scienceSection("HOA", 13, List.of(node), List.of())));

        JsonNode result = check(examId);
        List<JsonNode> errors = errors(result);
        assertThat(errors).as(result.toPrettyString()).hasSize(1);
        JsonNode issue = errors.getFirst();
        assertThat(issue.path("code").asText()).isEqualTo("ANSWER_AT_LEAST_SHORTAGE");
        assertThat(issue.path("target").path("sectionId").asText()).isEqualTo("tsa-hoa");
        assertThat(issue.path("answerType").asText()).isEqualTo("SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}");
        assertThat(issue.path("message").path("vi").asText()).isEqualTo("Hóa học có đủ 13 câu theo lớp, nhưng chưa ghép"
                + " được đề có ít nhất 1 câu điền định lượng cùng các điều kiện chùm hiện tại.");
        String en = issue.path("message").path("en").asText();
        assertThat(en).isEqualTo("Chemistry has all 13 questions by grade, but no paper with at least 1 numeric-answer"
                + " question(s) fits the current set conditions.");
        assertThat(TsaCheckSupport.VIETNAMESE.matcher(en).find()).isFalse();
    }

    /** TSA AC 27: no "Động lượng" question at Vận dụng; the topic row reports 1 needed, 0 found until it turns Reference. */
    @Test
    void requiredTopicRowWithoutSourceUntilItTurnsReference() throws Exception {
        UUID node = fixture.knowledgeRoot("LY", "Vật lí");
        UUID momentum = fixture.knowledgeRoot("LY10_4104", "Động lượng");
        for (int size : new int[] {5, 5, 4}) scienceSet("LY", node, size, AnswerFormat.DECIMAL, "G10", "VD");
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "LY", 60, BigDecimal.valueOf(14));

        TsaCheckSupport.save(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), jdbc, entityManager, examId, TsaCheckSupport.onePart("Tư duy Khoa học",
                scienceSection("LY", 14, List.of(node, momentum), List.of(momentum(momentum, QuotaEnforcement.REQUIRED)))));
        JsonNode result = check(examId);
        List<JsonNode> errors = errors(result);
        assertThat(errors).as(result.toPrettyString()).hasSize(1);
        JsonNode issue = errors.getFirst();
        assertThat(issue.path("code").asText()).isEqualTo("TOPIC_CELL_SHORTAGE");
        assertThat(issue.path("target").path("rowId").asText()).isEqualTo("momentum");
        assertThat(issue.path("required").asInt()).isEqualTo(1);
        assertThat(issue.path("available").asInt()).isZero();
        assertThat(issue.path("message").path("vi").asText()).isEqualTo("Vật lí · Động lượng: cần 1 câu Vận dụng, có 0.");
        assertThat(issue.path("message").path("en").asText()).isEqualTo("Physics · Động lượng: needs 1 Applying question(s), has 0.");

        TsaCheckSupport.save(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), jdbc, entityManager, examId, TsaCheckSupport.onePart("Tư duy Khoa học",
                scienceSection("LY", 14, List.of(node, momentum), List.of(momentum(momentum, QuotaEnforcement.REFERENCE)))));
        JsonNode reference = check(examId);
        assertThat(reference.path("status").asText()).as(reference.toPrettyString()).isEqualTo("VALID");
    }

    /** TSA AC 51: two errors in Toán and one in Hóa are three issues, each with its own target. */
    @Test
    void threeErrorsInTwoSubjectsAreThreeTargetedIssues() throws Exception {
        List<QuestionBlock> rows = new ArrayList<>();
        List<MapidRule> rules = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            UUID position = fixture.knowledgeRoot("P" + i, "Nút " + i);
            rows.add(TsaCheckSupport.positionRow("pos-" + i, "Vị trí " + i, QuestionType.SINGLE_CHOICE, "G12", "TH", "Chủ đề " + i));
            rules.add(TsaCheckSupport.rowSource("pos-" + i, List.of(position), List.of()));
            if (i == 1) fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).grade("G12").level("TH").knowledge(position).insert();
        }
        UUID hoa = fixture.knowledgeRoot("HOA", "Hóa học");
        for (int size : new int[] {5, 4, 4}) scienceSet("HOA", hoa, size, null, "G12", "TH");
        UUID examId = TsaStructureFixtures.insertFullExam(jdbc, 120, BigDecimal.valueOf(16));
        TsaCheckSupport.save(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), jdbc, entityManager, examId, List.of(
                TsaStructureFixtures.partOf("p-1", 1, "Tư duy Toán học", 60, TsaCheckSupport.mathByPosition(rows, rules)),
                TsaStructureFixtures.partOf("p-3", 2, "Tư duy Khoa học", 60, scienceSection("HOA", 13, List.of(hoa), List.of()))));

        JsonNode result = check(examId);
        List<JsonNode> errors = errors(result);
        assertThat(result.path("issueCount").asInt()).as(result.toPrettyString()).isEqualTo(3);
        assertThat(errors).hasSize(3);
        assertThat(errors).extracting(issue -> issue.path("target").path("sectionId").asText() + "/"
                        + issue.path("target").path("blockId").asText(""))
                .containsExactlyInAnyOrder("tsa-toan/pos-2", "tsa-toan/pos-3", "tsa-hoa/");
        assertThat(errors).allSatisfy(issue -> assertThat(issue.path("message").path("vi").asText()).isNotBlank());
    }

    /** Ten children under {@code node} in the order of the reading positions, the tenth of type {@code tenth}. */
    private TsaSourceFixture.InsertedSet readingSet(UUID node, QuestionType tenth) {
        var set = fixture.set("VAN").knowledge(node);
        for (ChildCondition condition : TsaStructureFixtures.readingChildConditions()) {
            QuestionType type = condition.from() == 10 ? tenth : condition.answerType();
            set.addChild(child -> {
                child.type(type).level(condition.difficultyCode()).knowledge(node);
                switch (type) {
                    case SINGLE_CHOICE, MULTIPLE_CHOICE -> child.options(4);
                    case TRUE_FALSE -> child.statements(4);
                    case MATCHING -> child.matching(3, 3);
                    default -> { }
                }
            });
        }
        return set.insert();
    }

    /** One set of {@code size} children under {@code node}: one numeric answer (or a true/false), the rest single choice. */
    private void scienceSet(String subject, UUID node, int size, AnswerFormat numeric, String grade, String level) {
        var set = fixture.set(subject).grade(grade).level(level).knowledge(node);
        set.addChild(child -> {
            if (numeric == null) child.type(QuestionType.TRUE_FALSE).statements(4);
            else child.type(QuestionType.SHORT_ANSWER).answerFormat(numeric);
            child.grade(grade).level(level).knowledge(node);
        });
        for (int i = 1; i < size; i++) {
            set.addChild(child -> child.type(QuestionType.SINGLE_CHOICE).options(4).grade(grade).level(level).knowledge(node));
        }
        set.insert();
    }

    /** The template's science subject: one row of 3 sets × 4–5 children, "Ít nhất 1" numeric answer. */
    private static ExamSection scienceSection(String subject, int count, List<UUID> sources, List<TopicMatrixRow> topics) {
        String id = "tsa-" + subject.toLowerCase(java.util.Locale.ROOT);
        QuestionBlock sets = new QuestionBlock(id + "-set", "Chùm", QuestionType.QUESTION_SET, count, null, null,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                null, null, null, null, null, null, null, new CountRange(3, 3), new CountRange(4, 5), null, null);
        return new ExamSection(id, subject, count, null, TsaStructureFixtures.scienceDefaultAnswerQuotas(), null, null,
                List.of(sets), List.of(), null, MapidMode.MATRIX,
                List.of(new MapidRule("src-subject", MapidRuleType.SOURCE, null, sources, null, null, null)),
                null, null, topics);
    }

    private static TopicMatrixRow momentum(UUID node, QuotaEnforcement enforcement) {
        return new TopicMatrixRow("momentum", "Động lượng", "G10", List.of(node), List.of(),
                List.of(new TopicMatrixRow.Cell("VD", 1)), enforcement);
    }

    /** The node of the last row of {@link #mathExam}. */
    private UUID lastNode;

    /** Rows 1 to n-1 are single-choice positions with a question each; row n is a drag-and-drop position with none. */
    private UUID mathExam(int positions, String topic) throws Exception {
        List<QuestionBlock> rows = new ArrayList<>();
        List<MapidRule> rules = new ArrayList<>();
        for (int i = 1; i <= positions; i++) {
            boolean last = i == positions;
            UUID node = fixture.knowledgeRoot("POS" + i, "Nút " + i);
            if (last) lastNode = node;
            rows.add(TsaCheckSupport.positionRow("pos-" + i, "Vị trí " + i,
                    last ? QuestionType.MATCHING : QuestionType.SINGLE_CHOICE, "G12", "TH", last ? topic : "Chủ đề " + i));
            rules.add(TsaCheckSupport.rowSource("pos-" + i, List.of(node), List.of()));
            if (!last) fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).grade("G12").level("TH").knowledge(node).insert();
        }
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 90, BigDecimal.valueOf(positions));
        TsaCheckSupport.save(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), jdbc, entityManager, examId,
                TsaCheckSupport.onePart("Tư duy Toán học", TsaCheckSupport.mathByPosition(rows, rules)));
        return examId;
    }

    private JsonNode check(UUID examId) throws Exception {
        return TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
    }
}
