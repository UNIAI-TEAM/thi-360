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
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.FocusTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.PreliminaryTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContextBuilder;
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
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisBasis;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisMode;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisScope;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.DifficultySummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.ExamLevelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.FocusTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelCode;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LevelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingStrandRefSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingSubjectSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingUnit;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.PracticePlanSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.PreliminaryGroup;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.PreliminaryTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.QuestionTypeSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.Range;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StabilitySummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StrengthTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TargetKind;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TrendSummary;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetKind;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(CommentaryTestSupport.RealGatewayClockAndAssetConfig.class)
class CommentaryPayloadIT extends AbstractIntegrationTest {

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
    void payloadContainsMetricsMediaTextOnlyWhenReadyNeverCallsSubModelsAndContainsNoPii() throws Exception {
        UUID student = db.createStudent("pii-secret-user");
        jdbc.update(
                "UPDATE identity.user_account SET full_name = ?, email = ?, phone = ? WHERE id = ?",
                "Nguyen Van Bi Mat",
                "secret-learner@example.vn",
                "0987654321",
                student);

        KnowledgeChain topic = db.analysis().insertKnowledgeChain("PAY", "Chương 1", "Cấp số cộng", "Tìm u_n");
        UUID exam = db.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán", Map.of());

        UUID readyImgId = UUID.randomUUID();
        byte[] readyImgBytes = "ready-img-bytes".getBytes(StandardCharsets.UTF_8);
        assetContentPort.put(readyImgId, AssetKind.IMAGE, "ready.png", "image/png", readyImgBytes);
        db.insertMediaText(readyImgId, readyImgBytes, MediaKind.IMAGE_DESCRIPTION, "Hình tam giác vuông ABC", "gpt-6.1-terra");
        UUID qReadyImg = db.insertQuestionVersion(
                AnalysisFixtures.TOAN_ID,
                QuestionType.SINGLE_CHOICE,
                null,
                "<p>Tính diện tích <img data-asset-id=\"" + readyImgId + "\"/></p>",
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
                readyAudioId, readyAudioBytes, MediaKind.AUDIO_TRANSCRIPT, "Bản chép lời bài nghe mẫu", "scribe_v2");
        UUID parentSetId = db.insertQuestionVersion(
                AnalysisFixtures.TOAN_ID,
                QuestionType.QUESTION_SET,
                null,
                "<p>Ngữ liệu chung cho câu nghe</p>",
                List.of(),
                List.of(readyAudioId));
        UUID qAudioChild = db.insertQuestionVersion(
                AnalysisFixtures.TOAN_ID,
                QuestionType.SINGLE_CHOICE,
                parentSetId,
                "<p>Câu hỏi con nghe hiểu</p>",
                List.of("Đúng", "Sai"),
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
                student, exam, 1, "HSA Toán 1", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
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
                student, exam, 1, "HSA Toán 2", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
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
                                    topic.topicId(), 8, 25, 2, "Nhận xét kiểm payload"),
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
                    .contains("Cấp số cộng")
                    .contains("Tìm u_n")
                    .contains("Hình tam giác vuông ABC")
                    .contains("Ngữ liệu chung cho câu nghe")
                    .contains("Bản chép lời bài nghe mẫu")
                    .contains("Câu hỏi con nghe hiểu");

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

    @Test
    void cr1_payloadIncludesCr1MetricsAndFingerprintCoversEveryNewFieldAndDisplayName() throws Exception {
        UUID student = db.createStudent("cr1-payload-fields");
        KnowledgeChain topic = db.analysis().insertKnowledgeChain("CR1P", "Chương 1", "Cấp số cộng", "Tìm u_n");
        UUID exam = db.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán", Map.of());

        UUID thId = db.analysis().levelIdByCode("TH");
        UUID vdId = db.analysis().levelIdByCode("VD");

        int[][] attemptScores = {{3, 7}, {4, 6}, {5, 5}, {6, 4}};
        for (int aIdx = 0; aIdx < attemptScores.length; aIdx++) {
            int correct = attemptScores[aIdx][0];
            int wrong = attemptScores[aIdx][1];
            List<ItemSpec> items = new ArrayList<>();
            for (int i = 0; i < correct + wrong; i++) {
                boolean isShort = i < 3;
                QuestionType type = isShort ? QuestionType.SHORT_ANSWER : QuestionType.SINGLE_CHOICE;
                UUID levelId = i < 5 ? thId : vdId;
                UUID qId = db.analysis().insertQuestion(AnalysisFixtures.TOAN_ID, type, levelId);
                ItemOutcome outcome = i < correct ? ItemOutcome.CORRECT : ItemOutcome.WRONG;
                items.add(new ItemSpec(
                        UUID.randomUUID(), qId, AnalysisFixtures.TOAN_ID, type,
                        null, true, outcome, NOW.minusSeconds(10_000L - aIdx * 2000L - i * 10L),
                        List.of(topic.leafId())));
            }
            UUID attemptId = db.analysis().insertAttempt(
                    student, exam, 1, "HSA Toán " + (aIdx + 1), "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                    AttemptState.SCORED, null, NOW.minusSeconds(9_000L - aIdx * 2000L),
                    BigDecimal.valueOf(correct), BigDecimal.valueOf(correct + wrong), items);
            db.linkGrantForAttempt(student, exam, attemptId, true);
        }

        try (FakeAiProvider mainProvider = new FakeAiProvider()) {
            String key = "sk-test-comm-cr1-payload";
            mainProvider.expectKey(key)
                    .chatReply(
                            CommentaryTestSupport.validTopicCommentaryJson(
                                    topic.topicId(),
                                    18,
                                    40,
                                    4,
                                    "Phạm vi hiện chưa đủ điều kiện cấp môn; chủ đề Cấp số cộng cần củng cố.",
                                    "Qua 4 lượt làm, độ lệch 11,2 điểm % và xu hướng tiến bộ +20,0 điểm %."),
                            "gpt-6.1-terra",
                            300,
                            120);
            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 1L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, mainProvider.baseUrl(), "gpt-6.1-terra", key);

            mockMvc.perform(post("/api/v1/me/practice-analysis/commentary")
                            .param("kind", "HSA")
                            .param("subjectItemId", AnalysisFixtures.TOAN_ID.toString())
                            .param("range", "D90")
                            .with(AttemptTestFixtures.asExamUser(student, "cr1-payload-fields")))
                    .andExpect(status().isOk());

            assertThat(worker.drainAll()).isEqualTo(1);
            String body = mainProvider.lastRequest().bodyAsText();
            assertThat(body)
                    .contains("scopeLevel")
                    .contains("questionTypeStats")
                    .contains("difficultyStats")
                    .contains("Thông hiểu")
                    .contains("Vận dụng")
                    .contains("Trả lời ngắn")
                    .contains("Một đáp án")
                    .contains("stability")
                    .contains("trend")
                    .contains("practicePlan")
                    .contains("requiresTrend")
                    .contains("lượt làm")
                    .doesNotContain("lượt đóng góp");
        }

        UUID thLevelId = UUID.fromString("00000000-0000-7000-8200-000000000402");
        UUID topicId = UUID.randomUUID();
        LabelSummary needsWork = new LabelSummary(LabelCode.NEEDS_WORK, 25, 25, 3, 2, 0, 0, List.of(), false);
        LabelSummary strength = new LabelSummary(LabelCode.STRENGTH, 25, 25, 3, 2, 0, 0, List.of(), false);
        FocusTarget baseFocus = new FocusTarget(
                TargetKind.TOPIC, AnalysisFixtures.TOAN_ID, "TOAN", "Toán học", "Math",
                topicId, "CSC", "Cấp số cộng", "Arithmetic",
                needsWork, 25, 3, 7, 0, 18, 0.476, List.of(),
                new LevelSummary("VERY_WEAK", 0.28, 0.143, 0.476),
                new PracticePlanSummary("PRACTICE", 10, "TH", List.of("SHORT_ANSWER"), null, null, null, false));
        StrengthTarget baseStrength = new StrengthTarget(
                TargetKind.TOPIC, AnalysisFixtures.TOAN_ID, "TOAN", "Toán học", "Math",
                UUID.randomUUID(), "GH", "Giới hạn", "Limits",
                strength, 25, 3, 22, 0.70,
                new LevelSummary("GOOD", 0.88, 0.70, 0.958));

        AnalysisScope scope = new AnalysisScope("HSA", AnalysisFixtures.TOAN_ID, Range.D90);
        AnalysisBasis baseBasis = new AnalysisBasis(
                UUID.randomUUID(), 2, "d1", scope, NOW.minusSeconds(86400), NOW,
                4, 50, 50, 32, 0, 18, 0, 1.0, 0.64, true, false, needsWork,
                List.of(), List.of(), List.of(baseFocus), List.of(baseStrength), List.of(), Set.of(),
                new LevelSummary("AVERAGE", 0.64, 0.501, 0.759),
                new ExamLevelSummary(
                        new LevelSummary("NOT_ENOUGH", null, null, null),
                        List.of(new MissingSubjectSummary(AnalysisFixtures.VAN_ID, "VAN", "Ngữ văn", "Literature", "NOT_ENOUGH"))),
                List.of(new QuestionTypeSummary(
                        "SHORT_ANSWER", 12, 3, 0, 9, 0.25,
                        new LevelSummary("VERY_WEAK", 0.25, 0.089, 0.532), needsWork, 0)),
                List.of(new DifficultySummary(
                        "TH", thLevelId, "Thông hiểu", "Understanding", 20, 12, 0.60,
                        new LevelSummary("AVERAGE", 0.60, 0.387, 0.781))),
                new StabilitySummary("VARIABLE", 11.2, 4),
                new TrendSummary("IMPROVING", 20.0, 4),
                new PracticePlanSummary(
                        "FILL_GAP", null, null, null, null, null,
                        List.of(new MissingStrandRefSummary("S1", "Hình học", 2)), false),
                AnalysisMode.STANDARD,
                List.of(),
                List.of());

        String baseFp = CommentaryContextBuilder.computeFingerprint(
                "vi", baseBasis, List.of(new FocusTargetContext(baseFocus, List.of())), List.of(baseStrength), List.of());
        String sameFp = CommentaryContextBuilder.computeFingerprint(
                "vi", baseBasis, List.of(new FocusTargetContext(baseFocus, List.of())), List.of(baseStrength), List.of());
        assertThat(sameFp).isEqualTo(baseFp);

        AnalysisBasis changedScopeLevel = copyBasisWith(baseBasis, new LevelSummary("FAIR", 0.66, 0.52, 0.78),
                baseBasis.examLevel(), baseBasis.questionTypeStats(), baseBasis.difficultyStats(),
                baseBasis.stability(), baseBasis.trend(), baseBasis.practicePlan());
        assertThat(CommentaryContextBuilder.computeFingerprint(
                "vi", changedScopeLevel, List.of(new FocusTargetContext(baseFocus, List.of())), List.of(baseStrength), List.of()))
                .isNotEqualTo(baseFp);

        AnalysisBasis changedMissingSubjectName = copyBasisWith(baseBasis, baseBasis.scopeLevel(),
                new ExamLevelSummary(
                        new LevelSummary("NOT_ENOUGH", null, null, null),
                        List.of(new MissingSubjectSummary(AnalysisFixtures.VAN_ID, "VAN", "Văn học", "Literature", "NOT_ENOUGH"))),
                baseBasis.questionTypeStats(), baseBasis.difficultyStats(),
                baseBasis.stability(), baseBasis.trend(), baseBasis.practicePlan());
        assertThat(CommentaryContextBuilder.computeFingerprint(
                "vi", changedMissingSubjectName, List.of(new FocusTargetContext(baseFocus, List.of())), List.of(baseStrength), List.of()))
                .isNotEqualTo(baseFp);

        AnalysisBasis changedQuestionType = copyBasisWith(baseBasis, baseBasis.scopeLevel(), baseBasis.examLevel(),
                List.of(new QuestionTypeSummary(
                        "SHORT_ANSWER", 12, 4, 0, 8, 0.333,
                        new LevelSummary("WEAK", 0.333, 0.138, 0.609), needsWork, 0)),
                baseBasis.difficultyStats(), baseBasis.stability(), baseBasis.trend(), baseBasis.practicePlan());
        assertThat(CommentaryContextBuilder.computeFingerprint(
                "vi", changedQuestionType, List.of(new FocusTargetContext(baseFocus, List.of())), List.of(baseStrength), List.of()))
                .isNotEqualTo(baseFp);

        AnalysisBasis changedDifficultyDisplayName = copyBasisWith(baseBasis, baseBasis.scopeLevel(), baseBasis.examLevel(),
                baseBasis.questionTypeStats(),
                List.of(new DifficultySummary(
                        "TH", thLevelId, "Thông hiểu nâng cao", "Understanding", 20, 12, 0.60,
                        new LevelSummary("AVERAGE", 0.60, 0.387, 0.781))),
                baseBasis.stability(), baseBasis.trend(), baseBasis.practicePlan());
        assertThat(CommentaryContextBuilder.computeFingerprint(
                "vi", changedDifficultyDisplayName, List.of(new FocusTargetContext(baseFocus, List.of())), List.of(baseStrength), List.of()))
                .isNotEqualTo(baseFp);

        AnalysisBasis changedStability = copyBasisWith(baseBasis, baseBasis.scopeLevel(), baseBasis.examLevel(),
                baseBasis.questionTypeStats(), baseBasis.difficultyStats(),
                new StabilitySummary("STEADY", 8.0, 4), baseBasis.trend(), baseBasis.practicePlan());
        assertThat(CommentaryContextBuilder.computeFingerprint(
                "vi", changedStability, List.of(new FocusTargetContext(baseFocus, List.of())), List.of(baseStrength), List.of()))
                .isNotEqualTo(baseFp);

        AnalysisBasis changedTrend = copyBasisWith(baseBasis, baseBasis.scopeLevel(), baseBasis.examLevel(),
                baseBasis.questionTypeStats(), baseBasis.difficultyStats(),
                baseBasis.stability(), new TrendSummary("DECLINING", -6.0, 4), baseBasis.practicePlan());
        assertThat(CommentaryContextBuilder.computeFingerprint(
                "vi", changedTrend, List.of(new FocusTargetContext(baseFocus, List.of())), List.of(baseStrength), List.of()))
                .isNotEqualTo(baseFp);

        AnalysisBasis changedScopePlan = copyBasisWith(baseBasis, baseBasis.scopeLevel(), baseBasis.examLevel(),
                baseBasis.questionTypeStats(), baseBasis.difficultyStats(),
                baseBasis.stability(), baseBasis.trend(),
                new PracticePlanSummary(
                        "FILL_GAP", null, null, null, null, null,
                        List.of(new MissingStrandRefSummary("S1", "Hình học", 3)), false));
        assertThat(CommentaryContextBuilder.computeFingerprint(
                "vi", changedScopePlan, List.of(new FocusTargetContext(baseFocus, List.of())), List.of(baseStrength), List.of()))
                .isNotEqualTo(baseFp);

        FocusTarget changedFocusPlan = new FocusTarget(
                baseFocus.kind(), baseFocus.subjectItemId(), baseFocus.subjectCode(),
                baseFocus.subjectNameVi(), baseFocus.subjectNameEn(),
                baseFocus.topicItemId(), baseFocus.topicCode(), baseFocus.topicNameVi(), baseFocus.topicNameEn(),
                baseFocus.label(), baseFocus.sampleQuestionCount(), baseFocus.sampleAttemptCount(),
                baseFocus.correctCount(), baseFocus.partialCount(), baseFocus.wrongCount(),
                baseFocus.wilsonUpper(), baseFocus.basisItems(), baseFocus.level(),
                new PracticePlanSummary("PRACTICE", 10, "VD", List.of("SHORT_ANSWER"), null, null, null, false));
        assertThat(CommentaryContextBuilder.computeFingerprint(
                "vi", baseBasis, List.of(new FocusTargetContext(changedFocusPlan, List.of())), List.of(baseStrength), List.of()))
                .isNotEqualTo(baseFp);

        StrengthTarget changedStrengthLevel = new StrengthTarget(
                baseStrength.kind(), baseStrength.subjectItemId(), baseStrength.subjectCode(),
                baseStrength.subjectNameVi(), baseStrength.subjectNameEn(),
                baseStrength.topicItemId(), baseStrength.topicCode(),
                baseStrength.topicNameVi(), baseStrength.topicNameEn(),
                baseStrength.label(), baseStrength.sampleQuestionCount(), baseStrength.sampleAttemptCount(),
                baseStrength.correctCount(), baseStrength.wilsonLower(),
                new LevelSummary("EXCELLENT", 0.92, 0.75, 0.98));
        assertThat(CommentaryContextBuilder.computeFingerprint(
                "vi", baseBasis, List.of(new FocusTargetContext(baseFocus, List.of())), List.of(changedStrengthLevel), List.of()))
                .isNotEqualTo(baseFp);

        AnalysisBasis preliminaryModeBasis = copyBasisWithR25(
                baseBasis, AnalysisMode.PRELIMINARY, List.of(), List.of());
        assertThat(CommentaryContextBuilder.computeFingerprint(
                "vi", preliminaryModeBasis, List.of(new FocusTargetContext(baseFocus, List.of())), List.of(baseStrength), List.of()))
                .isNotEqualTo(baseFp);

        PreliminaryTarget prelimTarget = new PreliminaryTarget(
                TargetKind.TOPIC, AnalysisFixtures.TOAN_ID, "TOAN", "Toán học", "Math",
                UUID.randomUUID(), "XS", "Xác suất", "Probability",
                PreliminaryGroup.LOWER, 5, 1, 2, 0, 3, List.of());
        assertThat(CommentaryContextBuilder.computeFingerprint(
                "vi", baseBasis, List.of(new FocusTargetContext(baseFocus, List.of())), List.of(baseStrength),
                List.of(new PreliminaryTargetContext(prelimTarget, List.of()))))
                .isNotEqualTo(baseFp);

        AnalysisBasis withMissingUnit = copyBasisWithR25(
                baseBasis, AnalysisMode.PRELIMINARY, List.of(),
                List.of(new MissingUnit(
                        TargetKind.SUBJECT, AnalysisFixtures.VAN_ID, "VAN", "Ngữ văn", "Literature", "UNPRACTICED", null)));
        assertThat(CommentaryContextBuilder.computeFingerprint(
                "vi", withMissingUnit, List.of(new FocusTargetContext(baseFocus, List.of())), List.of(baseStrength), List.of()))
                .isNotEqualTo(CommentaryContextBuilder.computeFingerprint(
                        "vi", preliminaryModeBasis, List.of(new FocusTargetContext(baseFocus, List.of())), List.of(baseStrength), List.of()));
    }

