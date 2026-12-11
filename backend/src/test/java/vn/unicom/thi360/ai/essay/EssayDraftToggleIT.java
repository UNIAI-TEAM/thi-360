package vn.unicom.thi360.ai.essay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class EssayDraftToggleIT extends AbstractIntegrationTest {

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
                .expectKey("sk-essay-toggle-1111")
                .chatReply(
                        """
                        {
                          "criteria": [{"id": "c1", "points": 7, "reason": "Ổn."}],
                          "points": 7,
                          "summary": "Bài đạt.",
                          "confidence": "HIGH"
                        }
                        """,
                        "gpt-6.1-terra",
                        90,
                        30);
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-toggle-1111");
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
    void turningFlagOffLetsQueuedTaskFinishBlocksNewAttemptsAndBlocksManualRun() throws Exception {
        UUID student = fixtures.createStudent("essay-toggle");
        UUID examId = fixtures.insertExam(true);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-TOG",
                "<p>Viết đoạn văn.</p>",
                "Chấm theo tiêu chí.",
                List.of(EssayDraftTestSupport.rubricCriterion("c1", "Nội dung", "1")),
                null,
                null,
                List.of());

        // Attempt 1 submitted while exam ON -> task queued (not drained yet)
        var attempt1 = fixtures.createGradingAttempt(student, examId);
        UUID item1 = fixtures.insertEssayItem(
                attempt1, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài 1 khi bật.</p>", 4);
        attemptGradingService.gradeFinishedAttempt(attempt1.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM attempt.essay_ai_draft WHERE item_id = ?", String.class, item1))
                .isEqualTo("GENERATING");

        // Turn flag OFF before worker runs
        fixtures.setExamAiEssayDraftSql(examId, false);

        // Queued task still runs and publishes READY
        worker.drainAll();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM attempt.essay_ai_draft WHERE item_id = ?", String.class, item1))
                .isEqualTo("READY");
        assertThat(fakeProvider.requestCount()).isEqualTo(1);

        // Attempt 2 submitted after turning OFF -> 0 new tasks, SKIPPED_EXAM_OFF
        var attempt2 = fixtures.createGradingAttempt(student, examId);
        UUID item2 = fixtures.insertEssayItem(
                attempt2, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài 2 khi tắt.</p>", 4);
        attemptGradingService.gradeFinishedAttempt(attempt2.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        worker.drainAll();

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT' AND subject->>'itemId' = ?",
                        Integer.class,
                        item2.toString()))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT auto_decision FROM attempt.essay_ai_draft WHERE item_id = ?", String.class, item2))
                .isEqualTo("SKIPPED_EXAM_OFF");

        // Manual run on item2 while exam OFF -> 409 AI_DRAFT_NOT_RUNNABLE
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", item2)
                        .with(asUser(Permissions.GRADING_MODIFY)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_DRAFT_NOT_RUNNABLE"));
    }
}
