package vn.unicom.thi360.ai.essay;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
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

@TestPropertySource(properties = "thi360.ai.call-timeout=PT1S")
class EssayDraftRetryIT extends AbstractIntegrationTest {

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
                .expectKey("sk-essay-retry-1111")
                .delay(Duration.ofSeconds(2))
                .chatReply("{\"criteria\":[],\"points\":5,\"summary\":\"Ok\",\"confidence\":\"HIGH\"}", "gpt-6.1-terra", 50, 20);
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-retry-1111");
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
    void threeTimeoutsFailWithTimeoutAfterExactlyThreeCallsAndItemRemainsPendingReview() {
        UUID student = fixtures.createStudent("essay-retry");
        UUID examId = fixtures.insertExam(true);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-RETRY",
                "<p>Trình bày cảm nhận.</p>",
                "Chấm theo nội dung.",
                List.of(),
                null,
                null,
                List.of());

        var attempt = fixtures.createGradingAttempt(student, examId);
        UUID itemId = fixtures.insertEssayItem(
                attempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài làm chờ chấm.</p>", 4);

        attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        worker.drainAll();

        assertThat(fakeProvider.requestCount()).isEqualTo(3);

        Map<String, Object> taskRow = jdbcTemplate.queryForMap(
                "SELECT state, failure, calls_sent FROM ai.task WHERE feature = 'ESSAY_DRAFT' AND subject->>'itemId' = ?",
                itemId.toString());
        assertThat(taskRow.get("state")).isEqualTo("FAILED");
        assertThat(taskRow.get("failure")).isEqualTo("TIMEOUT");
        assertThat(((Number) taskRow.get("calls_sent")).intValue()).isEqualTo(3);

        Map<String, Object> draftRow = jdbcTemplate.queryForMap(
                "SELECT state, failure FROM attempt.essay_ai_draft WHERE item_id = ?", itemId);
        assertThat(draftRow.get("state")).isEqualTo("FAILED");
        assertThat(draftRow.get("failure")).isEqualTo("TIMEOUT");

        String itemOutcome = jdbcTemplate.queryForObject(
                "SELECT outcome FROM attempt.attempt_item WHERE id = ?", String.class, itemId);
        assertThat(itemOutcome).isEqualTo("PENDING_REVIEW");
    }
}
