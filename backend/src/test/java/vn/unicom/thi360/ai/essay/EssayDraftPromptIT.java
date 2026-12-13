package vn.unicom.thi360.ai.essay;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class EssayDraftPromptIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private EntitlementGrantService grantService;
    @Autowired private EntitlementPort entitlementPort;
    @Autowired private QuestionAssetRepository assetRepository;
    @Autowired private ObjectStorage objectStorage;
    @Autowired private AiSecretCipher secretCipher;
    @Autowired private AttemptGradingService attemptGradingService;
    @Autowired private OutboxRelay outboxRelay;
    @Autowired private AiTaskWorker worker;

    private EssayDraftTestSupport fixtures;
    private FakeAiProvider fakeProvider;

    @BeforeEach
    void setUp() throws Exception {
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM shared.outbox_event WHERE topic = 'attempt.essay-pending'");
        fixtures = new EssayDraftTestSupport(
                jdbcTemplate, objectMapper, grantService, entitlementPort, assetRepository, objectStorage);
        fakeProvider = new FakeAiProvider();
        fakeProvider
                .expectKey("sk-essay-prompt-1111")
                .chatReply(
                        """
                        {
                          "criteria": [
                            {"id": "c1", "points": 4, "reason": "Nội dung rõ."},
                            {"id": "c2", "points": 4, "reason": "Diễn đạt tốt."}
                          ],
                          "points": 8,
                          "summary": "Bài viết đạt yêu cầu.",
                          "confidence": "HIGH"
                        }
                        """,
                        "gpt-6.1-terra",
                        150,
                        40);
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-prompt-1111");
    }

    @AfterEach
    void tearDown() {
        if (fakeProvider != null) {
            fakeProvider.close();
        }
        fixtures.cleanup();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM shared.outbox_event WHERE topic = 'attempt.essay-pending'");
    }

    @Test
    void promptMasksLearnerIdentityAndExcludesAllIdentifyingMetadata() {
        String username = "an";
        String fullName = "Nguyễn Văn An";
        String email = "an@example.com";
        UUID studentId = fixtures.createStudentWithProfile(username, fullName, email);
        UUID examId = fixtures.insertExam(true);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-PRIV",
                "<p>Phân tích hình tượng sóng trong bài thơ.</p>",
                "Chấm theo chiều sâu cảm thụ.",
                List.of(
                        EssayDraftTestSupport.rubricCriterion("c1", "Phân tích nội dung", "1"),
                        EssayDraftTestSupport.rubricCriterion("c2", "Nghệ thuật diễn đạt", "1")),
                "Sóng thể hiện khát vọng tình yêu.",
                400,
                List.of());

        var attempt = fixtures.createGradingAttempt(studentId, examId);
        String answerHtml = "<p>Em là Nguyễn Văn An, viết hoa NGUYỄN VĂN AN, liên hệ an@example.com. "
                + "Từ ngữ: an toàn; an; ban.</p>";
        UUID itemId = fixtures.insertEssayItem(
                attempt, 1, questionId, 1, new BigDecimal("10.00"), answerHtml, 18);

        attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        worker.drainAll();

        assertThat(fakeProvider.requestCount()).isEqualTo(1);
        String body = fakeProvider.lastRequest().bodyAsText();

        // Contains stem, criteria, masked answer
        assertThat(body).contains("Phân tích hình tượng sóng trong bài thơ.");
        assertThat(body).contains("Phân tích nội dung");
        assertThat(body).contains("(/ 5)");
        assertThat(body).contains("Em là [đã ẩn], viết hoa [đã ẩn], liên hệ [đã ẩn].");
        assertThat(body).contains("[đã ẩn] toàn; [đã ẩn]; ban.");

        // Excludes all PII and metadata
        assertThat(body).doesNotContain(fullName);
        assertThat(body).doesNotContain("NGUYỄN VĂN AN");
        assertThat(body).doesNotContain(email);
        assertThat(body).doesNotContain("@example.com");
        assertThat(body).doesNotContain(studentId.toString());
        assertThat(body).doesNotContain(attempt.attemptId().toString());
        assertThat(body).doesNotContain(itemId.toString());
        String userCode = jdbcTemplate.queryForObject(
                "SELECT code FROM identity.user_account WHERE id = ?", String.class, studentId);
        assertThat(body).doesNotContain(userCode);
    }
}
