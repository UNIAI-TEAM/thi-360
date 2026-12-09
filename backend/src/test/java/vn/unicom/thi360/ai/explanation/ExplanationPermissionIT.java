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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.explanation.ExplanationTaskSpec;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.application.task.TaskSpecRegistry;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class ExplanationPermissionIT extends AbstractIntegrationTest {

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

    private ExplanationTestSupport fixtures;
    private FakeAiProvider fakeProvider;

    @BeforeEach
    void setUp() throws Exception {
        specRegistry.register(explanationTaskSpec);
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
        fixtures = new ExplanationTestSupport(
                jdbcTemplate, objectMapper, grantService, entitlementPort, assetRepository, objectStorage);
        fakeProvider = new FakeAiProvider();
        fakeProvider
                .expectKey("sk-test-perm-1111")
                .chatReply(
                        """
                        {"outcome":"WRONG","whyCorrect":"2 + 2 = 4 nên B đúng.","whyChosenWrong":"A là 3, nhỏ hơn tổng đúng.","contentConflict":{"present":false}}
                        """,
                        "gpt-6.1-terra",
                        40,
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
                "sk-test-perm-1111");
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
    void noBenefitReturnsNoBenefitOnGetAnd403WithoutTaskOnPost_whileAlreadyPublishedOutputRemainsReady()
            throws Exception {
        UUID student = fixtures.createStudent("aix-perm");
        UUID q1 = fixtures.insertQuestion(
                "AIX-PERM",
                QuestionType.SINGLE_CHOICE,
                null,
                null,
                1,
                fixtures.singleChoiceSnapshot(
                        "<p>Tính 2 + 2</p>",
                        "<p>2 + 2 = 4</p>",
                        List.of(
                                Map.of("id", "o1", "content", "<p>3</p>", "correct", false),
                                Map.of("id", "o2", "content", "<p>4</p>", "correct", true)),
                        List.of()));

        var attemptWithoutBenefit = fixtures.createAttempt(student, false, "SCORED");
        UUID itemNoBenefit = fixtures.insertAttemptItem(
                attemptWithoutBenefit,
                null,
                1,
                1,
                q1,
                1,
                QuestionType.SINGLE_CHOICE,
                List.of("o1", "o2"),
                true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "o1"),
                "WRONG",
                Map.of("selectedOptionId", "o1"));

        mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attemptWithoutBenefit.attemptId())
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].itemId").value(itemNoBenefit.toString()))
                .andExpect(jsonPath("$.items[0].state.kind").value("NoBenefit"));

        mockMvc.perform(post(
                                "/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}",
                                attemptWithoutBenefit.attemptId(),
                                itemNoBenefit)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AI_BENEFIT_NOT_INCLUDED"));

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai.task", Integer.class)).isZero();
        assertThat(fakeProvider.requestCount()).isZero();

        var attemptWithBenefit = fixtures.createAttempt(student, true, "SCORED");
        UUID itemPublished = fixtures.insertAttemptItem(
                attemptWithBenefit,
                null,
                1,
                1,
                q1,
                1,
                QuestionType.SINGLE_CHOICE,
                List.of("o1", "o2"),
                true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "o1"),
                "WRONG",
                Map.of("selectedOptionId", "o1"));

        mockMvc.perform(post(
                                "/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}",
                                attemptWithBenefit.attemptId(),
                                itemPublished)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("Generating"));
        worker.drainAll();
        assertThat(fakeProvider.requestCount()).isEqualTo(1);

        jdbcTemplate.update(
                "UPDATE commerce.entitlement_grant SET benefits = '{\"aiExplanation\":false}'::jsonb WHERE id = ?",
                attemptWithBenefit.grantId());

        mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attemptWithBenefit.attemptId())
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state.kind").value("Ready"))
                .andExpect(jsonPath("$.items[0].state.output.content.whyCorrect").value("2 + 2 = 4 nên B đúng."));

        mockMvc.perform(post(
                                "/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}",
                                attemptWithBenefit.attemptId(),
                                itemPublished)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("Ready"));

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai.task", Integer.class)).isEqualTo(1);
        assertThat(fakeProvider.requestCount()).isEqualTo(1);
    }

    @Test
    void foreignAttemptAndOutOfScopeItemReturn404WithoutCreatingTasks_andNonLearnerRejected() throws Exception {
        UUID owner = fixtures.createStudent("aix-owner");
        UUID stranger = fixtures.createStudent("aix-stranger");
        UUID q1 = fixtures.insertQuestion(
                "AIX-SCOPE",
                QuestionType.SINGLE_CHOICE,
                null,
                null,
                1,
                fixtures.singleChoiceSnapshot(
                        "<p>Câu trong phạm vi</p>",
                        "<p>Lời giải</p>",
                        List.of(
                                Map.of("id", "o1", "content", "<p>A</p>", "correct", true),
                                Map.of("id", "o2", "content", "<p>B</p>", "correct", false)),
                        List.of()));

        var attempt = fixtures.createAttempt(owner, true, "SCORED");
        UUID inScopeItem = fixtures.insertAttemptItem(
                attempt,
                null,
                1,
                1,
                q1,
                1,
                QuestionType.SINGLE_CHOICE,
                List.of("o1", "o2"),
                true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "o1"),
                "CORRECT",
                Map.of("selectedOptionId", "o1"));
        UUID outOfScopeItem = fixtures.insertAttemptItem(
                attempt,
                null,
                2,
                null,
                q1,
                1,
                QuestionType.SINGLE_CHOICE,
                List.of("o1", "o2"),
                false,
                null,
                "BLANK",
                Map.of());

        mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attempt.attemptId()))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attempt.attemptId())
                        .with(asPlatformAdmin()))
                .andExpect(status().isForbidden());

        UUID manager = AttemptTestFixtures.createManageAccount(jdbcTemplate, "aix-mgr");
        try {
            mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attempt.attemptId())
                            .with(AttemptTestFixtures.asManageUser(manager, "aix-mgr")))
                    .andExpect(status().isForbidden());
        } finally {
            AttemptTestFixtures.cleanupUser(jdbcTemplate, manager);
        }

        mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attempt.attemptId())
                        .with(fixtures.asStudent(stranger)))
                .andExpect(status().isNotFound());

        mockMvc.perform(post(
                                "/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}",
                                attempt.attemptId(),
                                inScopeItem)
                        .with(fixtures.asStudent(stranger)))
                .andExpect(status().isNotFound());

        mockMvc.perform(post(
                                "/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}",
                                attempt.attemptId(),
                                outOfScopeItem)
                        .with(fixtures.asStudent(owner)))
                .andExpect(status().isNotFound());

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai.task", Integer.class)).isZero();
    }

    @Test
    void unfinishedAttemptReturns409ReviewNotAvailableOnGetAndPostWithoutTaskOrProviderCall() throws Exception {
        UUID student = fixtures.createStudent("aix-unfinished");
        UUID q1 = insertSingleChoiceQuestion("AIX-UNFIN");

        var attempt = fixtures.createAttempt(student, true, "IN_PROGRESS");
        UUID item = fixtures.insertAttemptItem(
                attempt,
                null,
                1,
                1,
                q1,
                1,
                QuestionType.SINGLE_CHOICE,
                List.of("o1", "o2"),
                true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "o1"),
                null,
                null);

        mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attempt.attemptId())
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVIEW_NOT_AVAILABLE"));

        mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}", attempt.attemptId(), item)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVIEW_NOT_AVAILABLE"));

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai.task", Integer.class)).isZero();
        assertThat(worker.drainAll()).isZero();
        assertThat(fakeProvider.requestCount()).isZero();
    }

    @Test
    void faultFlagAttemptReturnsHiddenOnGetAndPostWithoutTaskOrProviderCall() throws Exception {
        UUID student = fixtures.createStudent("aix-fault");
        UUID q1 = insertSingleChoiceQuestion("AIX-FAULT");

        var attempt = fixtures.createAttempt(student, true, "SCORED", "AUDIO_ASSET_INVALID");
        UUID item1 = fixtures.insertAttemptItem(
                attempt,
                null,
                1,
                1,
                q1,
                1,
                QuestionType.SINGLE_CHOICE,
                List.of("o1", "o2"),
                true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "o1"),
                "WRONG",
                Map.of("selectedOptionId", "o1"));
        UUID item2 = fixtures.insertAttemptItem(
                attempt,
                null,
                2,
                2,
                q1,
                1,
                QuestionType.SINGLE_CHOICE,
                List.of("o1", "o2"),
                true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "o2"),
                "CORRECT",
                Map.of("selectedOptionId", "o2"));

        mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attempt.attemptId())
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].itemId").value(item1.toString()))
                .andExpect(jsonPath("$.items[0].state.kind").value("Hidden"))
                .andExpect(jsonPath("$.items[1].itemId").value(item2.toString()))
                .andExpect(jsonPath("$.items[1].state.kind").value("Hidden"));

        mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}", attempt.attemptId(), item1)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("Hidden"));

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai.task", Integer.class)).isZero();
        assertThat(worker.drainAll()).isZero();
        assertThat(fakeProvider.requestCount()).isZero();
    }

    private UUID insertSingleChoiceQuestion(String codePrefix) {
        return fixtures.insertQuestion(
                codePrefix,
                QuestionType.SINGLE_CHOICE,
                null,
                null,
                1,
                fixtures.singleChoiceSnapshot(
                        "<p>Tính 2 + 2</p>",
                        "<p>2 + 2 = 4</p>",
                        List.of(
                                Map.of("id", "o1", "content", "<p>3</p>", "correct", false),
                                Map.of("id", "o2", "content", "<p>4</p>", "correct", true)),
                        List.of()));
    }
}
