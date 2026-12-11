package vn.unicom.thi360.ai.essay;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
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

class EssayDraftReplayIT extends AbstractIntegrationTest {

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
                .expectKey("sk-essay-replay-1111")
                .chatReply("not valid json", "gpt-6.1-terra", 60, 20);
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-replay-1111");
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
    void outboxReplayTwiceAndReplayAfterFailedCreatesNoSecondTaskOrExtraCallsOrTokens() {
        UUID student = fixtures.createStudent("essay-replay");
        UUID examId = fixtures.insertExam(true);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-RPL",
                "<p>Trình bày suy nghĩ.</p>",
                "Chấm theo tiêu chí.",
                List.of(EssayDraftTestSupport.rubricCriterion("c1", "Nội dung", "1")),
                null,
                null,
                List.of());

        var attempt = fixtures.createGradingAttempt(student, examId);
        UUID item1 = fixtures.insertEssayItem(attempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài làm 1.</p>", 3);
        UUID item2 = fixtures.insertEssayItem(attempt, 2, questionId, 1, new BigDecimal("10.00"), "<p>Bài làm 2.</p>", 3);

        attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }

        // First replay while tasks are still REQUESTED
        jdbcTemplate.update("UPDATE shared.outbox_event SET processed_at = NULL WHERE topic = 'attempt.essay-pending'");
        while (outboxRelay.relayBatch() > 0) {
        }

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT'", Integer.class))
                .isEqualTo(2);

        // Drain worker -> both tasks fail with INVALID_RESULT after 1 call each
        worker.drainAll();

        int callsAfterFail = fakeProvider.requestCount();
        long tokensAfterFail = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(COALESCE(input_tokens,0) + COALESCE(output_tokens,0)), 0) FROM ai.model_call WHERE usage_feature = 'ESSAY_DRAFT'",
                Long.class);
        assertThat(callsAfterFail).isEqualTo(2);
        assertThat(tokensAfterFail).isEqualTo(160L);

        for (UUID itemId : List.of(item1, item2)) {
            Map<String, Object> row = jdbcTemplate.queryForMap(
                    "SELECT state, failure FROM attempt.essay_ai_draft WHERE item_id = ?", itemId);
            assertThat(row.get("state")).isEqualTo("FAILED");
            assertThat(row.get("failure")).isEqualTo("INVALID_RESULT");
        }

        // Replay outbox again AFTER tasks have FAILED -> must NOT create new tasks or change calls/tokens
        jdbcTemplate.update("UPDATE shared.outbox_event SET processed_at = NULL WHERE topic = 'attempt.essay-pending'");
        while (outboxRelay.relayBatch() > 0) {
        }
        worker.drainAll();

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT'", Integer.class))
                .isEqualTo(2);
        assertThat(fakeProvider.requestCount()).isEqualTo(callsAfterFail);
        long tokensAfterReplay = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(COALESCE(input_tokens,0) + COALESCE(output_tokens,0)), 0) FROM ai.model_call WHERE usage_feature = 'ESSAY_DRAFT'",
                Long.class);
        assertThat(tokensAfterReplay).isEqualTo(tokensAfterFail);
    }
}
