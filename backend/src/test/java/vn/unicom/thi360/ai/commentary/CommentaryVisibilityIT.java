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
class CommentaryVisibilityIT extends AbstractIntegrationTest {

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
    void ac6_threeFixturesFaultFlagHidesOutputAiOffReturnsRefreshNoneAndRevokedGrantDoesNotHide()
            throws Exception {
        UUID student = db.createStudent("ac6-visibility");
        KnowledgeChain topic = db.analysis().insertKnowledgeChain("AC6", "ChÆ°Æ¡ng 1", "Cáº¥p sá»‘ cá»™ng", "TÃ¬m u_n");
        UUID exam = db.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA ToÃ¡n", Map.of());

        List<UUID> attempts = db.seedTwoAttemptsForNeedsWorkTopic(
                student, exam, AnalysisFixtures.TOAN_ID, topic.leafId(), NOW, true, 9, 4, 8, 4);
        UUID attempt1 = attempts.get(0);
        UUID attempt2 = attempts.get(1);
        UUID grant2 = jdbc.queryForObject(
                "SELECT grant_id FROM attempt.attempt WHERE id = ?", UUID.class, attempt2);

        try (FakeAiProvider provider = new FakeAiProvider()) {
            String key = "sk-test-comm-ac6-1111";
            provider.expectKey(key)
                    .chatReply(
                            CommentaryTestSupport.validTopicCommentaryJson(
                                    topic.topicId(), 8, 25, 2, "Báº£n nháº­n xÃ©t an toÃ n ban Ä‘áº§u"),
                            "gpt-6.1-terra",
                            180,
                            60);
            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 1L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, provider.baseUrl(), "gpt-6.1-terra", key);

            postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(worker.drainAll()).isEqualTo(1);
            JsonNode ready1 = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(ready1.at("/state/kind").asText()).isEqualTo("Ready");
            String output1Id = ready1.at("/state/output/id").asText();

            db.revokeGrant(grant2);
            JsonNode afterRevoke = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(afterRevoke.at("/state/kind").asText()).isEqualTo("Ready");
            assertThat(afterRevoke.at("/state/output/id").asText()).isEqualTo(output1Id);

            UUID attempt3 = db.analysis().insertAttempt(
                    student, exam, 1, "HSA ToÃ¡n 3", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                    AttemptState.SCORED, null, NOW.minusSeconds(60),
                    BigDecimal.ZERO, BigDecimal.ONE,
                    List.of(ItemSpec.simple(
                            UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG,
                            NOW.minusSeconds(90), List.of(topic.leafId()))));
            db.linkGrantForAttempt(student, exam, attempt3, true);

            JsonNode fixture1 = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(fixture1.at("/state/kind").asText()).isEqualTo("Outdated");
            assertThat(fixture1.at("/state/refresh").asText()).isEqualTo("CREATE");
            assertThat(fixture1.at("/state/previous/id").asText()).isEqualTo(output1Id);

            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, false, 2L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, provider.baseUrl(), "gpt-6.1-terra", key);
            int tasksBeforeOff = countTasks();

            JsonNode getWhileOff = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(getWhileOff.at("/state/kind").asText()).isEqualTo("Outdated");
            assertThat(getWhileOff.at("/state/refresh").asText()).isEqualTo("NONE");
            assertThat(getWhileOff.at("/state/previous/id").asText()).isEqualTo(output1Id);

