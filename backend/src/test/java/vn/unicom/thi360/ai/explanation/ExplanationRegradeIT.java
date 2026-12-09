package vn.unicom.thi360.ai.explanation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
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
import vn.unicom.thi360.support.intake.spi.AiSourceReader;
import vn.unicom.thi360.support.intake.spi.PublishedAiFeedback;

@TestPropertySource(properties = "thi360.operations.intake.queue-id=eb5ad7e8-80ba-4453-ad54-91dd3be84f66")
class ExplanationRegradeIT extends AbstractIntegrationTest {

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
    @Autowired private PublishedAiFeedback publishedAiFeedback;
    @Autowired private AiSourceReader aiSourceReader;
    @Autowired private SessionStore sessionStore;

    private ExplanationTestSupport fixtures;
    private FakeAiProvider fakeProvider;

    @BeforeEach
    void setUp() throws Exception {
        specRegistry.register(explanationTaskSpec);
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
        fixtures = new ExplanationTestSupport(
                jdbcTemplate, objectMapper, grantService, entitlementPort, assetRepository, objectStorage);
        fakeProvider = new FakeAiProvider();
        fakeProvider.expectKey("sk-test-regrade-1111");
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-test-regrade-1111");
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
    void fixture1_lateResponseAfterRegradeIsSavedUnpublishedAndBlockedFromLearnerAndSupport() throws Exception {
        UUID student = fixtures.createStudent("aix-regrade-1");
        UUID qId = fixtures.insertQuestion(
                "AIX-RG1",
                QuestionType.SINGLE_CHOICE,
                null,
                null,
                1,
                fixtures.singleChoiceSnapshot(
                        "<p>Tính 3 + 4</p>",
                        "<p>3 + 4 = 7</p>",
                        List.of(
                                Map.of("id", "o1", "content", "<p>7</p>", "correct", true),
                                Map.of("id", "o2", "content", "<p>8</p>", "correct", false)),
                        List.of()));

        var attempt = fixtures.createAttempt(student, true, "SCORED");
        UUID itemId = fixtures.insertAttemptItem(
                attempt, null, 1, 1, qId, 1, QuestionType.SINGLE_CHOICE, List.of("o1", "o2"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "o2"), "WRONG", Map.of("selectedOptionId", "o2"));

        CountDownLatch releaseProvider = new CountDownLatch(1);
        fakeProvider
                .holdResponsesUntil(releaseProvider)
                .chatReply(
                        "{\"outcome\":\"WRONG\",\"whyCorrect\":\"3 + 4 = 7.\",\"whyChosenWrong\":\"8 là sai.\",\"contentConflict\":{\"present\":false}}",
                        "gpt-6.1-terra",
                        50,
                        20);

        mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), itemId)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("Generating"));

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> workerFuture = pool.submit(() -> worker.processNext());
            long deadline = System.currentTimeMillis() + 10_000;
            while (fakeProvider.requestCount() == 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertThat(fakeProvider.requestCount()).isEqualTo(1);

            fixtures.regradeItem(itemId, "CORRECT", Map.of("selectedOptionId", "o2", "regraded", true));

            releaseProvider.countDown();
            workerFuture.get(15, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        UUID lateOutputId = jdbcTemplate.queryForObject("SELECT id FROM ai.output", UUID.class);
        Object publishedAt = jdbcTemplate.queryForObject(
                "SELECT published_at FROM ai.output WHERE id = ?", Object.class, lateOutputId);
        assertThat(publishedAt).isNull();

        mockMvc.perform(get("/api/v1/me/attempts/{a}/ai-explanations", attempt.attemptId())
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state.kind").value("Creatable"));

        assertThat(publishedAiFeedback.suggestedSnapshotIds(student, 10)).doesNotContain(lateOutputId);
        assertThat(publishedAiFeedback.openForSupport(student, lateOutputId)).isEmpty();
        assertThat(aiSourceReader.read(lateOutputId)).isEmpty();
        mockMvc.perform(post("/api/v1/me/ai-outputs/{id}/view", lateOutputId)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isNotFound());
        sessionStore.createSession("test-sid", student, Realm.APP);
        String suggestionsJson = mockMvc.perform(get("/api/v1/me/support/sources")
                        .param("kind", "AI")
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(suggestionsJson).doesNotContain(lateOutputId.toString());

        fakeProvider
                .holdResponsesUntil(null)
                .chatReply(
                        "{\"outcome\":\"CORRECT\",\"basis\":\"Kết quả sau hiệu chỉnh là đúng.\",\"contentConflict\":{\"present\":false}}",
                        "gpt-6.1-terra",
                        50,
                        20);
        mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), itemId)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("Generating"));
        worker.drainAll();

        mockMvc.perform(get("/api/v1/me/attempts/{a}/ai-explanations", attempt.attemptId())
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state.kind").value("Ready"))
                .andExpect(jsonPath("$.items[0].state.output.content.outcome").value("CORRECT"));
    }

    @Test
    void fixture2_publishedOutputAttachedToSupportTicketRemainsOpenableAtDeskAfterRegradeWhileHiddenFromLearner()
            throws Exception {
        UUID student = fixtures.createStudent("aix-regrade-2");
        UUID qId = fixtures.insertQuestion(
                "AIX-RG2",
                QuestionType.SINGLE_CHOICE,
                null,
                null,
                1,
                fixtures.singleChoiceSnapshot(
                        "<p>Tính 6 + 1</p>",
                        "<p>6 + 1 = 7</p>",
                        List.of(
                                Map.of("id", "o1", "content", "<p>7</p>", "correct", true),
                                Map.of("id", "o2", "content", "<p>9</p>", "correct", false)),
                        List.of()));

        var attempt = fixtures.createAttempt(student, true, "SCORED");
        UUID itemId = fixtures.insertAttemptItem(
                attempt, null, 1, 1, qId, 1, QuestionType.SINGLE_CHOICE, List.of("o1", "o2"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "o2"), "WRONG", Map.of("selectedOptionId", "o2"));

        fakeProvider.chatReply(
                "{\"outcome\":\"WRONG\",\"whyCorrect\":\"6 + 1 = 7.\",\"whyChosenWrong\":\"9 lớn hơn 7.\",\"contentConflict\":{\"present\":false}}",
                "gpt-6.1-terra",
                50,
                20);

        mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), itemId)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk());
        worker.drainAll();

        String readyJson = mockMvc.perform(get("/api/v1/me/attempts/{a}/ai-explanations", attempt.attemptId())
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state.kind").value("Ready"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID publishedWrongOutputId = UUID.fromString(
                objectMapper.readTree(readyJson).at("/items/0/state/output/id").asText());

        mockMvc.perform(post("/api/v1/me/ai-outputs/{id}/view", publishedWrongOutputId)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isNoContent());
        assertThat(publishedAiFeedback.suggestedSnapshotIds(student, 10)).contains(publishedWrongOutputId);
        assertThat(publishedAiFeedback.openForSupport(student, publishedWrongOutputId)).isPresent();

        UUID queueId = UUID.fromString("eb5ad7e8-80ba-4453-ad54-91dd3be84f66");
        UUID ticketId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO support.ticket (
                    id, owner_id, request_key, fingerprint, queue_id, category, channel, source_id, received_at
                ) VALUES (?, ?, ?, decode(md5(?), 'hex'), ?, 'AI', 'WEB', ?, now())
                """,
                ticketId,
                student,
                "rg2-" + ticketId,
                ticketId.toString(),
                queueId,
                publishedWrongOutputId);

        try {
            fixtures.regradeItem(itemId, "CORRECT", Map.of("selectedOptionId", "o2", "regraded", true));

            mockMvc.perform(get("/api/v1/me/attempts/{a}/ai-explanations", attempt.attemptId())
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].state.kind").value("Creatable"));

            mockMvc.perform(get("/api/v1/admin/support/tickets/{id}/ai-source", ticketId)
                            .with(asUser(student, "no-support-view")))
                    .andExpect(status().isForbidden());

            fixtures.enablePlatformAdminDeskSession(sessionStore);
            String sourceJson = mockMvc.perform(get("/api/v1/admin/support/tickets/{id}/ai-source", ticketId)
                            .with(asPlatformAdmin()))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            JsonNode source = objectMapper.readTree(sourceJson);
            assertThat(source.path("outputId").asText()).isEqualTo(publishedWrongOutputId.toString());
            assertThat(source.at("/content/whyCorrect").asText()).isEqualTo("6 + 1 = 7.");
            assertThat(source.at("/question/questionId").asText()).isEqualTo(qId.toString());
            assertThat(source.at("/question/outcome").asText()).isEqualTo("WRONG");
        } finally {
            jdbcTemplate.update("DELETE FROM support.ticket WHERE id = ?", ticketId);
        }
    }
}
