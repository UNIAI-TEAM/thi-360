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

    /** TSA AC 11: no READY question fits position 26; one blocking error at row 26 naming type, grade, level, topic. */
    @Test
    void positionWithoutSourceNamesTypeGradeLevelAndTopic() throws Exception {
        UUID examId = mathExam(26, "Hàm số");
        JsonNode result = check(examId);

        assertThat(result.path("status").asText()).isEqualTo("INVALID");
        List<JsonNode> errors = errors(result);
        assertThat(errors).as(result.toPrettyString()).hasSize(1);
        JsonNode issue = errors.getFirst();
        assertThat(issue.path("code").asText()).isEqualTo("ROW_SHORTAGE");
        assertThat(issue.path("target").path("sectionId").asText()).isEqualTo("tsa-toan");
        assertThat(issue.path("target").path("blockId").asText()).isEqualTo("pos-26");
        assertThat(issue.path("message").path("vi").asText()).isEqualTo(
                "Toán học · Vị trí 26 cần câu kéo thả, lớp 12, mức Thông hiểu, chủ đề Hàm số. Chưa tìm được câu phù hợp.");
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

    /** Rows 1 to n-1 are single-choice positions with a question each; row n is a drag-and-drop position with none. */
    private UUID mathExam(int positions, String topic) {
        List<QuestionBlock> rows = new ArrayList<>();
        List<MapidRule> rules = new ArrayList<>();
        for (int i = 1; i <= positions; i++) {
            boolean last = i == positions;
            UUID node = fixture.knowledgeRoot("POS" + i, "Nút " + i);
            rows.add(TsaCheckSupport.positionRow("pos-" + i, "Vị trí " + i,
                    last ? QuestionType.MATCHING : QuestionType.SINGLE_CHOICE, "G12", "TH", last ? topic : "Chủ đề " + i));
            rules.add(TsaCheckSupport.rowSource("pos-" + i, List.of(node), List.of()));
            if (!last) fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).grade("G12").level("TH").knowledge(node).insert();
        }
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 90, BigDecimal.valueOf(positions));
        TsaCheckSupport.store(jdbc, mapper, entityManager, examId,
                TsaCheckSupport.onePart("Tư duy Toán học", TsaCheckSupport.mathByPosition(rows, rules)));
        return examId;
    }

    private JsonNode check(UUID examId) throws Exception {
        return TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
    }
}
