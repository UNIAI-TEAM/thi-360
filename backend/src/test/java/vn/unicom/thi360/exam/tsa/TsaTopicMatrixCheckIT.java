package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.unicom.thi360.exam.tsa.TsaCheckSupport.errors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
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

/**
 * T11 AC-3: TSA AC 24, 84, 106 (b), (c): pass and shortage in the right cases with the right numbers needed and found;
 * the outcome does not change when the rows are permuted.
 */
@Transactional
class TsaTopicMatrixCheckIT extends AbstractIntegrationTest {
    private static final String NUMERIC_KEY = "SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;

    private TsaSourceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new TsaSourceFixture(jdbc, mapper, "TsaTopicMatrixCheckIT");
    }

    /** TSA AC 24: one DECIMAL child of a set meets "Ít nhất 1"; a short answer without a numeric format does not. */
    @Test
    void oneNumericChildMeetsTheAtLeastItemAnUnformattedShortAnswerDoesNot() throws Exception {
        UUID node = fixture.knowledgeRoot("HOA", "Hóa học");
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 60, BigDecimal.valueOf(13));
        store(examId, science("HOA", 13, List.of(subjectSource(node)), List.of()));

        List<UUID> sets = new ArrayList<>();
        sets.add(set("HOA", node, 5, child -> child.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL)));
        sets.add(set("HOA", node, 4, child -> child.type(QuestionType.TRUE_FALSE).statements(4)));
        sets.add(set("HOA", node, 4, child -> child.type(QuestionType.TRUE_FALSE).statements(4)));
        JsonNode met = check(examId);
        assertThat(met.path("status").asText()).as(met.toPrettyString()).isEqualTo("VALID");

        fixture.retireQuestions(List.of(sets.getFirst()));
        set("HOA", node, 5, child -> child.type(QuestionType.SHORT_ANSWER).answerFormat(null));
        JsonNode missed = check(examId);
        List<JsonNode> errors = errors(missed);
        assertThat(errors).as(missed.toPrettyString()).hasSize(1);
        assertThat(errors.getFirst().path("code").asText()).isEqualTo("ANSWER_AT_LEAST_SHORTAGE");
        assertThat(errors.getFirst().path("target").path("sectionId").asText()).isEqualTo("tsa-hoa");
        assertThat(errors.getFirst().path("answerType").asText()).isEqualTo(NUMERIC_KEY);
        assertThat(errors.getFirst().path("required").asInt()).isEqualTo(1);
        assertThat(errors.getFirst().path("available").asInt()).isZero();
    }

    /** TSA AC 84: two Required rows on one node and level need two questions; grade 12 does not count; order is free. */
    @Test
    void twoRowsOnOneNodeNeedTwoQuestionsOfTheirGradeInEveryRowOrder() throws Exception {
        UUID node = fixture.knowledgeRoot("SINH", "Sinh học");
        UUID metabolism = fixture.knowledgeRoot("SINH11_12819", "Trao đổi chất");
        List<TopicMatrixRow> rows = List.of(
                new TopicMatrixRow("plants", "Trao đổi chất ở thực vật", "G11", List.of(metabolism), List.of(),
                        List.of(new TopicMatrixRow.Cell("TH", 1)), QuotaEnforcement.REQUIRED),
                new TopicMatrixRow("animals", "Trao đổi chất ở động vật", "G11", List.of(metabolism), List.of(),
                        List.of(new TopicMatrixRow.Cell("TH", 1)), QuotaEnforcement.REQUIRED));
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "SINH", 60, BigDecimal.valueOf(13));
        set("SINH", node, 5, child -> child.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL));
        set("SINH", node, 4, child -> child.type(QuestionType.SINGLE_CHOICE).options(4).grade("G11").level("TH")
                .knowledge(metabolism));
        set("SINH", node, 4, child -> child.type(QuestionType.SINGLE_CHOICE).options(4).grade("G12").level("TH")
                .knowledge(metabolism));

        for (List<TopicMatrixRow> order : List.of(rows, reversed(rows))) {
            store(examId, science("SINH", 13, List.of(subjectSource(node, metabolism)), order));
            JsonNode result = check(examId);
            List<JsonNode> errors = errors(result);
            assertThat(errors).as(result.toPrettyString()).hasSize(1);
            JsonNode issue = errors.getFirst();
            assertThat(issue.path("code").asText()).isEqualTo("TOPIC_CELL_SHORTAGE");
            assertThat(issue.path("difficultyCode").asText()).isEqualTo("TH");
            assertThat(issue.path("required").asInt()).isEqualTo(2);
            assertThat(issue.path("available").asInt()).as("grade 12 does not count").isEqualTo(1);
            assertThat(ids(issue.path("rowIds"))).isEqualTo(Set.of("plants", "animals"));
        }

        set("SINH", node, 4, child -> child.type(QuestionType.SINGLE_CHOICE).options(4).grade("G11").level("TH")
                .knowledge(metabolism));
        for (List<TopicMatrixRow> order : List.of(rows, reversed(rows))) {
            store(examId, science("SINH", 13, List.of(subjectSource(node, metabolism)), order));
            JsonNode result = check(examId);
            assertThat(result.path("status").asText()).as(result.toPrettyString()).isEqualTo("VALID");
        }
    }

    /**
     * TSA AC 84, contention: row A takes X or Y, row B only X. With one X and one Y both rows pass; when row A needs two,
     * the two rows together need 3 from the 2 questions they reach. Both in every row order.
     */
    @Test
    void rowsCompetingForOneQuestionAreShortTogetherInEveryRowOrder() throws Exception {
        UUID node = fixture.knowledgeRoot("SINH", "Sinh học");
        UUID x = fixture.knowledgeRoot("SINH11_X", "Hô hấp");
        UUID y = fixture.knowledgeRoot("SINH11_Y", "Quang hợp");
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "SINH", 60, BigDecimal.valueOf(13));
        set("SINH", node, 5, child -> child.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL));
        set("SINH", node, 4, child -> child.type(QuestionType.SINGLE_CHOICE).options(4).grade("G11").level("TH").knowledge(x));
        set("SINH", node, 4, child -> child.type(QuestionType.SINGLE_CHOICE).options(4).grade("G11").level("TH").knowledge(y));
        MapidRule source = subjectSource(node, x, y);

        for (List<TopicMatrixRow> order : List.of(competing(x, y, 1), reversed(competing(x, y, 1)))) {
            store(examId, science("SINH", 13, List.of(source), order));
            JsonNode result = check(examId);
            assertThat(result.path("status").asText()).as(result.toPrettyString()).isEqualTo("VALID");
        }
        for (List<TopicMatrixRow> order : List.of(competing(x, y, 2), reversed(competing(x, y, 2)))) {
            store(examId, science("SINH", 13, List.of(source), order));
            JsonNode result = check(examId);
            List<JsonNode> errors = errors(result);
            assertThat(errors).as(result.toPrettyString()).hasSize(1);
            JsonNode issue = errors.getFirst();
            assertThat(issue.path("code").asText()).isEqualTo("TOPIC_CELL_SHORTAGE");
            assertThat(issue.path("required").asInt()).isEqualTo(3);
            assertThat(issue.path("available").asInt()).isEqualTo(2);
            assertThat(ids(issue.path("rowIds"))).isEqualTo(Set.of("row-a", "row-b"));
        }
    }

    private static List<TopicMatrixRow> competing(UUID x, UUID y, int rowANeeds) {
        return List.of(
                new TopicMatrixRow("row-a", "Hô hấp, quang hợp", "G11", List.of(x, y), List.of(),
                        List.of(new TopicMatrixRow.Cell("TH", rowANeeds)), QuotaEnforcement.REQUIRED),
                new TopicMatrixRow("row-b", "Hô hấp", "G11", List.of(x), List.of(),
                        List.of(new TopicMatrixRow.Cell("TH", 1)), QuotaEnforcement.REQUIRED));
    }

    /**
     * TSA AC 106 (b), (c): a Required row on nodes A and B under a subject source of A only passes with one Vận dụng
     * question V; with V at Thông hiểu the row is short "Vận dụng: cần 1, có 0", in every row order.
     */
    @Test
    void requiredRowInsideTheSubjectSourceCountsOnlyItsOwnDifficulty() throws Exception {
        UUID heat = fixture.knowledgeRoot("LY12_834", "Vật lí nhiệt");
        UUID gas = fixture.knowledgeRoot("LY12_851", "Khí lí tưởng");
        UUID other = fixture.knowledgeRoot("LY12_868", "Từ trường");
        List<TopicMatrixRow> rows = List.of(
                new TopicMatrixRow("heat", "Vật lí nhiệt, khí lí tưởng", "G12", List.of(heat, gas), List.of(),
                        List.of(new TopicMatrixRow.Cell("NB", 1), new TopicMatrixRow.Cell("VD", 1)), QuotaEnforcement.REQUIRED),
                new TopicMatrixRow("field", "Từ trường, cảm ứng điện từ", "G12", List.of(other), List.of(),
                        List.of(new TopicMatrixRow.Cell("VD", 1)), QuotaEnforcement.REFERENCE));
        List<MapidRule> source = List.of(new MapidRule("src-ly", MapidRuleType.SOURCE, null, List.of(heat), null, null, null));
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "LY", 60, BigDecimal.valueOf(14));
        UUID first = set("LY", heat, 5, child -> child.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL)
                .level("NB"));
        set("LY", heat, 5, child -> child.type(QuestionType.SINGLE_CHOICE).options(4).level("NB"));
        set("LY", heat, 4, child -> child.type(QuestionType.TRUE_FALSE).statements(4).level("NB"));
        UUID questionV = fixture.set("LY").grade("G12").level("TH").knowledge(heat)
                .addChild(child -> child.type(QuestionType.SINGLE_CHOICE).options(4).grade("G12").level("VD").knowledge(heat))
                .addChild(child -> child.type(QuestionType.TRUE_FALSE).statements(4).grade("G12").level("TH").knowledge(heat))
                .addChild(child -> child.type(QuestionType.TRUE_FALSE).statements(4).grade("G12").level("TH").knowledge(heat))
                .addChild(child -> child.type(QuestionType.TRUE_FALSE).statements(4).grade("G12").level("TH").knowledge(heat))
                .insert().childIds().getFirst();
        fixture.retireQuestions(List.of(first));
        set("LY", heat, 5, child -> child.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL).level("NB"));

        for (List<TopicMatrixRow> order : List.of(rows, reversed(rows))) {
            store(examId, science("LY", 14, source, order));
            JsonNode result = check(examId);
            assertThat(result.path("status").asText()).as(result.toPrettyString()).isEqualTo("VALID");
        }

        fixture.updateQuestionLevelAndReady(questionV, "TH");
        for (List<TopicMatrixRow> order : List.of(rows, reversed(rows))) {
            store(examId, science("LY", 14, source, order));
            JsonNode result = check(examId);
            List<JsonNode> errors = errors(result);
            assertThat(errors).as(result.toPrettyString()).hasSize(1);
            JsonNode issue = errors.getFirst();
            assertThat(issue.path("code").asText()).isEqualTo("TOPIC_CELL_SHORTAGE");
            assertThat(issue.path("target").path("rowId").asText()).isEqualTo("heat");
            assertThat(issue.path("difficultyCode").asText()).isEqualTo("VD");
            assertThat(issue.path("required").asInt()).isEqualTo(1);
            assertThat(issue.path("available").asInt()).isZero();
            assertThat(issue.path("message").path("vi").asText())
                    .isEqualTo("Vật lí · Vật lí nhiệt, khí lí tưởng: cần 1 câu Vận dụng, có 0.");
        }
    }

    /** A set of grade 12 under {@code node}: the first child as given, the rest single choice at Thông hiểu. */
    private UUID set(String subject, UUID node, int size, Consumer<TsaSourceFixture.ChildBuilder> first) {
        var set = fixture.set(subject).grade("G12").level("TH").knowledge(node);
        set.addChild(child -> {
            child.grade("G12").level("TH").knowledge(node);
            first.accept(child);
        });
        for (int i = 1; i < size; i++) {
            set.addChild(child -> child.type(QuestionType.SINGLE_CHOICE).options(4).grade("G12").level("TH").knowledge(node));
        }
        return set.insert().id();
    }

    private static ExamSection science(String subject, int count, List<MapidRule> rules, List<TopicMatrixRow> topics) {
        String id = "tsa-" + subject.toLowerCase(java.util.Locale.ROOT);
        QuestionBlock sets = new QuestionBlock(id + "-set", "Chùm", QuestionType.QUESTION_SET, count, null, null,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                null, null, null, null, null, null, null, new CountRange(3, 3), new CountRange(4, 5), null, null);
        return new ExamSection(id, subject, count, null, TsaStructureFixtures.scienceDefaultAnswerQuotas(), null, null,
                List.of(sets), List.of(), null, rules.isEmpty() ? null : MapidMode.MATRIX, rules, null, null, topics);
    }

    /** The subject draws only on this test's node, so sets other tests leave in the bank stay out. */
    private static MapidRule subjectSource(UUID... nodes) {
        return new MapidRule("src-subject", MapidRuleType.SOURCE, null, List.of(nodes), null, null, null);
    }

    private void store(UUID examId, ExamSection section) throws Exception {
        TsaCheckSupport.save(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), jdbc, entityManager, examId, TsaCheckSupport.onePart("Tư duy Khoa học", section));
    }

    private static <T> List<T> reversed(List<T> values) {
        List<T> copy = new ArrayList<>(values);
        Collections.reverse(copy);
        return copy;
    }

    private static Set<String> ids(JsonNode values) {
        List<String> found = new ArrayList<>();
        values.forEach(value -> found.add(value.asText()));
        return found.stream().collect(Collectors.toSet());
    }

    private JsonNode check(UUID examId) throws Exception {
        return TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
    }
}
