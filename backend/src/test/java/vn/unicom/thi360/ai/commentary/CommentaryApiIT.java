package vn.unicom.thi360.ai.commentary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.commentary.CommentaryTestSupport.DbHelper;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.ItemSpec;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.KnowledgeChain;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(CommentaryTestSupport.RealGatewayClockAndAssetConfig.class)
class CommentaryApiIT extends AbstractIntegrationTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant NOW = ZonedDateTime.of(2026, 12, 9, 15, 0, 0, 0, VN).toInstant();

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MutableClock mutableClock;
    @Autowired private AiSecretCipher secretCipher;
    @Autowired private AiTaskWorker worker;

    private DbHelper db;

    @BeforeEach
    void setUp() {
        mutableClock.setAt(NOW);
        AiTaskTestSupport.cleanAiRuntimeTables(jdbc);
        db = new DbHelper(jdbc);
    }

    @AfterEach
    void tearDown() {
        db.cleanup();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbc);
        mutableClock.reset();
    }

    @Test
    void ac2_and_ac10_readyOutdatedRefreshCycleAndGetNeverCreatesTaskOrModelCall() throws Exception {
        UUID student = db.createStudent("ac2-cycle");
        KnowledgeChain topic = db.analysis().insertKnowledgeChain("AC2", "Chương 1", "Cấp số cộng", "Tìm u_n");
        UUID exam = db.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán", Map.of());

        UUID repeatedQuestionId = UUID.randomUUID();
        List<ItemSpec> a1Items = new java.util.ArrayList<>();
        a1Items.add(ItemSpec.simple(
                repeatedQuestionId, AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG,
                NOW.minusSeconds(3600), List.of(topic.leafId())));
        for (int i = 0; i < 8; i++) {
            a1Items.add(ItemSpec.simple(
                    UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG,
                    NOW.minusSeconds(3500L - i * 10L), List.of(topic.leafId())));
        }
        for (int i = 0; i < 4; i++) {
            a1Items.add(ItemSpec.simple(
                    UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT,
                    NOW.minusSeconds(3000L - i * 10L), List.of(topic.leafId())));
        }
        UUID a1 = db.analysis().insertAttempt(
                student, exam, 1, "HSA Toán 1", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(1800),
                BigDecimal.valueOf(4), BigDecimal.valueOf(13), a1Items);
        db.linkGrantForAttempt(student, exam, a1, true);

        List<ItemSpec> a2Items = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) {
            a2Items.add(ItemSpec.simple(
                    UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG,
                    NOW.minusSeconds(1200L - i * 10L), List.of(topic.leafId())));
        }
        for (int i = 0; i < 4; i++) {
            a2Items.add(ItemSpec.simple(
                    UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT,
                    NOW.minusSeconds(1000L - i * 10L), List.of(topic.leafId())));
        }
        UUID a2 = db.analysis().insertAttempt(
                student, exam, 1, "HSA Toán 2", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(600),
                BigDecimal.valueOf(4), BigDecimal.valueOf(12), a2Items);
        db.linkGrantForAttempt(student, exam, a2, true);

        try (FakeAiProvider provider = new FakeAiProvider()) {
            String key = "sk-test-comm-ac2-1111";
            provider.expectKey(key)
                    .chatReply(
                            CommentaryTestSupport.validTopicCommentaryJson(
                                    topic.topicId(), 8, 25, 2, "Nhận xét bản 1"),
                            "gpt-6.1-terra",
                            150,
                            60);
            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 1L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, provider.baseUrl(), "gpt-6.1-terra", key);

            for (int i = 0; i < 3; i++) {
                JsonNode res = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90", "vi");
                assertThat(res.at("/state/kind").asText()).isEqualTo("Creatable");
            }
            assertThat(countTasks()).isZero();
            assertThat(countModelCalls()).isZero();
            assertThat(provider.requestCount()).isZero();

            JsonNode post1 = postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90", "vi");
            String fp1 = post1.at("/fingerprint").asText();
            assertThat(post1.at("/state/kind").asText()).isEqualTo("Generating");
            assertThat(worker.drainAll()).isEqualTo(1);

            JsonNode ready1 = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90", "vi");
            assertThat(ready1.at("/state/kind").asText()).isEqualTo("Ready");
            String output1Id = ready1.at("/state/output/id").asText();

            int tasksAfterFirst = countTasks();
            int callsAfterFirst = countModelCalls();
            JsonNode readyAgain = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90", "vi");
            assertThat(readyAgain.at("/state/kind").asText()).isEqualTo("Ready");
            assertThat(readyAgain.at("/state/output/id").asText()).isEqualTo(output1Id);
            assertThat(countTasks()).isEqualTo(tasksAfterFirst);
            assertThat(countModelCalls()).isEqualTo(callsAfterFirst);

            UUID a3 = db.analysis().insertAttempt(
                    student, exam, 1, "HSA Toán 3", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                    AttemptState.SCORED, null, NOW.minusSeconds(60),
                    BigDecimal.ONE, BigDecimal.ONE,
                    List.of(ItemSpec.simple(
                            repeatedQuestionId, AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT,
                            NOW.minusSeconds(90), List.of(topic.leafId()))));
            db.linkGrantForAttempt(student, exam, a3, true);

            String fp2 = null;
            for (int i = 0; i < 3; i++) {
                JsonNode outdated = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90", "vi");
                fp2 = outdated.at("/fingerprint").asText();
                assertThat(fp2).isNotEqualTo(fp1);
                assertThat(outdated.at("/state/kind").asText()).isEqualTo("Outdated");
                assertThat(outdated.at("/state/refresh").asText()).isEqualTo("CREATE");
                assertThat(outdated.at("/state/previous/id").asText()).isEqualTo(output1Id);
            }
            assertThat(countTasks()).isEqualTo(tasksAfterFirst);
            assertThat(countModelCalls()).isEqualTo(callsAfterFirst);

            provider.chatReply(
                    CommentaryTestSupport.validTopicCommentaryJson(
                            topic.topicId(),
                            8,
                            25,
                            2,
                            "Nhận xét bản 2 sau lượt lặp",
                            "Qua 3 lượt làm, độ ổn định thất thường và chưa đủ lượt làm để đánh giá xu hướng."),
                    "gpt-6.1-terra",
                    160,
                    65);
            JsonNode post2 = postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90", "vi");
            assertThat(post2.at("/state/kind").asText()).isEqualTo("Generating");
            assertThat(post2.at("/state/previous/id").asText()).isEqualTo(output1Id);
            assertThat(worker.drainAll()).isEqualTo(1);

            JsonNode ready2 = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90", "vi");
            assertThat(ready2.at("/state/kind").asText()).isEqualTo("Ready");
            assertThat(ready2.at("/fingerprint").asText()).isEqualTo(fp2);
            assertThat(ready2.at("/state/output/id").asText()).isNotEqualTo(output1Id);
            assertThat(ready2.at("/state/output/content/summary").asText())
                    .isEqualTo("Nhận xét bản 2 sau lượt lặp");
        }
    }

    @Test
    void ac8_and_ac9_localeSwitchingEmptyPrioritiesAndChatToResponsesApiStyle() throws Exception {
        UUID student = db.createStudent("ac8-ac9-locale-style");
        KnowledgeChain topic = db.analysis().insertKnowledgeChain("AC8", "Chương 1", "Logarit", "Phương trình");
        UUID exam = db.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán", Map.of());

        List<ItemSpec> fewItems = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) {
            fewItems.add(ItemSpec.simple(
                    UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG,
                    NOW.minusSeconds(600L - i * 10L), List.of(topic.leafId())));
        }
        UUID a1 = db.analysis().insertAttempt(
                student, exam, 1, "HSA Toán ngắn", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(300),
                BigDecimal.ZERO, BigDecimal.valueOf(5), fewItems);
        db.linkGrantForAttempt(student, exam, a1, true);

        try (FakeAiProvider provider = new FakeAiProvider()) {
            String key = "sk-test-comm-ac9-3333";
            provider.expectKey(key)
                    .chatReply(
                            CommentaryTestSupport.validPreliminarySingleNoteJson(
                                    "Bản tiếng Việt chưa đủ mẫu",
                                    "TOPIC",
                                    topic.topicId(),
                                    "LOWER",
                                    "Sai cả 5 câu trong lượt đầu tiên.",
                                    "Xem lại 5 câu sai rồi làm thêm đề mới."),
                            "gpt-6.1-terra",
                            111,
                            22)
                    .responsesReply(
                            CommentaryTestSupport.validPreliminarySingleNoteJson(
                                    "English commentary not enough data",
                                    "TOPIC",
                                    topic.topicId(),
                                    "LOWER",
                                    "Missed all 5 questions in the first attempt.",
                                    "Review the 5 wrong questions and take more attempts."),
                            "gpt-6.1-terra",
                            333,
                            44);

            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 1L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, provider.baseUrl(), "gpt-6.1-terra", key);

            JsonNode postVi = postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90", "vi");
            assertThat(postVi.at("/locale").asText()).isEqualTo("vi");
            assertThat(worker.drainAll()).isEqualTo(1);

            assertThat(provider.lastRequest().path()).isEqualTo("/v1/chat/completions");
            assertThat(provider.lastRequest().bodyAsText()).contains("tiếng Việt");

            JsonNode readyVi = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90", "vi");
            assertThat(readyVi.at("/state/kind").asText()).isEqualTo("Ready");
            assertThat(readyVi.at("/state/output/content/summary").asText())
                    .isEqualTo("Bản tiếng Việt chưa đủ mẫu");
            assertThat(readyVi.at("/state/output/content/priorities")).isEmpty();
            assertThat(readyVi.at("/state/output/content/preliminary").asBoolean()).isTrue();
            assertThat(readyVi.at("/state/output/content/preliminaryNotes")).hasSize(1);
            assertThat(readyVi.at("/state/output/content/preliminaryNotes/0/targetName").asText()).isEqualTo("Logarit");
            assertThat(readyVi.at("/state/output/content/preliminaryNotes/0/evidence").asText())
                    .isEqualTo("Đúng 0/5 câu (0%), sai 5 câu, qua 1 lượt làm trong 90 ngày");

            Map<String, Object> chatCall = jdbc.queryForMap(
                    """
                    SELECT usage_feature, input_tokens, output_tokens, outcome
                    FROM ai.model_call
                    ORDER BY sent_at ASC LIMIT 1
                    """);
            assertThat(chatCall.get("usage_feature")).isEqualTo("ANALYSIS");
            assertThat(((Number) chatCall.get("input_tokens")).intValue()).isEqualTo(111);
            assertThat(((Number) chatCall.get("output_tokens")).intValue()).isEqualTo(22);
            assertThat(chatCall.get("outcome")).isEqualTo("OK");

            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 2L, ProviderKind.CUSTOM,
                    ApiStyle.RESPONSES, provider.baseUrl(), "gpt-6.1-terra", key);

            JsonNode getEn = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90", "en");
            assertThat(getEn.at("/locale").asText()).isEqualTo("en");
            assertThat(getEn.at("/state/kind").asText()).isEqualTo("Creatable");

            postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90", "en");
            assertThat(worker.drainAll()).isEqualTo(1);

            assertThat(provider.lastRequest().path()).isEqualTo("/v1/responses");
            assertThat(provider.lastRequest().bodyAsText()).contains("Write the commentary in English");

            JsonNode readyEn = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90", "en");
            assertThat(readyEn.at("/state/kind").asText()).isEqualTo("Ready");
            assertThat(readyEn.at("/state/output/content/summary").asText())
                    .isEqualTo("English commentary not enough data");
            assertThat(readyEn.at("/state/output/content/priorities")).isEmpty();
            assertThat(readyEn.at("/state/output/content/preliminary").asBoolean()).isTrue();
            assertThat(readyEn.at("/state/output/content/preliminaryNotes/0/evidence").asText())
                    .isEqualTo("0/5 correct (0%), 5 wrong, across 1 attempt in the last 90 days");

            Map<String, Object> responsesCall = jdbc.queryForMap(
                    """
                    SELECT usage_feature, input_tokens, output_tokens, outcome
                    FROM ai.model_call
                    ORDER BY sent_at DESC LIMIT 1
                    """);
            assertThat(responsesCall.get("usage_feature")).isEqualTo("ANALYSIS");
            assertThat(((Number) responsesCall.get("input_tokens")).intValue()).isEqualTo(333);
            assertThat(((Number) responsesCall.get("output_tokens")).intValue()).isEqualTo(44);
            assertThat(responsesCall.get("outcome")).isEqualTo("OK");

            int callsBeforeBackToVi = provider.requestCount();
            JsonNode backToVi = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90", "vi");
            assertThat(backToVi.at("/state/kind").asText()).isEqualTo("Ready");
            assertThat(backToVi.at("/state/output/content/summary").asText())
                    .isEqualTo("Bản tiếng Việt chưa đủ mẫu");
            assertThat(provider.requestCount()).isEqualTo(callsBeforeBackToVi);
        }
    }

    private int countTasks() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM ai.task", Integer.class);
        return n == null ? 0 : n;
    }

    private int countModelCalls() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM ai.model_call", Integer.class);
        return n == null ? 0 : n;
    }

    private JsonNode getCommentary(
            UUID studentId, String kind, UUID subjectItemId, String range, String acceptLanguage) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/me/practice-analysis/commentary")
                        .param("kind", kind)
                        .param("subjectItemId", subjectItemId.toString())
                        .param("range", range)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage)
                        .with(AttemptTestFixtures.asExamUser(studentId, "learner")))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private JsonNode postCommentary(
            UUID studentId, String kind, UUID subjectItemId, String range, String acceptLanguage) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/me/practice-analysis/commentary")
                        .param("kind", kind)
                        .param("subjectItemId", subjectItemId.toString())
                        .param("range", range)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage)
                        .with(AttemptTestFixtures.asExamUser(studentId, "learner")))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
