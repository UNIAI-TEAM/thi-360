package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.unicom.thi360.exam.tsa.TsaCheckSupport.issues;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.CountRange;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * T11 AC-8: the compliance the preview controller returns. Topic rows count a set child by its own attributes (a
 * Required row as the solver assigned, a Reference row on its own); the Hóa 13 mixed list 35 % / 35 % / "Ít nhất 10 %"
 * returns its rows with key and operator, (a) on a real paper, (b) FAILED at the "at least" item when the source holds
 * one numeric question. A BCA exam has none of the new keys.
 */
@Transactional
class TsaPreviewComplianceIT extends AbstractIntegrationTest {
    private static final String NUMERIC_KEY = "SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}";
    /** The positive preview, recorded for T17 AC-6 (web fixture); refreshed with TSA_RECORD_FIXTURE=1. */
    private static final Path FIXTURE = Path.of("src/test/resources/exam/tsa/preview-answer-quota-positive.json");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;

    private TsaSourceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new TsaSourceFixture(jdbc, mapper, "TsaPreviewComplianceIT");
    }

    /**
     * As TsaOwnAttributeIT: a child counts by its own grade and level, never by its set's. Two Required rows on one
     * node and cell share the paper's two matching children: each row counts the one the solver gave it.
     */
    @Test
    void topicRowsCountSetChildrenByTheirOwnAttributes() throws Exception {
        UUID node = fixture.knowledgeRoot("SINH11_12819", "Trao đổi chất");
        set("SINH", node, "G11", "NB", child -> child.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL)
                .grade("G11").level("TH"), 5);
        // The set is grade 12, Vận dụng like the Reference row; only its first child is so on its own, the others
        // have no grade or level of their own (they read the set's).
        Consumer<TsaSourceFixture.ChildBuilder> inherits = child -> child.type(QuestionType.SINGLE_CHOICE).options(4)
                .grade(null).level(null);
        set("SINH", node, "G12", "VD", child -> child.type(QuestionType.SINGLE_CHOICE).options(4).grade("G12").level("VD"), 4,
                inherits, inherits, inherits);
        set("SINH", node, "G11", "NB", child -> child.type(QuestionType.SINGLE_CHOICE).options(4).grade("G11").level("TH"), 4);
        List<TopicMatrixRow> rows = List.of(
                new TopicMatrixRow("required", "Trao đổi chất ở thực vật", "G11", List.of(node), List.of(),
                        List.of(new TopicMatrixRow.Cell("TH", 1)), QuotaEnforcement.REQUIRED),
                new TopicMatrixRow("required-2", "Chuyển hóa năng lượng", "G11", List.of(node), List.of(),
                        List.of(new TopicMatrixRow.Cell("TH", 1)), QuotaEnforcement.REQUIRED),
                new TopicMatrixRow("reference", "Trao đổi chất ở động vật", "G12", List.of(node), List.of(),
                        List.of(new TopicMatrixRow.Cell("VD", 1)), QuotaEnforcement.REFERENCE));
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "SINH", 60, BigDecimal.valueOf(13));
        save(examId, science("SINH", 13, node, TsaStructureFixtures.scienceDefaultAnswerQuotas(), rows));

        JsonNode preview = preview(examId);
        assertThat(preview.path("status").asText()).as(preview.toPrettyString()).isEqualTo("GENERATED");
        for (String rowId : List.of("required", "required-2")) {
            JsonNode required = row(preview, "TOPIC_MATRIX:" + rowId + "/TH");
            assertThat(required.path("enforcement").asText()).isEqualTo("REQUIRED");
            assertThat(required.path("required").asInt()).isEqualTo(1);
            assertThat(required.path("actual").asInt())
                    .as("two grade 11 TH children match both rows; each row counts the one the solver gave it")
                    .isEqualTo(1)
                    .isEqualTo(assigned(preview, rowId + "/TH"));
        }
        assertThat(row(preview, "TOPIC_MATRIX:required/TH").path("topicName").asText()).isEqualTo("Trao đổi chất ở thực vật");
        JsonNode reference = row(preview, "TOPIC_MATRIX:reference/VD");
        assertThat(reference.path("enforcement").asText()).isEqualTo("REFERENCE");
        assertThat(reference.path("actual").asInt()).as("the other children of that set are grade 12 VD only by inheritance")
                .isEqualTo(1);
    }

    @Test
    void mixedListOnARealPaperReturnsKeyAndOperatorRows() throws Exception {
        UUID node = fixture.knowledgeRoot("HOA", "Hóa học");
        set("HOA", node, "G12", "TH", sc(), 5, sc(), sc(), tf(), sa(AnswerFormat.INTEGER));
        set("HOA", node, "G12", "TH", sc(), 4, sc(), tf(), sa(AnswerFormat.DECIMAL));
        set("HOA", node, "G12", "TH", tf(), 4, tf(), sa(AnswerFormat.FRACTION), sa(AnswerFormat.TEXT));
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 60, BigDecimal.valueOf(13));
        save(examId, science("HOA", 13, node, mixedList(), List.of()));

        JsonNode preview = preview(examId);
        assertThat(preview.path("status").asText()).as(preview.toPrettyString()).isEqualTo("GENERATED");
        JsonNode single = row(preview, "ANSWER_TYPE:SINGLE_CHOICE");
        JsonNode trueFalse = row(preview, "ANSWER_TYPE:TRUE_FALSE");
        JsonNode numeric = row(preview, "ANSWER_TYPE:" + NUMERIC_KEY);
        assertThat(single.path("required").asInt()).isEqualTo(5);
        assertThat(trueFalse.path("required").asInt()).isEqualTo(4);
        assertThat(numeric.path("required").asInt()).isEqualTo(2);
        assertThat(numeric.path("operator").asText()).isEqualTo("AT_LEAST");
        assertThat(numeric.path("actual").asInt()).as("three numeric children; the TEXT one is not counted").isEqualTo(3);
        assertThat(single.has("operator")).isFalse();
        assertThat(trueFalse.has("operator")).isFalse();
        JsonNode paperRow = paperQuota(preview, NUMERIC_KEY);
        assertThat(paperRow.path("operator").asText()).isEqualTo("AT_LEAST");
        assertThat(paperRow.path("achieved").asInt()).isEqualTo(3);
        assertThat(paperRow.path("answerFormats")).extracting(JsonNode::asText)
                .containsExactly("DECIMAL", "FRACTION", "INTEGER");

        JsonNode check = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
        assertThat(check.path("status").asText()).as(check.toPrettyString()).isEqualTo("VALID");
        JsonNode checkRow = null;
        for (JsonNode row : check.path("paths").path(0).path("subjects").path(0).path("answerQuotas")) {
            if (NUMERIC_KEY.equals(row.path("key").asText())) checkRow = row;
        }
        assertThat(checkRow).isNotNull();
        assertThat(checkRow.path("operator").asText()).isEqualTo("AT_LEAST");
        assertThat(checkRow.path("achieved").asInt()).isEqualTo(3);

        ObjectNode recorded = mapper.createObjectNode();
        ArrayNode compliance = recorded.putArray("compliance");
        for (JsonNode row : preview.path("compliance")) {
            if (row.path("criterion").asText().startsWith("ANSWER_TYPE:")) compliance.add(row);
        }
        recorded.set("paperSubjects", preview.path("paper").path("subjects"));
        if ("1".equals(System.getenv("TSA_RECORD_FIXTURE"))) {
            Files.createDirectories(FIXTURE.getParent());
            Files.writeString(FIXTURE, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(recorded) + "\n",
                    StandardCharsets.UTF_8);
        }
        JsonNode fixtureJson = mapper.readTree(Files.readString(FIXTURE, StandardCharsets.UTF_8));
        assertThat(fixtureJson.path("compliance")).isEqualTo(recorded.path("compliance"));
        assertThat(stripIds(fixtureJson.path("paperSubjects"))).isEqualTo(stripIds(recorded.path("paperSubjects")));
    }

    @Test
    void mixedListWithOneNumericQuestionFailsAtTheAtLeastItem() throws Exception {
        UUID node = fixture.knowledgeRoot("HOA", "Hóa học");
        set("HOA", node, "G12", "TH", sc(), 5, sc(), sc(), tf(), sa(AnswerFormat.INTEGER));
        set("HOA", node, "G12", "TH", sc(), 4, sc(), tf(), sa(AnswerFormat.TEXT));
        set("HOA", node, "G12", "TH", tf(), 4, tf(), sa(null), sa(AnswerFormat.TEXT));
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 60, BigDecimal.valueOf(13));
        save(examId, science("HOA", 13, node, mixedList(), List.of()));

        JsonNode preview = preview(examId);
        assertThat(preview.path("status").asText()).as(preview.toPrettyString()).isEqualTo("FAILED");
        assertThat(preview.path("paper").isNull() || preview.path("paper").isMissingNode()).isTrue();
        assertThat(preview.path("compliance").isNull() || preview.path("compliance").isMissingNode()).isTrue();
        List<JsonNode> previewIssues = new ArrayList<>();
        preview.path("issues").forEach(previewIssues::add);
        assertThat(previewIssues).as(preview.toPrettyString()).hasSize(1);
        assertThat(previewIssues.getFirst().path("code").asText()).isEqualTo("ANSWER_AT_LEAST_SHORTAGE");
        assertThat(previewIssues.getFirst().path("sectionId").asText()).isEqualTo("tsa-hoa");
        assertThat(previewIssues.getFirst().path("subjectCode").asText()).isEqualTo("HOA");
        assertThat(previewIssues.getFirst().path("answerType").asText()).isEqualTo(NUMERIC_KEY);

        JsonNode check = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
        assertThat(check.path("status").asText()).isEqualTo("INVALID");
        List<JsonNode> shortages = issues(check, "ANSWER_AT_LEAST_SHORTAGE");
        assertThat(shortages).as(check.toPrettyString()).hasSize(1);
        assertThat(shortages.getFirst().path("target").path("sectionId").asText()).isEqualTo("tsa-hoa");
        assertThat(shortages.getFirst().path("answerType").asText()).isEqualTo(NUMERIC_KEY);
    }

    /** A BCA exam with an "Đúng" list previews and checks with no key, operator, formats, target or message. */
    @Test
    void bcaPreviewAndCheckCarryNoNewKey() throws Exception {
        for (int i = 0; i < 3; i++) {
            fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).grade("G12").level("TH").insert();
        }
        UUID examId = TsaStructureFixtures.insertExam(jdbc, "bca", "SUBJECT", null, "TOAN", "SHARED", 30, BigDecimal.TEN);
        QuestionBlock block = TsaStructureFixtures.singleBlock("bca-sc", "Một lựa chọn", QuestionType.SINGLE_CHOICE, 2);
        ExamSection section = new ExamSection("bca-toan", "TOAN", 2, null,
                new AnswerQuotas(MatrixUnit.COUNT, List.of(new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(2)))),
                null, null, List.of(block), List.of(), null, null, List.of(), null, null, List.of());
        save(examId, section);

        JsonNode preview = preview(examId);
        assertThat(preview.path("status").asText()).as(preview.toPrettyString()).isEqualTo("GENERATED");
        assertThat(preview.findValues("key")).isEmpty();
        assertThat(preview.findValues("operator")).isEmpty();
        assertThat(preview.findValues("answerFormats")).isEmpty();
        assertThat(preview.path("compliance").findValuesAsText("criterion")).noneMatch(c -> c.startsWith("TOPIC_MATRIX:"));
        JsonNode check = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
        assertThat(check.findValues("operator")).isEmpty();
        assertThat(check.findValues("answerFormats")).isEmpty();
        assertThat(check.findValues("target")).isEmpty();
        assertThat(check.findValues("message")).isEmpty();
    }

    private static AnswerQuotas mixedList() {
        return new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(35)),
                new AnswerQuota(QuestionType.TRUE_FALSE, BigDecimal.valueOf(35)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.TEN, AnswerQuotaOperator.AT_LEAST,
                        TsaStructureFixtures.NUMERIC_FORMATS)));
    }

    private static Consumer<TsaSourceFixture.ChildBuilder> sc() {
        return child -> child.type(QuestionType.SINGLE_CHOICE).options(4);
    }

    private static Consumer<TsaSourceFixture.ChildBuilder> tf() {
        return child -> child.type(QuestionType.TRUE_FALSE).statements(4);
    }

    private static Consumer<TsaSourceFixture.ChildBuilder> sa(AnswerFormat format) {
        return child -> child.type(QuestionType.SHORT_ANSWER).answerFormat(format);
    }

    /**
     * One set of {@code size} children under {@code node} at the set's grade and level: {@code first}, then
     * {@code rest} in order, then single choice.
     */
    @SafeVarargs
    private void set(String subject, UUID node, String grade, String level, Consumer<TsaSourceFixture.ChildBuilder> first,
            int size, Consumer<TsaSourceFixture.ChildBuilder>... rest) {
        var set = fixture.set(subject).grade(grade).level(level).knowledge(node);
        List<Consumer<TsaSourceFixture.ChildBuilder>> children = new ArrayList<>();
        children.add(first);
        children.addAll(List.of(rest));
        while (children.size() < size) children.add(sc());
        for (var child : children) {
            set.addChild(builder -> {
                builder.grade(grade).level(level).knowledge(node);
                child.accept(builder);
            });
        }
        set.insert();
    }

    private static ExamSection science(String subject, int count, UUID node, AnswerQuotas quotas, List<TopicMatrixRow> topics) {
        String id = "tsa-" + subject.toLowerCase(java.util.Locale.ROOT);
        QuestionBlock sets = new QuestionBlock(id + "-set", "Chùm", QuestionType.QUESTION_SET, count, null, null,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                null, null, null, null, null, null, null, new CountRange(3, 3), new CountRange(4, 5), null, null);
        return new ExamSection(id, subject, count, null, quotas, null, null, List.of(sets), List.of(), null,
                MapidMode.MATRIX, List.of(new MapidRule("src-subject", MapidRuleType.SOURCE, null, List.of(node), null, null, null)),
                null, null, topics);
    }

    private void save(UUID examId, ExamSection section) throws Exception {
        TsaCheckSupport.save(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), jdbc, entityManager, examId,
                TsaCheckSupport.onePart("Phần", section));
    }

    private JsonNode preview(UUID examId) throws Exception {
        String raw = mockMvc.perform(post("/api/v1/admin/exams/{id}/preview", examId)
                        .with(asUser(Permissions.EXAM_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seed\":42,\"target\":{\"kind\":\"EXAM\"}}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(raw);
    }

    private static JsonNode row(JsonNode preview, String criterion) {
        for (JsonNode row : preview.path("compliance")) {
            if (criterion.equals(row.path("criterion").asText())) return row;
        }
        throw new AssertionError("no compliance row " + criterion + " in " + preview.path("compliance"));
    }

    private static JsonNode paperQuota(JsonNode preview, String key) {
        for (JsonNode subject : preview.path("paper").path("subjects")) {
            for (JsonNode row : subject.path("answerQuotas")) {
                if (key.equals(row.path("key").asText())) return row;
            }
        }
        throw new AssertionError("no answer quota " + key + " in " + preview.path("paper").path("subjects"));
    }

    /** Questions of the paper the solver assigned to a topic cell ({@code rowId/difficulty}). */
    private static int assigned(JsonNode preview, String cell) {
        int count = 0;
        for (JsonNode ids : preview.path("paper").findValues("assignedTopicQuotaIds")) {
            for (JsonNode id : ids) if (cell.equals(id.asText())) count++;
        }
        return count;
    }

    /** The paper rows without the ids that differ from run to run. */
    private static JsonNode stripIds(JsonNode subjects) {
        JsonNode copy = subjects.deepCopy();
        copy.forEach(subject -> ((ObjectNode) subject).remove("optionId"));
        return copy;
    }
}