            JsonNode postWhileOff = postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(postWhileOff.at("/state/kind").asText()).isEqualTo("Outdated");
            assertThat(postWhileOff.at("/state/refresh").asText()).isEqualTo("NONE");
            assertThat(countTasks()).isEqualTo(tasksBeforeOff);

            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 3L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, provider.baseUrl(), "gpt-6.1-terra", key);
            db.setFaultFlag(attempt2, "SUSPECT_DATA");

            JsonNode afterFault = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(afterFault.at("/state/kind").asText()).isEqualTo("Creatable");
            assertThat(afterFault.at("/state/output").isMissingNode()).isTrue();
            assertThat(afterFault.at("/state/previous").isMissingNode()).isTrue();

            provider.enqueueError(400, "bad_request", "invalid");
            postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(worker.drainAll()).isEqualTo(1);

            JsonNode failedWithoutPrev = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(failedWithoutPrev.at("/state/kind").asText()).isEqualTo("Failed");
            assertThat(failedWithoutPrev.at("/state/previous").isMissingNode()).isTrue();

            db.setFaultFlag(attempt1, "SUSPECT_DATA");
            db.setFaultFlag(attempt3, "SUSPECT_DATA");
            JsonNode noAttempts = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(noAttempts.at("/state/kind").asText()).isEqualTo("NotEnoughData");
        }
    }

    @Test
    void ac7_noBenefitReturnsNoBenefitAnd403OnPost_butAllowsReadyAndOutdatedNoneWhenOutputExists()
            throws Exception {
        UUID student = db.createStudent("ac7-no-benefit");
        KnowledgeChain topic = db.analysis().insertKnowledgeChain("AC7", "ChÆ°Æ¡ng 1", "TÃ­ch phÃ¢n", "Äá»•i biáº¿n");
        UUID exam = db.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA ToÃ¡n", Map.of());

        List<UUID> attempts = db.seedTwoAttemptsForNeedsWorkTopic(
                student, exam, AnalysisFixtures.TOAN_ID, topic.leafId(), NOW, false, 9, 4, 8, 4);

        try (FakeAiProvider provider = new FakeAiProvider()) {
            String key = "sk-test-comm-ac7-2222";
            provider.expectKey(key)
                    .chatReply(
                            CommentaryTestSupport.validTopicCommentaryJson(
                                    topic.topicId(), 8, 25, 2, "Báº£n cÅ© táº¡o khi cÃ²n quyá»n lá»£i"),
                            "gpt-6.1-terra",
                            180,
                            60);
            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 1L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, provider.baseUrl(), "gpt-6.1-terra", key);

            JsonNode getNoBenefit = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(getNoBenefit.at("/state/kind").asText()).isEqualTo("NoBenefit");

            MvcResult post403 = mockMvc.perform(post("/api/v1/me/practice-analysis/commentary")
                            .param("kind", "HSA")
                            .param("subjectItemId", AnalysisFixtures.TOAN_ID.toString())
                            .param("range", "D90")
                            .with(AttemptTestFixtures.asExamUser(student, "learner")))
                    .andExpect(status().isForbidden())
                    .andReturn();
            assertThat(objectMapper.readTree(post403.getResponse().getContentAsString()).at("/code").asText())
                    .isEqualTo("AI_BENEFIT_NOT_INCLUDED");
            assertThat(countTasks()).isZero();

            UUID grant1 = jdbc.queryForObject(
                    "SELECT grant_id FROM attempt.attempt WHERE id = ?", UUID.class, attempts.get(0));
            jdbc.update(
                    "UPDATE commerce.entitlement_grant SET benefits = '{\"strengthWeakness\":true}'::jsonb WHERE id = ?",
                    grant1);

            postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(worker.drainAll()).isEqualTo(1);
            JsonNode publishedWhileAllowed = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(publishedWhileAllowed.at("/state/kind").asText()).isEqualTo("Ready");
            String existingOutputId = publishedWhileAllowed.at("/state/output/id").asText();

            jdbc.update(
                    "UPDATE commerce.entitlement_grant SET benefits = '{\"strengthWeakness\":false}'::jsonb WHERE id = ?",
                    grant1);

            JsonNode readyWithoutBenefit = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(readyWithoutBenefit.at("/state/kind").asText()).isEqualTo("Ready");
            assertThat(readyWithoutBenefit.at("/state/output/id").asText()).isEqualTo(existingOutputId);

            UUID a3 = db.analysis().insertAttempt(
                    student, exam, 1, "HSA ToÃ¡n 3", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                    AttemptState.SCORED, null, NOW.minusSeconds(60),
                    BigDecimal.ZERO, BigDecimal.ONE,
                    List.of(ItemSpec.simple(
                            UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG,
                            NOW.minusSeconds(90), List.of(topic.leafId()))));
            db.linkGrantForAttempt(student, exam, a3, false);

            int tasksBefore = countTasks();
            JsonNode outdatedNone = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(outdatedNone.at("/state/kind").asText()).isEqualTo("Outdated");
            assertThat(outdatedNone.at("/state/refresh").asText()).isEqualTo("NONE");
            assertThat(outdatedNone.at("/state/previous/id").asText()).isEqualTo(existingOutputId);

            mockMvc.perform(post("/api/v1/me/practice-analysis/commentary")
                            .param("kind", "HSA")
                            .param("subjectItemId", AnalysisFixtures.TOAN_ID.toString())
                            .param("range", "D90")
                            .with(AttemptTestFixtures.asExamUser(student, "learner")))
                    .andExpect(status().isForbidden());
            assertThat(countTasks()).isEqualTo(tasksBefore);
        }
    }

    private int countTasks() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM ai.task", Integer.class);
        return n == null ? 0 : n;
    }

    private JsonNode getCommentary(UUID studentId, String kind, UUID subjectItemId, String range) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/me/practice-analysis/commentary")
                        .param("kind", kind)
                        .param("subjectItemId", subjectItemId.toString())
                        .param("range", range)
                        .with(AttemptTestFixtures.asExamUser(studentId, "learner")))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private JsonNode postCommentary(UUID studentId, String kind, UUID subjectItemId, String range) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/me/practice-analysis/commentary")
                        .param("kind", kind)
                        .param("subjectItemId", subjectItemId.toString())
                        .param("range", range)
                        .with(AttemptTestFixtures.asExamUser(studentId, "learner")))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
