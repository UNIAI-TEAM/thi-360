package vn.unicom.thi360.mobilecontract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.explanation.ExplanationTaskSpec;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.application.task.TaskSpecRegistry;
import vn.unicom.thi360.ai.commentary.CommentaryTestSupport;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.explanation.ExplanationTestSupport;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.ItemSpec;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.KnowledgeChain;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.TopicQuotaSpec;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantLine;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderCommand;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.questionbank.domain.QuestionAssetKind;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AttemptTestFixtures.MutableClockConfig.class)
@TestPropertySource(properties = "thi360.operations.intake.queue-id=eb5ad7e8-80ba-4453-ad54-91dd3be84f66")
public class MobileAiFixturesIT extends AbstractIntegrationTest {

    public static final class Fixtures {
        public static final Set<String> SET = Set.of(
                "api/ai-explanations-200-creatable.json",
                "api/ai-explanations-200-generating.json",
                "api/ai-explanations-200-failed.json",
                "api/ai-explanations-200-ready.json",
                "api/ai-explanations-200-paused.json",
                "api/ai-explanations-200-paused-with-output.json",
                "api/ai-explanations-200-no-benefit.json",
                "api/ai-explanations-200-media-unsupported.json",
                "api/ai-explanations-200-under-review.json",
                "api/ai-explanation-post-200.json",
                "api/ai-explanation-post-403-no-benefit.json",
                "api/ai-explanation-post-409-media.json",
                "api/ai-output-view-204.json",
                "api/practice-analysis-200-exam.json",
                "api/practice-analysis-200-subject.json",
                "api/practice-analysis-200-no-attempts.json",
                "api/practice-analysis-200-partial.json",
                "api/practice-analysis-200-not-enough.json",
                "api/practice-commentary-200-ready.json",
                "api/practice-commentary-200-generating.json",
                "api/practice-commentary-200-updating.json",
                "api/practice-commentary-200-outdated-create.json",
                "api/practice-commentary-200-outdated-none.json",
                "api/practice-commentary-200-failed.json",
                "api/practice-commentary-200-failed-with-previous.json",
                "api/practice-commentary-200-no-benefit.json",
                "api/practice-commentary-200-paused.json");

        private Fixtures() {}
    }

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant NOW = ZonedDateTime.of(2026, 12, 9, 15, 0, 0, 0, VN).toInstant();
    private static final String TEST_API_KEY = "sk-test-mobile-contract-2300";

    private static final Set<String> EXPLANATION_DYNAMIC_FIELDS = Set.of("attemptId", "itemId", "id", "createdAt");
    private static final Set<String> ANALYSIS_DYNAMIC_FIELDS = Set.of(
            "analysisRunId",
            "topicItemId",
            "topicCode",
            "chapterItemId",
            "itemId",
            "attemptId",
            "questionId",
            "entitlementId",
            "examId",
            "targetId",
            "targetCode",
            "strandKey");
    private static final Set<String> COMMENTARY_DYNAMIC_FIELDS = Set.of("fingerprint", "id", "createdAt", "targetId");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MutableClock mutableClock;
    @Autowired private EntitlementGrantService grantService;
    @Autowired private EntitlementPort entitlementPort;
    @Autowired private QuestionAssetRepository assetRepository;
    @Autowired private ObjectStorage objectStorage;
    @Autowired private AiSecretCipher secretCipher;
    @Autowired private AiTaskWorker worker;
    @Autowired private TaskSpecRegistry specRegistry;
    @Autowired private ExplanationTaskSpec explanationTaskSpec;

