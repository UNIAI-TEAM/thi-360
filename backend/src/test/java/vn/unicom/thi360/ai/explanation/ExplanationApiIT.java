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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.UsageQueryService;
import vn.unicom.thi360.ai.application.UsageQueryService.UsageRow;
import vn.unicom.thi360.ai.application.explanation.ExplanationTaskSpec;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.application.task.TaskSpecRegistry;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.ai.domain.UsagePeriod;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.questionbank.domain.QuestionAssetKind;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class ExplanationApiIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private EntitlementGrantService grantService;
    @Autowired private EntitlementPort entitlementPort;
    @Autowired private QuestionAssetRepository assetRepository;
    @Autowired private ObjectStorage objectStorage;
    @Autowired private AiSecretCipher secretCipher;
    @Autowired private AiTaskWorker worker;
    @Autowired private UsageQueryService usageQueryService;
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
                .expectKey("sk-test-api-1111")
                .chatReply(
                        """
                        {"outcome":"CORRECT","basis":"Áp dụng công thức cộng ta có 5 + 3 = 8.","contentConflict":{"present":false}}
                        """,
                        "gpt-6.1-terra",
                        70,
                        30)
                .responsesReply(
                        """
                        {"outcome":"CORRECT","basis":"Responses API: 5 + 3 = 8.","contentConflict":{"present":false}}
                        """,
                        "gpt-6.1-terra",
                        95,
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
                "sk-test-api-1111");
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
    void ac1AndAc6_scoredAttemptItemsCreatable_postItem3CreatesOnlyItem3_andReReadIsReadyWithZeroExtraCalls()
            throws Exception {
        UUID student = fixtures.createStudent("aix-api-1");
        UUID qId = fixtures.insertQuestion(
                "AIX-API",
                QuestionType.SINGLE_CHOICE,
                null,
                null,
                1,
                fixtures.singleChoiceSnapshot(
                        "<p>Tính 5 + 3</p>",
                        "<p>5 + 3 = 8</p>",
                        List.of(
                                Map.of("id", "a", "content", "<p>7</p>", "correct", false),
                                Map.of("id", "b", "content", "<p>8</p>", "correct", true)),
                        List.of()));

        var attempt = fixtures.createAttempt(student, true, "SCORED");
        UUID item1 = fixtures.insertAttemptItem(
                attempt, null, 1, 1, qId, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "CORRECT", Map.of("selectedOptionId", "b"));
        UUID item2 = fixtures.insertAttemptItem(
                attempt, null, 2, 2, qId, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "CORRECT", Map.of("selectedOptionId", "b"));
        UUID item3 = fixtures.insertAttemptItem(
                attempt, null, 3, 3, qId, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "CORRECT", Map.of("selectedOptionId", "b"));

        mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attempt.attemptId())
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].state.kind").value("Creatable"))
                .andExpect(jsonPath("$.items[1].state.kind").value("Creatable"))
                .andExpect(jsonPath("$.items[2].state.kind").value("Creatable"));

        mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}", attempt.attemptId(), item3)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("Generating"));

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai.task", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT subject->>'itemId' FROM ai.task", String.class))
                .isEqualTo(item3.toString());

        worker.drainAll();
        assertThat(fakeProvider.requestCount()).isEqualTo(1);

        String listJson = mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attempt.attemptId())
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode root = objectMapper.readTree(listJson);
        assertThat(stateKind(root, item1)).isEqualTo("Creatable");
        assertThat(stateKind(root, item2)).isEqualTo("Creatable");
        assertThat(stateKind(root, item3)).isEqualTo("Ready");

        mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attempt.attemptId())
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[2].state.kind").value("Ready"));
        mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}", attempt.attemptId(), item3)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("Ready"));
        assertThat(fakeProvider.requestCount()).isEqualTo(1);
    }

    @Test
    void ac5_pendingReviewHidesEssayAndParentAndMarksSituation4ChildMediaUnsupported() throws Exception {
        UUID student = fixtures.createStudent("aix-api-pending");
        UUID uncachedImg = fixtures.saveAsset(
                student, QuestionAssetKind.IMAGE, "fig.png", "image/png", new byte[] {1, 2, 3, 4}, true);

        UUID parentQ = fixtures.insertQuestion(
                "AIX-PSET",
                QuestionType.QUESTION_SET,
                null,
                null,
                1,
                fixtures.questionSetSnapshot("<p>Nhóm câu</p>", "<p>Ngữ liệu chung</p>", List.of()));
        UUID childTextQ = fixtures.insertQuestion(
                "AIX-PC1",
                QuestionType.SINGLE_CHOICE,
                parentQ,
                1,
                1,
                fixtures.singleChoiceSnapshot(
                        "<p>Câu con chữ</p>",
                        "<p>Lời giải</p>",
                        List.of(Map.of("id", "o1", "content", "<p>Đúng</p>", "correct", true)),
                        List.of()));
        UUID childImgQ = fixtures.insertQuestion(
                "AIX-PC2",
                QuestionType.SINGLE_CHOICE,
                parentQ,
                2,
                1,
                fixtures.singleChoiceSnapshot(
                        "<p>Câu con có ảnh <img data-asset-id=\"" + uncachedImg + "\"/></p>",
                        "<p>Lời giải ảnh</p>",
                        List.of(Map.of("id", "o1", "content", "<p>Đúng</p>", "correct", true)),
                        List.of()));
        UUID blankEssayQ = fixtures.insertQuestion(
                "AIX-PESS",
                QuestionType.ESSAY,
                null,
                null,
                1,
                fixtures.essaySnapshot("<p>Tự luận bỏ trống</p>", "<p>Lời giải tự luận</p>"));

        var attempt = fixtures.createAttempt(student, true, "PENDING_REVIEW");
        UUID parentItem = fixtures.insertAttemptItem(
                attempt, null, 1, null, parentQ, 1, QuestionType.QUESTION_SET, null, true, null, "PENDING_REVIEW", Map.of());
        UUID childTextItem = fixtures.insertAttemptItem(
                attempt, parentItem, 2, 1, childTextQ, 1, QuestionType.SINGLE_CHOICE, List.of("o1"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "o1"), "CORRECT", Map.of("selectedOptionId", "o1"));
        UUID childImgItem = fixtures.insertAttemptItem(
                attempt, parentItem, 3, 2, childImgQ, 1, QuestionType.SINGLE_CHOICE, List.of("o1"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "o1"), "CORRECT", Map.of("selectedOptionId", "o1"));
        UUID blankEssayItem = fixtures.insertAttemptItem(
                attempt, null, 4, 3, blankEssayQ, 1, QuestionType.ESSAY, null, true, null, "BLANK", Map.of());
        UUID pendingEssayItem = fixtures.insertAttemptItem(
                attempt, null, 5, 4, blankEssayQ, 1, QuestionType.ESSAY, null, true,
                Map.of("type", "ESSAY", "html", "<p>Đang chờ chấm</p>", "wordCount", 3), "PENDING_REVIEW", Map.of());

        String listJson = mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attempt.attemptId())
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode root = objectMapper.readTree(listJson);

        assertThat(stateKind(root, parentItem)).isEqualTo("Hidden");
        assertThat(stateKind(root, childTextItem)).isEqualTo("Creatable");
        assertThat(stateKind(root, childImgItem)).isEqualTo("MediaUnsupported");
        assertThat(stateKind(root, blankEssayItem)).isEqualTo("Hidden");
        assertThat(findItem(root, pendingEssayItem)).isNull();
    }

    @Test
    void ac14_switchingMainApiStyleToResponsesRoutesExplanationToResponsesAndReadsInputOutputTokens()
            throws Exception {
        UUID student = fixtures.createStudent("aix-api-style");
        UUID qId = fixtures.insertQuestion(
                "AIX-STY",
                QuestionType.SINGLE_CHOICE,
                null,
                null,
                1,
                fixtures.singleChoiceSnapshot(
                        "<p>Tính 5 + 3</p>",
                        "<p>8</p>",
                        List.of(Map.of("id", "b", "content", "<p>8</p>", "correct", true)),
                        List.of()));

        var attempt = fixtures.createAttempt(student, true, "SCORED");
        UUID item1 = fixtures.insertAttemptItem(
                attempt, null, 1, 1, qId, 1, QuestionType.SINGLE_CHOICE, List.of("b"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "CORRECT", Map.of("selectedOptionId", "b"));
        UUID item2 = fixtures.insertAttemptItem(
                attempt, null, 2, 2, qId, 1, QuestionType.SINGLE_CHOICE, List.of("b"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "CORRECT", Map.of("selectedOptionId", "b"));

        mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}", attempt.attemptId(), item1)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk());
        worker.drainAll();
        assertThat(fakeProvider.lastRequest().path()).isEqualTo("/v1/chat/completions");

        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                2L,
                ProviderKind.CUSTOM,
                ApiStyle.RESPONSES,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-test-api-1111");

        mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}", attempt.attemptId(), item2)
                        .with(fixtures.asStudent(student)))
                .andExpect(status().isOk());
        worker.drainAll();
        assertThat(fakeProvider.lastRequest().path()).isEqualTo("/v1/responses");

        List<UsageRow> usage = usageQueryService.query(UsagePeriod.TODAY);
        assertThat(usage).anySatisfy(row -> {
            assertThat(row.usageFeature()).isEqualTo(UsageFeature.EXPLANATION);
            assertThat(row.calls()).isEqualTo(2L);
            assertThat(row.inputTokens()).isEqualTo(165L);
            assertThat(row.outputTokens()).isEqualTo(75L);
        });
    }

    private static JsonNode findItem(JsonNode root, UUID itemId) {
        for (JsonNode item : root.path("items")) {
            if (itemId.toString().equals(item.path("itemId").asText())) {
                return item;
            }
        }
        return null;
    }

    private static String stateKind(JsonNode root, UUID itemId) {
        JsonNode found = findItem(root, itemId);
        assertThat(found).as("Item %s in response", itemId).isNotNull();
        return found.path("state").path("kind").asText();
    }
}
