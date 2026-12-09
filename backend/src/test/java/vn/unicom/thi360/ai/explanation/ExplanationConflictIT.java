package vn.unicom.thi360.ai.explanation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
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
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.storage.ObjectStorage;

@TestPropertySource(properties = "thi360.operations.intake.queue-id=eb5ad7e8-80ba-4453-ad54-91dd3be84f66")
class ExplanationConflictIT extends AbstractIntegrationTest {

    private static final String CONFLICT_REPLY =
            """
            {
              "outcome": "WRONG",
              "whyCorrect": "Đáp án công bố chọn B.",
              "whyChosenWrong": "Lựa chọn A khác đáp án công bố.",
              "contentConflict": {
                "present": true,
                "description": "Đề bài ghi 4 số hạng nhưng lời giải và đáp án tính theo 5 số hạng."
              }
            }
            """;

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
    @Autowired private SessionStore sessionStore;

    private ExplanationTestSupport fixtures;
    private FakeAiProvider fakeProvider;
    private UUID createdQuestionId;

    @BeforeEach
    void setUp() throws Exception {
        specRegistry.register(explanationTaskSpec);
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
        fixtures = new ExplanationTestSupport(
                jdbcTemplate, objectMapper, grantService, entitlementPort, assetRepository, objectStorage);
        fakeProvider = new FakeAiProvider();
        fakeProvider.expectKey("sk-test-conflict-1111").chatReply(CONFLICT_REPLY, "gpt-6.1-terra", 55, 25);
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-test-conflict-1111");
    }

    @AfterEach
    void tearDown() {
        if (fakeProvider != null) {
            fakeProvider.close();
        }
        if (createdQuestionId != null) {
            List<UUID> ticketIds = jdbcTemplate.queryForList(
                    "SELECT ticket_id FROM support.question_conflict WHERE question_id = ?",
                    UUID.class,
                    createdQuestionId);
            for (UUID ticketId : ticketIds) {
                jdbcTemplate.update("DELETE FROM support.question_conflict_report WHERE ticket_id = ?", ticketId);
                jdbcTemplate.update("DELETE FROM support.question_conflict WHERE ticket_id = ?", ticketId);
                jdbcTemplate.update("DELETE FROM support.ticket WHERE id = ?", ticketId);
            }
            createdQuestionId = null;
        }
        fixtures.cleanup();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
    }

    @Test
    void ac15_publishedConflictOpensOneRealInternalTicketWithReportCount2_andLateConflictCreatesNoTicket()
            throws Exception {
        UUID studentA = fixtures.createStudent("aix-cf-a");
        UUID studentB = fixtures.createStudent("aix-cf-b");
        UUID studentLate = fixtures.createStudent("aix-cf-late");

        UUID qId = fixtures.insertQuestion(
                "AIX-CF",
                QuestionType.SINGLE_CHOICE,
                null,
                null,
                3,
                fixtures.singleChoiceSnapshot(
                        "<p>Cho 4 số hạng đầu</p>",
                        "<p>Tính theo 5 số hạng</p>",
                        List.of(
                                Map.of("id", "o1", "content", "<p>10</p>", "correct", false),
                                Map.of("id", "o2", "content", "<p>15</p>", "correct", true)),
                        List.of()));
        this.createdQuestionId = qId;

        var attA = fixtures.createAttempt(studentA, true, "SCORED");
        UUID itemA = fixtures.insertAttemptItem(
                attA, null, 1, 1, qId, 3, QuestionType.SINGLE_CHOICE, List.of("o1", "o2"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "o1"), "WRONG", Map.of("selectedOptionId", "o1"));

        var attB = fixtures.createAttempt(studentB, true, "SCORED");
        UUID itemB = fixtures.insertAttemptItem(
                attB, null, 1, 1, qId, 3, QuestionType.SINGLE_CHOICE, List.of("o1", "o2"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "o1"), "WRONG", Map.of("selectedOptionId", "o1"));

        mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attA.attemptId(), itemA)
                        .with(fixtures.asStudent(studentA)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attB.attemptId(), itemB)
                        .with(fixtures.asStudent(studentB)))
                .andExpect(status().isOk());

        worker.drainAll();

        List<Map<String, Object>> conflicts = jdbcTemplate.queryForList(
                """
                SELECT qc.ticket_id, qc.question_id, qc.question_version_no, qc.description, qc.report_count, qc.open,
                       t.owner_id, t.category, t.channel, t.source_id
                FROM support.question_conflict qc
                JOIN support.ticket t ON t.id = qc.ticket_id
                WHERE qc.question_id = ?
                """,
                qId);
        assertThat(conflicts).hasSize(1);
        Map<String, Object> row = conflicts.getFirst();
        assertThat(row.get("owner_id")).isNull();
        assertThat(row.get("category")).isEqualTo("QUESTION");
        assertThat(row.get("channel")).isEqualTo("SYSTEM");
        assertThat(row.get("question_version_no")).isEqualTo(3);
        assertThat(row.get("report_count")).isEqualTo(2);
        assertThat(row.get("open")).isEqualTo(true);

        mockMvc.perform(get("/api/v1/me/attempts/{a}/ai-explanations", attA.attemptId())
                        .with(fixtures.asStudent(studentA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state.kind").value("Ready"))
                .andExpect(jsonPath("$.items[0].state.output.underReview").value(true));

        sessionStore.createSession("test-sid", studentA, Realm.APP);
        mockMvc.perform(get("/api/v1/me/support/tickets").with(fixtures.asStudent(studentA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());

        UUID ticketId = (UUID) row.get("ticket_id");
        fixtures.enablePlatformAdminDeskSession(sessionStore);
        mockMvc.perform(get("/api/v1/admin/support/tickets/{id}/ai-source", ticketId)
                        .with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.question.questionId").value(qId.toString()))
                .andExpect(jsonPath("$.question.versionNo").value(3));

        var attLate = fixtures.createAttempt(studentLate, true, "SCORED");
        UUID itemLate = fixtures.insertAttemptItem(
                attLate, null, 1, 1, qId, 3, QuestionType.SINGLE_CHOICE, List.of("o1", "o2"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "o1"), "WRONG", Map.of("selectedOptionId", "o1"));

        CountDownLatch release = new CountDownLatch(1);
        fakeProvider.clearRequests();
        fakeProvider.holdResponsesUntil(release);

        mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attLate.attemptId(), itemLate)
                        .with(fixtures.asStudent(studentLate)))
                .andExpect(status().isOk());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> fut = pool.submit(() -> worker.processNext());
            long deadline = System.currentTimeMillis() + 10_000;
            while (fakeProvider.requestCount() == 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertThat(fakeProvider.requestCount()).isEqualTo(1);
            fixtures.regradeItem(itemLate, "CORRECT", Map.of("selectedOptionId", "o1", "regraded", true));
            release.countDown();
            fut.get(15, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        Integer reportCountAfterLate = jdbcTemplate.queryForObject(
                "SELECT report_count FROM support.question_conflict WHERE question_id = ?",
                Integer.class,
                qId);
        assertThat(reportCountAfterLate).isEqualTo(2);
    }
}
