package vn.unicom.thi360.ai.commentary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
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
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.commentary.CommentaryTestSupport.DbHelper;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubAssetContentPort;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.ItemSpec;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.KnowledgeChain;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetKind;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(CommentaryTestSupport.RealGatewayClockAndAssetConfig.class)
class CommentaryPublishIT extends AbstractIntegrationTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant NOW = ZonedDateTime.of(2026, 12, 9, 15, 0, 0, 0, VN).toInstant();

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MutableClock mutableClock;
    @Autowired private StubAssetContentPort assetContentPort;
    @Autowired private AiSecretCipher secretCipher;
    @Autowired private AiTaskWorker worker;

    private DbHelper db;

    @BeforeEach
    void setUp() {
        mutableClock.setAt(NOW);
        assetContentPort.clear();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbc);
        db = new DbHelper(jdbc);
    }

    @AfterEach
    void tearDown() {
        db.cleanup();
        assetContentPort.clear();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbc);
        mutableClock.reset();
    }

    @Test
    void ac3_newAttemptDuringRunningTaskPreventsStalePublishAndAllowsFreshFingerprint() throws Exception {
        UUID student = db.createStudent("ac3-stale-publish");
        KnowledgeChain topic = db.analysis().insertKnowledgeChain("AC3", "Chương 1", "Cấp số cộng", "Tìm u_n");
        UUID exam = db.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán", Map.of());

        db.seedTwoAttemptsForNeedsWorkTopic(
                student, exam, AnalysisFixtures.TOAN_ID, topic.leafId(), NOW, true, 9, 4, 8, 4);

        try (FakeAiProvider provider = new FakeAiProvider()) {
            String key = "sk-test-comm-ac3-1111";
            CountDownLatch releaseFirstCall = new CountDownLatch(1);
            provider.expectKey(key)
                    .holdResponsesUntil(releaseFirstCall)
                    .chatReply(
                            CommentaryTestSupport.validTopicCommentaryJson(
                                    topic.topicId(), 8, 25, 2, "Bản cũ cho dấu vân đầu"),
                            "gpt-6.1-terra",
                            200,
                            80);

            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 1L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, provider.baseUrl(), "gpt-6.1-terra", key);

            JsonNode initialGet = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(initialGet.at("/state/kind").asText()).isEqualTo("Creatable");
            String fp1 = initialGet.at("/fingerprint").asText();

            JsonNode post1 = postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(post1.at("/state/kind").asText()).isEqualTo("Generating");

            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                Future<Boolean> workerFuture = executor.submit(() -> worker.processNext());

                long deadline = System.currentTimeMillis() + 5000;
                while (provider.requestCount() == 0 && System.currentTimeMillis() < deadline) {
                    Thread.sleep(25);
                }
                assertThat(provider.requestCount()).isEqualTo(1);

                UUID extraAttempt = db.analysis().insertAttempt(
                        student, exam, 1, "HSA Toán 3", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                        AttemptState.SCORED, null, NOW.minusSeconds(30),
                        BigDecimal.ONE, BigDecimal.ONE,
                        List.of(ItemSpec.simple(
                                UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG,
                                NOW.minusSeconds(60), List.of(topic.leafId()))));
                db.linkGrantForAttempt(student, exam, extraAttempt, true);

                releaseFirstCall.countDown();
                assertThat(workerFuture.get(15, TimeUnit.SECONDS)).isTrue();
            } finally {
                executor.shutdownNow();
            }

            Integer publishedForFp1 = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ai.output WHERE fingerprint = ? AND published_at IS NOT NULL",
                    Integer.class,
                    fp1);
            Integer unpublishedForFp1 = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ai.output WHERE fingerprint = ? AND published_at IS NULL",
                    Integer.class,
                    fp1);
            assertThat(publishedForFp1).isZero();
            assertThat(unpublishedForFp1).isEqualTo(1);

            JsonNode afterStale = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            String fp2 = afterStale.at("/fingerprint").asText();
            assertThat(fp2).isNotEqualTo(fp1);
            assertThat(afterStale.at("/state/kind").asText()).isEqualTo("Creatable");

            provider.holdResponsesUntil(null)
                    .chatReply(
                            CommentaryTestSupport.validTopicCommentaryJson(
                                    topic.topicId(),
                                    8,
                                    26,
                                    3,
                                    "Bản mới cho dấu vân 2",
                                    "Qua 3 lượt làm, chưa đủ lượt làm để đánh giá xu hướng."),
                            "gpt-6.1-terra",
                            210,
                            85);
            JsonNode post2 = postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(post2.at("/state/kind").asText()).isEqualTo("Generating");
            assertThat(worker.drainAll()).isEqualTo(1);

            JsonNode ready = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(ready.at("/state/kind").asText()).isEqualTo("Ready");
            assertThat(ready.at("/fingerprint").asText()).isEqualTo(fp2);
            assertThat(ready.at("/state/output/content/summary").asText()).isEqualTo("Bản mới cho dấu vân 2");
        }
    }

    @Test
    void ac5_mediaDescriptionAppearingAfterPublishAndDuringRunningTask() throws Exception {
        UUID student = db.createStudent("ac5-media-appear");
        KnowledgeChain topic = db.analysis().insertKnowledgeChain("AC5", "Chương 2", "Hàm số", "Đồ thị");
        UUID exam = db.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán", Map.of());

        UUID imageAssetId = UUID.randomUUID();
        byte[] imageBytes = "fake-png-w4-content".getBytes(StandardCharsets.UTF_8);
        assetContentPort.put(imageAssetId, AssetKind.IMAGE, "graph-w4.png", "image/png", imageBytes);

        UUID w4QuestionId = db.insertQuestionVersion(
                AnalysisFixtures.TOAN_ID,
                QuestionType.SINGLE_CHOICE,
                null,
                "<p>Xem đồ thị <img data-asset-id=\"" + imageAssetId + "\"/> tìm cực trị</p>",
                List.of("A", "B", "C", "D"),
                List.of());

        List<ItemSpec> items1 = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            items1.add(ItemSpec.simple(
                    UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG,
                    NOW.minusSeconds(3600L - i * 10L), List.of(topic.leafId())));
        }
        for (int i = 0; i < 4; i++) {
            items1.add(ItemSpec.simple(
                    UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT,
                    NOW.minusSeconds(3000L - i * 10L), List.of(topic.leafId())));
        }
        UUID a1 = db.analysis().insertAttempt(
                student, exam, 1, "HSA Toán 1", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(2000),
                BigDecimal.valueOf(4), BigDecimal.valueOf(12), items1);
        db.linkGrantForAttempt(student, exam, a1, true);

        List<ItemSpec> items2 = new ArrayList<>();
        UUID w4ItemId = UUID.randomUUID();
        items2.add(new ItemSpec(
                w4ItemId, w4QuestionId, AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE,
                null, true, ItemOutcome.WRONG, NOW.minusSeconds(10), List.of(topic.leafId())));
        for (int i = 0; i < 8; i++) {
            items2.add(ItemSpec.simple(
                    UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG,
                    NOW.minusSeconds(1500L - i * 10L), List.of(topic.leafId())));
        }
        for (int i = 0; i < 4; i++) {
            items2.add(ItemSpec.simple(
                    UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT,
                    NOW.minusSeconds(1000L - i * 10L), List.of(topic.leafId())));
        }
        UUID a2 = db.analysis().insertAttempt(
                student, exam, 1, "HSA Toán 2", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(5),
                BigDecimal.valueOf(4), BigDecimal.valueOf(13), items2);
        db.linkGrantForAttempt(student, exam, a2, true);

        try (FakeAiProvider provider = new FakeAiProvider()) {
            String key = "sk-test-comm-ac5-2222";
            provider.expectKey(key)
                    .chatReply(
                            CommentaryTestSupport.validTopicCommentaryJson(
                                    topic.topicId(), 8, 25, 2, "Bản trước khi có mô tả ảnh W4"),
                            "gpt-6.1-terra",
                            180,
                            70);
            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 1L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, provider.baseUrl(), "gpt-6.1-terra", key);

            JsonNode post1 = postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            String fp1 = post1.at("/fingerprint").asText();
            assertThat(worker.drainAll()).isEqualTo(1);
            assertThat(provider.lastRequest().bodyAsText()).doesNotContain("tìm cực trị");

            JsonNode ready1 = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(ready1.at("/state/kind").asText()).isEqualTo("Ready");
            String firstOutputId = ready1.at("/state/output/id").asText();

            db.insertMediaText(
                    imageAssetId, imageBytes, MediaKind.IMAGE_DESCRIPTION, "Parabol đỉnh tại (1, -2)", "gpt-6.1-terra");

            JsonNode outdated = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            String fp2 = outdated.at("/fingerprint").asText();
            assertThat(fp2).isNotEqualTo(fp1);
            assertThat(outdated.at("/state/kind").asText()).isEqualTo("Outdated");
            assertThat(outdated.at("/state/refresh").asText()).isEqualTo("CREATE");
            assertThat(outdated.at("/state/previous/id").asText()).isEqualTo(firstOutputId);

            provider.chatReply(
                    CommentaryTestSupport.validTopicCommentaryJson(
                            topic.topicId(), 8, 25, 2, "Bản sau khi có mô tả ảnh W4"),
                    "gpt-6.1-terra",
                    200,
                    75);
            JsonNode post2 = postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(post2.at("/state/kind").asText()).isEqualTo("Generating");
            assertThat(post2.at("/state/previous/id").asText()).isEqualTo(firstOutputId);
            assertThat(worker.drainAll()).isEqualTo(1);
            assertThat(provider.lastRequest().bodyAsText()).contains("Parabol đỉnh tại (1, -2)");

            int callsBefore = provider.requestCount();
            JsonNode ready2 = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(ready2.at("/state/kind").asText()).isEqualTo("Ready");
            assertThat(ready2.at("/state/output/content/summary").asText()).isEqualTo("Bản sau khi có mô tả ảnh W4");
            assertThat(provider.requestCount()).isEqualTo(callsBefore);

            UUID imageAssetId2 = UUID.randomUUID();
            byte[] imageBytes2 = "fake-png-w5-content".getBytes(StandardCharsets.UTF_8);
            assetContentPort.put(imageAssetId2, AssetKind.IMAGE, "graph-w5.png", "image/png", imageBytes2);
            UUID w5QuestionId = db.insertQuestionVersion(
                    AnalysisFixtures.TOAN_ID,
                    QuestionType.SINGLE_CHOICE,
                    null,
                    "<p>Câu W5 <img data-asset-id=\"" + imageAssetId2 + "\"/></p>",
                    List.of("A", "B"),
                    List.of());
            UUID a3 = db.analysis().insertAttempt(
                    student, exam, 1, "HSA Toán 3", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                    AttemptState.SCORED, null, NOW.minusSeconds(2),
                    BigDecimal.ZERO, BigDecimal.ONE,
                    List.of(new ItemSpec(
                            UUID.randomUUID(), w5QuestionId, AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE,
                            null, true, ItemOutcome.WRONG, NOW.minusSeconds(3), List.of(topic.leafId()))));
            db.linkGrantForAttempt(student, exam, a3, true);

            CountDownLatch releaseInFlight = new CountDownLatch(1);
            provider.holdResponsesUntil(releaseInFlight)
                    .chatReply(
                            CommentaryTestSupport.validTopicCommentaryJson(
                                    topic.topicId(),
                                    8,
                                    26,
                                    3,
                                    "Bản bị trễ khi W5 có mô tả",
                                    "Qua 3 lượt làm, chưa đủ lượt làm để đánh giá xu hướng."),
                            "gpt-6.1-terra",
                            205,
                            78);

            JsonNode post3 = postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            String fp3 = post3.at("/fingerprint").asText();
            int countBeforeInFlight = provider.requestCount();

            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                Future<Boolean> f = executor.submit(() -> worker.processNext());
                long deadline = System.currentTimeMillis() + 5000;
                while (provider.requestCount() == countBeforeInFlight && System.currentTimeMillis() < deadline) {
                    Thread.sleep(25);
                }
                assertThat(provider.requestCount()).isEqualTo(countBeforeInFlight + 1);

                db.insertMediaText(
                        imageAssetId2, imageBytes2, MediaKind.IMAGE_DESCRIPTION, "Đồ thị hàm bậc ba", "gpt-6.1-terra");

                releaseInFlight.countDown();
                assertThat(f.get(15, TimeUnit.SECONDS)).isTrue();
            } finally {
                executor.shutdownNow();
            }

            Integer publishedFp3 = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ai.output WHERE fingerprint = ? AND published_at IS NOT NULL",
                    Integer.class,
                    fp3);
            Integer unpublishedFp3 = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ai.output WHERE fingerprint = ? AND published_at IS NULL",
                    Integer.class,
                    fp3);
            assertThat(publishedFp3).isZero();
            assertThat(unpublishedFp3).isEqualTo(1);
        }
    }

    @Test
    void ac3_staleFingerprintBeforeWorkerClaimSkipsModelCallAndNeverPublishes() throws Exception {
        UUID student = db.createStudent("ac3-stale-before-claim");
        KnowledgeChain topic = db.analysis().insertKnowledgeChain("AC3B", "Chương 1", "Cấp số nhân", "Tìm q");
        UUID exam = db.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán", Map.of());

        db.seedTwoAttemptsForNeedsWorkTopic(
                student, exam, AnalysisFixtures.TOAN_ID, topic.leafId(), NOW, true, 9, 4, 8, 4);

        try (FakeAiProvider provider = new FakeAiProvider()) {
            String key = "sk-test-comm-ac3b-4444";
            provider.expectKey(key)
                    .chatReply(
                            CommentaryTestSupport.validTopicCommentaryJson(
                                    topic.topicId(), 8, 26, 3, "Không được gọi model khi dấu vân đã cũ"),
                            "gpt-6.1-terra",
                            180,
                            70);

            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 1L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, provider.baseUrl(), "gpt-6.1-terra", key);

            JsonNode post1 = postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            String fp1 = post1.at("/fingerprint").asText();
            assertThat(post1.at("/state/kind").asText()).isEqualTo("Generating");

            UUID extraAttempt = db.analysis().insertAttempt(
                    student, exam, 1, "HSA Toán 3", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                    AttemptState.SCORED, null, NOW.minusSeconds(20),
                    BigDecimal.ZERO, BigDecimal.ONE,
                    List.of(ItemSpec.simple(
                            UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG,
                            NOW.minusSeconds(40), List.of(topic.leafId()))));
            db.linkGrantForAttempt(student, exam, extraAttempt, true);

            assertThat(worker.processNext()).isTrue();
            assertThat(provider.requestCount()).isZero();

            Integer outputsForFp1 = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ai.output WHERE fingerprint = ?",
                    Integer.class,
                    fp1);
            assertThat(outputsForFp1).isZero();

            JsonNode after = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(after.at("/fingerprint").asText()).isNotEqualTo(fp1);
            assertThat(after.at("/state/kind").asText()).isEqualTo("Creatable");
        }
    }

    @Test
    void cr1_ac4_changingOnlyQuestionDifficultyInvalidatesFingerprintCancelsInFlightPublishAndReopenCreatesNoTask()
            throws Exception {
        UUID student = db.createStudent("cr1-ac4-diff-change");
        KnowledgeChain topic = db.analysis().insertKnowledgeChain("CR1AC4", "Chương 1", "Cấp số cộng", "Tìm u_n");
        UUID exam = db.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán", Map.of());

        UUID thId = db.analysis().levelIdByCode("TH");
        UUID vdId = db.analysis().levelIdByCode("VD");

        UUID qX = db.analysis().insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE, thId);
        UUID qY = db.analysis().insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE, thId);

        List<ItemSpec> items1 = new ArrayList<>();
        items1.add(ItemSpec.simple(qX, AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG, NOW.minusSeconds(3600), List.of(topic.leafId())));
        items1.add(ItemSpec.simple(qY, AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG, NOW.minusSeconds(3590), List.of(topic.leafId())));
        for (int i = 0; i < 7; i++) {
            UUID qId = db.analysis().insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE, thId);
            items1.add(ItemSpec.simple(qId, AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG, NOW.minusSeconds(3500L - i * 10L), List.of(topic.leafId())));
        }
        for (int i = 0; i < 4; i++) {
            UUID qId = db.analysis().insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE, thId);
            items1.add(ItemSpec.simple(qId, AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT, NOW.minusSeconds(3000L - i * 10L), List.of(topic.leafId())));
        }
        UUID a1 = db.analysis().insertAttempt(
                student, exam, 1, "HSA Toán 1", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(1800),
                BigDecimal.valueOf(4), BigDecimal.valueOf(items1.size()), items1);
        db.linkGrantForAttempt(student, exam, a1, true);

        List<ItemSpec> items2 = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            UUID qId = db.analysis().insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE, thId);
            items2.add(ItemSpec.simple(qId, AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG, NOW.minusSeconds(1200L - i * 10L), List.of(topic.leafId())));
        }
        for (int i = 0; i < 4; i++) {
            UUID qId = db.analysis().insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE, thId);
            items2.add(ItemSpec.simple(qId, AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT, NOW.minusSeconds(1000L - i * 10L), List.of(topic.leafId())));
        }
        UUID a2 = db.analysis().insertAttempt(
                student, exam, 1, "HSA Toán 2", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(300),
                BigDecimal.valueOf(4), BigDecimal.valueOf(items2.size()), items2);
        db.linkGrantForAttempt(student, exam, a2, true);

        try (FakeAiProvider provider = new FakeAiProvider()) {
            String key = "sk-test-comm-cr1-ac4";
            provider.expectKey(key)
                    .chatReply(
                            CommentaryTestSupport.validTopicCommentaryJson(
                                    topic.topicId(), 8, 25, 2, "Bản 1 trước khi đổi mức độ"),
                            "gpt-6.1-terra",
                            200,
                            80);
            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 1L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, provider.baseUrl(), "gpt-6.1-terra", key);

            JsonNode post1 = postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            String fp1 = post1.at("/fingerprint").asText();
            assertThat(worker.drainAll()).isEqualTo(1);

            JsonNode ready1 = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(ready1.at("/state/kind").asText()).isEqualTo("Ready");
            assertThat(ready1.at("/fingerprint").asText()).isEqualTo(fp1);

            db.analysis().updateQuestionLevel(qX, vdId);

            JsonNode afterFirstDiffChange = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            String fp2 = afterFirstDiffChange.at("/fingerprint").asText();
            assertThat(fp2).isNotEqualTo(fp1);
            assertThat(afterFirstDiffChange.at("/state/kind").asText()).isEqualTo("Outdated");
            assertThat(afterFirstDiffChange.at("/state/refresh").asText()).isEqualTo("CREATE");

            CountDownLatch releaseInFlight = new CountDownLatch(1);
            provider.holdResponsesUntil(releaseInFlight)
                    .chatReply(
                            CommentaryTestSupport.validTopicCommentaryJson(
                                    topic.topicId(), 8, 25, 2, "Bản 2 bị cũ khi đổi mức độ qY"),
                            "gpt-6.1-terra",
                            210,
                            82);

            JsonNode post2 = postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(post2.at("/state/kind").asText()).isEqualTo("Generating");
            int callsBeforeInFlight = provider.requestCount();

            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                Future<Boolean> workerFuture = executor.submit(() -> worker.processNext());
                long deadline = System.currentTimeMillis() + 5000;
                while (provider.requestCount() == callsBeforeInFlight && System.currentTimeMillis() < deadline) {
                    Thread.sleep(25);
                }
                assertThat(provider.requestCount()).isEqualTo(callsBeforeInFlight + 1);

                db.analysis().updateQuestionLevel(qY, vdId);

                releaseInFlight.countDown();
                assertThat(workerFuture.get(15, TimeUnit.SECONDS)).isTrue();
            } finally {
                executor.shutdownNow();
            }

            Integer publishedFp2 = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ai.output WHERE fingerprint = ? AND published_at IS NOT NULL",
                    Integer.class,
                    fp2);
            Integer unpublishedFp2 = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ai.output WHERE fingerprint = ? AND published_at IS NULL",
                    Integer.class,
                    fp2);
            assertThat(publishedFp2).isZero();
            assertThat(unpublishedFp2).isEqualTo(1);

            JsonNode afterSecondDiffChange = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            String fp3 = afterSecondDiffChange.at("/fingerprint").asText();
            assertThat(fp3).isNotEqualTo(fp2).isNotEqualTo(fp1);
            assertThat(afterSecondDiffChange.at("/state/kind").asText()).isEqualTo("Outdated");

            provider.holdResponsesUntil(null)
                    .chatReply(
                            CommentaryTestSupport.validTopicCommentaryJson(
                                    topic.topicId(), 8, 25, 2, "Bản 3 sau khi đổi mức độ qY"),
                            "gpt-6.1-terra",
                            220,
                            84);
            postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(worker.drainAll()).isEqualTo(1);

            Integer tasksAfterPublish = jdbc.queryForObject("SELECT COUNT(*) FROM ai.task", Integer.class);
            int callsAfterPublish = provider.requestCount();

            JsonNode ready3 = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(ready3.at("/state/kind").asText()).isEqualTo("Ready");
            assertThat(ready3.at("/fingerprint").asText()).isEqualTo(fp3);
            assertThat(ready3.at("/state/output/content/summary").asText())
                    .isEqualTo("Bản 3 sau khi đổi mức độ qY");

            JsonNode reopen = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(reopen.at("/state/kind").asText()).isEqualTo("Ready");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai.task", Integer.class)).isEqualTo(tasksAfterPublish);
            assertThat(provider.requestCount()).isEqualTo(callsAfterPublish);
        }
    }

    @Test
    void cr1_ac5_legacyV1PublishedOutputIsReadableAsPreviousOutdatedNotReadyForV2Key() throws Exception {
        UUID student = db.createStudent("cr1-ac5-legacy-v1");
        KnowledgeChain topic = db.analysis().insertKnowledgeChain("CR1AC5", "Chương 1", "Cấp số cộng", "Tìm u_n");
        UUID exam = db.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán", Map.of());

        db.seedTwoAttemptsForNeedsWorkTopic(
                student, exam, AnalysisFixtures.TOAN_ID, topic.leafId(), NOW, true, 9, 4, 8, 4);

        try (FakeAiProvider provider = new FakeAiProvider()) {
            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 1L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, provider.baseUrl(), "gpt-6.1-terra", "sk-test-comm-cr1-ac5");

            String scopeKey = "commentary:" + student + ":HSA:" + AnalysisFixtures.TOAN_ID + ":D90:vi";
            String legacyFp = "legacy-v1-fingerprint";
            UUID legacyTaskId = UUID.randomUUID();
            UUID legacyOutputId = UUID.randomUUID();
            String legacyContentJson = """
                    {
                      "summary": "Bản nhận xét v1 cũ không có trend và practicePlan.",
                      "priorities": [
                        {
                          "targetKind": "TOPIC",
                          "targetId": "%s",
                          "focus": "Cấp số cộng",
                          "evidence": "Đúng 8/25 câu qua 2 lượt trong 90 ngày",
                          "observation": "Sai công thức số hạng tổng quát",
                          "whyPriority": "Chủ đề thuộc nhóm Cần củng cố",
                          "nextAction": "Xem lại các câu sai",
                          "selfCheck": "Kiểm tra lại công sai"
                        }
                      ],
                      "strengths": []
                    }
                    """.formatted(topic.topicId());

            jdbc.update(
                    """
                    INSERT INTO ai.task (
                        id, feature, result_key, owner_id, subject, locale, fingerprint,
                        state, config_version, calls_sent, lease_epoch, created_at, started_at, finished_at
                    ) VALUES (?, 'STRENGTH_WEAKNESS', ?, ?, '{}'::jsonb, 'vi', ?,
                        'COMPLETED', 1, 1, 1, now(), now(), now())
                    """,
                    legacyTaskId,
                    scopeKey + ":" + legacyFp,
                    student,
                    legacyFp);
            jdbc.update(
                    """
                    INSERT INTO ai.output (
                        id, task_id, feature, result_key, scope_key, fingerprint, owner_id, locale,
                        subject, content, schema_version, prompt_version, cited_items, published_at, created_at
                    ) VALUES (?, ?, 'STRENGTH_WEAKNESS', ?, ?, ?, ?, 'vi',
                        '{}'::jsonb, ?::jsonb, 1, 1, ARRAY[]::uuid[], now(), now())
                    """,
                    legacyOutputId,
                    legacyTaskId,
                    scopeKey + ":" + legacyFp,
                    scopeKey,
                    legacyFp,
                    student,
                    legacyContentJson);

            JsonNode res = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(res.at("/state/kind").asText()).isEqualTo("Outdated");
            assertThat(res.at("/state/refresh").asText()).isEqualTo("CREATE");
            assertThat(res.at("/state/previous/id").asText()).isEqualTo(legacyOutputId.toString());
            assertThat(res.at("/state/previous/content/summary").asText())
                    .isEqualTo("Bản nhận xét v1 cũ không có trend và practicePlan.");
            assertThat(res.at("/state/previous/content/trend").isMissingNode()).isTrue();
            assertThat(res.at("/state/previous/content/priorities/0/practicePlan").isMissingNode()).isTrue();
        }
    }

    @Test
    void ac116_preCr3PublishedOutputBecomesOutdatedAndPreservesNonPreliminaryModeWhileGeneratingV3()
            throws Exception {
        UUID student = db.createStudent("ac116-v2-to-v3");
        KnowledgeChain topic = db.analysis().insertKnowledgeChain("AC116", "Chương 1", "Giới hạn", "Dãy số");
        UUID exam = db.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán", Map.of());

        List<ItemSpec> items = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            ItemOutcome outcome = i < 2 ? ItemOutcome.CORRECT : ItemOutcome.WRONG;
            items.add(ItemSpec.simple(
                    UUID.randomUUID(), AnalysisFixtures.TOAN_ID, outcome,
                    NOW.minusSeconds(600L - i * 10L), List.of(topic.leafId())));
        }
        UUID a1 = db.analysis().insertAttempt(
                student, exam, 1, "HSA Toán 1", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(300),
                BigDecimal.valueOf(2), BigDecimal.valueOf(6), items);
        db.linkGrantForAttempt(student, exam, a1, true);

        try (FakeAiProvider provider = new FakeAiProvider()) {
            String key = "sk-test-comm-ac116";
            provider.expectKey(key)
                    .chatReply(
                            CommentaryTestSupport.validPreliminarySingleNoteJson(
                                    "Nhận xét sơ bộ dựa trên 1 lượt làm: đúng 2/6 câu (33%).",
                                    "TOPIC",
                                    topic.topicId(),
                                    "LOWER",
                                    "Bạn sai 4 câu trong 6 câu ở Giới hạn.",
                                    "Xem lại 4 câu sai rồi làm thêm đề mới."),
                            "gpt-6.1-terra",
                            200,
                            90);
            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 1L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, provider.baseUrl(), "gpt-6.1-terra", key);

            String scopeKey = "commentary:" + student + ":HSA:" + AnalysisFixtures.TOAN_ID + ":D90:vi";
            String v2Fp = "legacy-v2-fingerprint-before-cr3";
            UUID v2TaskId = UUID.randomUUID();
            UUID v2OutputId = UUID.randomUUID();
            String v2ContentJson = """
                    {
                      "summary": "Bản nhận xét v2 cũ chưa có chế độ sơ bộ.",
                      "priorities": [],
                      "strengths": [],
                      "notEnoughData": {
                        "whatIsMissing": "Cần thêm 39 câu và 2 lượt làm.",
                        "recommendedNextStep": "Làm thêm đề Toán."
                      }
                    }
                    """;
            jdbc.update(
                    """
                    INSERT INTO ai.task (
                        id, feature, result_key, owner_id, subject, locale, fingerprint,
                        state, config_version, calls_sent, lease_epoch, created_at, started_at, finished_at
                    ) VALUES (?, 'STRENGTH_WEAKNESS', ?, ?, '{}'::jsonb, 'vi', ?,
                        'COMPLETED', 1, 1, 1, now(), now(), now())
                    """,
                    v2TaskId, scopeKey + ":" + v2Fp, student, v2Fp);
            jdbc.update(
                    """
                    INSERT INTO ai.output (
                        id, task_id, feature, result_key, scope_key, fingerprint, owner_id, locale,
                        subject, content, schema_version, prompt_version, cited_items, published_at, created_at
                    ) VALUES (?, ?, 'STRENGTH_WEAKNESS', ?, ?, ?, ?, 'vi',
                        '{}'::jsonb, ?::jsonb, 1, 2, ARRAY[]::uuid[], now(), now())
                    """,
                    v2OutputId, v2TaskId, scopeKey + ":" + v2Fp, scopeKey, v2Fp, student, v2ContentJson);

            JsonNode outdated = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(outdated.at("/state/kind").asText()).isEqualTo("Outdated");
            assertThat(outdated.at("/state/refresh").asText()).isEqualTo("CREATE");
            assertThat(outdated.at("/state/previous/id").asText()).isEqualTo(v2OutputId.toString());
            assertThat(outdated.at("/state/previous/content/preliminary").isMissingNode()).isTrue();

            JsonNode generating = postCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(generating.at("/state/kind").asText()).isEqualTo("Generating");
            assertThat(generating.at("/state/previous/id").asText()).isEqualTo(v2OutputId.toString());
            assertThat(generating.at("/state/previous/content/preliminary").isMissingNode()).isTrue();

            assertThat(worker.drainAll()).isEqualTo(1);

            JsonNode ready = getCommentary(student, "HSA", AnalysisFixtures.TOAN_ID, "D90");
            assertThat(ready.at("/state/kind").asText()).isEqualTo("Ready");
            assertThat(ready.at("/state/output/content/preliminary").asBoolean()).isTrue();
            assertThat(ready.at("/state/output/content/preliminaryNotes")).hasSize(1);
            assertThat(ready.at("/state/output/content/preliminaryNotes/0/targetName").asText()).isEqualTo("Giới hạn");
            assertThat(ready.at("/state/output/content/preliminaryNotes/0/evidence").asText())
                    .isEqualTo("Đúng 2/6 câu (33%), sai 4 câu, qua 1 lượt làm trong 90 ngày");
        }
    }

    private JsonNode getCommentary(UUID studentId, String kind, UUID subjectItemId, String range) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/me/practice-analysis/commentary")
                        .param("kind", kind)
                        .param("subjectItemId", subjectItemId.toString())
                        .param("range", range)
                        .with(AttemptTestFixtures.asExamUser(studentId, "learner-" + studentId.toString().substring(0, 6))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private JsonNode postCommentary(UUID studentId, String kind, UUID subjectItemId, String range) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/me/practice-analysis/commentary")
                        .param("kind", kind)
                        .param("subjectItemId", subjectItemId.toString())
                        .param("range", range)
                        .with(AttemptTestFixtures.asExamUser(studentId, "learner-" + studentId.toString().substring(0, 6))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
