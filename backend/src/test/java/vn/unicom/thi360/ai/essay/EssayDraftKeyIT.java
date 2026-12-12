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

class EssayDraftKeyIT extends AbstractIntegrationTest {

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
                .expectKey("sk-essay-key-1111")
                .chatReply(
                        """
                        {
                          "criteria": [
                            {"id": "c1", "points": 4, "reason": "Tốt."},
                            {"id": "c2", "points": 3, "reason": "Khá."}
                          ],
                          "points": 7,
                          "summary": "Đạt yêu cầu.",
                          "confidence": "HIGH"
                        }
                        """,
                        "gpt-6.1-terra",
                        100,
                        35);
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-key-1111");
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
    void editingBankRubricDoesNotChangePreviousAttemptDraftAndNewAttemptGetsNewResultKey() {
        UUID student = fixtures.createStudent("essay-key");
        UUID examId = fixtures.insertExam(true);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-KEY",
                "<p>Đề bài gốc.</p>",
                "Chấm v1.",
                List.of(
                        EssayDraftTestSupport.rubricCriterion("c1", "Ý chính", "1"),
                        EssayDraftTestSupport.rubricCriterion("c2", "Diễn đạt", "1")),
                null,
                null,
                List.of());

        var attempt1 = fixtures.createGradingAttempt(student, examId);
        UUID item1 = fixtures.insertEssayItem(
                attempt1, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài làm giống nhau.</p>", 4);

        attemptGradingService.gradeFinishedAttempt(attempt1.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        worker.drainAll();

        Map<String, Object> draft1Before = jdbcTemplate.queryForMap(
                "SELECT state, result_key, output_id, draft::text AS draft_txt FROM attempt.essay_ai_draft WHERE item_id = ?",
                item1);
        assertThat(draft1Before.get("state")).isEqualTo("READY");
        int taskCountAfterAttempt1 = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT'", Integer.class);
        assertThat(taskCountAfterAttempt1).isEqualTo(1);

        // Edit rubric in question bank (version 2 with new criterion set)
        fixtures.insertEssayVersion(
                questionId,
                2,
                "<p>Đề bài gốc.</p>",
                "Chấm v2.",
                List.of(
                        EssayDraftTestSupport.rubricCriterion("c1", "Ý chính", "1"),
                        EssayDraftTestSupport.rubricCriterion("c2", "Diễn đạt", "1"),
                        EssayDraftTestSupport.rubricCriterion("c3", "Sáng tạo", "2")),
                null,
                null,
                List.of());

        // Attempt 1's draft and task count stay unchanged
        Map<String, Object> draft1AfterEdit = jdbcTemplate.queryForMap(
                "SELECT state, result_key, output_id, draft::text AS draft_txt FROM attempt.essay_ai_draft WHERE item_id = ?",
                item1);
        assertThat(draft1AfterEdit).isEqualTo(draft1Before);

        // Attempt 2 receives version 2 and gets a new result_key and new task
        fakeProvider.chatReply(
                """
                {
                  "criteria": [
                    {"id": "c1", "points": 2.5, "reason": "Đủ ý."},
                    {"id": "c2", "points": 2.5, "reason": "Rõ ràng."},
                    {"id": "c3", "points": 4, "reason": "Sáng tạo."}
                  ],
                  "points": 9,
                  "summary": "Bài làm v2 xuất sắc.",
                  "confidence": "HIGH"
                }
                """,
                "gpt-6.1-terra",
                110,
                40);

        var attempt2 = fixtures.createGradingAttempt(student, examId);
        UUID item2 = fixtures.insertEssayItem(
                attempt2, 1, questionId, 2, new BigDecimal("10.00"), "<p>Bài làm giống nhau.</p>", 4);

        attemptGradingService.gradeFinishedAttempt(attempt2.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        worker.drainAll();

        Map<String, Object> draft2 = jdbcTemplate.queryForMap(
                "SELECT state, result_key, output_id FROM attempt.essay_ai_draft WHERE item_id = ?",
                item2);
        assertThat(draft2.get("state")).isEqualTo("READY");
        assertThat(draft2.get("result_key")).isNotEqualTo(draft1Before.get("result_key"));

        Map<String, Object> draft1Final = jdbcTemplate.queryForMap(
                "SELECT state, result_key, output_id, draft::text AS draft_txt FROM attempt.essay_ai_draft WHERE item_id = ?",
                item1);
        assertThat(draft1Final).isEqualTo(draft1Before);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT'", Integer.class))
                .isEqualTo(2);
    }
}
