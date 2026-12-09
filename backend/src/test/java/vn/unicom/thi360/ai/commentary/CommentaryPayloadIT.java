package vn.unicom.thi360.ai.commentary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.commentary.CommentaryTestSupport.DbHelper;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ConnectionMode;
import vn.unicom.thi360.ai.domain.ConnectionRole;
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
class CommentaryPayloadIT extends AbstractIntegrationTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant NOW = ZonedDateTime.of(2026, 12, 9, 15, 0, 0, 0, VN).toInstant();

    @Autowired private JdbcTemplate jdbc;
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
    void payloadContainsMetricsMediaTextOnlyWhenReadyNeverCallsSubModelsAndContainsNoPii() throws Exception {
        UUID student = db.createStudent("pii-secret-user");
        jdbc.update(
                "UPDATE identity.user_account SET full_name = ?, email = ?, phone = ? WHERE id = ?",
                "Nguyen Van Bi Mat",
                "secret-learner@example.vn",
                "0987654321",
                student);

        KnowledgeChain topic = db.analysis().insertKnowledgeChain("PAY", "ChÆ°Æ¡ng 1", "Cáº¥p sá»‘ cá»™ng", "TÃ¬m u_n");
        UUID exam = db.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA ToÃ¡n", Map.of());

        UUID readyImgId = UUID.randomUUID();
        byte[] readyImgBytes = "ready-img-bytes".getBytes(StandardCharsets.UTF_8);
        assetContentPort.put(readyImgId, AssetKind.IMAGE, "ready.png", "image/png", readyImgBytes);
        db.insertMediaText(readyImgId, readyImgBytes, MediaKind.IMAGE_DESCRIPTION, "HÃ¬nh tam giÃ¡c vuÃ´ng ABC", "gpt-6.1-terra");
        UUID qReadyImg = db.insertQuestionVersion(
                AnalysisFixtures.TOAN_ID,
                QuestionType.SINGLE_CHOICE,
                null,
                "<p>TÃ­nh diá»‡n tÃ­ch <img data-asset-id=\"" + readyImgId + "\"/></p>",
                List.of("10", "20"),
                List.of());

        UUID missingImgId = UUID.randomUUID();
        byte[] missingImgBytes = "missing-img-bytes".getBytes(StandardCharsets.UTF_8);
        assetContentPort.put(missingImgId, AssetKind.IMAGE, "missing.png", "image/png", missingImgBytes);
        UUID qMissingImg = db.insertQuestionVersion(
                AnalysisFixtures.TOAN_ID,
                QuestionType.SINGLE_CHOICE,
                null,
                "<p>NO_SEND_MISSING_MEDIA_MARKER <img data-asset-id=\"" + missingImgId + "\"/></p>",
                List.of("1", "2"),
                List.of());

        UUID readyAudioId = UUID.randomUUID();
        byte[] readyAudioBytes = "ready-audio-bytes".getBytes(StandardCharsets.UTF_8);
        assetContentPort.put(readyAudioId, AssetKind.ATTACHMENT, "secret-folder/track.mp3", "audio/mpeg", readyAudioBytes);
        db.insertQuestionAttachmentRow(readyAudioId, "secret-folder/track.mp3", "audio/mpeg", readyAudioBytes.length);
        db.insertMediaText(
                readyAudioId, readyAudioBytes, MediaKind.AUDIO_TRANSCRIPT, "Báº£n chÃ©p lá»i bÃ i nghe máº«u", "scribe_v2");
        UUID parentSetId = db.insertQuestionVersion(
                AnalysisFixtures.TOAN_ID,
                QuestionType.QUESTION_SET,
                null,
                "<p>Ngá»¯ liá»‡u chung cho cÃ¢u nghe</p>",
                List.of(),
                List.of(readyAudioId));
        UUID qAudioChild = db.insertQuestionVersion(
                AnalysisFixtures.TOAN_ID,
                QuestionType.SINGLE_CHOICE,
                parentSetId,
                "<p>CÃ¢u há»i con nghe hiá»ƒu</p>",
                List.of("ÄÃºng", "Sai"),
                List.of());

        List<ItemSpec> items1 = new ArrayList<>();
        items1.add(new ItemSpec(
                UUID.randomUUID(), qMissingImg, AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE,
                null, true, ItemOutcome.WRONG, NOW.minusSeconds(10), List.of(topic.leafId())));
        items1.add(new ItemSpec(
                UUID.randomUUID(), qReadyImg, AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE,
                null, true, ItemOutcome.WRONG, NOW.minusSeconds(20), List.of(topic.leafId())));
        items1.add(new ItemSpec(
                UUID.randomUUID(), qAudioChild, AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE,
                null, true, ItemOutcome.WRONG, NOW.minusSeconds(30), List.of(topic.leafId())));
        for (int i = 0; i < 6; i++) {
            items1.add(ItemSpec.simple(
                    UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG,
                    NOW.minusSeconds(1000L - i * 10L), List.of(topic.leafId())));
        }
        for (int i = 0; i < 4; i++) {
            items1.add(ItemSpec.simple(
                    UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT,
                    NOW.minusSeconds(2000L - i * 10L), List.of(topic.leafId())));
        }
        UUID a1 = db.analysis().insertAttempt(
                student, exam, 1, "HSA ToÃ¡n 1", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(5),
                BigDecimal.valueOf(4), BigDecimal.valueOf(items1.size()), items1);
        db.linkGrantForAttempt(student, exam, a1, true);

        List<ItemSpec> items2 = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            items2.add(ItemSpec.simple(
                    UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG,
                    NOW.minusSeconds(3000L - i * 10L), List.of(topic.leafId())));
        }
        for (int i = 0; i < 4; i++) {
            items2.add(ItemSpec.simple(
                    UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT,
                    NOW.minusSeconds(3500L - i * 10L), List.of(topic.leafId())));
        }
        UUID a2 = db.analysis().insertAttempt(
                student, exam, 1, "HSA ToÃ¡n 2", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(2500),
                BigDecimal.valueOf(4), BigDecimal.valueOf(items2.size()), items2);
        db.linkGrantForAttempt(student, exam, a2, true);

        try (FakeAiProvider mainProvider = new FakeAiProvider();
                FakeAiProvider subProvider = new FakeAiProvider()) {
            String mainKey = "sk-test-comm-payload-main";
            String subKey = "sk-test-comm-payload-sub";
            mainProvider.expectKey(mainKey)
                    .chatReply(
                            CommentaryTestSupport.validTopicCommentaryJson(
                                    topic.topicId(), 8, 25, 2, "Nháº­n xÃ©t kiá»ƒm payload"),
                            "gpt-6.1-terra",
                            220,
                            90);
            subProvider.expectKey(subKey);

            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 1L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, mainProvider.baseUrl(), "gpt-6.1-terra", mainKey);
            AiTaskTestSupport.configureSubConnection(
                    jdbc, secretCipher, ConnectionRole.VISION, true, ConnectionMode.OWN,
                    ProviderKind.CUSTOM, ApiStyle.CHAT_COMPLETIONS, subProvider.baseUrl(), "gpt-6.1-terra", subKey);
            AiTaskTestSupport.configureSubConnection(
                    jdbc, secretCipher, ConnectionRole.STT, true, ConnectionMode.OWN,
                    ProviderKind.ELEVENLABS, null, subProvider.rootUrl(), "scribe_v2", subKey);

            mockMvc.perform(post("/api/v1/me/practice-analysis/commentary")
                            .param("kind", "HSA")
                            .param("subjectItemId", AnalysisFixtures.TOAN_ID.toString())
                            .param("range", "D90")
                            .with(AttemptTestFixtures.asExamUser(student, "pii-secret-user")))
                    .andExpect(status().isOk());

            assertThat(worker.drainAll()).isEqualTo(1);

            assertThat(subProvider.requestCount()).isZero();
            assertThat(mainProvider.requestCount()).isEqualTo(1);

            String body = mainProvider.lastRequest().bodyAsText();
            assertThat(body)
                    .contains("Cáº¥p sá»‘ cá»™ng")
                    .contains("TÃ¬m u_n")
                    .contains("HÃ¬nh tam giÃ¡c vuÃ´ng ABC")
                    .contains("Ngá»¯ liá»‡u chung cho cÃ¢u nghe")
                    .contains("Báº£n chÃ©p lá»i bÃ i nghe máº«u")
                    .contains("CÃ¢u há»i con nghe hiá»ƒu");

            assertThat(body).doesNotContain("NO_SEND_MISSING_MEDIA_MARKER");

            assertThat(body)
                    .doesNotContain("Nguyen Van Bi Mat")
                    .doesNotContain("secret-learner@example.vn")
                    .doesNotContain("0987654321")
                    .doesNotContain("pii-secret-user")
                    .doesNotContain(student.toString())
                    .doesNotContain(a1.toString())
                    .doesNotContain(a2.toString())
                    .doesNotContain("secret-folder/track.mp3")
                    .doesNotContain(mainKey)
                    .doesNotContain(subKey);
        }
    }
}
