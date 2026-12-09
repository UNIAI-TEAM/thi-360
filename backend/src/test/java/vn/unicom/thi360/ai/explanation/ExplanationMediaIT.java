package vn.unicom.thi360.ai.explanation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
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
import vn.unicom.thi360.ai.domain.ConnectionMode;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.support.FakeAiProvider.RecordedRequest;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.questionbank.domain.QuestionAssetKind;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class ExplanationMediaIT extends AbstractIntegrationTest {

    private static final String VALID_WRONG_JSON =
            "{\"outcome\":\"WRONG\",\"whyCorrect\":\"Đáp án đúng theo dữ kiện ảnh và âm thanh.\",\"whyChosenWrong\":\"Phương án bạn chọn không khớp dữ kiện.\",\"contentConflict\":{\"present\":false}}";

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

    @BeforeEach
    void setUp() {
        specRegistry.register(explanationTaskSpec);
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
        fixtures = new ExplanationTestSupport(
                jdbcTemplate, objectMapper, grantService, entitlementPort, assetRepository, objectStorage);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
    }

    @Test
    void ac3_fourSituationsAndPdfReturn409WithZeroCallsWhenUnsupported_andAllowCachedOrPublishedWhenSubModelsOff()
            throws Exception {
        try (FakeAiProvider mainProvider = new FakeAiProvider();
                FakeAiProvider sttProvider = new FakeAiProvider()) {
            mainProvider.expectKey("sk-test-m3-main").chatReply(VALID_WRONG_JSON, "gpt-6.1-terra", 50, 20);
            sttProvider.expectKey("sk-test-m3-stt").elevenLabsReply("Library opens at nine.", "scribe_v2", 3);

            AiTaskTestSupport.configureMain(
                    jdbcTemplate, secretCipher, true, 1L, ProviderKind.CUSTOM, ApiStyle.CHAT_COMPLETIONS,
                    mainProvider.baseUrl(), "gpt-6.1-terra", "sk-test-m3-main");
            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate, secretCipher, ConnectionRole.VISION, false, ConnectionMode.SHARED,
                    null, null, null, null, null);
            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate, secretCipher, ConnectionRole.STT, false, ConnectionMode.OWN,
                    null, null, null, null, null);

            UUID student = fixtures.createStudent("aix-m3");
            byte[] imgBytes = AiTaskTestSupport.readTestResource("ai/probe/vision-probe.png");
            byte[] wavBytes = AiTaskTestSupport.readTestResource("ai/audio/silence-3s.wav");
            UUID imgId = fixtures.saveAsset(student, QuestionAssetKind.IMAGE, "fig.png", "image/png", imgBytes, true);
            UUID audioId = fixtures.saveAsset(student, QuestionAssetKind.ATTACHMENT, "clip.wav", "audio/wav", wavBytes, true);
            UUID pdfId = fixtures.saveAsset(
                    student, QuestionAssetKind.ATTACHMENT, "doc.pdf", "application/pdf", "%PDF-1.4".getBytes(StandardCharsets.UTF_8), true);

            UUID qImg = fixtures.insertQuestion(
                    "AIX-M3-IMG", QuestionType.SINGLE_CHOICE, null, null, 1,
                    fixtures.singleChoiceSnapshot(
                            "<p>Xem hình <img data-asset-id=\"" + imgId + "\"/></p>",
                            "<p>Lời giải</p>",
                            List.of(
                                    Map.of("id", "a", "content", "<p>5</p>", "correct", true),
                                    Map.of("id", "b", "content", "<p>6</p>", "correct", false)),
                            List.of()));
            UUID qImgAndAudio = fixtures.insertQuestion(
                    "AIX-M3-BOTH", QuestionType.SINGLE_CHOICE, null, null, 1,
                    fixtures.singleChoiceSnapshot(
                            "<p>Hình và nghe <img data-asset-id=\"" + imgId + "\"/></p>",
                            "<p>Lời giải</p>",
                            List.of(
                                    Map.of("id", "a", "content", "<p>5</p>", "correct", true),
                                    Map.of("id", "b", "content", "<p>6</p>", "correct", false)),
                            List.of(audioId)));
            UUID qPdf = fixtures.insertQuestion(
                    "AIX-M3-PDF", QuestionType.SINGLE_CHOICE, null, null, 1,
                    fixtures.singleChoiceSnapshot(
                            "<p>Đọc tài liệu</p>",
                            "<p>Lời giải</p>",
                            List.of(
                                    Map.of("id", "a", "content", "<p>5</p>", "correct", true),
                                    Map.of("id", "b", "content", "<p>6</p>", "correct", false)),
                            List.of(pdfId)));

            var attempt = fixtures.createAttempt(student, true, "SCORED");
            UUID itemImg = fixtures.insertAttemptItem(
                    attempt, null, 1, 1, qImg, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                    Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "WRONG", Map.of("selectedOptionId", "b"));
            UUID itemBoth = fixtures.insertAttemptItem(
                    attempt, null, 2, 2, qImgAndAudio, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                    Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "WRONG", Map.of("selectedOptionId", "b"));
            UUID itemPdf = fixtures.insertAttemptItem(
                    attempt, null, 3, 3, qPdf, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                    Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "WRONG", Map.of("selectedOptionId", "b"));

            mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attempt.attemptId())
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].state.kind").value("MediaUnsupported"))
                    .andExpect(jsonPath("$.items[1].state.kind").value("MediaUnsupported"))
                    .andExpect(jsonPath("$.items[2].state.kind").value("MediaUnsupported"));

            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), itemImg)
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("AI_MEDIA_NOT_SUPPORTED"));
            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), itemPdf)
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("AI_MEDIA_NOT_SUPPORTED"));
            assertThat(mainProvider.requestCount()).isZero();
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai.task", Integer.class)).isZero();

            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate, secretCipher, ConnectionRole.VISION, true, ConnectionMode.SHARED,
                    null, null, null, "gpt-6.1-terra", null);
            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), itemBoth)
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("AI_MEDIA_NOT_SUPPORTED"));
            assertThat(mainProvider.requestCount()).isZero();

            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), itemImg)
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.kind").value("Generating"));
            worker.drainAll();
            assertThat(mainProvider.requestCount()).isEqualTo(2);

            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate, secretCipher, ConnectionRole.VISION, false, ConnectionMode.SHARED,
                    null, null, null, null, null);
            AiTaskTestSupport.configureMain(
                    jdbcTemplate, secretCipher, false, 2L, ProviderKind.CUSTOM, ApiStyle.CHAT_COMPLETIONS,
                    mainProvider.baseUrl(), "gpt-6.1-terra", "sk-test-m3-main");
            mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attempt.attemptId())
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].state.kind").value("Ready"));

            AiTaskTestSupport.configureMain(
                    jdbcTemplate, secretCipher, true, 3L, ProviderKind.CUSTOM, ApiStyle.CHAT_COMPLETIONS,
                    mainProvider.baseUrl(), "gpt-6.1-terra", "sk-test-m3-main");
            mainProvider.clearRequests();
            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), itemImg)
                            .header("Accept-Language", "en")
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.kind").value("Generating"));
            worker.drainAll();
            assertThat(mainProvider.requestCount()).isEqualTo(1);
            assertThat(mainProvider.lastRequest().bodyAsText()).doesNotContain("image_url");
        }
    }

    @Test
    void ac11_ac28_twoLearnersConcurrentViEnDeduplicateSubModels_placeOptionImageUnderShuffledLabelA_andThirdLearnerMakesZeroSubCalls()
            throws Exception {
        try (FakeAiProvider mainProvider = new FakeAiProvider();
                FakeAiProvider visionProvider = new FakeAiProvider();
                FakeAiProvider sttProvider = new FakeAiProvider()) {
            mainProvider.expectKey("sk-test-28-main").chatReply(VALID_WRONG_JSON, "gpt-6.1-terra", 80, 30);
            visionProvider.expectKey("sk-test-28-vis").chatReply("Diagram showing x equals 5", "gpt-6.1-terra", 30, 10);
            sttProvider.expectKey("sk-test-28-stt").elevenLabsReply("Audio transcript of listening set.", "scribe_v2", 3);

            AiTaskTestSupport.configureMain(
                    jdbcTemplate, secretCipher, true, 1L, ProviderKind.CUSTOM, ApiStyle.CHAT_COMPLETIONS,
                    mainProvider.baseUrl(), "gpt-6.1-terra", "sk-test-28-main");
            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate, secretCipher, ConnectionRole.VISION, true, ConnectionMode.OWN,
                    ProviderKind.CUSTOM, ApiStyle.CHAT_COMPLETIONS, visionProvider.baseUrl(), "gpt-6.1-terra", "sk-test-28-vis");
            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate, secretCipher, ConnectionRole.STT, true, ConnectionMode.OWN,
                    ProviderKind.ELEVENLABS, null, sttProvider.rootUrl(), "scribe_v2", "sk-test-28-stt");

            UUID studentA = fixtures.createStudent("aix-28-a");
            UUID studentB = fixtures.createStudent("aix-28-b");
            UUID studentC = fixtures.createStudent("aix-28-c");

            byte[] optImgBytes = AiTaskTestSupport.readTestResource("ai/probe/vision-probe.png");
            byte[] solImgBytes = new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 11, 22, 33};
            byte[] attImgBytes = new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 44, 55, 66};
            byte[] siblingImgBytes = new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 77, 88, 99};
            byte[] mp3Bytes = AiTaskTestSupport.readTestResource("ai/audio/silence-3s.wav");

            UUID parentAudio = fixtures.saveAsset(studentA, QuestionAssetKind.ATTACHMENT, "secret-parent-path.wav", "audio/wav", mp3Bytes, true);
            UUID optImg = fixtures.saveAsset(studentA, QuestionAssetKind.IMAGE, "opt-c.png", "image/png", optImgBytes, true);
            UUID solImg = fixtures.saveAsset(studentA, QuestionAssetKind.IMAGE, "sol.png", "image/png", solImgBytes, true);
            UUID attImg = fixtures.saveAsset(studentA, QuestionAssetKind.ATTACHMENT, "att.png", "image/png", attImgBytes, true);
            UUID siblingImg = fixtures.saveAsset(studentA, QuestionAssetKind.IMAGE, "sib.png", "image/png", siblingImgBytes, true);

            UUID parentQ = fixtures.insertQuestion(
                    "AIX-28-SET", QuestionType.QUESTION_SET, null, null, 1,
                    fixtures.questionSetSnapshot("<p>Nghe đoạn hội thoại</p>", "<p>Ngữ liệu chung</p>", List.of(parentAudio)));
            UUID childQ = fixtures.insertQuestion(
                    "AIX-28-C1", QuestionType.SINGLE_CHOICE, parentQ, 1, 1,
                    fixtures.singleChoiceSnapshot(
                            "<p>Câu con 1</p>",
                            "<p>Lời giải chi tiết <img data-asset-id=\"" + solImg + "\"/></p>",
                            List.of(
                                    Map.of("id", "origA", "content", "<p>Đáp án gốc A</p>", "correct", true),
                                    Map.of("id", "origB", "content", "<p>Đáp án gốc B</p>", "correct", false),
                                    Map.of("id", "origC", "content", "<p>Đáp án gốc C <img data-asset-id=\"" + optImg + "\"/></p>", "correct", false)),
                            List.of(attImg)));
            UUID siblingQ = fixtures.insertQuestion(
                    "AIX-28-C2", QuestionType.SINGLE_CHOICE, parentQ, 2, 1,
                    fixtures.singleChoiceSnapshot(
                            "<p>Câu anh em <img data-asset-id=\"" + siblingImg + "\"/></p>",
                            "<p>Lời giải anh em</p>",
                            List.of(Map.of("id", "s1", "content", "<p>S1</p>", "correct", true)),
                            List.of()));

            List<String> shuffled = List.of("origC", "origB", "origA");
            var attA = fixtures.createAttempt(studentA, true, "SCORED");
            UUID parentItemA = fixtures.insertAttemptItem(attA, null, 1, null, parentQ, 1, QuestionType.QUESTION_SET, null, true, null, "WRONG", Map.of());
            UUID childItemA = fixtures.insertAttemptItem(attA, parentItemA, 2, 1, childQ, 1, QuestionType.SINGLE_CHOICE, shuffled, true,
                    Map.of("type", "SINGLE_CHOICE", "optionId", "origC"), "WRONG", Map.of("selectedOptionId", "origC"));
            fixtures.insertAttemptItem(attA, parentItemA, 3, 2, siblingQ, 1, QuestionType.SINGLE_CHOICE, List.of("s1"), true,
                    Map.of("type", "SINGLE_CHOICE", "optionId", "s1"), "CORRECT", Map.of("selectedOptionId", "s1"));

            var attB = fixtures.createAttempt(studentB, true, "SCORED");
            UUID parentItemB = fixtures.insertAttemptItem(attB, null, 1, null, parentQ, 1, QuestionType.QUESTION_SET, null, true, null, "WRONG", Map.of());
            UUID childItemB = fixtures.insertAttemptItem(attB, parentItemB, 2, 1, childQ, 1, QuestionType.SINGLE_CHOICE, shuffled, true,
                    Map.of("type", "SINGLE_CHOICE", "optionId", "origC"), "WRONG", Map.of("selectedOptionId", "origC"));

            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attA.attemptId(), childItemA)
                            .header("Accept-Language", "vi")
                            .with(fixtures.asStudent(studentA)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.kind").value("Generating"));
            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attB.attemptId(), childItemB)
                            .header("Accept-Language", "en")
                            .with(fixtures.asStudent(studentB)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.kind").value("Generating"));

            worker.drainAll();

            assertThat(visionProvider.requestCount()).isEqualTo(3);
            assertThat(sttProvider.requestCount()).isEqualTo(1);
            assertThat(mainProvider.requestCount()).isEqualTo(2);

            String siblingB64 = Base64.getEncoder().encodeToString(siblingImgBytes);
            String optB64 = Base64.getEncoder().encodeToString(optImgBytes);
            String solB64 = Base64.getEncoder().encodeToString(solImgBytes);
            String attB64 = Base64.getEncoder().encodeToString(attImgBytes);
            List<String> visionBodies = visionProvider.requests().stream().map(RecordedRequest::bodyAsText).toList();
            assertThat(visionBodies).anyMatch(b -> b.contains(optB64));
            assertThat(visionBodies).anyMatch(b -> b.contains(solB64));
            assertThat(visionBodies).anyMatch(b -> b.contains(attB64));
            assertThat(visionBodies).noneMatch(b -> b.contains(siblingB64));
            assertThat(visionBodies).noneMatch(b -> b.contains("/api/v1/admin/question-assets"));
            assertThat(sttProvider.lastRequest().bodyAsText()).doesNotContain("secret-parent-path");

            for (RecordedRequest mainReq : mainProvider.requests()) {
                String body = mainReq.bodyAsText();
                assertThat(body)
                        .doesNotContain("image_url")
                        .doesNotContain("input_image")
                        .doesNotContain("/api/v1/")
                        .contains("Audio transcript of listening set.")
                        .contains("- A: Đáp án gốc C")
                        .contains("Diagram showing x equals 5");
            }

            var attC = fixtures.createAttempt(studentC, true, "SCORED");
            UUID parentItemC = fixtures.insertAttemptItem(attC, null, 1, null, parentQ, 1, QuestionType.QUESTION_SET, null, true, null, "WRONG", Map.of());
            UUID childItemC = fixtures.insertAttemptItem(attC, parentItemC, 2, 1, childQ, 1, QuestionType.SINGLE_CHOICE, shuffled, true,
                    Map.of("type", "SINGLE_CHOICE", "optionId", "origC"), "WRONG", Map.of("selectedOptionId", "origC"));
            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attC.attemptId(), childItemC)
                            .with(fixtures.asStudent(studentC)))
                    .andExpect(status().isOk());
            worker.drainAll();

            assertThat(visionProvider.requestCount()).isEqualTo(3);
            assertThat(sttProvider.requestCount()).isEqualTo(1);
            assertThat(mainProvider.requestCount()).isEqualTo(3);
        }
    }

    @Test
    void ac12_ac28c_listeningQuestionTwoVersionsReceiveDistinctAudioBytesAndSeparateTranscripts() throws Exception {
        try (FakeAiProvider mainProvider = new FakeAiProvider();
                FakeAiProvider sttProvider = new FakeAiProvider()) {
            mainProvider.expectKey("sk-test-28c-main").chatReply(VALID_WRONG_JSON, "gpt-6.1-terra", 40, 20);
            sttProvider
                    .expectKey("sk-test-28c-stt")
                    .enqueueRawResponse(200, "{\"text\":\"Transcript version X\",\"language_code\":\"eng\"}")
                    .enqueueRawResponse(200, "{\"text\":\"Transcript version Y\",\"language_code\":\"eng\"}");

            AiTaskTestSupport.configureMain(
                    jdbcTemplate, secretCipher, true, 1L, ProviderKind.CUSTOM, ApiStyle.CHAT_COMPLETIONS,
                    mainProvider.baseUrl(), "gpt-6.1-terra", "sk-test-28c-main");
            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate, secretCipher, ConnectionRole.STT, true, ConnectionMode.OWN,
                    ProviderKind.ELEVENLABS, null, sttProvider.rootUrl(), "scribe_v2", "sk-test-28c-stt");

            UUID student = fixtures.createStudent("aix-28c");
            byte[] audioX = "FAKE-AUDIO-BYTES-VERSION-X-11111".getBytes(StandardCharsets.UTF_8);
            byte[] audioY = "FAKE-AUDIO-BYTES-VERSION-Y-22222".getBytes(StandardCharsets.UTF_8);
            UUID audioXId = fixtures.saveAsset(student, QuestionAssetKind.ATTACHMENT, "v1.mp3", "audio/mpeg", audioX, true);
            UUID audioYId = fixtures.saveAsset(student, QuestionAssetKind.ATTACHMENT, "v2.mp3", "audio/mpeg", audioY, true);

            UUID parentQ = fixtures.insertQuestion(
                    "AIX-28C-SET", QuestionType.QUESTION_SET, null, null, 1,
                    fixtures.questionSetSnapshot("<p>Listening v1</p>", "<p>Passage v1</p>", List.of(audioXId)));
            fixtures.insertQuestionVersion(
                    parentQ, 2,
                    fixtures.questionSetSnapshot("<p>Listening v2</p>", "<p>Passage v2</p>", List.of(audioYId)));

            UUID childQ = fixtures.insertQuestion(
                    "AIX-28C-C1", QuestionType.SINGLE_CHOICE, parentQ, 1, 1,
                    fixtures.singleChoiceSnapshot(
                            "<p>Question</p>", "<p>Sol</p>",
                            List.of(
                                    Map.of("id", "a", "content", "<p>A</p>", "correct", true),
                                    Map.of("id", "b", "content", "<p>B</p>", "correct", false)),
                            List.of()));
            fixtures.insertQuestionVersion(
                    childQ, 2,
                    fixtures.singleChoiceSnapshot(
                            "<p>Question</p>", "<p>Sol</p>",
                            List.of(
                                    Map.of("id", "a", "content", "<p>A</p>", "correct", true),
                                    Map.of("id", "b", "content", "<p>B</p>", "correct", false)),
                            List.of()));

            var att1 = fixtures.createAttempt(student, true, "SCORED");
            UUID p1 = fixtures.insertAttemptItem(att1, null, 1, null, parentQ, 1, QuestionType.QUESTION_SET, null, true, null, "WRONG", Map.of());
            UUID c1 = fixtures.insertAttemptItem(att1, p1, 2, 1, childQ, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                    Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "WRONG", Map.of("selectedOptionId", "b"));

            var att2 = fixtures.createAttempt(student, true, "SCORED");
            UUID p2 = fixtures.insertAttemptItem(att2, null, 1, null, parentQ, 2, QuestionType.QUESTION_SET, null, true, null, "WRONG", Map.of());
            UUID c2 = fixtures.insertAttemptItem(att2, p2, 2, 1, childQ, 2, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                    Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "WRONG", Map.of("selectedOptionId", "b"));

            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", att1.attemptId(), c1)
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk());
            worker.drainAll();

            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", att2.attemptId(), c2)
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk());
            worker.drainAll();

            assertThat(sttProvider.requestCount()).isEqualTo(2);
            assertThat(sttProvider.requests().get(0).bodyAsText()).contains("FAKE-AUDIO-BYTES-VERSION-X-11111");
            assertThat(sttProvider.requests().get(1).bodyAsText()).contains("FAKE-AUDIO-BYTES-VERSION-Y-22222");
            assertThat(mainProvider.requests().get(0).bodyAsText()).contains("Transcript version X");
            assertThat(mainProvider.requests().get(1).bodyAsText()).contains("Transcript version Y");
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT COUNT(*) FROM ai.media_text WHERE kind = 'AUDIO_TRANSCRIPT'", Integer.class))
                    .isEqualTo(2);
        }
    }

    @Test
    void ac13_ac28a_visionFails3TimesWhileSttSucceeds_retryCallsOnlyVision_andMissingImageFailsSourceUnavailableWithZeroCalls()
            throws Exception {
        try (FakeAiProvider mainProvider = new FakeAiProvider();
                FakeAiProvider visionProvider = new FakeAiProvider();
                FakeAiProvider sttProvider = new FakeAiProvider()) {
            mainProvider.expectKey("sk-test-28a-main").chatReply(VALID_WRONG_JSON, "gpt-6.1-terra", 40, 20);
            visionProvider
                    .expectKey("sk-test-28a-vis")
                    .enqueueError(503, "unavailable", "down 1")
                    .enqueueError(503, "unavailable", "down 2")
                    .enqueueError(503, "unavailable", "down 3")
                    .chatReply("Recovered image text", "gpt-6.1-terra", 20, 10);
            sttProvider.expectKey("sk-test-28a-stt").elevenLabsReply("Saved transcript", "scribe_v2", 3);

            AiTaskTestSupport.configureMain(
                    jdbcTemplate, secretCipher, true, 1L, ProviderKind.CUSTOM, ApiStyle.CHAT_COMPLETIONS,
                    mainProvider.baseUrl(), "gpt-6.1-terra", "sk-test-28a-main");
            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate, secretCipher, ConnectionRole.VISION, true, ConnectionMode.OWN,
                    ProviderKind.CUSTOM, ApiStyle.CHAT_COMPLETIONS, visionProvider.baseUrl(), "gpt-6.1-terra", "sk-test-28a-vis");
            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate, secretCipher, ConnectionRole.STT, true, ConnectionMode.OWN,
                    ProviderKind.ELEVENLABS, null, sttProvider.rootUrl(), "scribe_v2", "sk-test-28a-stt");

            UUID student = fixtures.createStudent("aix-28a");
            UUID imgId = fixtures.saveAsset(
                    student, QuestionAssetKind.IMAGE, "fig.png", "image/png",
                    AiTaskTestSupport.readTestResource("ai/probe/vision-probe.png"), true);
            UUID audioId = fixtures.saveAsset(
                    student, QuestionAssetKind.ATTACHMENT, "clip.wav", "audio/wav",
                    AiTaskTestSupport.readTestResource("ai/audio/silence-3s.wav"), true);
            UUID missingImgId = fixtures.saveAsset(
                    student, QuestionAssetKind.IMAGE, "missing.png", "image/png", new byte[] {1, 2, 3}, false);

            UUID qBoth = fixtures.insertQuestion(
                    "AIX-28A-BOTH", QuestionType.SINGLE_CHOICE, null, null, 1,
                    fixtures.singleChoiceSnapshot(
                            "<p>Hình <img data-asset-id=\"" + imgId + "\"/></p>", "<p>Sol</p>",
                            List.of(
                                    Map.of("id", "a", "content", "<p>A</p>", "correct", true),
                                    Map.of("id", "b", "content", "<p>B</p>", "correct", false)),
                            List.of(audioId)));
            UUID qMissing = fixtures.insertQuestion(
                    "AIX-28A-MISS", QuestionType.SINGLE_CHOICE, null, null, 1,
                    fixtures.singleChoiceSnapshot(
                            "<p>Ảnh mất <img data-asset-id=\"" + missingImgId + "\"/></p>", "<p>Sol</p>",
                            List.of(
                                    Map.of("id", "a", "content", "<p>A</p>", "correct", true),
                                    Map.of("id", "b", "content", "<p>B</p>", "correct", false)),
                            List.of()));

            var attempt = fixtures.createAttempt(student, true, "SCORED");
            UUID itemBoth = fixtures.insertAttemptItem(attempt, null, 1, 1, qBoth, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                    Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "WRONG", Map.of("selectedOptionId", "b"));
            UUID itemMissing = fixtures.insertAttemptItem(attempt, null, 2, 2, qMissing, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                    Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "WRONG", Map.of("selectedOptionId", "b"));

            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), itemBoth)
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk());
            worker.drainAll();

            assertThat(visionProvider.requestCount()).isEqualTo(3);
            assertThat(sttProvider.requestCount()).isEqualTo(1);
            assertThat(mainProvider.requestCount()).isZero();
            mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attempt.attemptId())
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].state.kind").value("Failed"))
                    .andExpect(jsonPath("$.items[0].state.failure").value("PROVIDER_UNAVAILABLE"));
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT COUNT(*) FROM ai.media_text WHERE kind = 'AUDIO_TRANSCRIPT'", Integer.class))
                    .isEqualTo(1);

            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), itemBoth)
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.kind").value("Generating"));
            worker.drainAll();

            assertThat(visionProvider.requestCount()).isEqualTo(4);
            assertThat(sttProvider.requestCount()).isEqualTo(1);
            assertThat(mainProvider.requestCount()).isEqualTo(1);

            int prevVision = visionProvider.requestCount();
            int prevMain = mainProvider.requestCount();
            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), itemMissing)
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk());
            worker.drainAll();

            assertThat(visionProvider.requestCount()).isEqualTo(prevVision);
            assertThat(mainProvider.requestCount()).isEqualTo(prevMain);
            mockMvc.perform(get("/api/v1/me/attempts/{id}/ai-explanations", attempt.attemptId())
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[1].state.kind").value("Failed"))
                    .andExpect(jsonPath("$.items[1].state.failure").value("SOURCE_UNAVAILABLE"));
        }
    }

    @Test
    void ac14_ac10f_mainChatWithOwnResponsesVisionSendsInputImageToResponses_andSharedVisionSendsImageUrlToChat()
            throws Exception {
        try (FakeAiProvider mainProvider = new FakeAiProvider();
                FakeAiProvider visionResponsesProvider = new FakeAiProvider()) {
            mainProvider
                    .expectKey("sk-test-10f-main")
                    .chatReply(VALID_WRONG_JSON, "gpt-6.1-terra", 50, 20)
                    .responsesReply(VALID_WRONG_JSON, "gpt-6.1-terra", 55, 25)
                    .transcriptionReply("Shared STT audio text", "whisper-1", FakeAiProvider.TranscriptionUsageMode.NONE, null, null, 3);
            visionResponsesProvider
                    .expectKey("sk-test-10f-vis")
                    .responsesReply("Vision via responses endpoint", "gpt-6.1-terra", 25, 10);

            AiTaskTestSupport.configureMain(
                    jdbcTemplate, secretCipher, true, 1L, ProviderKind.CUSTOM, ApiStyle.CHAT_COMPLETIONS,
                    mainProvider.baseUrl(), "gpt-6.1-terra", "sk-test-10f-main");
            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate, secretCipher, ConnectionRole.VISION, true, ConnectionMode.OWN,
                    ProviderKind.CUSTOM, ApiStyle.RESPONSES, visionResponsesProvider.baseUrl(), "gpt-6.1-terra", "sk-test-10f-vis");

            UUID student = fixtures.createStudent("aix-10f");
            UUID img1 = fixtures.saveAsset(
                    student, QuestionAssetKind.IMAGE, "fig1.png", "image/png",
                    AiTaskTestSupport.readTestResource("ai/probe/vision-probe.png"), true);
            UUID img2 = fixtures.saveAsset(
                    student, QuestionAssetKind.IMAGE, "fig2.png", "image/png",
                    new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 1, 2, 3, 4, 5}, true);
            UUID audio1 = fixtures.saveAsset(
                    student, QuestionAssetKind.ATTACHMENT, "clip.wav", "audio/wav",
                    AiTaskTestSupport.readTestResource("ai/audio/silence-3s.wav"), true);

            UUID q1 = fixtures.insertQuestion(
                    "AIX-10F-1", QuestionType.SINGLE_CHOICE, null, null, 1,
                    fixtures.singleChoiceSnapshot(
                            "<p>Ảnh 1 <img data-asset-id=\"" + img1 + "\"/></p>", "<p>Sol</p>",
                            List.of(
                                    Map.of("id", "a", "content", "<p>A</p>", "correct", true),
                                    Map.of("id", "b", "content", "<p>B</p>", "correct", false)),
                            List.of()));
            UUID q2 = fixtures.insertQuestion(
                    "AIX-10F-2", QuestionType.SINGLE_CHOICE, null, null, 1,
                    fixtures.singleChoiceSnapshot(
                            "<p>Ảnh 2 <img data-asset-id=\"" + img2 + "\"/></p>", "<p>Sol</p>",
                            List.of(
                                    Map.of("id", "a", "content", "<p>A</p>", "correct", true),
                                    Map.of("id", "b", "content", "<p>B</p>", "correct", false)),
                            List.of()));
            UUID q3 = fixtures.insertQuestion(
                    "AIX-10F-3", QuestionType.SINGLE_CHOICE, null, null, 1,
                    fixtures.singleChoiceSnapshot(
                            "<p>Nghe</p>", "<p>Sol</p>",
                            List.of(
                                    Map.of("id", "a", "content", "<p>A</p>", "correct", true),
                                    Map.of("id", "b", "content", "<p>B</p>", "correct", false)),
                            List.of(audio1)));

            var attempt = fixtures.createAttempt(student, true, "SCORED");
            UUID item1 = fixtures.insertAttemptItem(attempt, null, 1, 1, q1, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                    Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "WRONG", Map.of("selectedOptionId", "b"));
            UUID item2 = fixtures.insertAttemptItem(attempt, null, 2, 2, q2, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                    Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "WRONG", Map.of("selectedOptionId", "b"));
            UUID item3 = fixtures.insertAttemptItem(attempt, null, 3, 3, q3, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                    Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "WRONG", Map.of("selectedOptionId", "b"));

            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), item1)
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk());
            worker.drainAll();

            assertThat(visionResponsesProvider.requestCount()).isEqualTo(1);
            assertThat(visionResponsesProvider.lastRequest().path()).isEqualTo("/v1/responses");
            assertThat(visionResponsesProvider.lastRequest().bodyAsText()).contains("\"input_image\"");
            assertThat(mainProvider.requestCount()).isEqualTo(1);
            assertThat(mainProvider.lastRequest().path()).isEqualTo("/v1/chat/completions");

            mainProvider.clearRequests();
            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate, secretCipher, ConnectionRole.VISION, true, ConnectionMode.SHARED,
                    null, null, null, "gpt-6.1-terra", null);

            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), item2)
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk());
            worker.drainAll();

            assertThat(mainProvider.requests())
                    .extracting(RecordedRequest::path)
                    .containsExactly("/v1/chat/completions", "/v1/chat/completions");
            assertThat(mainProvider.requests().get(0).bodyAsText()).contains("\"image_url\"");

            mainProvider.clearRequests();
            AiTaskTestSupport.configureMain(
                    jdbcTemplate, secretCipher, true, 2L, ProviderKind.CUSTOM, ApiStyle.RESPONSES,
                    mainProvider.baseUrl(), "gpt-6.1-terra", "sk-test-10f-main");
            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate, secretCipher, ConnectionRole.STT, true, ConnectionMode.SHARED,
                    null, null, null, "whisper-1", null);

            mockMvc.perform(post("/api/v1/me/attempts/{a}/ai-explanations/{i}", attempt.attemptId(), item3)
                            .with(fixtures.asStudent(student)))
                    .andExpect(status().isOk());
            worker.drainAll();

            assertThat(mainProvider.requests())
                    .extracting(RecordedRequest::path)
                    .containsExactly("/v1/audio/transcriptions", "/v1/responses");
        }
    }
}
