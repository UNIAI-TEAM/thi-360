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

class EssayDraftTriggerIT extends AbstractIntegrationTest {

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
                .expectKey("sk-essay-trigger-1111")
                .chatReply(
                        """
                        {
                          "criteria": [
                            {"id": "c1", "points": 4, "reason": "Lập luận rõ ràng."},
                            {"id": "c2", "points": 3, "reason": "Diễn đạt mạch lạc."}
                          ],
                          "points": 7,
                          "summary": "Bài làm đạt yêu cầu cơ bản.",
                          "confidence": "HIGH"
                        }
                        """,
                        "gpt-6.1-terra",
                        120,
                        45);
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-trigger-1111");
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
    void enabledExamCreatesTwoEssayDraftTasksForNonBlankItemsOnly() {
        UUID student = fixtures.createStudent("essay-trig-on");
        UUID examId = fixtures.insertExam(true);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-TRIG",
                "<p>Phân tích đoạn thơ.</p>",
                "Chấm theo hai tiêu chí.",
                List.of(
                        EssayDraftTestSupport.rubricCriterion("c1", "Nội dung", "1"),
                        EssayDraftTestSupport.rubricCriterion("c2", "Diễn đạt", "1")),
                "Bài mẫu",
                300,
                List.of());

        var attempt = fixtures.createGradingAttempt(student, examId);
        UUID item1 = fixtures.insertEssayItem(attempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài làm câu một.</p>", 4);
        UUID item2 = fixtures.insertEssayItem(attempt, 2, questionId, 1, new BigDecimal("10.00"), "<p>Bài làm câu hai.</p>", 4);
        UUID blank = fixtures.insertEssayItem(attempt, 3, questionId, 1, new BigDecimal("10.00"), "<p>&nbsp;</p>", 0);

        attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        worker.drainAll();

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT'", Integer.class);
        int found = count == null ? 0 : count;
        assertThat(found)
                .withFailMessage("expected 2 ESSAY_DRAFT tasks but found %d", found)
                .isEqualTo(2);

        List<String> taskedItemIds = jdbcTemplate.queryForList(
                "SELECT subject->>'itemId' FROM ai.task WHERE feature = 'ESSAY_DRAFT'", String.class);
        assertThat(taskedItemIds).containsExactlyInAnyOrder(item1.toString(), item2.toString());
        assertThat(taskedItemIds).doesNotContain(blank.toString());
        assertThat(fakeProvider.requestCount()).isEqualTo(2);

        for (UUID itemId : List.of(item1, item2)) {
            Map<String, Object> row = jdbcTemplate.queryForMap(
                    "SELECT auto_decision, state FROM attempt.essay_ai_draft WHERE item_id = ?", itemId);
            assertThat(row.get("auto_decision")).isEqualTo("REQUESTED");
            assertThat(row.get("state")).isEqualTo("READY");
        }
        Integer blankDraftCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attempt.essay_ai_draft WHERE item_id = ?", Integer.class, blank);
        assertThat(blankDraftCount).isZero();
    }

    @Test
    void examOffRecordsSkippedExamOffAndCreatesZeroTasks() {
        UUID student = fixtures.createStudent("essay-trig-off");
        UUID examId = fixtures.insertExam(false);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-OFF",
                "<p>Viết đoạn văn.</p>",
                "Chấm theo tiêu chí.",
                List.of(EssayDraftTestSupport.rubricCriterion("c1", "Nội dung", "1")),
                null,
                null,
                List.of());

        var attempt = fixtures.createGradingAttempt(student, examId);
        UUID item1 = fixtures.insertEssayItem(attempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài làm học viên.</p>", 4);

        attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        worker.drainAll();

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT'", Integer.class);
        assertThat(count).isZero();
        assertThat(fakeProvider.requestCount()).isZero();

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT auto_decision, state FROM attempt.essay_ai_draft WHERE item_id = ?", item1);
        assertThat(row.get("auto_decision")).isEqualTo("SKIPPED_EXAM_OFF");
        assertThat(row.get("state")).isEqualTo("NONE");
    }

    @Test
    void globalAiPausedRecordsSkippedAiPausedAndCreatesZeroTasks() {
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                false,
                2L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-trigger-1111");

        UUID student = fixtures.createStudent("essay-trig-paused");
        UUID examId = fixtures.insertExam(true);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-PAUSED",
                "<p>Viết đoạn văn.</p>",
                "Chấm theo tiêu chí.",
                List.of(EssayDraftTestSupport.rubricCriterion("c1", "Nội dung", "1")),
                null,
                null,
                List.of());

        var attempt = fixtures.createGradingAttempt(student, examId);
        UUID item1 = fixtures.insertEssayItem(attempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài làm học viên.</p>", 4);

        attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        worker.drainAll();

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT'", Integer.class);
        assertThat(count).isZero();
        assertThat(fakeProvider.requestCount()).isZero();

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT auto_decision, state FROM attempt.essay_ai_draft WHERE item_id = ?", item1);
        assertThat(row.get("auto_decision")).isEqualTo("SKIPPED_AI_PAUSED");
        assertThat(row.get("state")).isEqualTo("NONE");
    }
}
