package vn.unicom.thi360.ai.explanation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.explanation.ExplanationTaskSpec;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.application.task.TaskSpecRegistry;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class ExplanationPayloadIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private EntitlementGrantService grantService;
    @Autowired private EntitlementPort entitlementPort;
    @Autowired private QuestionAssetRepository assetRepository;
    @Autowired private ObjectStorage objectStorage;
    @Autowired private AiSecretCipher secretCipher;
    @Autowired private AiTaskWorker worker;
    @Autowired private TaskSpecRegistry specRegistry;
    @Autowired private ExplanationTaskSpec explanationTaskSpec;

    private ExplanationTestSupport fixtures;
    private FakeAiProvider fakeProvider;

    @BeforeEach
    void setUp() throws Exception {
        specRegistry.register(explanationTaskSpec);
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
        fixtures = new ExplanationTestSupport(
                jdbcTemplate, objectMapper, grantService, entitlementPort, assetRepository, objectStorage);
        fakeProvider = new FakeAiProvider();
        fakeProvider
                .expectKey("sk-test-payload-1111")
                .chatReply(
                        "{\"outcome\":\"WRONG\",\"whyCorrect\":\"Phương án B là 14 đúng theo công thức.\",\"whyChosenWrong\":\"Phương án C là 17 bị dư một công sai.\",\"contentConflict\":{\"present\":false}}",
                        "gpt-6.1-terra",
                        60,
                        25);
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-test-payload-1111");
    }

    @AfterEach
    void tearDown() {
        if (fakeProvider != null) {
            fakeProvider.close();
        }
        fixtures.cleanup();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
    }

    @Test
    void ac9_payloadUsesShuffledOptionLabelC_includesOfficialSolution_andExcludesSiblingsPiiAndExaminerComments()
            throws Exception {
        String fullName = "Nguyen Van Bao Mat";
        String email = "secret.student.aix@example.test";
        String phone = "0909888777";
        UUID student = fixtures.createStudentWithProfile("aix-pii", fullName, email, phone);

        UUID parentQ = fixtures.insertQuestion(
                "AIX-PAY-SET",
                QuestionType.QUESTION_SET,
                null,
                null,
                1,
                fixtures.questionSetSnapshot("<p>Ngữ liệu chung cấp số cộng</p>", "<p>Cho u1 = 2, d = 3.</p>", List.of()));

        UUID child1Q = fixtures.insertQuestion(
                "AIX-PAY-C1",
                QuestionType.SINGLE_CHOICE,
                parentQ,
                1,
                1,
                fixtures.singleChoiceSnapshot(
                        "<p>Tìm số hạng u5</p>",
                        "<p>Lời giải chuyên môn: u5 = u1 + 4d = 2 + 12 = 14.</p>",
                        List.of(
                                Map.of("id", "origA", "content", "<p>Giá trị mười bảy (gốc A)</p>", "correct", false),
                                Map.of("id", "origB", "content", "<p>Giá trị mười bốn (đúng)</p>", "correct", true),
                                Map.of("id", "origC", "content", "<p>Giá trị mười một</p>", "correct", false)),
                        List.of()));

        UUID siblingQ = fixtures.insertQuestion(
                "AIX-PAY-C2",
                QuestionType.SINGLE_CHOICE,
                parentQ,
                2,
                1,
                fixtures.singleChoiceSnapshot(
                        "<p>NOI_DUNG_CAU_ANH_EM_BI_MAT</p>",
                        "<p>LOI_GIAI_CAU_ANH_EM</p>",
                        List.of(Map.of("id", "sib1", "content", "<p>SIB1</p>", "correct", true)),
                        List.of()));

        var attempt = fixtures.createAttempt(student, true, "SCORED");
        UUID parentItem = fixtures.insertAttemptItem(
                attempt, null, 1, null, parentQ, 1, QuestionType.QUESTION_SET, null, true, null, "WRONG", Map.of());
        UUID child1Item = fixtures.insertAttemptItem(
                attempt,
                parentItem,
                2,
                1,
                child1Q,
                1,
                QuestionType.SINGLE_CHOICE,
                List.of("origC", "origB", "origA"),
                true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "origA"),
                "WRONG",
                Map.of("selectedOptionId", "origA", "comment", "NHAN_XET_GIAM_KHAO_BI_MAT"));
        fixtures.insertAttemptItem(
                attempt,
                parentItem,
                3,
                2,
                siblingQ,
                1,
                QuestionType.SINGLE_CHOICE,
                List.of("sib1"),
                true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "sib1"),
                "CORRECT",
                Map.of("selectedOptionId", "sib1"));

        mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), child1Item)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk());
        worker.drainAll();

        assertThat(fakeProvider.requestCount()).isEqualTo(1);
        String payload = fakeProvider.lastRequest().bodyAsText();

        assertThat(payload)
                .contains("Ngữ liệu chung cấp số cộng")
                .contains("Cho u1 = 2, d = 3.")
                .contains("- A: Giá trị mười một")
                .contains("- B: Giá trị mười bốn (đúng)")
                .contains("- C: Giá trị mười bảy (gốc A)")
                .contains("Đáp án chuẩn: B")
                .contains("Câu trả lời của học viên: C")
                .contains("Lời giải chuyên môn: u5 = u1 + 4d = 2 + 12 = 14.");

        assertThat(payload)
                .doesNotContain("NOI_DUNG_CAU_ANH_EM_BI_MAT")
                .doesNotContain("LOI_GIAI_CAU_ANH_EM")
                .doesNotContain("NHAN_XET_GIAM_KHAO_BI_MAT")
                .doesNotContain(fullName)
                .doesNotContain(email)
                .doesNotContain(phone)
                .doesNotContain(student.toString())
                .doesNotContain(attempt.attemptId().toString())
                .doesNotContain(child1Item.toString());
    }
}
