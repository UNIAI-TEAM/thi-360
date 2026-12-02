package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.unicom.thi360.exam.tsa.TsaCheckSupport.errors;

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
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.exam.domain.UnresolvedNode;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * T11 AC-4: an unresolved MAPID code is exactly one blocking error per row, (a) at a Toán row whose source rule lost
 * every node (TSA AC 31), (b) at one that lost a part (TSA AC 85), (c) at a Required topic row (TSA AC 93), (d) never
 * at a Reference one.
 */
@Transactional
class TsaPendingMapidCheckIT extends AbstractIntegrationTest {
    private static final UnresolvedNode CODE_2D1 = new UnresolvedNode("2D1", "Hàm số");
    private static final UnresolvedNode CODE_2H5 = new UnresolvedNode("2H5", "Phương trình mặt phẳng");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;

    private TsaSourceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new TsaSourceFixture(jdbc, mapper, "TsaPendingMapidCheckIT");
    }

    @Test
    void rowWhoseSourceLostEveryNodeBlocksUntilChosenAgainOrRuleRemoved() throws Exception {
        Math math = math();
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 90, BigDecimal.valueOf(3));

        store(examId, math.withRow2(List.of(), List.of(CODE_2D1)));
        JsonNode pending = check(examId);
        List<JsonNode> errors = errors(pending);
        assertThat(errors).as(pending.toPrettyString()).hasSize(1);
        assertThat(errors.getFirst().path("code").asText()).isEqualTo("MAPID_PENDING");
        assertThat(errors.getFirst().path("target").path("blockId").asText()).isEqualTo("pos-2");
        assertThat(errors.getFirst().path("message").path("vi").asText())
                .isEqualTo("Toán học · Vị trí 2: chờ mapping (1/1 mã). Chọn lại MAPID hoặc xóa mã chưa giải.");

        store(examId, math.withRow2(List.of(math.nodes.get(1)), List.of()));
        assertThat(errors(check(examId))).as("chọn lại nút").isEmpty();

        store(examId, math.withoutRow2Rule());
        JsonNode removed = check(examId);
        assertThat(errors(removed)).as("xóa mã cuối: bỏ quy tắc dòng").isEmpty();
        assertThat(removed.path("status").asText()).isEqualTo("VALID");
    }

    @Test
    void rowWithOneLostCodeKeepsItsOtherNodeAndBlocksUntilTheCodeGoes() throws Exception {
        Math math = math();
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 90, BigDecimal.valueOf(3));

        store(examId, math.withRow2(List.of(math.nodes.get(1)), List.of(CODE_2H5)));
        JsonNode pending = check(examId);
        List<JsonNode> errors = errors(pending);
        assertThat(errors).as(pending.toPrettyString()).hasSize(1);
        assertThat(errors.getFirst().path("code").asText()).isEqualTo("MAPID_PENDING");
        assertThat(errors.getFirst().path("target").path("blockId").asText()).isEqualTo("pos-2");
        assertThat(errors.getFirst().path("message").path("vi").asText())
                .isEqualTo("Toán học · Vị trí 2: chờ mapping (1/2 mã). Chọn lại MAPID hoặc xóa mã chưa giải.");
        String stored = jdbc.queryForObject("SELECT parts::text FROM exam.exam_structure WHERE exam_id = ?",
                String.class, examId);
        assertThat(stored).contains(math.nodes.get(1).toString());
        JsonNode latest = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/check", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(latest.path("sectionStates")).as(latest.path("sectionStates").toString()).isNotEmpty()
                .allSatisfy(state -> assertThat(state.path("state").asText()).as("a section waiting for MAPID is not proved")
                        .isNotEqualTo("CHECKED"));

        store(examId, math.withRow2(List.of(math.nodes.get(1)), List.of()));
        assertThat(check(examId).path("status").asText()).isEqualTo("VALID");
    }

    @Test
    void requiredTopicRowWithALostCodeBlocksUntilItTurnsReference() throws Exception {
        Science science = science();
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "LY", 60, BigDecimal.valueOf(14));

        store(examId, science.section(QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED));
        JsonNode both = check(examId);
        List<JsonNode> errors = errors(both);
        assertThat(errors).as(both.toPrettyString()).hasSize(2)
                .allSatisfy(issue -> assertThat(issue.path("code").asText()).isEqualTo("MAPID_PENDING"));
        assertThat(errors).extracting(issue -> issue.path("target").path("rowId").asText())
                .containsExactlyInAnyOrder("heat", "field");
        JsonNode heat = errors.stream().filter(issue -> "heat".equals(issue.path("target").path("rowId").asText()))
                .findFirst().orElseThrow();
        assertThat(heat.path("message").path("vi").asText()).isEqualTo("Vật lí · Dòng chuyên đề Vật lí nhiệt, khí lí tưởng:"
                + " chờ mapping (1/2 mã). Chọn lại MAPID, xóa mã chưa giải hoặc chuyển dòng sang Chỉ đối chiếu.");

        store(examId, science.section(QuotaEnforcement.REFERENCE, QuotaEnforcement.REQUIRED));
        JsonNode one = check(examId);
        assertThat(errors(one)).as(one.toPrettyString()).hasSize(1);
        assertThat(errors(one).getFirst().path("target").path("rowId").asText()).isEqualTo("field");
    }

    @Test
    void referenceTopicRowWithALostCodeNeverBlocks() throws Exception {
        Science science = science();
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "LY", 60, BigDecimal.valueOf(14));

        store(examId, science.section(QuotaEnforcement.REFERENCE, QuotaEnforcement.REFERENCE));
        JsonNode result = check(examId);
        assertThat(errors(result)).as(result.toPrettyString()).isEmpty();
        assertThat(result.path("status").asText()).isEqualTo("VALID");
    }

    /** A subject source whose only code is unresolved: one MAPID_PENDING at the subject, no row shortage under it. */
    @Test
    void subjectSourceWithOnlyALostCodeBlocksAtTheSubjectOnly() throws Exception {
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "VAN", 30, BigDecimal.valueOf(20));
        MapidRule source = new MapidRule("src-van", vn.unicom.thi360.exam.domain.MapidRuleType.SOURCE, null, List.of(),
                null, null, null, List.of(new UnresolvedNode("VAN_DH", "Đọc hiểu văn bản")));
        store(examId, TsaStructureFixtures.readingSection("tsa-van", 20, vn.unicom.thi360.exam.domain.MapidMode.MATRIX,
                List.of(source), List.of(TsaStructureFixtures.readingSetBlock("tsa-van-set", "Đọc hiểu", 2, 10))));

        JsonNode result = check(examId);
        List<JsonNode> errors = errors(result);
        assertThat(errors).as(result.toPrettyString()).hasSize(1);
        assertThat(errors.getFirst().path("code").asText()).isEqualTo("MAPID_PENDING");
        assertThat(errors.getFirst().path("target").path("sectionId").asText()).isEqualTo("tsa-van");
        assertThat(errors.getFirst().path("target").has("blockId")).isFalse();
    }

    /** Three single-choice positions, each with its own node and one READY question. */
    private Math math() {
        List<UUID> nodes = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            UUID node = fixture.knowledgeRoot("P" + i, "Nút " + i);
            nodes.add(node);
            fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).grade("G12").level("TH").knowledge(node).insert();
        }
        return new Math(nodes);
    }

    private record Math(List<UUID> nodes) {
        List<QuestionBlock> rows() {
            List<QuestionBlock> rows = new ArrayList<>();
            for (int i = 1; i <= 3; i++) {
                rows.add(TsaCheckSupport.positionRow("pos-" + i, "Vị trí " + i, QuestionType.SINGLE_CHOICE, "G12", "TH",
                        "Chủ đề " + i));
            }
            return rows;
        }

        ExamSection withRow2(List<UUID> row2Nodes, List<UnresolvedNode> row2Unresolved) {
            return TsaCheckSupport.mathByPosition(rows(), List.of(
                    TsaCheckSupport.rowSource("pos-1", List.of(nodes.get(0)), List.of()),
                    TsaCheckSupport.rowSource("pos-2", row2Nodes, row2Unresolved),
                    TsaCheckSupport.rowSource("pos-3", List.of(nodes.get(2)), List.of())));
        }

        ExamSection withoutRow2Rule() {
            return TsaCheckSupport.mathByPosition(rows(), List.<MapidRule>of(
                    TsaCheckSupport.rowSource("pos-1", List.of(nodes.get(0)), List.of()),
                    TsaCheckSupport.rowSource("pos-3", List.of(nodes.get(2)), List.of())));
        }
    }

    /**
     * Vật lí 14 = sets of 5 + 5 + 4 children, all grade 12 under node A, one DECIMAL child; two topic rows each keep a
     * resolved node and an unresolved code, and the source meets every cell of both rows.
     */
    private Science science() {
        UUID heat = fixture.knowledgeRoot("LY12_834", "Vật lí nhiệt");
        UUID field = fixture.knowledgeRoot("LY12_868", "Từ trường");
        for (int size : new int[] {5, 5, 4}) {
            var set = fixture.set("LY").grade("G12").level("TH").knowledge(heat, field);
            set.addChild(c -> c.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL).grade("G12").level("NB")
                    .knowledge(heat));
            set.addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).grade("G12").level("VD").knowledge(heat));
            set.addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).grade("G12").level("VD").knowledge(field));
            for (int i = 3; i < size; i++) {
                set.addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4).grade("G12").level("TH").knowledge(heat));
            }
            set.insert();
        }
        return new Science(heat, field);
    }

    private record Science(UUID heat, UUID field) {
        ExamSection section(QuotaEnforcement heatEnforcement, QuotaEnforcement fieldEnforcement) {
            return TsaStructureFixtures.scienceSection("tsa-ly", "LY", 14, TsaStructureFixtures.scienceDefaultAnswerQuotas(),
                    null, List.of(), List.of(
                            new TopicMatrixRow("heat", "Vật lí nhiệt, khí lí tưởng", "G12", List.of(heat),
                                    List.of(new UnresolvedNode("LY12-851", "Khí lí tưởng")),
                                    List.of(new TopicMatrixRow.Cell("NB", 1), new TopicMatrixRow.Cell("VD", 1)),
                                    heatEnforcement),
                            new TopicMatrixRow("field", "Từ trường, cảm ứng điện từ", "G12", List.of(field),
                                    List.of(new UnresolvedNode("LY12-869", "Cảm ứng điện từ")),
                                    List.of(new TopicMatrixRow.Cell("VD", 1)), fieldEnforcement)));
        }
    }

    private void store(UUID examId, ExamSection section) throws Exception {
        String name = "LY".equals(section.subjectCode()) ? "Tư duy Khoa học"
                : "VAN".equals(section.subjectCode()) ? "Tư duy Đọc hiểu" : "Tư duy Toán học";
        TsaCheckSupport.save(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), jdbc, entityManager, examId, TsaCheckSupport.onePart(name, section));
    }

    private JsonNode check(UUID examId) throws Exception {
        return TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
    }
}
