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
import vn.unicom.thi360.ai.domain.ConnectionMode;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.questionbank.domain.QuestionAssetKind;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class EssayDraftSkippedReplayIT extends AbstractIntegrationTest {

    private static final String VALID_JSON = """
            {
              "criteria": [
                {"id": "c1", "points": 8, "reason": "Đạt yêu cầu."}
              ],
              "points": 8,
              "summary": "Bài viết khá.",
              "confidence": "HIGH"
            }
            """;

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
                .expectKey("sk-essay-skip-1111")
                .chatReply(VALID_JSON, "gpt-6.1-terra", 80, 30);
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-skip-1111");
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
    void replayAfterSkippedExamOffAndExamEnabledCreatesNoTaskOrCalls() {
        UUID student = fixtures.createStudent("essay-skip-exam-off");
        UUID examId = fixtures.insertExam(false);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-SKP-OFF",
                "<p>Trình bày suy nghĩ.</p>",
                "Chấm theo tiêu chí.",
                List.of(EssayDraftTestSupport.rubricCriterion("c1", "Nội dung", "1")),
                null,
                null,
                List.of());

        var attempt = fixtures.createGradingAttempt(student, examId);
        UUID itemId = fixtures.insertEssayItem(
                attempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài làm học viên.</p>", 4);

        attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
        drainOutbox();
        assertSkippedState(itemId, "SKIPPED_EXAM_OFF");

        fixtures.setExamAiEssayDraftSql(examId, true);
        replayOutboxAndDrain();

        assertNoTaskNoCallsAndDecisionUnchanged(itemId, "SKIPPED_EXAM_OFF");
    }

    @Test
    void replayAfterSkippedAiPausedAndGlobalAiEnabledCreatesNoTaskOrCalls() {
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                false,
                2L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-skip-1111");

        UUID student = fixtures.createStudent("essay-skip-ai-paused");
        UUID examId = fixtures.insertExam(true);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-SKP-PAUSED",
                "<p>Trình bày suy nghĩ.</p>",
                "Chấm theo tiêu chí.",
                List.of(EssayDraftTestSupport.rubricCriterion("c1", "Nội dung", "1")),
                null,
                null,
                List.of());

        var attempt = fixtures.createGradingAttempt(student, examId);
        UUID itemId = fixtures.insertEssayItem(
                attempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài làm học viên.</p>", 4);

        attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
        drainOutbox();
        assertSkippedState(itemId, "SKIPPED_AI_PAUSED");

        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                3L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-skip-1111");
        replayOutboxAndDrain();

        assertNoTaskNoCallsAndDecisionUnchanged(itemId, "SKIPPED_AI_PAUSED");
    }

    @Test
    void replayAfterSkippedMediaAndVisionEnabledCreatesNoTaskOrCalls() throws Exception {
        UUID student = fixtures.createStudent("essay-skip-media");
        UUID examId = fixtures.insertExam(true);
        UUID imgAsset = fixtures.saveAsset(
                student, QuestionAssetKind.IMAGE, "chart.png", "image/png", new byte[] {1, 2, 3, 4}, true);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-SKP-MEDIA",
                "<p>Phân tích ảnh <img data-asset-id=\"" + imgAsset + "\"/></p>",
                "Chấm theo tiêu chí.",
                List.of(EssayDraftTestSupport.rubricCriterion("c1", "Nội dung", "1")),
                null,
                null,
                List.of(imgAsset));

        var attempt = fixtures.createGradingAttempt(student, examId);
        UUID itemId = fixtures.insertEssayItem(
                attempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài làm về ảnh.</p>", 4);

        attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
        drainOutbox();
        assertSkippedState(itemId, "SKIPPED_MEDIA");

        AiTaskTestSupport.configureSubConnection(
                jdbcTemplate,
                secretCipher,
                ConnectionRole.VISION,
                true,
                ConnectionMode.OWN,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-vision",
                "sk-essay-skip-1111");
        replayOutboxAndDrain();

        assertNoTaskNoCallsAndDecisionUnchanged(itemId, "SKIPPED_MEDIA");
    }

    private void drainOutbox() {
        while (outboxRelay.relayBatch() > 0) {
        }
    }

    private void replayOutboxAndDrain() {
        jdbcTemplate.update("UPDATE shared.outbox_event SET processed_at = NULL WHERE topic = 'attempt.essay-pending'");
        drainOutbox();
        worker.drainAll();
    }

    private void assertSkippedState(UUID itemId, String expectedDecision) {
        Integer taskCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT'", Integer.class);
        assertThat(taskCount).isZero();
        assertThat(fakeProvider.requestCount()).isZero();
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT auto_decision, state FROM attempt.essay_ai_draft WHERE item_id = ?", itemId);
        assertThat(row.get("auto_decision")).isEqualTo(expectedDecision);
        assertThat(row.get("state")).isEqualTo("NONE");
    }

    private void assertNoTaskNoCallsAndDecisionUnchanged(UUID itemId, String expectedDecision) {
        Integer taskCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT'", Integer.class);
        int found = taskCount == null ? 0 : taskCount;
        assertThat(found)
                .withFailMessage("expected 0 ESSAY_DRAFT tasks after replay but found %d", found)
                .isZero();
        assertThat(fakeProvider.requestCount()).isZero();
        Long tokens = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(COALESCE(input_tokens,0) + COALESCE(output_tokens,0)), 0) FROM ai.model_call WHERE usage_feature = 'ESSAY_DRAFT'",
                Long.class);
        assertThat(tokens).isZero();
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT auto_decision, state FROM attempt.essay_ai_draft WHERE item_id = ?", itemId);
        assertThat(row.get("auto_decision")).isEqualTo(expectedDecision);
        assertThat(row.get("state")).isEqualTo("NONE");
    }
}
