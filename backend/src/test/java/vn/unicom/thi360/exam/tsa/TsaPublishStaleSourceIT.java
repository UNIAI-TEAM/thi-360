package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.unicom.thi360.exam.tsa.TsaCheckSupport.errors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.ExamListingFixture;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** T11 AC-5 (TSA AC 52): a check that passed no longer authorizes publish once the source of a position changed. */
@Transactional
class TsaPublishStaleSourceIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;

    private TsaSourceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new TsaSourceFixture(jdbc, mapper, "TsaPublishStaleSourceIT");
    }

    @Test
    void sourceLeavingReadyAfterAPassingCheckRejectsPublishUntilCheckedAgain() throws Exception {
        List<QuestionBlock> rows = new ArrayList<>();
        List<MapidRule> rules = new ArrayList<>();
        List<UUID> questions = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            UUID node = fixture.knowledgeRoot("P" + i, "Nút " + i);
            rows.add(TsaCheckSupport.positionRow("pos-" + i, "Vị trí " + i, QuestionType.SINGLE_CHOICE, "G12", "TH", "Chủ đề " + i));
            rules.add(TsaCheckSupport.rowSource("pos-" + i, List.of(node), List.of()));
            questions.add(fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).grade("G12").level("TH").knowledge(node)
                    .insert().id());
        }
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 90, BigDecimal.valueOf(3));
        TsaCheckSupport.save(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), jdbc, entityManager, examId,
                TsaCheckSupport.onePart("Tư duy Toán học", TsaCheckSupport.mathByPosition(rows, rules)));

        JsonNode passed = check(examId);
        assertThat(passed.path("status").asText()).as(passed.toPrettyString()).isEqualTo("VALID");

        ExamListingFixture.fill(jdbc, examId);
        fixture.retireQuestions(List.of(questions.get(1)));
        publish(examId).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHECK_REQUIRED"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("SOURCE_CHANGED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM exam.exam_version WHERE exam_id = ?", Long.class, examId))
                .isZero();

        JsonNode again = check(examId);
        List<JsonNode> errors = errors(again);
        assertThat(errors).as(again.toPrettyString()).hasSize(1);
        assertThat(errors.getFirst().path("code").asText()).isEqualTo("ROW_SHORTAGE");
        assertThat(errors.getFirst().path("target").path("blockId").asText()).isEqualTo("pos-2");
    }

    private org.springframework.test.web.servlet.ResultActions publish(UUID examId) throws Exception {
        ObjectNode body = mapper.createObjectNode().put("expectedRevision",
                jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId));
        body.putArray("pathIds").add("default");
        return mockMvc.perform(post("/api/v1/admin/exams/{id}/publish", examId)
                .with(asUser(Permissions.EXAM_PUBLISH))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.toString()));
    }

    private JsonNode check(UUID examId) throws Exception {
        return TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
    }
}
