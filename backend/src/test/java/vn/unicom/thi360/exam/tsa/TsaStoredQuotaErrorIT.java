package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.unicom.thi360.exam.tsa.TsaCheckSupport.issues;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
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
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * T11 AC-9 (P10-6, B5 (iii)): a stored Hóa list "Một lựa chọn: Đúng 50 %", "Trả lời ngắn {số}: Ít nhất 50 %" resolves to
 * 7 + 7 = 14 > 13; the check and the preview both report the list total from the pre-check, never a 500 or a 422.
 */
@Transactional
class TsaStoredQuotaErrorIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;

    private TsaSourceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new TsaSourceFixture(jdbc, mapper, "TsaStoredQuotaErrorIT");
    }

    @Test
    void storedMixedListOverTheCountIsTheListTotalErrorInCheckAndPreview() throws Exception {
        UUID node = fixture.knowledgeRoot("HOA", "Hóa học");
        for (int size : new int[] {5, 4, 4}) {
            var set = fixture.set("HOA").grade("G12").level("TH").knowledge(node);
            set.addChild(child -> child.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL)
                    .grade("G12").level("TH").knowledge(node));
            for (int i = 1; i < size; i++) {
                set.addChild(child -> child.type(QuestionType.SINGLE_CHOICE).options(4).grade("G12").level("TH").knowledge(node));
            }
            set.insert();
        }
        AnswerQuotas list = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(50)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.valueOf(50), AnswerQuotaOperator.AT_LEAST,
                        TsaStructureFixtures.NUMERIC_FORMATS)));
        ExamSection hoa = TsaStructureFixtures.scienceSection("tsa-hoa", "HOA", 13, list, null, List.of(), List.of());
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 60, BigDecimal.valueOf(13));
        TsaCheckSupport.store(jdbc, mapper, entityManager, examId, TsaCheckSupport.onePart("Tư duy Khoa học", hoa));

        JsonNode check = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
        assertThat(check.path("status").asText()).isEqualTo("INVALID");
        List<JsonNode> totals = issues(check, "ANSWER_QUOTA_TOTAL_MISMATCH");
        assertThat(totals).as(check.toPrettyString()).hasSize(1);
        assertThat(totals.getFirst().path("sectionId").asText()).isEqualTo("tsa-hoa");
        assertThat(totals.getFirst().path("required").asInt()).isEqualTo(13);
        assertThat(totals.getFirst().path("available").asInt()).isEqualTo(14);
        assertThat(issues(check, "EXAM_STRUCTURE_INVALID")).isEmpty();

        String raw = mockMvc.perform(post("/api/v1/admin/exams/{id}/preview", examId)
                        .with(asUser(Permissions.EXAM_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seed\":42,\"target\":{\"kind\":\"EXAM\"}}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode preview = mapper.readTree(raw);
        assertThat(preview.path("status").asText()).as(raw).isEqualTo("FAILED");
        assertThat(preview.path("paper").isNull() || preview.path("paper").isMissingNode()).isTrue();
        List<JsonNode> previewTotals = preview.path("issues").findParents("code").stream()
                .filter(issue -> "ANSWER_QUOTA_TOTAL_MISMATCH".equals(issue.path("code").asText())).toList();
        assertThat(previewTotals).as(raw).hasSize(1);
        assertThat(previewTotals.getFirst().path("sectionId").asText()).isEqualTo("tsa-hoa");
        assertThat(previewTotals.getFirst().path("required").asInt()).isEqualTo(13);
        assertThat(previewTotals.getFirst().path("available").asInt()).isEqualTo(14);
    }
}
