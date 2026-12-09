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
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class ExplanationLocaleIT extends AbstractIntegrationTest {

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
        fakeProvider.expectKey("sk-test-locale-1111");
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-test-locale-1111");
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
    void ac8_viReadyWhenAiPaused_enPausedThenCreatesEnglishWhenReEnabled_andViReusesCachedWithoutExtraCall()
            throws Exception {
        UUID student = fixtures.createStudent("aix-locale");
        UUID qId = fixtures.insertQuestion(
                "AIX-LOC",
                QuestionType.SINGLE_CHOICE,
                null,
                null,
                1,
                fixtures.singleChoiceSnapshot(
                        "<p>Solve x + 2 = 5</p>",
                        "<p>x = 3</p>",
                        List.of(
                                Map.of("id", "o1", "content", "<p>3</p>", "correct", true),
                                Map.of("id", "o2", "content", "<p>4</p>", "correct", false)),
                        List.of()));

        var attempt = fixtures.createAttempt(student, true, "SCORED");
        UUID itemId = fixtures.insertAttemptItem(
                attempt, null, 1, 1, qId, 1, QuestionType.SINGLE_CHOICE, List.of("o1", "o2"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "o1"), "CORRECT", Map.of("selectedOptionId", "o1"));

        fakeProvider.chatReply(
                "{\"outcome\":\"CORRECT\",\"basis\":\"Giải phương trình ta được x = 3.\",\"contentConflict\":{\"present\":false}}",
                "gpt-6.1-terra",
                40,
                15);

        mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), itemId)
                        .header("Accept-Language", "vi")
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("Generating"));
        worker.drainAll();
        assertThat(fakeProvider.requestCount()).isEqualTo(1);
        assertThat(fakeProvider.lastRequest().bodyAsText()).contains("tiếng Việt");

        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                false,
                2L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-test-locale-1111");

        mockMvc.perform(get("/api/v1/me/attempts/{a}/ai-explanations", attempt.attemptId())
                        .header("Accept-Language", "vi")
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locale").value("vi"))
                .andExpect(jsonPath("$.items[0].state.kind").value("Ready"))
                .andExpect(jsonPath("$.items[0].state.output.content.basis").value("Giải phương trình ta được x = 3."));

        mockMvc.perform(get("/api/v1/me/attempts/{a}/ai-explanations", attempt.attemptId())
                        .header("Accept-Language", "en")
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locale").value("en"))
                .andExpect(jsonPath("$.items[0].state.kind").value("Paused"));

        mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), itemId)
                        .header("Accept-Language", "en")
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("Paused"));
        assertThat(fakeProvider.requestCount()).isEqualTo(1);

        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                3L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-test-locale-1111");
        fakeProvider.chatReply(
                "{\"outcome\":\"CORRECT\",\"basis\":\"Subtracting 2 from both sides gives x = 3.\",\"contentConflict\":{\"present\":false}}",
                "gpt-6.1-terra",
                45,
                18);

        mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), itemId)
                        .header("Accept-Language", "en")
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("Generating"));
        worker.drainAll();
        assertThat(fakeProvider.requestCount()).isEqualTo(2);
        assertThat(fakeProvider.lastRequest().bodyAsText()).contains("strictly in English");

        mockMvc.perform(get("/api/v1/me/attempts/{a}/ai-explanations", attempt.attemptId())
                        .header("Accept-Language", "en")
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state.kind").value("Ready"))
                .andExpect(jsonPath("$.items[0].state.output.content.basis")
                        .value("Subtracting 2 from both sides gives x = 3."));

        mockMvc.perform(get("/api/v1/me/attempts/{a}/ai-explanations", attempt.attemptId())
                        .header("Accept-Language", "vi")
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state.kind").value("Ready"))
                .andExpect(jsonPath("$.items[0].state.output.content.basis").value("Giải phương trình ta được x = 3."));
        assertThat(fakeProvider.requestCount()).isEqualTo(2);
    }
}
