package vn.unicom.thi360.attempt.analysis.suggestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.ItemSpec;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.KnowledgeChain;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.TopicQuotaSpec;
import vn.unicom.thi360.attempt.analysis.suggestion.SuggestionFixtures.ClassGrant;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AttemptTestFixtures.MutableClockConfig.class)
class PracticeSuggestionIT extends AbstractIntegrationTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant NOW = ZonedDateTime.of(2026, 12, 10, 10, 0, 0, 0, VN).toInstant();

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MutableClock mutableClock;
    @Autowired private EntitlementGrantService grantService;
    @Autowired private EntitlementPort entitlementPort;
    @MockitoSpyBean private AssignmentStartWindowSource startWindowSource;

    private SuggestionFixtures fixtures;

    @BeforeEach
    void setUp() {
        mutableClock.setAt(NOW);
        fixtures = new SuggestionFixtures(jdbc, grantService);
    }

    @AfterEach
    void tearDown() {
        reset(startWindowSource);
        fixtures.cleanup();
    }

    @Test
    void ac1_hsaMathSubjectBeforeFullLinksPreparedEntitlementAndDoesNotCreateAttempt() throws Exception {
        UUID student = fixtures.analysis().createStudent("t19-ac1");
        KnowledgeChain csc = fixtures.analysis().insertKnowledgeChain("CSC1", "Dãy số", "Cấp số cộng", "Số hạng tổng quát");

        UUID seedExam = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Đề gốc", Map.of());
        fixtures.seedNeedsWorkTopic(student, seedExam, "HSA", AnalysisFixtures.TOAN_ID, csc.leafId(), NOW);

        UUID mathSubjectExam = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán chuyên đề",
                Map.of("TOAN", List.of(new TopicQuotaSpec("Cấp số cộng", "REQUIRED", Set.of(csc.topicId())))));
        UUID hsaFullExam = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "FULL", null, "HSA Đề chuẩn FULL",
                Map.of("TOAN", List.of(new TopicQuotaSpec("Cấp số cộng", "REQUIRED", Set.of(csc.topicId(), csc.leafId())))));

        GrantOrderResult.Line mathLine = fixtures.grantPurchase(student, mathSubjectExam, 1, 2, List.of());
        GrantOrderResult.Line fullLine = fixtures.grantPurchase(student, hsaFullExam, 1, 1, List.of());

        int attemptsBefore = countAttempts(student);
        int usagesBefore = countUsages(student);

        JsonNode body = getAnalysis(student, "/api/v1/me/practice-analysis?kind=HSA&subjectItemId=" + AnalysisFixtures.TOAN_ID + "&range=D90");
        JsonNode focus = body.at("/focusItems/0");
        assertThat(focus.path("topicItemId").asText()).isEqualTo(csc.topicId().toString());

        JsonNode suggestions = focus.path("suggestions");
        assertThat(suggestions.path("kind").asText()).isEqualTo("EXAMS");
        assertThat(suggestions.path("storefrontKind").isNull()).isTrue();
        assertThat(suggestions.path("items")).hasSize(2);

        JsonNode first = suggestions.path("items").get(0);
        assertThat(first.path("entitlementId").asText()).isEqualTo(mathLine.entitlementId().toString());
        assertThat(first.path("examId").asText()).isEqualTo(mathSubjectExam.toString());
        assertThat(first.path("title").asText()).isEqualTo("HSA Toán chuyên đề");
        assertThat(first.path("scope").asText()).isEqualTo("SUBJECT");
        assertThat(first.path("remainingAttempts").asInt()).isEqualTo(2);
        assertThat(first.path("expiresAt").isNull()).isTrue();
        assertThat(first.path("attemptsTaken").asInt()).isEqualTo(0);

        JsonNode second = suggestions.path("items").get(1);
        assertThat(second.path("entitlementId").asText()).isEqualTo(fullLine.entitlementId().toString());
        assertThat(second.path("examId").asText()).isEqualTo(hsaFullExam.toString());
        assertThat(second.path("scope").asText()).isEqualTo("FULL");
        assertThat(second.path("remainingAttempts").asInt()).isEqualTo(1);
        assertThat(second.path("attemptsTaken").asInt()).isEqualTo(0);

        MvcResult prepRes = mockMvc.perform(get("/api/v1/me/entitlements/" + mathLine.entitlementId() + "/prepare")
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode prepBody = objectMapper.readTree(prepRes.getResponse().getContentAsString());
        assertThat(prepBody.path("examId").asText()).isEqualTo(mathSubjectExam.toString());
        assertThat(prepBody.path("attemptsLeft").asInt()).isEqualTo(2);

        assertThat(countAttempts(student)).isEqualTo(attemptsBefore);
        assertThat(countUsages(student)).isEqualTo(usagesBefore);
    }

    @Test
    void ac1_outOfWindowGrantMustNotBeSuggestedAndInWindowReturnsExpiresAt() throws Exception {
        UUID student = fixtures.analysis().createStudent("t19-window");
        KnowledgeChain csc = fixtures.analysis().insertKnowledgeChain("WIN", "Dãy số", "Cấp số cộng", "Lá WIN");

        UUID seedExam = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Gốc WIN", Map.of());
        fixtures.seedNeedsWorkTopic(student, seedExam, "HSA", AnalysisFixtures.TOAN_ID, csc.leafId(), NOW);

        UUID classExam = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Lớp có hạn",
                Map.of("TOAN", List.of(new TopicQuotaSpec("Cấp số cộng", "REQUIRED", Set.of(csc.topicId())))));
        ClassGrant classGrant = fixtures.grantClass(student, classExam, 1, 2, List.of(), "ACTIVE");

        Instant expiredDeadline = NOW.minusSeconds(300);
        doReturn(new Window.Until(expiredDeadline))
                .when(startWindowSource).resolve(classGrant.assignmentId(), classGrant.classId(), classExam);

        JsonNode outside = getAnalysis(student, "/api/v1/me/practice-analysis?kind=HSA&subjectItemId=" + AnalysisFixtures.TOAN_ID + "&range=D90");
        JsonNode outsideSuggestions = outside.at("/focusItems/0/suggestions");
        assertThat(outsideSuggestions.path("kind").asText()).isEqualTo("STOREFRONT");
        assertThat(outsideSuggestions.path("items").isNull()).isTrue();
        assertThat(outsideSuggestions.path("storefrontKind").asText()).isEqualTo("HSA");

        Instant futureDeadline = NOW.plusSeconds(3600);
        doReturn(new Window.Until(futureDeadline))
                .when(startWindowSource).resolve(classGrant.assignmentId(), classGrant.classId(), classExam);

        JsonNode inside = getAnalysis(student, "/api/v1/me/practice-analysis?kind=HSA&subjectItemId=" + AnalysisFixtures.TOAN_ID + "&range=D90");
        JsonNode insideSuggestions = inside.at("/focusItems/0/suggestions");
        assertThat(insideSuggestions.path("kind").asText()).isEqualTo("EXAMS");
        assertThat(insideSuggestions.path("items")).hasSize(1);
        assertThat(insideSuggestions.at("/items/0/entitlementId").asText()).isEqualTo(classGrant.entitlementId().toString());
        assertThat(Instant.parse(insideSuggestions.at("/items/0/expiresAt").asText())).isEqualTo(futureDeadline);
    }

    @Test
    void ac2_pqrTopicEvidenceExhaustedStorefrontSubjectLevelAndServingVersionChange() throws Exception {
        UUID student = fixtures.analysis().createStudent("t19-ac2");
        KnowledgeChain csc = fixtures.analysis().insertKnowledgeChain("AC2-CSC", "Dãy số", "Cấp số cộng", "Số hạng");
        KnowledgeChain geo = fixtures.analysis().insertKnowledgeChain("AC2-GEO", "Hình học", "Không gian", "Khoảng cách");

        UUID seedExam = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Đề nền", Map.of());
        fixtures.seedNeedsWorkTopic(student, seedExam, "HSA", AnalysisFixtures.TOAN_ID, csc.leafId(), NOW);

        UUID examP = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "Bài Toán P",
                Map.of("TOAN", List.of(new TopicQuotaSpec("Hình học", "REQUIRED", Set.of(geo.topicId())))));
        UUID examQ = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "Bài Toán Q",
                Map.of("TOAN", List.of(new TopicQuotaSpec("Cấp số cộng", "REQUIRED", Set.of(csc.topicId())))));
        UUID examR = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "Bài Toán R",
                Map.of("TOAN", List.of(
                        new TopicQuotaSpec("Tham khảo CSC", "REFERENCE", Set.of(csc.topicId())),
                        new TopicQuotaSpec("Cả chương Dãy số", "REQUIRED", Set.of(csc.chapterId())))));

        fixtures.grantPurchase(student, examP, 1, 2, List.of());
        GrantOrderResult.Line grantQ = fixtures.grantPurchase(student, examQ, 1, 1, List.of());
        fixtures.grantPurchase(student, examR, 1, 2, List.of());

        String mathUrl = "/api/v1/me/practice-analysis?kind=HSA&subjectItemId=" + AnalysisFixtures.TOAN_ID + "&range=D90";

        JsonNode initial = getAnalysis(student, mathUrl);
        JsonNode topicSuggestions = initial.at("/focusItems/0/suggestions");
        assertThat(topicSuggestions.path("kind").asText()).isEqualTo("EXAMS");
        assertThat(topicSuggestions.path("items")).hasSize(1);
        assertThat(topicSuggestions.at("/items/0/examId").asText()).isEqualTo(examQ.toString());

        fixtures.exhaustGrant(grantQ.entitlementId(), grantQ.grantId());
        JsonNode afterExhaust = getAnalysis(student, mathUrl);
        JsonNode exhaustedSuggestions = afterExhaust.at("/focusItems/0/suggestions");
        assertThat(exhaustedSuggestions.path("kind").asText()).isEqualTo("STOREFRONT");
        assertThat(exhaustedSuggestions.path("items").isNull()).isTrue();
        assertThat(exhaustedSuggestions.path("storefrontKind").asText()).isEqualTo("HSA");

        fixtures.grantPurchase(student, examQ, 1, 2, List.of());
        fixtures.publishNewServingVersion(
                examQ, AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", "Bài Toán Q",
                Map.of("TOAN", List.of(new TopicQuotaSpec("Hình học mới", "REQUIRED", Set.of(geo.topicId())))));
        JsonNode afterV2 = getAnalysis(student, mathUrl);
        assertThat(afterV2.at("/focusItems/0/suggestions/kind").asText()).isEqualTo("STOREFRONT");
        assertThat(afterV2.at("/focusItems/0/suggestions/storefrontKind").asText()).isEqualTo("HSA");

        UUID subjStudent = fixtures.analysis().createStudent("t19-ac2-subj");
        KnowledgeChain t1 = fixtures.analysis().insertKnowledgeChain("S1", "Ch A", "Bài A", "Lá A");
        KnowledgeChain t2 = fixtures.analysis().insertKnowledgeChain("S2", "Ch B", "Bài B", "Lá B");
        KnowledgeChain t3 = fixtures.analysis().insertKnowledgeChain("S3", "Ch C", "Bài C", "Lá C");
        fixtures.seedNeedsWorkSubjectOnly(
                subjStudent, seedExam, "HSA", AnalysisFixtures.TOAN_ID,
                t1.leafId(), t2.leafId(), t3.leafId(), NOW);
        fixtures.grantPurchase(subjStudent, examP, 1, 2, List.of());
        fixtures.grantPurchase(subjStudent, examQ, 1, 2, List.of());
        fixtures.grantPurchase(subjStudent, examR, 1, 2, List.of());

        JsonNode subjBody = getAnalysis(subjStudent, mathUrl);
        JsonNode subjFocus = subjBody.at("/focusItems/0");
        assertThat(subjFocus.path("kind").asText()).isEqualTo("SUBJECT");
        assertThat(subjFocus.at("/suggestions/kind").asText()).isEqualTo("EXAMS");
        assertThat(subjFocus.at("/suggestions/items")).hasSize(3);
        assertThat(List.of(
                subjFocus.at("/suggestions/items/0/title").asText(),
                subjFocus.at("/suggestions/items/1/title").asText(),
                subjFocus.at("/suggestions/items/2/title").asText()))
                .containsExactly("Bài Toán P", "Bài Toán Q", "Bài Toán R");
    }

    @Test
    void ac3_twoGrantsCombinationSelectionAndFiveInvalidGrantStates() throws Exception {
        UUID student = fixtures.analysis().createStudent("t19-ac3");
        KnowledgeChain ly1 = fixtures.analysis().insertKnowledgeChain("LY1", "Cơ học", "Dao động", "Con lắc");
        KnowledgeChain ly2 = fixtures.analysis().insertKnowledgeChain("LY2", "Sóng", "Sóng cơ", "Giao thoa");
        KnowledgeChain ly3 = fixtures.analysis().insertKnowledgeChain("LY3", "Điện", "Mạch RLC", "Cộng hưởng");

        UUID seedLy = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.QDA_KIND_ID, "QDA", "SUBJECT", AnalysisFixtures.LY_ID, "QDA Lý nền", Map.of());
        fixtures.seedNeedsWorkSubjectOnly(
                student, seedLy, "QDA", AnalysisFixtures.LY_ID,
                ly1.leafId(), ly2.leafId(), ly3.leafId(), NOW);

        UUID comboExam = fixtures.insertCombinationExam(
                AnalysisFixtures.QDA_KIND_ID, "QDA", "QDA Tổ hợp",
                Map.of("K1", List.of("TOAN", "SU"), "K2", List.of("TOAN", "LY")),
                Map.of("LY", List.of(new TopicQuotaSpec("Dao động", "REQUIRED", Set.of(ly1.topicId())))));
        GrantOrderResult.Line grant1NoLy = fixtures.grantPurchase(student, comboExam, 1, 1, List.of("K1"));
        fixtures.grantPurchase(student, comboExam, 1, 2, List.of("K2"));

        UUID revokedExam = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.QDA_KIND_ID, "QDA", "SUBJECT", AnalysisFixtures.LY_ID, "QDA Lý thu hồi",
                Map.of("LY", List.of()));
        GrantOrderResult.Line revokedGrant = fixtures.grantPurchase(student, revokedExam, 1, 2, List.of());
        fixtures.revokeGrant(revokedGrant.entitlementId(), revokedGrant.grantId());

        UUID refundedExam = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.QDA_KIND_ID, "QDA", "SUBJECT", AnalysisFixtures.LY_ID, "QDA Lý hoàn tiền",
                Map.of("LY", List.of()));
        GrantOrderResult.Line refundedGrant = fixtures.grantPurchase(student, refundedExam, 1, 2, List.of());
        fixtures.refundGrant(refundedGrant.entitlementId(), refundedGrant.grantId());

        UUID expiredExam = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.QDA_KIND_ID, "QDA", "SUBJECT", AnalysisFixtures.LY_ID, "QDA Lý quá hạn",
                Map.of("LY", List.of()));
        ClassGrant expiredGrant = fixtures.grantClass(student, expiredExam, 1, 2, List.of(), "ACTIVE");
        doReturn(new Window.Until(NOW.minusSeconds(60)))
                .when(startWindowSource).resolve(expiredGrant.assignmentId(), expiredGrant.classId(), expiredExam);

        UUID exhaustedExam = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.QDA_KIND_ID, "QDA", "SUBJECT", AnalysisFixtures.LY_ID, "QDA Lý hết lượt",
                Map.of("LY", List.of()));
        GrantOrderResult.Line exhaustedGrant = fixtures.grantPurchase(student, exhaustedExam, 1, 1, List.of());
        fixtures.exhaustGrant(exhaustedGrant.entitlementId(), exhaustedGrant.grantId());

        UUID outsideWindowExam = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.QDA_KIND_ID, "QDA", "SUBJECT", AnalysisFixtures.LY_ID, "QDA Lý ngoài cửa sổ",
                Map.of("LY", List.of()));
        ClassGrant outsideWindowGrant = fixtures.grantClass(student, outsideWindowExam, 1, 2, List.of(), "ACTIVE");
        doReturn(new Window.Until(NOW))
                .when(startWindowSource).resolve(outsideWindowGrant.assignmentId(), outsideWindowGrant.classId(), outsideWindowExam);

        String lyUrl = "/api/v1/me/practice-analysis?kind=QDA&subjectItemId=" + AnalysisFixtures.LY_ID + "&range=D90";
        JsonNode body = getAnalysis(student, lyUrl);
        JsonNode suggestions = body.at("/focusItems/0/suggestions");
        assertThat(suggestions.path("kind").asText()).isEqualTo("STOREFRONT");
        assertThat(suggestions.path("storefrontKind").asText()).isEqualTo("QDA");

        assertThat(entitlementPort.preparableGrant(student, revokedExam)).isEmpty();
        assertThat(entitlementPort.preparableGrant(student, refundedExam)).isEmpty();
        assertThat(entitlementPort.preparableGrant(student, expiredExam)).isEmpty();
        assertThat(entitlementPort.preparableGrant(student, exhaustedExam)).isEmpty();
        assertThat(entitlementPort.preparableGrant(student, outsideWindowExam)).isEmpty();
        assertThat(entitlementPort.preparableGrant(student, comboExam))
                .isPresent()
                .get()
                .satisfies(g -> assertThat(g.optionCodes()).containsExactly("K1"));

        fixtures.exhaustGrant(grant1NoLy.entitlementId(), grant1NoLy.grantId());
        JsonNode afterGrant1Exhausted = getAnalysis(student, lyUrl);
        JsonNode afterSuggestions = afterGrant1Exhausted.at("/focusItems/0/suggestions");
        assertThat(afterSuggestions.path("kind").asText()).isEqualTo("EXAMS");
        assertThat(afterSuggestions.path("items")).hasSize(1);
        assertThat(afterSuggestions.at("/items/0/examId").asText()).isEqualTo(comboExam.toString());
        assertThat(afterSuggestions.at("/items/0/remainingAttempts").asInt()).isEqualTo(2);
    }

    @Test
    void ranksByAttemptsTakenAllTimeValidOnlyCapsAtThreeAndPrefersClassEntitlement() throws Exception {
        UUID student = fixtures.analysis().createStudent("t19-rank");
        KnowledgeChain csc = fixtures.analysis().insertKnowledgeChain("RNK", "Dãy số", "Cấp số cộng", "Lá RNK");
        UUID seedExam = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Gốc RNK", Map.of());
        fixtures.seedNeedsWorkTopic(student, seedExam, "HSA", AnalysisFixtures.TOAN_ID, csc.leafId(), NOW);

        Map<String, List<TopicQuotaSpec>> cscRequired =
                Map.of("TOAN", List.of(new TopicQuotaSpec("Cấp số cộng", "REQUIRED", Set.of(csc.topicId()))));
        UUID examA = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán A", cscRequired);
        UUID examB = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán B", cscRequired);
        UUID examC = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán C", cscRequired);
        UUID examD = fixtures.analysis().insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "FULL", null, "HSA Full D", cscRequired);

        fixtures.grantPurchase(student, examA, 1, 2, List.of());
        ClassGrant classA = fixtures.grantClass(student, examA, 1, 1, List.of(), "ACTIVE");
        fixtures.grantPurchase(student, examB, 1, 2, List.of());
        fixtures.grantPurchase(student, examC, 1, 2, List.of());
        fixtures.grantPurchase(student, examD, 1, 2, List.of());

        Instant oldTime = NOW.minusSeconds(120L * 86400);
        fixtures.analysis().insertAttempt(student, examB, 1, "HSA Toán B", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, oldTime, null, null,
                List.of(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT, oldTime, List.of())));
        fixtures.analysis().insertAttempt(student, examB, 1, "HSA Toán B", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.ABORTED, null, NOW.minusSeconds(600), null, null, List.of());
        fixtures.analysis().insertAttempt(student, examB, 1, "HSA Toán B", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, "SYSTEM_FAULT", NOW.minusSeconds(300), null, null, List.of());

        fixtures.analysis().insertAttempt(student, examA, 1, "HSA Toán A", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, oldTime, null, null, List.of());
        fixtures.analysis().insertAttempt(student, examA, 1, "HSA Toán A", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.PENDING_REVIEW, null, oldTime.plusSeconds(60), null, null, List.of());

        JsonNode body = getAnalysis(student, "/api/v1/me/practice-analysis?kind=HSA&subjectItemId=" + AnalysisFixtures.TOAN_ID + "&range=D90");
        JsonNode items = body.at("/focusItems/0/suggestions/items");
        assertThat(items).hasSize(3);
        assertThat(items.get(0).path("examId").asText()).isEqualTo(examC.toString());
        assertThat(items.get(0).path("attemptsTaken").asInt()).isEqualTo(0);
        assertThat(items.get(1).path("examId").asText()).isEqualTo(examB.toString());
        assertThat(items.get(1).path("attemptsTaken").asInt()).isEqualTo(1);
        assertThat(items.get(2).path("examId").asText()).isEqualTo(examA.toString());
        assertThat(items.get(2).path("attemptsTaken").asInt()).isEqualTo(2);
        assertThat(items.get(2).path("entitlementId").asText()).isEqualTo(classA.entitlementId().toString());
    }

    private JsonNode getAnalysis(UUID student, String url) throws Exception {
        MvcResult res = mockMvc.perform(get(url).with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private int countAttempts(UUID userId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.attempt WHERE user_id = ?", Integer.class, userId);
        return count == null ? 0 : count;
    }

    private int countUsages(UUID userId) {
        Integer count = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM commerce.entitlement_usage u
                JOIN commerce.entitlement_grant g ON g.id = u.grant_id
                JOIN commerce.entitlement e ON e.id = g.entitlement_id
                WHERE e.user_id = ?
                """,
                Integer.class,
                userId);
        return count == null ? 0 : count;
    }
}