    @Test
    void ac113a_wholeExamStandardWithStrengthSubjectAndNotEnoughSubjectEmitsBothStrengthAndPreliminaryNote()
            throws Exception {
        UUID student = db.createStudent("ac113a-mixed-whole-exam");
        KnowledgeChain mathTopic = db.analysis().insertKnowledgeChain("M113A", "Chương Toán", "Đại số", "Phương trình");
        KnowledgeChain vanTopic = db.analysis().insertKnowledgeChain("V113A", "Chương Văn", "Đọc hiểu", "Ý chính");
        UUID exam = db.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "FULL", null, "HSA Tổng hợp", Map.of());

        for (int a = 0; a < 3; a++) {
            List<ItemSpec> items = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                ItemOutcome outcome = i < 15 ? ItemOutcome.CORRECT : ItemOutcome.WRONG;
                items.add(ItemSpec.simple(
                        UUID.randomUUID(), AnalysisFixtures.TOAN_ID, outcome,
                        NOW.minusSeconds(5000L - a * 1000L - i * 10L), List.of(mathTopic.leafId())));
            }
            if (a == 2) {
                for (int i = 0; i < 10; i++) {
                    ItemOutcome outcome = i < 4 ? ItemOutcome.CORRECT : ItemOutcome.WRONG;
                    items.add(ItemSpec.simple(
                            UUID.randomUUID(), AnalysisFixtures.VAN_ID, outcome,
                            NOW.minusSeconds(500L - i * 10L), List.of(vanTopic.leafId())));
                }
            }
            UUID attemptId = db.analysis().insertAttempt(
                    student, exam, 1, "HSA Full " + (a + 1), "HSA", "FULL", null,
                    AttemptState.SCORED, null, NOW.minusSeconds(4000L - a * 1000L),
                    BigDecimal.valueOf(15), BigDecimal.valueOf(items.size()), items);
            db.linkGrantForAttempt(student, exam, attemptId, true);
        }

        try (FakeAiProvider provider = new FakeAiProvider()) {
            String key = "sk-test-comm-ac113a";
            String mixedReply = """
                    {
                      "summary": "Toán học đã đạt nhãn Thế mạnh qua 3 lượt làm, còn Ngữ văn mới có 10 câu nên chỉ nhận xét bước đầu.",
                      "priorities": [],
                      "strengths": [
                        {
                          "targetKind": "SUBJECT",
                          "targetId": "%s",
                          "focus": "Toán học",
                          "evidence": "Đúng 45/48 câu qua 3 lượt làm trong 90 ngày",
                          "keepUpAction": "Duy trì luyện đề Toán đều đặn."
                        }
                      ],
                      "preliminaryNotes": [
                        {
                          "targetKind": "SUBJECT",
                          "targetId": "%s",
                          "group": "LOWER",
                          "focus": "Kết quả bước đầu ở Ngữ văn mới có 10 câu.",
                          "observation": "Bạn sai 6 câu trong 10 câu đầu tiên ở Ngữ văn.",
                          "nextAction": "Xem lại 6 câu sai rồi làm thêm đề Ngữ văn."
                        }
                      ],
                      "trend": "Qua 3 lượt làm, kết quả ổn định với độ lệch 9,7 điểm %%; chưa đủ lượt làm để đánh giá xu hướng."
                    }
                    """.formatted(AnalysisFixtures.TOAN_ID, AnalysisFixtures.VAN_ID);
            provider.expectKey(key).chatReply(mixedReply, "gpt-6.1-terra", 260, 110);
            AiTaskTestSupport.configureMain(
                    jdbc, secretCipher, true, 1L, ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS, provider.baseUrl(), "gpt-6.1-terra", key);

            mockMvc.perform(post("/api/v1/me/practice-analysis/commentary")
                            .param("kind", "HSA")
                            .param("range", "D90")
                            .with(AttemptTestFixtures.asExamUser(student, "ac113a-mixed-whole-exam")))
                    .andExpect(status().isOk());
            assertThat(worker.drainAll()).isEqualTo(1);

            String requestBody = provider.lastRequest().bodyAsText();
            assertThat(requestBody)
                    .contains("\\\"mode\\\":\\\"STANDARD\\\"")
                    .contains("\\\"preliminaryTargets\\\"")
                    .doesNotContain("\\\"missingUnits\\\"");

            MvcResult getRes = mockMvc.perform(get("/api/v1/me/practice-analysis/commentary")
                            .param("kind", "HSA")
                            .param("range", "D90")
                            .with(AttemptTestFixtures.asExamUser(student, "ac113a-mixed-whole-exam")))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode root = objectMapper.readTree(getRes.getResponse().getContentAsString());
            assertThat(root.at("/state/kind").asText()).isEqualTo("Ready");
            assertThat(root.at("/state/output/content/preliminary").isMissingNode()).isTrue();
            assertThat(root.at("/state/output/content/strengths")).hasSize(1);
            assertThat(root.at("/state/output/content/preliminaryNotes")).hasSize(1);
            assertThat(root.at("/state/output/content/preliminaryNotes/0/targetId").asText())
                    .isEqualTo(AnalysisFixtures.VAN_ID.toString());
            assertThat(root.at("/state/output/content/preliminaryNotes/0/group").asText()).isEqualTo("LOWER");
            assertThat(root.at("/state/output/content/preliminaryNotes/0/evidence").asText())
                    .isEqualTo("Đúng 4/10 câu (40%), sai 6 câu, qua 1 lượt làm trong 90 ngày");
        }
    }

    private static AnalysisBasis copyBasisWith(
            AnalysisBasis base,
            LevelSummary scopeLevel,
            ExamLevelSummary examLevel,
            List<QuestionTypeSummary> questionTypeStats,
            List<DifficultySummary> difficultyStats,
            StabilitySummary stability,
            TrendSummary trend,
            PracticePlanSummary practicePlan) {
        return new AnalysisBasis(
                base.analysisRunId(), base.ruleVersion(), base.inputDigest(), base.scope(),
                base.rangeFrom(), base.computedAt(), base.attemptCount(), base.countableCount(),
                base.answeredCount(), base.correctCount(), base.partialCount(), base.wrongCount(),
                base.blankCount(), base.completionRate(), base.accuracyRate(),
                base.hasStrengthWeaknessBenefit(), base.crossSubjectPriorityEnabled(),
                base.scopeLabel(), base.examVersions(), base.strands(),
                base.focusTargets(), base.strengthTargets(), base.validBasisItems(),
                base.reviewableAttemptIds(),
                scopeLevel, examLevel, questionTypeStats, difficultyStats, stability, trend, practicePlan,
                base.mode(), base.preliminaryTargets(), base.missingUnits());
    }

    private static AnalysisBasis copyBasisWithR25(
            AnalysisBasis base,
            AnalysisMode mode,
            List<PreliminaryTarget> preliminaryTargets,
            List<MissingUnit> missingUnits) {
        return new AnalysisBasis(
                base.analysisRunId(), base.ruleVersion(), base.inputDigest(), base.scope(),
                base.rangeFrom(), base.computedAt(), base.attemptCount(), base.countableCount(),
                base.answeredCount(), base.correctCount(), base.partialCount(), base.wrongCount(),
                base.blankCount(), base.completionRate(), base.accuracyRate(),
                base.hasStrengthWeaknessBenefit(), base.crossSubjectPriorityEnabled(),
                base.scopeLabel(), base.examVersions(), base.strands(),
                base.focusTargets(), base.strengthTargets(), base.validBasisItems(),
                base.reviewableAttemptIds(),
                base.scopeLevel(), base.examLevel(), base.questionTypeStats(), base.difficultyStats(),
                base.stability(), base.trend(), base.practicePlan(),
                mode, preliminaryTargets, missingUnits);
    }
}
