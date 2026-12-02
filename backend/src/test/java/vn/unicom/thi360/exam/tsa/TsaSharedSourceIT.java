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
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * T11 AC-2 (TSA AC 78): two positions on one source of one question are reported together, never one by one. As in
 * appendix A, position 27 draws on the same node at another level: its questions are no source for 22 and 25.
 */
@Transactional
class TsaSharedSourceIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;

    private TsaSourceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new TsaSourceFixture(jdbc, mapper, "TsaSharedSourceIT");
    }

    @Test
    void twoPositionsOnOneQuestionShareOneErrorUntilASecondQuestionArrives() throws Exception {
        UUID shared = fixture.knowledgeRoot("2D1", "Hàm số");
        List<QuestionBlock> rows = new ArrayList<>();
        List<MapidRule> rules = new ArrayList<>();
        for (int i = 1; i <= 27; i++) {
            boolean sharing = i == 22 || i == 25 || i == 27;
            String level = i == 27 ? "VDC" : "TH";
            UUID node = sharing ? shared : fixture.knowledgeRoot("POS" + i, "Nút " + i);
            rows.add(TsaCheckSupport.positionRow("pos-" + i, "Vị trí " + i, QuestionType.SINGLE_CHOICE, "G12", level,
                    sharing ? "Hàm số" : "Chủ đề " + i));
            rules.add(TsaCheckSupport.rowSource("pos-" + i, List.of(node), List.of()));
            if (!sharing) fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).grade("G12").level("TH").knowledge(node).insert();
        }
        fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).grade("G12").level("TH").knowledge(shared).insert();
        for (int i = 0; i < 2; i++) {
            fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).grade("G12").level("VDC").knowledge(shared).insert();
        }
        fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).grade("G12").level("NB").knowledge(shared).insert();
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 90, BigDecimal.valueOf(27));
        TsaCheckSupport.save(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), jdbc, entityManager, examId,
                TsaCheckSupport.onePart("Tư duy Toán học", TsaCheckSupport.mathByPosition(rows, rules)));

        JsonNode result = check(examId);
        assertThat(result.path("status").asText()).isEqualTo("INVALID");
        List<JsonNode> errors = errors(result);
        assertThat(errors).as(result.toPrettyString()).hasSize(1);
        JsonNode issue = errors.getFirst();
        assertThat(issue.path("code").asText()).isEqualTo("SHARED_SOURCE_SHORTAGE");
        assertThat(issue.path("blockIds")).extracting(JsonNode::asText).containsExactly("pos-22", "pos-25");
        assertThat(issue.path("required").asInt()).isEqualTo(2);
        assertThat(issue.path("available").asInt()).isEqualTo(1);
        assertThat(issue.path("target").path("sectionId").asText()).isEqualTo("tsa-toan");
        assertThat(issue.path("target").has("blockId")).isFalse();
        assertThat(issue.path("message").path("vi").asText())
                .isEqualTo("Toán học · Vị trí 22, 25 cùng cần câu từ một nguồn chỉ có 1 câu.");
        assertThat(issues(result, "ROW_SHORTAGE")).isEmpty();

        fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).grade("G12").level("TH").knowledge(shared).insert();
        JsonNode fixed = check(examId);
        assertThat(fixed.path("status").asText()).as(fixed.toPrettyString()).isEqualTo("VALID");
        assertThat(errors(fixed)).isEmpty();
    }

    private JsonNode check(UUID examId) throws Exception {
        return TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
    }
}