    private ExplanationTestSupport expSupport;
    private CommentaryTestSupport.DbHelper commDb;
    private FakeAiProvider fakeProvider;
    private MobileFixtureCertifier certifier;
    private MobileContractSchema mobileSchema;
    private final List<UUID> extraOrders = new ArrayList<>();
    private final List<UUID> extraEntitlements = new ArrayList<>();
    private final List<UUID> extraCatalogNodes = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        specRegistry.register(explanationTaskSpec);
        mutableClock.setAt(NOW);
        AiTaskTestSupport.cleanAiRuntimeTables(jdbc);
        expSupport = new ExplanationTestSupport(
                jdbc, objectMapper, grantService, entitlementPort, assetRepository, objectStorage);
        commDb = new CommentaryTestSupport.DbHelper(jdbc);
        fakeProvider = new FakeAiProvider();
        fakeProvider.expectKey(TEST_API_KEY);
        configureMain(true, 1L);
        certifier = new MobileFixtureCertifier(objectMapper);
        mobileSchema = MobileContractSchema.load(
                MobileFixtureCertifier.contractsMobileDir().resolve("openapi-mobile.json"), objectMapper);
    }

    @AfterEach
    void tearDown() {
        if (fakeProvider != null) {
            fakeProvider.close();
        }
        for (UUID entId : extraEntitlements) {
            jdbc.update("DELETE FROM commerce.entitlement_usage WHERE grant_id IN (SELECT id FROM commerce.entitlement_grant WHERE entitlement_id = ?)", entId);
            jdbc.update("DELETE FROM commerce.entitlement_grant WHERE entitlement_id = ?", entId);
            jdbc.update("DELETE FROM commerce.entitlement WHERE id = ?", entId);
        }
        extraEntitlements.clear();
        for (UUID orderId : extraOrders) {
            jdbc.update("DELETE FROM commerce.purchase_order_item WHERE order_id = ?", orderId);
            jdbc.update("DELETE FROM commerce.purchase_order WHERE id = ?", orderId);
        }
        extraOrders.clear();
        if (commDb != null) {
            commDb.cleanup();
        }
        for (int i = extraCatalogNodes.size() - 1; i >= 0; i--) {
            jdbc.update("DELETE FROM catalog.catalog_item WHERE id = ?", extraCatalogNodes.get(i));
        }
        extraCatalogNodes.clear();
        if (expSupport != null) {
            expSupport.cleanup();
        }
        AiTaskTestSupport.cleanAiRuntimeTables(jdbc);
        mutableClock.reset();
    }

    @Test
    void certifiesAllMobileAiAndPracticeAnalysisFixturesAgainstRealBackendAndSchema() throws Exception {
        certifyExplanationAndOutputViewFixtures();
        certifyPracticeAnalysisFixtures();
        certifyCommentaryFixtures();
        certifier.assertCertifiedExactly(Fixtures.SET);
    }

    private void certifyExplanationAndOutputViewFixtures() throws Exception {
        UUID student = expSupport.createStudent("aix-mob-1");
        UUID textQ = expSupport.insertQuestion(
                "AIX-MOB-TEXT",
                QuestionType.SINGLE_CHOICE,
                null,
                null,
                1,
                expSupport.singleChoiceSnapshot(
                        "<p>Tính tổng \\(S = \\frac{n(n+1)}{2}\\) với \\(n = 10\\)</p>",
                        "<p>Thay \\(n = 10\\) vào công thức \\(\\frac{n(n+1)}{2}\\) được 55.</p>",
                        List.of(
                                Map.of("id", "a", "content", "<p>45</p>", "correct", false),
                                Map.of("id", "b", "content", "<p>55</p>", "correct", true)),
                        List.of()));
        UUID essayQ = expSupport.insertQuestion(
                "AIX-MOB-ESS",
                QuestionType.ESSAY,
                null,
                null,
                1,
                expSupport.essaySnapshot("<p>Trình bày cảm nhận</p>", "<p>Gợi ý lập luận</p>"));

        var attempt = expSupport.createAttempt(student, true, "SCORED");
        UUID item1 = expSupport.insertAttemptItem(
                attempt, null, 1, 1, textQ, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "a"), "WRONG", Map.of("selectedOptionId", "a"));
        expSupport.insertAttemptItem(
                attempt, null, 2, 2, textQ, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "CORRECT", Map.of("selectedOptionId", "b"));
        expSupport.insertAttemptItem(
                attempt, null, 3, 3, essayQ, 1, QuestionType.ESSAY, null, true, null, "BLANK", Map.of());

        MvcResult creatable = getExplanations(student, attempt.attemptId());
        certifyWithSchema(
                "api/ai-explanations-200-creatable.json",
                "listAttemptAiExplanations",
                200,
                creatable,
                EXPLANATION_DYNAMIC_FIELDS);

        MvcResult post200 = postExplanation(student, attempt.attemptId(), item1);
        certifyWithSchema("api/ai-explanation-post-200.json", "requestAttemptItemAiExplanation", 200, post200, Set.of());

        MvcResult generating = getExplanations(student, attempt.attemptId());
        certifyWithSchema(
                "api/ai-explanations-200-generating.json",
                "listAttemptAiExplanations",
                200,
                generating,
                EXPLANATION_DYNAMIC_FIELDS);

        fakeProvider.chatReply(
                """
                {
                  "outcome": "WRONG",
                  "whyCorrect": "Áp dụng công thức \\\\(\\\\frac{n(n+1)}{2}\\\\) với \\\\(n = 10\\\\), ta có \\\\(\\\\frac{10 \\\\cdot 11}{2} = 55\\\\).",
                  "whyChosenWrong": "45 là tổng của 9 số nguyên dương đầu tiên, thiếu số hạng thứ 10.",
                  "contentConflict": {"present": false}
                }
                """,
                "gpt-6.1-terra",
                120,
                55);
        assertThat(worker.drainAll()).isEqualTo(1);

        MvcResult ready = getExplanations(student, attempt.attemptId());
        certifyWithSchema(
                "api/ai-explanations-200-ready.json",
                "listAttemptAiExplanations",
                200,
                ready,
                EXPLANATION_DYNAMIC_FIELDS);

        UUID readyOutputId = UUID.fromString(
                objectMapper.readTree(ready.getResponse().getContentAsString(StandardCharsets.UTF_8))
                        .at("/items/0/state/output/id")
                        .asText());
        MvcResult view204 = mockMvc.perform(post("/api/v1/me/ai-outputs/{outputId}/view", readyOutputId)
                        .with(expSupport.asStudent(student)))
                .andExpect(content().bytes(new byte[0]))
                .andReturn();
        certifyWithSchema("api/ai-output-view-204.json", "recordAiOutputView", 204, view204, Set.of());

        configureMain(false, 2L);
        MvcResult pausedWithOutput = getExplanations(student, attempt.attemptId());
        certifyWithSchema(
                "api/ai-explanations-200-paused-with-output.json",
                "listAttemptAiExplanations",
                200,
                pausedWithOutput,
                EXPLANATION_DYNAMIC_FIELDS);

        var pausedAttempt = expSupport.createAttempt(student, true, "SCORED");
        expSupport.insertAttemptItem(
                pausedAttempt, null, 1, 1, textQ, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "CORRECT", Map.of("selectedOptionId", "b"));
        MvcResult paused = getExplanations(student, pausedAttempt.attemptId());
        certifyWithSchema(
                "api/ai-explanations-200-paused.json",
                "listAttemptAiExplanations",
                200,
                paused,
                EXPLANATION_DYNAMIC_FIELDS);

        configureMain(true, 3L);
        var failedAttempt = expSupport.createAttempt(student, true, "SCORED");
        UUID failedItem = expSupport.insertAttemptItem(
                failedAttempt, null, 1, 1, textQ, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "a"), "WRONG", Map.of("selectedOptionId", "a"));
        fakeProvider.enqueueError(500, "server_error", "upstream unavailable");
        fakeProvider.enqueueError(500, "server_error", "upstream unavailable");
        fakeProvider.enqueueError(500, "server_error", "upstream unavailable");
        postExplanation(student, failedAttempt.attemptId(), failedItem);
        assertThat(worker.drainAll()).isEqualTo(1);
        MvcResult failed = getExplanations(student, failedAttempt.attemptId());
        certifyWithSchema(
                "api/ai-explanations-200-failed.json",
                "listAttemptAiExplanations",
                200,
                failed,
                EXPLANATION_DYNAMIC_FIELDS);

        var conflictAttempt = expSupport.createAttempt(student, true, "SCORED");
        UUID conflictItem = expSupport.insertAttemptItem(
                conflictAttempt, null, 1, 1, textQ, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "CORRECT", Map.of("selectedOptionId", "b"));
        fakeProvider.chatReply(
                """
                {
                  "outcome": "CORRECT",
                  "basis": "Áp dụng công thức tổng cấp số cộng với n = 10.",
                  "contentConflict": {"present": true, "description": "Lời giải mẫu ghi nhầm kết quả 45 thay vì 55."}
                }
                """,
                "gpt-6.1-terra",
                110,
                48);
        postExplanation(student, conflictAttempt.attemptId(), conflictItem);
        assertThat(worker.drainAll()).isEqualTo(1);
        MvcResult underReview = getExplanations(student, conflictAttempt.attemptId());
        certifyWithSchema(
                "api/ai-explanations-200-under-review.json",
                "listAttemptAiExplanations",
                200,
                underReview,
                EXPLANATION_DYNAMIC_FIELDS);

        var noBenefitAttempt = expSupport.createAttempt(student, false, "SCORED");
        UUID noBenefitItem = expSupport.insertAttemptItem(
                noBenefitAttempt, null, 1, 1, textQ, 1, QuestionType.SINGLE_CHOICE, List.of("a", "b"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "b"), "CORRECT", Map.of("selectedOptionId", "b"));
        MvcResult noBenefit = getExplanations(student, noBenefitAttempt.attemptId());
        certifyWithSchema(
                "api/ai-explanations-200-no-benefit.json",
                "listAttemptAiExplanations",
                200,
                noBenefit,
                EXPLANATION_DYNAMIC_FIELDS);
        MvcResult post403 = postExplanation(student, noBenefitAttempt.attemptId(), noBenefitItem);
        certifyWithSchema(
                "api/ai-explanation-post-403-no-benefit.json",
                "requestAttemptItemAiExplanation",
                403,
                post403,
                Set.of("traceId"));

        UUID imageAsset = expSupport.saveAsset(
                student, QuestionAssetKind.IMAGE, "graph.png", "image/png", new byte[] {1, 2, 3, 4}, true);
        UUID imgQ = expSupport.insertQuestion(
                "AIX-MOB-IMG",
                QuestionType.SINGLE_CHOICE,
                null,
                null,
                1,
                expSupport.singleChoiceSnapshot(
                        "<p>Quan sát đồ thị <img data-asset-id=\"" + imageAsset + "\"/></p>",
                        "<p>Lời giải đồ thị</p>",
                        List.of(Map.of("id", "a", "content", "<p>Đúng</p>", "correct", true)),
                        List.of()));
        var mediaAttempt = expSupport.createAttempt(student, true, "SCORED");
        UUID mediaItem = expSupport.insertAttemptItem(
                mediaAttempt, null, 1, 1, imgQ, 1, QuestionType.SINGLE_CHOICE, List.of("a"), true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "a"), "CORRECT", Map.of("selectedOptionId", "a"));
        MvcResult mediaUnsupported = getExplanations(student, mediaAttempt.attemptId());
        certifyWithSchema(
                "api/ai-explanations-200-media-unsupported.json",
                "listAttemptAiExplanations",
                200,
                mediaUnsupported,
                EXPLANATION_DYNAMIC_FIELDS);
        MvcResult post409 = postExplanation(student, mediaAttempt.attemptId(), mediaItem);
        certifyWithSchema(
                "api/ai-explanation-post-409-media.json",
                "requestAttemptItemAiExplanation",
                409,
                post409,
                Set.of("traceId"));
    }

    private void certifyPracticeAnalysisFixtures() throws Exception {
        AnalysisFixtures analysis = commDb.analysis();

        UUID emptyStudent = analysis.createStudent("pa-mob-empty");
        MvcResult noAttempts = mockMvc.perform(get("/api/v1/me/practice-analysis")
                        .with(AttemptTestFixtures.asExamUser(emptyStudent, "learner-empty")))
                .andReturn();
        certifyWithSchema(
                "api/practice-analysis-200-no-attempts.json",
                "getPracticeAnalysis",
                200,
                noAttempts,
                ANALYSIS_DYNAMIC_FIELDS);

        UUID d08Student = analysis.createStudent("pa-mob-d08");
        KnowledgeChain csc = insertFixedKnowledgeChain(1, "CSC", "Đại số", "Cấp số cộng", "Tìm số hạng tổng quát");
        KnowledgeChain hamSo = insertFixedKnowledgeChain(2, "HS", "Giải tích", "Hàm số", "Đọc đồ thị hàm số");
        KnowledgeChain hinhHoc = insertFixedKnowledgeChain(3, "HH", "Hình học", "Hình học không gian", "Khoảng cách");
        KnowledgeChain docHieu = insertFixedKnowledgeChain(4, "DH", "Đọc hiểu", "Đọc hiểu văn bản", "Ngữ nghĩa từ ngữ");
        KnowledgeChain nghiLuan = insertFixedKnowledgeChain(5, "NL", "Nghị luận", "Nghị luận xã hội", "Luận điểm");
        KnowledgeChain vanHoc = insertFixedKnowledgeChain(6, "VH", "Văn học", "Tác phẩm văn học", "Nghệ thuật");

        UUID hsaFullExam = analysis.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "FULL", null, "HSA toàn bài · Đề số 01", Map.of());
        UUID hsaToanExam = analysis.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán · Luyện tập", Map.of());
        UUID hsaVanExam = analysis.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.VAN_ID, "HSA Văn · Luyện tập", Map.of());

        Instant t1 = ZonedDateTime.of(2026, 9, 26, 10, 0, 0, 0, VN).toInstant();
        Instant t2 = ZonedDateTime.of(2026, 10, 18, 10, 0, 0, 0, VN).toInstant();
        Instant t3 = ZonedDateTime.of(2026, 11, 2, 10, 0, 0, 0, VN).toInstant();
        Instant t4 = ZonedDateTime.of(2026, 11, 20, 10, 0, 0, 0, VN).toInstant();
        Instant t5 = ZonedDateTime.of(2026, 12, 1, 10, 0, 0, 0, VN).toInstant();
        Instant t6 = ZonedDateTime.of(2026, 12, 8, 10, 0, 0, 0, VN).toInstant();

        List<ItemSpec> a1Items = new ArrayList<>();
        addOutcomes(a1Items, AnalysisFixtures.TOAN_ID, csc.leafId(), t1, 3, 0, 5, 1);
        addOutcomes(a1Items, AnalysisFixtures.TOAN_ID, hamSo.leafId(), t1, 6, 0, 2, 1);
        addOutcomes(a1Items, AnalysisFixtures.TOAN_ID, hinhHoc.leafId(), t1, 3, 0, 5, 1);
        addOutcomes(a1Items, AnalysisFixtures.VAN_ID, docHieu.leafId(), t1, 1, 0, 5, 0);
        addOutcomes(a1Items, AnalysisFixtures.VAN_ID, nghiLuan.leafId(), t1, 1, 0, 4, 0);
        addOutcomes(a1Items, AnalysisFixtures.VAN_ID, vanHoc.leafId(), t1, 1, 0, 4, 0);
        analysis.insertAttempt(
                d08Student, hsaFullExam, 1, "HSA toàn bài · Đề số 01", "HSA", "FULL", null,
                AttemptState.SCORED, null, t1, new BigDecimal("60"), new BigDecimal("150"), a1Items);

        List<ItemSpec> a2Items = new ArrayList<>();
        addOutcomes(a2Items, AnalysisFixtures.TOAN_ID, csc.leafId(), t2, 3, 0, 5, 1);
        addOutcomes(a2Items, AnalysisFixtures.TOAN_ID, hamSo.leafId(), t2, 7, 0, 1, 1);
        addOutcomes(a2Items, AnalysisFixtures.TOAN_ID, hinhHoc.leafId(), t2, 6, 1, 1, 1);
        analysis.insertAttempt(
                d08Student, hsaToanExam, 1, "HSA Toán · Luyện tập", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, t2, new BigDecimal("16.5"), new BigDecimal("27"), a2Items);

        List<ItemSpec> a3Items = new ArrayList<>();
        addOutcomes(a3Items, AnalysisFixtures.VAN_ID, docHieu.leafId(), t3, 2, 0, 3, 0);
        addOutcomes(a3Items, AnalysisFixtures.VAN_ID, nghiLuan.leafId(), t3, 1, 0, 4, 0);
        addOutcomes(a3Items, AnalysisFixtures.VAN_ID, vanHoc.leafId(), t3, 1, 0, 4, 0);
        analysis.insertAttempt(
                d08Student, hsaVanExam, 1, "HSA Văn · Luyện tập", "HSA", "SUBJECT", AnalysisFixtures.VAN_ID,
                AttemptState.SCORED, null, t3, new BigDecimal("4"), new BigDecimal("15"), a3Items);

        List<ItemSpec> a4Items = new ArrayList<>();
        addOutcomes(a4Items, AnalysisFixtures.TOAN_ID, csc.leafId(), t4, 4, 0, 5, 0);
        addOutcomes(a4Items, AnalysisFixtures.TOAN_ID, hamSo.leafId(), t4, 9, 0, 0, 0);
        addOutcomes(a4Items, AnalysisFixtures.TOAN_ID, hinhHoc.leafId(), t4, 9, 0, 0, 0);
        addOutcomes(a4Items, AnalysisFixtures.VAN_ID, docHieu.leafId(), t4, 2, 0, 4, 0);
        addOutcomes(a4Items, AnalysisFixtures.VAN_ID, nghiLuan.leafId(), t4, 1, 0, 5, 0);
        addOutcomes(a4Items, AnalysisFixtures.VAN_ID, vanHoc.leafId(), t4, 1, 0, 5, 0);
        analysis.insertAttempt(
                d08Student, hsaFullExam, 1, "HSA toàn bài · Đề số 01", "HSA", "FULL", null,
                AttemptState.SCORED, null, t4, new BigDecimal("96"), new BigDecimal("150"), a4Items);

        List<ItemSpec> a5Items = new ArrayList<>();
        addOutcomes(a5Items, AnalysisFixtures.TOAN_ID, csc.leafId(), t5, 0, 0, 0, 5);
        analysis.insertAttempt(
                d08Student, hsaToanExam, 1, "HSA Toán · Luyện tập", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, t5, BigDecimal.ZERO, new BigDecimal("5"), a5Items);

        List<ItemSpec> a6Items = new ArrayList<>();
        addOutcomes(a6Items, AnalysisFixtures.VAN_ID, docHieu.leafId(), t6, 2, 0, 3, 0);
        addOutcomes(a6Items, AnalysisFixtures.VAN_ID, nghiLuan.leafId(), t6, 3, 0, 3, 0);
        addOutcomes(a6Items, AnalysisFixtures.VAN_ID, vanHoc.leafId(), t6, 2, 0, 3, 0);
        analysis.insertAttempt(
                d08Student, hsaVanExam, 1, "HSA Văn · Luyện tập", "HSA", "SUBJECT", AnalysisFixtures.VAN_ID,
                AttemptState.SCORED, null, t6, new BigDecimal("7"), new BigDecimal("16"), a6Items);

        UUID sugToan1 = analysis.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                "HSA Toán · Cấp số cộng 01",
                Map.of("TOAN", List.of(new TopicQuotaSpec("Cấp số cộng", "REQUIRED", Set.of(csc.topicId())))));
        UUID sugToan2 = analysis.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                "HSA Toán · Dãy số 02",
                Map.of("TOAN", List.of(new TopicQuotaSpec("Cấp số cộng", "REQUIRED", Set.of(csc.topicId())))));
        UUID sugFull = analysis.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "FULL", null,
                "HSA toàn bài · Đề số 04",
                Map.of("TOAN", List.of(new TopicQuotaSpec("Cấp số cộng", "REQUIRED", Set.of(csc.topicId())))));

        grantPurchase(d08Student, sugToan1, 2);
        grantPurchase(d08Student, sugToan2, 1);
        grantPurchase(d08Student, sugFull, 1);

        MvcResult examAnalysis = mockMvc.perform(get("/api/v1/me/practice-analysis")
                        .param("kind", "HSA")
                        .param("range", "D90")
                        .with(AttemptTestFixtures.asExamUser(d08Student, "learner-d08")))
                .andReturn();
        certifyWithSchema(
                "api/practice-analysis-200-exam.json",
                "getPracticeAnalysis",
                200,
                examAnalysis,
                ANALYSIS_DYNAMIC_FIELDS);

        MvcResult subjectAnalysis = mockMvc.perform(get("/api/v1/me/practice-analysis")
                        .param("kind", "HSA")
                        .param("subjectItemId", AnalysisFixtures.TOAN_ID.toString())
                        .param("range", "D90")
                        .with(AttemptTestFixtures.asExamUser(d08Student, "learner-d08")))
                .andReturn();
        certifyWithSchema(
                "api/practice-analysis-200-subject.json",
                "getPracticeAnalysis",
                200,
                subjectAnalysis,
                ANALYSIS_DYNAMIC_FIELDS);

        UUID partialStudent = analysis.createStudent("pa-mob-partial");
        for (int i = 0; i < 3; i++) {
            Instant ti = NOW.minusSeconds((3L - i) * 86400L);
            List<ItemSpec> pItems = new ArrayList<>();
            addOutcomes(pItems, AnalysisFixtures.TOAN_ID, csc.leafId(), ti, 3, 0, 7, 0);
            addOutcomes(pItems, AnalysisFixtures.TOAN_ID, hamSo.leafId(), ti, 6, 0, 1, 0);
            addOutcomes(pItems, AnalysisFixtures.TOAN_ID, hinhHoc.leafId(), ti, 4, 0, 1, 0);
            analysis.insertAttempt(
                    partialStudent, hsaToanExam, 1, "HSA Toán · Luyện tập", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                    AttemptState.SCORED, null, ti, new BigDecimal("13"), new BigDecimal("22"), pItems);
        }
        MvcResult partialAnalysis = mockMvc.perform(get("/api/v1/me/practice-analysis")
                        .param("kind", "HSA")
                        .param("range", "D90")
                        .with(AttemptTestFixtures.asExamUser(partialStudent, "learner-partial")))
                .andReturn();
        certifyWithSchema(
                "api/practice-analysis-200-partial.json",
                "getPracticeAnalysis",
                200,
                partialAnalysis,
                ANALYSIS_DYNAMIC_FIELDS);

        UUID notEnoughStudent = analysis.createStudent("pa-mob-not-enough");
        List<ItemSpec> neItems = new ArrayList<>();
        addOutcomes(neItems, AnalysisFixtures.TOAN_ID, csc.leafId(), NOW.minusSeconds(3600), 2, 0, 3, 0);
        addOutcomes(neItems, AnalysisFixtures.VAN_ID, docHieu.leafId(), NOW.minusSeconds(3600), 3, 0, 2, 0);
        analysis.insertAttempt(
                notEnoughStudent, hsaFullExam, 1, "HSA toàn bài · Đề số 01", "HSA", "FULL", null,
                AttemptState.SCORED, null, NOW.minusSeconds(3600), new BigDecimal("5"), new BigDecimal("10"), neItems);
        MvcResult notEnoughAnalysis = mockMvc.perform(get("/api/v1/me/practice-analysis")
                        .param("kind", "HSA")
                        .param("range", "D90")
                        .with(AttemptTestFixtures.asExamUser(notEnoughStudent, "learner-ne")))
                .andReturn();
        certifyWithSchema(
                "api/practice-analysis-200-not-enough.json",
                "getPracticeAnalysis",
                200,
                notEnoughAnalysis,
                ANALYSIS_DYNAMIC_FIELDS);
    }

    private void certifyCommentaryFixtures() throws Exception {
        AnalysisFixtures analysis = commDb.analysis();
        KnowledgeChain csc = analysis.insertKnowledgeChain("CM-CSC", "Đại số", "Cấp số cộng", "Tìm u_n");
        KnowledgeChain hamSo = analysis.insertKnowledgeChain("CM-HS", "Giải tích", "Hàm số", "Đọc đồ thị");
        UUID exam = analysis.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán", Map.of());

        UUID mainStudent = commDb.createStudent("cm-mob-main");
        seedCommentaryAttempts(mainStudent, exam, csc.leafId(), hamSo.leafId(), true);

        configureMain(true, 10L);
        String richCommentary = """
                {
                  "summary": "Trong 90 ngày qua, bạn làm ổn định ở Hàm số nhưng cần củng cố Cấp số cộng.",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Cấp số cộng",
                      "evidence": "Đúng 10/25 câu qua 3 lượt trong 90 ngày gần đây",
                      "observation": "Thường nhầm số khoảng giữa u_1 và u_n khi thay công sai.",
                      "whyPriority": "Chủ đề đang ở nhãn Cần củng cố của môn Toán.",
                      "nextAction": "Viết rõ công thức u_n = u_1 + (n - 1)d trước khi thay số và làm thêm 1 đề chuyên đề.",
                      "selfCheck": "Với d = 3, từ u_1 đến u_5 tăng bao nhiêu? Đối chiếu với 12.",
                      "practicePlan": "Luyện thêm khoảng 10 câu chủ đề Cấp số cộng để củng cố công thức."
                    }
                  ],
                  "strengths": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Hàm số",
                      "evidence": "Đúng 22/25 câu qua 3 lượt",
                      "keepUpAction": "Duy trì bằng một bài đọc đồ thị mỗi tuần."
                    }
                  ],
                  "trend": "Phong độ qua 3 lượt gần đây còn biến động, cần thêm lượt để đánh giá xu hướng rõ hơn."
                }
                """.formatted(csc.topicId(), hamSo.topicId());

        postCommentary(mainStudent, "HSA", AnalysisFixtures.TOAN_ID, "D90");
        MvcResult generating = getCommentary(mainStudent, "HSA", AnalysisFixtures.TOAN_ID, "D90");
        certifyWithSchema(
                "api/practice-commentary-200-generating.json",
                "getCommentary",
                200,
                generating,
                COMMENTARY_DYNAMIC_FIELDS);

        fakeProvider.chatReply(richCommentary, "gpt-6.1-terra", 180, 90);
        assertThat(worker.drainAll()).isEqualTo(1);
        MvcResult ready = getCommentary(mainStudent, "HSA", AnalysisFixtures.TOAN_ID, "D90");
        certifyWithSchema(
                "api/practice-commentary-200-ready.json",
                "getCommentary",
                200,
                ready,
                COMMENTARY_DYNAMIC_FIELDS);

        UUID extraAttempt = analysis.insertAttempt(
                mainStudent, exam, 1, "HSA Toán bổ sung", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(60),
                BigDecimal.ZERO, BigDecimal.ONE,
                List.of(ItemSpec.simple(
                        UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG,
                        NOW.minusSeconds(90), List.of(csc.leafId()))));
        commDb.linkGrantForAttempt(mainStudent, exam, extraAttempt, true);

        MvcResult outdatedCreate = getCommentary(mainStudent, "HSA", AnalysisFixtures.TOAN_ID, "D90");
        certifyWithSchema(
                "api/practice-commentary-200-outdated-create.json",
                "getCommentary",
                200,
                outdatedCreate,
                COMMENTARY_DYNAMIC_FIELDS);

        configureMain(false, 11L);
        MvcResult outdatedNone = getCommentary(mainStudent, "HSA", AnalysisFixtures.TOAN_ID, "D90");
        certifyWithSchema(
                "api/practice-commentary-200-outdated-none.json",
                "getCommentary",
                200,
                outdatedNone,
                COMMENTARY_DYNAMIC_FIELDS);

        configureMain(true, 12L);
        postCommentary(mainStudent, "HSA", AnalysisFixtures.TOAN_ID, "D90");
        MvcResult updating = getCommentary(mainStudent, "HSA", AnalysisFixtures.TOAN_ID, "D90");
        certifyWithSchema(
                "api/practice-commentary-200-updating.json",
                "getCommentary",
                200,
                updating,
                COMMENTARY_DYNAMIC_FIELDS);

        fakeProvider.enqueueError(500, "server_error", "upstream unavailable");
        fakeProvider.enqueueError(500, "server_error", "upstream unavailable");
        fakeProvider.enqueueError(500, "server_error", "upstream unavailable");
        assertThat(worker.drainAll()).isEqualTo(1);
        MvcResult failedWithPrev = getCommentary(mainStudent, "HSA", AnalysisFixtures.TOAN_ID, "D90");
        certifyWithSchema(
                "api/practice-commentary-200-failed-with-previous.json",
                "getCommentary",
                200,
                failedWithPrev,
                COMMENTARY_DYNAMIC_FIELDS);

        UUID failedStudent = commDb.createStudent("cm-mob-failed");
        seedCommentaryAttempts(failedStudent, exam, csc.leafId(), hamSo.leafId(), true);
        fakeProvider.enqueueError(500, "server_error", "upstream unavailable");
        fakeProvider.enqueueError(500, "server_error", "upstream unavailable");
        fakeProvider.enqueueError(500, "server_error", "upstream unavailable");
        postCommentary(failedStudent, "HSA", AnalysisFixtures.TOAN_ID, "D90");
        assertThat(worker.drainAll()).isEqualTo(1);
        MvcResult failed = getCommentary(failedStudent, "HSA", AnalysisFixtures.TOAN_ID, "D90");
        certifyWithSchema(
                "api/practice-commentary-200-failed.json",
                "getCommentary",
                200,
                failed,
                COMMENTARY_DYNAMIC_FIELDS);

        UUID noBenefitStudent = commDb.createStudent("cm-mob-noben");
        seedCommentaryAttempts(noBenefitStudent, exam, csc.leafId(), hamSo.leafId(), false);
        MvcResult noBenefit = getCommentary(noBenefitStudent, "HSA", AnalysisFixtures.TOAN_ID, "D90");
        certifyWithSchema(
                "api/practice-commentary-200-no-benefit.json",
                "getCommentary",
                200,
                noBenefit,
                COMMENTARY_DYNAMIC_FIELDS);

        UUID pausedStudent = commDb.createStudent("cm-mob-paused");
        seedCommentaryAttempts(pausedStudent, exam, csc.leafId(), hamSo.leafId(), true);
        configureMain(false, 13L);
        MvcResult paused = getCommentary(pausedStudent, "HSA", AnalysisFixtures.TOAN_ID, "D90");
        certifyWithSchema(
                "api/practice-commentary-200-paused.json",
                "getCommentary",
                200,
                paused,
                COMMENTARY_DYNAMIC_FIELDS);
    }

    private void seedCommentaryAttempts(
            UUID student, UUID examId, UUID cscLeafId, UUID hamSoLeafId, boolean withBenefit) {
        AnalysisFixtures analysis = commDb.analysis();
        int[][] cscCounts = {{3, 5}, {3, 5}, {4, 5}};
        int[][] hsCounts = {{6, 2}, {7, 1}, {9, 0}};
        for (int i = 0; i < 3; i++) {
            Instant ti = NOW.minusSeconds((3L - i) * 7200L);
            List<ItemSpec> items = new ArrayList<>();
            addOutcomes(items, AnalysisFixtures.TOAN_ID, cscLeafId, ti, cscCounts[i][0], 0, cscCounts[i][1], 0);
            addOutcomes(items, AnalysisFixtures.TOAN_ID, hamSoLeafId, ti, hsCounts[i][0], 0, hsCounts[i][1], 0);
            int correct = cscCounts[i][0] + hsCounts[i][0];
            UUID attemptId = analysis.insertAttempt(
                    student, examId, 1, "HSA Toán " + (i + 1), "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                    AttemptState.SCORED, null, ti, BigDecimal.valueOf(correct), BigDecimal.valueOf(items.size()), items);
            commDb.linkGrantForAttempt(student, examId, attemptId, withBenefit);
        }
    }

    private void addOutcomes(
            List<ItemSpec> target,
            UUID subjectId,
            UUID leafId,
            Instant answeredAt,
            int correct,
            int partial,
            int wrong,
            int blank) {
        for (int i = 0; i < correct; i++) {
            target.add(ItemSpec.simple(
                    UUID.randomUUID(),
                    subjectId,
                    ItemOutcome.CORRECT,
                    answeredAt.minusSeconds(300L - target.size()),
                    List.of(leafId)));
        }
        for (int i = 0; i < partial; i++) {
            target.add(ItemSpec.simple(
                    UUID.randomUUID(),
                    subjectId,
                    ItemOutcome.PARTIAL,
                    answeredAt.minusSeconds(300L - target.size()),
                    List.of(leafId)));
        }
        for (int i = 0; i < wrong; i++) {
            target.add(ItemSpec.simple(
                    UUID.randomUUID(),
                    subjectId,
                    ItemOutcome.WRONG,
                    answeredAt.minusSeconds(300L - target.size()),
                    List.of(leafId)));
        }
        for (int i = 0; i < blank; i++) {
            target.add(ItemSpec.simple(UUID.randomUUID(), subjectId, ItemOutcome.BLANK, null, List.of(leafId)));
        }
    }

    private KnowledgeChain insertFixedKnowledgeChain(
            int seq, String tag, String chapterName, String topicName, String leafName) {
        UUID chId = UUID.fromString(String.format("00000000-0000-7000-8300-000000000%d01", seq));
        UUID topicId = UUID.fromString(String.format("00000000-0000-7000-8300-000000000%d02", seq));
        UUID leafId = UUID.fromString(String.format("00000000-0000-7000-8300-000000000%d03", seq));
        insertFixedKnowledgeNode(chId, null, (short) 1, "CH-" + tag, chapterName, "/" + chId + "/");
        insertFixedKnowledgeNode(topicId, chId, (short) 2, "BAI-" + tag, topicName, "/" + chId + "/" + topicId + "/");
        insertFixedKnowledgeNode(
                leafId, topicId, (short) 3, "LA-" + tag, leafName, "/" + chId + "/" + topicId + "/" + leafId + "/");
        return new KnowledgeChain(chId, topicId, leafId);
    }

    private void insertFixedKnowledgeNode(
            UUID id, UUID parentId, short depth, String code, String name, String path) {
        jdbc.update("DELETE FROM catalog.catalog_item WHERE id = ?", id);
        Integer maxVal = jdbc.queryForObject(
                "SELECT COALESCE(MAX(value), 0) FROM catalog.catalog_item WHERE group_id = ?",
                Integer.class,
                AnalysisFixtures.KNOWLEDGE_GROUP_ID);
        int value = (maxVal == null ? 0 : maxVal) + 1;
        jdbc.update(
                """
                INSERT INTO catalog.catalog_item (
                    id, group_id, code, code_normalized, value, name_vi, name_en,
                    display_order, status, is_system, parent_id, depth, path
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, 0, 1, false, ?, ?, ?)
                """,
                id,
                AnalysisFixtures.KNOWLEDGE_GROUP_ID,
                code,
                code.toLowerCase(Locale.ROOT),
                value,
                name,
                name,
                parentId,
                depth,
                path);
        extraCatalogNodes.add(id);
    }

    private void grantPurchase(UUID userId, UUID examId, int attempts) {
        UUID orderId = UUID.randomUUID();
        String orderCode = "MOB-" + orderId.toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
        CommerceTestFixtures.insertMinimalStubOrder(jdbc, orderId, userId, examId, orderCode);
        extraOrders.add(orderId);
        UUID orderLineId = CommerceTestFixtures.lineIdsOf(jdbc, orderId).getFirst();
        GrantOrderResult.Line line = grantService.grantForOrder(new GrantOrderCommand(
                orderId, orderCode, userId,
                List.of(new GrantLine(orderLineId, examId, 1, attempts, List.of(), Map.of()))))
                .lines()
                .getFirst();
        extraEntitlements.add(line.entitlementId());
    }

    private void configureMain(boolean enabled, long version) {
        AiTaskTestSupport.configureMain(
                jdbc,
                secretCipher,
                enabled,
                version,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                TEST_API_KEY);
    }

    private MvcResult getExplanations(UUID student, UUID attemptId) throws Exception {
        return mockMvc.perform(get("/api/v1/me/attempts/{attemptId}/ai-explanations", attemptId)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(expSupport.asStudent(student)))
                .andReturn();
    }

    private MvcResult postExplanation(UUID student, UUID attemptId, UUID itemId) throws Exception {
        return mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}", attemptId, itemId)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(expSupport.asStudent(student)))
                .andReturn();
    }

    private MvcResult getCommentary(UUID student, String kind, UUID subjectItemId, String range) throws Exception {
        return mockMvc.perform(get("/api/v1/me/practice-analysis/commentary")
                        .param("kind", kind)
                        .param("subjectItemId", subjectItemId.toString())
                        .param("range", range)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(AttemptTestFixtures.asExamUser(student, "learner-cm")))
                .andReturn();
    }

    private MvcResult postCommentary(UUID student, String kind, UUID subjectItemId, String range) throws Exception {
        return mockMvc.perform(post("/api/v1/me/practice-analysis/commentary")
                        .param("kind", kind)
                        .param("subjectItemId", subjectItemId.toString())
                        .param("range", range)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(AttemptTestFixtures.asExamUser(student, "learner-cm")))
                .andReturn();
    }

    private void certifyWithSchema(
            String relativePath,
            String operationId,
            int expectedStatus,
            MvcResult result,
            Set<String> dynamicFields)
            throws Exception {
        int actualStatus = result.getResponse().getStatus();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(actualStatus).as("%s HTTP status (body=%s)", relativePath, body).isEqualTo(expectedStatus);

        if (expectedStatus != 204) {
            JsonNode payload = objectMapper.readTree(body);
            List<MobileContractSchema.Violation> violations =
                    mobileSchema.validateResponse(operationId, expectedStatus, payload);
            assertThat(violations)
                    .as("%s must conform to openapi-mobile.json (%s %d)", relativePath, operationId, expectedStatus)
                    .isEmpty();
        }

        certifier.certify(relativePath, expectedStatus, result, dynamicFields);
    }
}
