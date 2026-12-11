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
import vn.unicom.thi360.ai.application.UsageQueryService;
import vn.unicom.thi360.ai.application.UsageQueryService.UsageRow;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.ai.domain.UsagePeriod;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class EssayDraftNoCapIT extends AbstractIntegrationTest {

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
    @Autowired private UsageQueryService usageQueryService;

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
                .expectKey("sk-essay-nocap-1111")
                .chatReply(
                        """
                        {"criteria":[],"points":8,"summary":"Bài làm đạt.","confidence":"HIGH"}
                        """,
                        "gpt-6.1-terra",
                        50,
                        20);
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-nocap-1111");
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
    void fiftyConsecutiveSubmissionsAllCreateTasksWithNoDailyCapAndRecordEssayDraftUsage() {
        UUID student = fixtures.createStudent("essay-nocap");
        UUID examId = fixtures.insertExam(true);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-CAP",
                "<p>Viết đoạn ngắn.</p>",
                "Chấm không tiêu chí.",
                List.of(),
                null,
                null,
                List.of());

        for (int i = 0; i < 50; i++) {
            var attempt = fixtures.createGradingAttempt(student, examId);
            fixtures.insertEssayItem(
                    attempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài số " + i + "</p>", 3);
            attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
        }

        while (outboxRelay.relayBatch() > 0) {
        }
        worker.drainAll();

        Integer completedTasks = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT' AND state = 'COMPLETED'",
                Integer.class);
        assertThat(completedTasks).isEqualTo(50);
        assertThat(fakeProvider.requestCount()).isEqualTo(50);

        List<UsageRow> usageRows = usageQueryService.query(UsagePeriod.TODAY);
        assertThat(usageRows).anySatisfy(row -> {
            assertThat(row.usageFeature()).isEqualTo(UsageFeature.ESSAY_DRAFT);
            assertThat(row.calls()).isEqualTo(50L);
            assertThat(row.inputTokens()).isEqualTo(2500L);
            assertThat(row.outputTokens()).isEqualTo(1000L);
        });
    }
}
