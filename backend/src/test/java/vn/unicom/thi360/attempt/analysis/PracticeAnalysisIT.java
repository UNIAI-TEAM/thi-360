package vn.unicom.thi360.attempt.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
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
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.ItemSpec;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.KnowledgeChain;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.TopicQuotaSpec;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AttemptTestFixtures.MutableClockConfig.class)
class PracticeAnalysisIT extends AbstractIntegrationTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant NOW = ZonedDateTime.of(2026, 12, 9, 15, 0, 0, 0, VN).toInstant();

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MutableClock mutableClock;
    @Autowired private PracticeAnalysisPort practiceAnalysisPort;

    private AnalysisFixtures fixtures;

    @BeforeEach
    void setUp() {
        mutableClock.setAt(NOW);
        fixtures = new AnalysisFixtures(jdbc);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
    }

    @Test
    void ac7_defaultFilterPicksMostRecentExamKindWholeExamAnd90Days() throws Exception {
        UUID student = fixtures.createStudent("ac7-default");
        UUID hsaExam = fixtures.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "FULL", null, "HSA Full", Map.of());
        UUID qdaExam = fixtures.insertPublishedExamVersion(
                AnalysisFixtures.QDA_KIND_ID, "QDA", "FULL", null, "QDA Full", Map.of());

        Instant yesterday = NOW.minusSeconds(86400);
        Instant lastWeek = NOW.minusSeconds(7L * 86400);

        fixtures.insertAttempt(
                student, qdaExam, 1, "QDA Full", "QDA", "FULL", null,
                AttemptState.SCORED, null, lastWeek, new BigDecimal("100"), new BigDecimal("150"),
                List.of(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT, lastWeek, List.of())));

        fixtures.insertAttempt(
                student, hsaExam, 1, "HSA Full", "HSA", "FULL", null,
                AttemptState.SCORED, null, yesterday, new BigDecimal("110"), new BigDecimal("150"),
                List.of(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT, yesterday, List.of())));

        JsonNode body = getAnalysis(student, "/api/v1/me/practice-analysis");
        assertThat(body.at("/filters/selectedKindCode").asText()).isEqualTo("HSA");
        assertThat(body.at("/filters/selectedSubjectItemId").isNull()).isTrue();
        assertThat(body.at("/filters/selectedRange").asText()).isEqualTo("D90");
        assertThat(body.at("/filters/availableKinds")).hasSize(2);
        assertThat(body.at("/filters/availableKinds/0/code").asText()).isEqualTo("HSA");
        assertThat(body.at("/filters/availableKinds/1/code").asText()).isEqualTo("QDA");
        // AC-42: QDA Math did not leak into HSA analysis
        assertThat(body.at("/summary/attemptCount").asInt()).isEqualTo(1);
    }

    @Test
    void ac2_metricsExcludeInvalidAttemptsAndQuestionSetParentsAndMarkMandatoryUnpracticed() throws Exception {
        UUID student = fixtures.createStudent("ac2-metrics");
        UUID otherStudent = fixtures.createStudent("ac2-other");
        UUID exam = fixtures.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán", Map.of());

        Instant t = NOW.minusSeconds(3600);
        // Rush B + question set parent/2 children + out-of-scope item + PENDING_REVIEW essay
        UUID parentId = UUID.randomUUID();
        List<ItemSpec> items = new ArrayList<>();
        // Parent QUESTION_SET must NOT be counted; its 2 children ARE counted (AC-39)
        items.add(new ItemSpec(parentId, UUID.randomUUID(), AnalysisFixtures.TOAN_ID,
                QuestionType.QUESTION_SET, null, true, ItemOutcome.CORRECT, t, List.of()));
        items.add(new ItemSpec(UUID.randomUUID(), UUID.randomUUID(), AnalysisFixtures.TOAN_ID,
                QuestionType.SINGLE_CHOICE, parentId, true, ItemOutcome.CORRECT, t, List.of()));
        items.add(new ItemSpec(UUID.randomUUID(), UUID.randomUUID(), AnalysisFixtures.TOAN_ID,
                QuestionType.SINGLE_CHOICE, parentId, true, ItemOutcome.CORRECT, t, List.of()));
        // 1 more CORRECT, 9 WRONG, 38 BLANK -> total 50 countable, 12 answered (24%), 3 correct (25%) (AC-37)
        items.add(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT, t, List.of()));
        for (int i = 0; i < 9; i++) {
            items.add(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG, t, List.of()));
        }
        for (int i = 0; i < 38; i++) {
            items.add(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.BLANK, t, List.of()));
        }
        // PENDING_REVIEW item excluded from countable (AC-44)
        items.add(new ItemSpec(UUID.randomUUID(), UUID.randomUUID(), AnalysisFixtures.TOAN_ID,
                QuestionType.ESSAY, null, true, ItemOutcome.PENDING_REVIEW, t, List.of()));
        // Out-of-scope item excluded
        items.add(new ItemSpec(UUID.randomUUID(), UUID.randomUUID(), AnalysisFixtures.LY_ID,
                QuestionType.SINGLE_CHOICE, null, false, ItemOutcome.CORRECT, t, List.of()));

        fixtures.insertAttempt(student, exam, 1, "HSA Toán", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.PENDING_REVIEW, null, t, null, null, items);

        // Faulted, ABORTED, GRADING_ERROR, and another student's attempt must all be excluded (AC-44 + isolation)
        fixtures.insertAttempt(student, exam, 1, "Faulted", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, "SYSTEM_FAULT", t, null, null,
                List.of(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT, t, List.of())));
        fixtures.insertAttempt(student, exam, 1, "Aborted", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.ABORTED, null, t, null, null,
                List.of(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT, t, List.of())));
        fixtures.insertAttempt(student, exam, 1, "Error", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.GRADING_ERROR, null, t, null, null,
                List.of(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT, t, List.of())));
        fixtures.insertAttempt(otherStudent, exam, 1, "Other Student", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, t, null, null,
                List.of(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT, t, List.of())));

        JsonNode whole = getAnalysis(student, "/api/v1/me/practice-analysis?kind=HSA&range=D90");
        assertThat(whole.at("/summary/attemptCount").asInt()).isEqualTo(1);
        assertThat(whole.at("/summary/countableCount").asInt()).isEqualTo(50);
        assertThat(whole.at("/summary/answeredCount").asInt()).isEqualTo(12);
        assertThat(whole.at("/summary/correctCount").asInt()).isEqualTo(3);
        assertThat(whole.at("/summary/completionRate").asDouble()).isCloseTo(0.24, within(1e-9));
        assertThat(whole.at("/summary/accuracyRate").asDouble()).isCloseTo(0.25, within(1e-9));

        // AC-46: HSA mandatory subjects are TOAN and VAN -> VAN is UNPRACTICED, elective LY is omitted
        List<String> codes = new ArrayList<>();
        String vanStatus = null;
        for (JsonNode row : whole.path("subjectStats")) {
            codes.add(row.path("subjectCode").asText());
            if ("VAN".equals(row.path("subjectCode").asText())) {
                vanStatus = row.path("practiceStatus").asText();
            }
        }
        assertThat(codes).containsExactlyInAnyOrder("TOAN", "VAN");
        assertThat(vanStatus).isEqualTo("UNPRACTICED");
    }

    @Test
    void ac3_twoExamsMergeRequiredGroupsAndReusesAnalysisRunWithoutDuplicating() throws Exception {
        UUID student = fixtures.createStudent("ac3-two-exams");
        KnowledgeChain alg = fixtures.insertKnowledgeChain("ALG", "Đại số", "Hàm số", "Cực trị");
        KnowledgeChain geo = fixtures.insertKnowledgeChain("GEO", "Hình học", "Không gian", "Khoảng cách");
        KnowledgeChain prob = fixtures.insertKnowledgeChain("PROB", "Xác suất", "Biến cố", "Quy tắc cộng");

        UUID exam1 = fixtures.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán 01",
                Map.of("TOAN", List.of(
                        new TopicQuotaSpec("Đại số", "REQUIRED", Set.of(alg.chapterId())),
                        new TopicQuotaSpec("Hình học", "REQUIRED", Set.of(geo.chapterId())))));
        UUID exam2 = fixtures.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán 02",
                Map.of("TOAN", List.of(
                        new TopicQuotaSpec("Đại số", "REQUIRED", Set.of(alg.chapterId())),
                        // Legacy/omitted enforcement (null) defaults to REQUIRED across exam module
                        new TopicQuotaSpec("Xác suất", null, Set.of(prob.chapterId())),
                        new TopicQuotaSpec("Tham khảo", "REFERENCE", Set.of(geo.chapterId())))));

        // 3 attempts: 20 alg + 20 geo + 5 prob = 45 distinct questions, 39 correct -> STRENGTH
        List<ItemSpec> a1Items = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            a1Items.add(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID,
                    i < 18 ? ItemOutcome.CORRECT : ItemOutcome.WRONG, NOW.minusSeconds(7200), List.of(alg.leafId())));
        }
        List<ItemSpec> a2Items = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            a2Items.add(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID,
                    i < 17 ? ItemOutcome.CORRECT : ItemOutcome.WRONG, NOW.minusSeconds(3600), List.of(geo.leafId())));
        }
        List<ItemSpec> a3Items = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            a3Items.add(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID,
                    i < 4 ? ItemOutcome.CORRECT : ItemOutcome.WRONG, NOW.minusSeconds(1800), List.of(prob.leafId())));
        }

        fixtures.insertAttempt(student, exam1, 1, "HSA Toán 01", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(7200), null, null, a1Items);
        fixtures.insertAttempt(student, exam1, 1, "HSA Toán 01", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(3600), null, null, a2Items);
        fixtures.insertAttempt(student, exam2, 1, "HSA Toán 02", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(1800), null, null, a3Items);

        String url = "/api/v1/me/practice-analysis?kind=HSA&subjectItemId=" + AnalysisFixtures.TOAN_ID + "&range=D90";
        JsonNode first = getAnalysis(student, url);
        assertThat(first.at("/scopeLabel/code").asText()).isEqualTo("STRENGTH");
        assertThat(first.at("/subjectStats/0/strands")).hasSize(3);
        assertThat(fixtures.countAnalysisRuns(student)).isEqualTo(1);

        // AC-8: Calling again with identical data reuses the same analysis_run without inserting a duplicate
        JsonNode second = getAnalysis(student, url);
        assertThat(second.path("analysisRunId").asText()).isEqualTo(first.path("analysisRunId").asText());
        assertThat(fixtures.countAnalysisRuns(student)).isEqualTo(1);

        // Verify PracticeAnalysisPort SPI returns consistent basis and reuses run
        PracticeAnalysisPort.AnalysisBasis basis = practiceAnalysisPort.basis(
                student,
                new PracticeAnalysisPort.AnalysisScope(
                        "HSA", AnalysisFixtures.TOAN_ID, PracticeAnalysisPort.Range.D90));
        assertThat(basis.analysisRunId().toString()).isEqualTo(first.path("analysisRunId").asText());
        assertThat(basis.scopeLabel().code()).isEqualTo(PracticeAnalysisPort.LabelCode.STRENGTH);
        assertThat(basis.examVersions()).hasSize(2);
        assertThat(basis.strands()).hasSize(3);
        assertThat(basis.validBasisItems()).hasSize(45);
        assertThat(fixtures.countAnalysisRuns(student)).isEqualTo(1);

        // Whole Exam (subject_item_id IS NULL) also reuses its analysis_run via UNIQUE NULLS NOT DISTINCT
        String wholeUrl = "/api/v1/me/practice-analysis?kind=HSA&range=D90";
        JsonNode wholeFirst = getAnalysis(student, wholeUrl);
        JsonNode wholeSecond = getAnalysis(student, wholeUrl);
        assertThat(wholeSecond.path("analysisRunId").asText()).isEqualTo(wholeFirst.path("analysisRunId").asText());
        assertThat(fixtures.countAnalysisRuns(student)).isEqualTo(2);
    }

    @Test
    void ac4_and_ac6_currentTreeMoveAndDeleteAndRangeChange() throws Exception {
        UUID student = fixtures.createStudent("ac4-ac6-tree-range");
        KnowledgeChain c1 = fixtures.insertKnowledgeChain("T1", "Chương 1", "Bài 1", "Lá di chuyển");
        UUID topic2 = fixtures.insertKnowledgeNode(c1.chapterId(), (short) 2, "BAI-T2", "Bài 2", "Topic 2");
        UUID exam = fixtures.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán", Map.of());

        Instant fortyDaysAgo = NOW.minusSeconds(40L * 86400);
        Instant twoDaysAgo = NOW.minusSeconds(2L * 86400);

        fixtures.insertAttempt(student, exam, 1, "HSA Toán", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, fortyDaysAgo, null, null,
                List.of(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.WRONG, fortyDaysAgo, List.of(c1.leafId()))));
        fixtures.insertAttempt(student, exam, 1, "HSA Toán", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, twoDaysAgo, null, null,
                List.of(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT, twoDaysAgo, List.of(c1.leafId()))));

        String d90Url = "/api/v1/me/practice-analysis?kind=HSA&subjectItemId=" + AnalysisFixtures.TOAN_ID + "&range=D90";
        String d30Url = "/api/v1/me/practice-analysis?kind=HSA&subjectItemId=" + AnalysisFixtures.TOAN_ID + "&range=D30";

        // AC-50: D90 includes 2 attempts & 2 basis items, D30 includes 1 attempt & 1 basis item
        JsonNode d90 = getAnalysis(student, d90Url);
        assertThat(d90.at("/summary/attemptCount").asInt()).isEqualTo(2);
        assertThat(d90.at("/topicStats/0/topicItemId").asText()).isEqualTo(c1.topicId().toString());

        JsonNode d30 = getAnalysis(student, d30Url);
        assertThat(d30.at("/summary/attemptCount").asInt()).isEqualTo(1);
        assertThat(d30.at("/progress")).hasSize(1);

        // AC-47b: Move leaf from Bài 1 to Bài 2 -> analysis remaps to Bài 2
        fixtures.moveKnowledgeLeaf(c1.leafId(), topic2);
        JsonNode afterMove = getAnalysis(student, d90Url);
        assertThat(afterMove.at("/topicStats")).hasSize(1);
        assertThat(afterMove.at("/topicStats/0/topicItemId").asText()).isEqualTo(topic2.toString());

        // AC-47b: Delete leaf -> no topic stats, subject sample still has 2 questions
        fixtures.deleteKnowledgeNode(c1.leafId());
        JsonNode afterDelete = getAnalysis(student, d90Url);
        assertThat(afterDelete.at("/topicStats")).isEmpty();
        assertThat(afterDelete.at("/subjectStats/0/sampleQuestionCount").asInt()).isEqualTo(2);
    }

    @Test
    void rejectsAnonymousNonLearnerInvalidParamsAndUnknownScope() throws Exception {
        mockMvc.perform(get("/api/v1/me/practice-analysis"))
                .andExpect(status().isUnauthorized());

        UUID manager = AttemptTestFixtures.createManageAccount(jdbc, "ac-mgr");
        try {
            mockMvc.perform(get("/api/v1/me/practice-analysis")
                            .with(AttemptTestFixtures.asManageUser(manager, "ac-mgr")))
                    .andExpect(status().isForbidden());
        } finally {
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", manager);
        }

        // /api/v1/me/** uses AttemptAccessGate.requireLearner() which forbids platform admin (realm MASTER)
        mockMvc.perform(get("/api/v1/me/practice-analysis")
                        .with(asPlatformAdmin()))
                .andExpect(status().isForbidden());

        UUID student = fixtures.createStudent("ac-param-check");
        mockMvc.perform(get("/api/v1/me/practice-analysis?range=INVALID")
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/me/practice-analysis?kind=NO_SUCH_KIND")
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/me/practice-analysis?kind=HSA&subjectItemId=" + UUID.randomUUID())
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andExpect(status().isNotFound());

        assertThat(fixtures.countAnalysisRuns(student)).isZero();
    }

    @Test
    void cr1_subjectAnalysisMatchesFixtureNumbersUpdatesRunOnLevelChangeAndPopulatesSpiBasis() throws Exception {
        UUID student = fixtures.createStudent("cr1-subject-full");
        KnowledgeChain csc = fixtures.insertKnowledgeChain("CR1CSC", "Đại số", "Cấp số cộng", "Tìm số hạng");
        KnowledgeChain hs = fixtures.insertKnowledgeChain("CR1HS", "Đại số", "Hàm số", "Đạo hàm");
        KnowledgeChain gh = fixtures.insertKnowledgeChain("CR1GH", "Giải tích", "Giới hạn", "Giới hạn dãy");

        UUID exam = fixtures.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán CR1",
                Map.of("TOAN", List.of(
                        new TopicQuotaSpec("Đại số", "REQUIRED", Set.of(csc.chapterId(), hs.chapterId())),
                        new TopicQuotaSpec("Giải tích", "REQUIRED", Set.of(gh.chapterId())))));

        UUID nbId = fixtures.levelIdByCode("NB");
        UUID thId = fixtures.levelIdByCode("TH");
        UUID vdId = fixtures.levelIdByCode("VD");

        UUID qToMoveFromThToVd = null;
        List<ItemSpec> allDistinct = new ArrayList<>(68);
        Instant tBase = NOW.minusSeconds(86400L * 20);

        for (int i = 0; i < 2; i++) {
            UUID q = fixtures.insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.SHORT_ANSWER, nbId);
            allDistinct.add(new ItemSpec(UUID.randomUUID(), q, AnalysisFixtures.TOAN_ID, QuestionType.SHORT_ANSWER,
                    null, true, ItemOutcome.CORRECT, tBase, List.of(csc.leafId())));
        }
        {
            UUID q = fixtures.insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.SHORT_ANSWER, nbId);
            allDistinct.add(new ItemSpec(UUID.randomUUID(), q, AnalysisFixtures.TOAN_ID, QuestionType.SHORT_ANSWER,
                    null, true, ItemOutcome.WRONG, tBase, List.of(csc.leafId())));
        }
        for (int i = 0; i < 3; i++) {
            UUID q = fixtures.insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.SHORT_ANSWER, thId);
            if (qToMoveFromThToVd == null) {
                qToMoveFromThToVd = q;
            }
            allDistinct.add(new ItemSpec(UUID.randomUUID(), q, AnalysisFixtures.TOAN_ID, QuestionType.SHORT_ANSWER,
                    null, true, ItemOutcome.WRONG, tBase, List.of(csc.leafId())));
        }
        for (int i = 0; i < 2; i++) {
            UUID q = fixtures.insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.SHORT_ANSWER, vdId);
            allDistinct.add(new ItemSpec(UUID.randomUUID(), q, AnalysisFixtures.TOAN_ID, QuestionType.SHORT_ANSWER,
                    null, true, ItemOutcome.WRONG, tBase, List.of(csc.leafId())));
        }
        for (int i = 0; i < 2; i++) {
            UUID q = fixtures.insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.SHORT_ANSWER, null);
            allDistinct.add(new ItemSpec(UUID.randomUUID(), q, AnalysisFixtures.TOAN_ID, QuestionType.SHORT_ANSWER,
                    null, true, ItemOutcome.WRONG, tBase, List.of(csc.leafId())));
        }
        for (int i = 0; i < 2; i++) {
            UUID q = fixtures.insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.MULTIPLE_CHOICE, nbId);
            allDistinct.add(new ItemSpec(UUID.randomUUID(), q, AnalysisFixtures.TOAN_ID, QuestionType.MULTIPLE_CHOICE,
                    null, true, ItemOutcome.CORRECT, tBase, List.of(csc.leafId())));
        }
        for (int i = 0; i < 3; i++) {
            UUID q = fixtures.insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.MULTIPLE_CHOICE, thId);
            allDistinct.add(new ItemSpec(UUID.randomUUID(), q, AnalysisFixtures.TOAN_ID, QuestionType.MULTIPLE_CHOICE,
                    null, true, ItemOutcome.CORRECT, tBase, List.of(csc.leafId())));
        }
        for (int i = 0; i < 10; i++) {
            UUID q = fixtures.insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.MULTIPLE_CHOICE, null);
            allDistinct.add(new ItemSpec(UUID.randomUUID(), q, AnalysisFixtures.TOAN_ID, QuestionType.MULTIPLE_CHOICE,
                    null, true, ItemOutcome.WRONG, tBase, List.of(csc.leafId())));
        }

        for (int i = 0; i < 12; i++) {
            UUID q = fixtures.insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE, thId);
            allDistinct.add(new ItemSpec(UUID.randomUUID(), q, AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE,
                    null, true, i < 9 ? ItemOutcome.CORRECT : ItemOutcome.WRONG, tBase, List.of(hs.leafId())));
        }
        for (int i = 0; i < 6; i++) {
            UUID q = fixtures.insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.TRUE_FALSE, nbId);
            allDistinct.add(new ItemSpec(UUID.randomUUID(), q, AnalysisFixtures.TOAN_ID, QuestionType.TRUE_FALSE,
                    null, true, i < 4 ? ItemOutcome.CORRECT : ItemOutcome.WRONG, tBase, List.of(hs.leafId())));
        }

        for (int i = 0; i < 25; i++) {
            UUID q = fixtures.insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.MULTIPLE_CHOICE, nbId);
            allDistinct.add(new ItemSpec(UUID.randomUUID(), q, AnalysisFixtures.TOAN_ID, QuestionType.MULTIPLE_CHOICE,
                    null, true, i < 22 ? ItemOutcome.CORRECT : ItemOutcome.WRONG, tBase, List.of(gh.leafId())));
        }

        List<ItemSpec> correctPool = allDistinct.stream().filter(i -> i.outcome() == ItemOutcome.CORRECT).toList();
        List<ItemSpec> wrongPool = allDistinct.stream().filter(i -> i.outcome() == ItemOutcome.WRONG).toList();

        int[] targetCorrect = {8, 10, 12, 14};
        int cIdx = 0;
        int wIdx = 0;
        for (int a = 0; a < 4; a++) {
            Instant fin = NOW.minusSeconds((4L - a) * 86400L * 3L);
            List<ItemSpec> batch = new ArrayList<>(20);
            for (int k = 0; k < targetCorrect[a]; k++) {
                ItemSpec src = (cIdx < correctPool.size()) ? correctPool.get(cIdx++) : correctPool.get(k);
                batch.add(new ItemSpec(UUID.randomUUID(), src.questionId(), src.subjectItemId(), src.questionType(),
                        null, true, ItemOutcome.CORRECT, fin.minusSeconds(60), src.mapidIds()));
            }
            for (int k = 0; k < 20 - targetCorrect[a]; k++) {
                ItemSpec src = (wIdx < wrongPool.size()) ? wrongPool.get(wIdx++) : wrongPool.get(k);
                batch.add(new ItemSpec(UUID.randomUUID(), src.questionId(), src.subjectItemId(), src.questionType(),
                        null, true, ItemOutcome.WRONG, fin.minusSeconds(60), src.mapidIds()));
            }
            fixtures.insertAttempt(student, exam, 1, "HSA Toán " + (a + 1), "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                    AttemptState.SCORED, null, fin, null, null, batch);
        }

        String url = "/api/v1/me/practice-analysis?kind=HSA&subjectItemId=" + AnalysisFixtures.TOAN_ID + "&range=D90";
        JsonNode body = getAnalysis(student, url);

        assertThat(body.path("ruleVersion").asInt()).isEqualTo(3);
        UUID firstRunId = UUID.fromString(body.path("analysisRunId").asText());
        assertThat(fixtures.ruleVersionOfRun(firstRunId)).isEqualTo(3);
        assertThat(fixtures.countAnalysisRuns(student)).isEqualTo(1);

        assertThat(body.at("/level/code").asText()).isEqualTo("AVERAGE");
        assertThat(body.at("/level/rate").asDouble()).isCloseTo(42.0 / 68.0, within(1e-9));
        assertThat(body.has("examLevel")).isFalse();
        assertThat(body.has("practicePlan")).isFalse();

        JsonNode qtStats = body.path("questionTypeStats");
        assertThat(qtStats).hasSize(4);
        assertThat(qtStats.get(0).path("questionType").asText()).isEqualTo("MULTIPLE_CHOICE");
        assertThat(qtStats.get(1).path("questionType").asText()).isEqualTo("SINGLE_CHOICE");
        assertThat(qtStats.get(1).path("rate").asDouble()).isCloseTo(0.75, within(1e-9));
        assertThat(qtStats.get(1).at("/level/code").asText()).isEqualTo("FAIR");
        assertThat(qtStats.get(1).at("/label/code").asText()).isEqualTo("NEUTRAL");
        assertThat(qtStats.get(2).path("questionType").asText()).isEqualTo("SHORT_ANSWER");
        assertThat(qtStats.get(2).at("/label/code").asText()).isEqualTo("NEEDS_WORK");
        assertThat(qtStats.get(3).path("questionType").asText()).isEqualTo("TRUE_FALSE");
        assertThat(qtStats.get(3).has("rate")).isFalse();
        assertThat(qtStats.get(3).has("label")).isFalse();
        assertThat(qtStats.get(3).at("/level/code").asText()).isEqualTo("NOT_ENOUGH");
        assertThat(qtStats.get(3).path("missingQuestions").asInt()).isEqualTo(4);

        assertThat(body.at("/stability/code").asText()).isEqualTo("VARIABLE");
        assertThat(body.at("/stability/stdDevPoints").asDouble()).isEqualTo(11.2);
        assertThat(body.at("/stability/attemptCount").asInt()).isEqualTo(4);
        assertThat(body.at("/trend/code").asText()).isEqualTo("IMPROVING");
        assertThat(body.at("/trend/deltaPoints").asDouble()).isEqualTo(20.0);
        assertThat(body.at("/trend/attemptCount").asInt()).isEqualTo(4);

        assertThat(body.path("focusItems")).hasSize(1);
        JsonNode focus0 = body.at("/focusItems/0");
        assertThat(focus0.at("/level/code").asText()).isEqualTo("VERY_WEAK");
        assertThat(focus0.at("/practicePlan/kind").asText()).isEqualTo("PRACTICE");
        assertThat(focus0.at("/practicePlan/questionCount").asInt()).isEqualTo(10);
        assertThat(focus0.at("/practicePlan/levelCode").asText()).isEqualTo("TH");
        assertThat(focus0.at("/practicePlan/questionTypes")).hasSize(1);
        assertThat(focus0.at("/practicePlan/questionTypes/0").asText()).isEqualTo("SHORT_ANSWER");

        JsonNode hsTopicRow = null;
        for (JsonNode tr : body.path("topicStats")) {
            if (hs.topicId().toString().equals(tr.path("topicItemId").asText())) {
                hsTopicRow = tr;
            }
        }
        assertThat(hsTopicRow).isNotNull();
        assertThat(hsTopicRow.at("/level/code").asText()).isEqualTo("NOT_ENOUGH");
        assertThat(hsTopicRow.at("/practicePlan/kind").asText()).isEqualTo("FILL_GAP");
        assertThat(hsTopicRow.at("/practicePlan/missingQuestions").asInt()).isEqualTo(7);
        assertThat(hsTopicRow.path("practicePlan").has("missingAttempts")).isFalse();

        PracticeAnalysisPort.AnalysisBasis basis = practiceAnalysisPort.basis(
                student,
                new PracticeAnalysisPort.AnalysisScope("HSA", AnalysisFixtures.TOAN_ID, PracticeAnalysisPort.Range.D90));
        assertThat(basis.ruleVersion()).isEqualTo(3);
        assertThat(basis.scopeLevel().code()).isEqualTo("AVERAGE");
        assertThat(basis.examLevel()).isNull();
        assertThat(basis.questionTypeStats()).hasSize(4);
        assertThat(basis.difficultyStats()).isNotEmpty();
        assertThat(basis.stability().code()).isEqualTo("VARIABLE");
        assertThat(basis.stability().stdDevPoints()).isEqualTo(11.2);
        assertThat(basis.trend().code()).isEqualTo("IMPROVING");
        assertThat(basis.trend().deltaPoints()).isEqualTo(20.0);
        assertThat(basis.practicePlan()).isNull();
        assertThat(basis.focusTargets()).hasSize(1);
        assertThat(basis.focusTargets().getFirst().level().code()).isEqualTo("VERY_WEAK");
        assertThat(basis.focusTargets().getFirst().practicePlan().levelCode()).isEqualTo("TH");
        assertThat(basis.focusTargets().getFirst().practicePlan().questionTypes()).containsExactly("SHORT_ANSWER");
        assertThat(basis.strengthTargets()).hasSize(1);
        assertThat(basis.strengthTargets().getFirst().level().code()).isEqualTo("GOOD");

        int thBefore = findDifficultyCount(body.path("difficultyStats"), "TH");
        int vdBefore = findDifficultyCount(body.path("difficultyStats"), "VD");
        fixtures.updateQuestionLevel(qToMoveFromThToVd, vdId);

        JsonNode afterLevelChange = getAnalysis(student, url);
        assertThat(findDifficultyCount(afterLevelChange.path("difficultyStats"), "TH")).isEqualTo(thBefore - 1);
        assertThat(findDifficultyCount(afterLevelChange.path("difficultyStats"), "VD")).isEqualTo(vdBefore + 1);
        assertThat(afterLevelChange.path("analysisRunId").asText()).isNotEqualTo(firstRunId.toString());
        assertThat(fixtures.countAnalysisRuns(student)).isEqualTo(2);

        JsonNode reopened = getAnalysis(student, url);
        assertThat(reopened.path("analysisRunId").asText()).isEqualTo(afterLevelChange.path("analysisRunId").asText());
        assertThat(fixtures.countAnalysisRuns(student)).isEqualTo(2);
    }

    @Test
    void cr1_wholeExamLevelPoolsCountsWithoutAveragingAndReportsMissingOrUnpracticedSubjects() throws Exception {
        UUID student = fixtures.createStudent("cr1-exam-level");
        KnowledgeChain alg = fixtures.insertKnowledgeChain("ELALG", "Đại số", "Hàm số", "Cực trị");
        KnowledgeChain read = fixtures.insertKnowledgeChain("ELREAD", "Đọc hiểu", "Văn bản", "Ý chính");
        KnowledgeChain write = fixtures.insertKnowledgeChain("ELWRITE", "Nghị luận", "Xã hội", "Lập luận");

        UUID exam = fixtures.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "FULL", null, "HSA Full CR1",
                Map.of(
                        "TOAN", List.of(new TopicQuotaSpec("Đại số", "REQUIRED", Set.of(alg.chapterId()))),
                        "VAN", List.of(
                                new TopicQuotaSpec("Đọc hiểu", "REQUIRED", Set.of(read.chapterId())),
                                new TopicQuotaSpec("Nghị luận", "REQUIRED", Set.of(write.chapterId())))));

        for (int a = 0; a < 3; a++) {
            Instant fin = NOW.minusSeconds((6L - a) * 86400L);
            int n = (a == 2) ? 20 : 15;
            int corr = (a == 2) ? 14 : 11;
            List<ItemSpec> items = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                items.add(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID,
                        i < corr ? ItemOutcome.CORRECT : ItemOutcome.WRONG, fin.minusSeconds(30), List.of(alg.leafId())));
            }
            fixtures.insertAttempt(student, exam, 1, "HSA Toán " + a, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                    AttemptState.SCORED, null, fin, null, null, items);
        }

        String wholeUrl = "/api/v1/me/practice-analysis?kind=HSA&range=D90";
        JsonNode unpracticed = getAnalysis(student, wholeUrl);
        assertThat(unpracticed.has("level")).isFalse();
        assertThat(unpracticed.has("questionTypeStats")).isFalse();
        assertThat(unpracticed.has("difficultyStats")).isFalse();
        assertThat(unpracticed.at("/examLevel/level/code").asText()).isEqualTo("NOT_ENOUGH");
        assertThat(unpracticed.at("/examLevel/missingSubjects")).hasSize(1);
        assertThat(unpracticed.at("/examLevel/missingSubjects/0/code").asText()).isEqualTo("VAN");
        assertThat(unpracticed.at("/examLevel/missingSubjects/0/reason").asText()).isEqualTo("NOT_PRACTICED");

        int[] vanCounts = {15, 15, 13};
        int[] vanCorrect = {10, 10, 8};
        for (int a = 0; a < 3; a++) {
            Instant fin = NOW.minusSeconds((3L - a) * 86400L);
            List<ItemSpec> items = new ArrayList<>();
            for (int i = 0; i < vanCounts[a]; i++) {
                UUID leaf = (a == 2 && i >= 10) ? write.leafId() : read.leafId();
                items.add(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.VAN_ID,
                        i < vanCorrect[a] ? ItemOutcome.CORRECT : ItemOutcome.WRONG, fin.minusSeconds(30), List.of(leaf)));
            }
            fixtures.insertAttempt(student, exam, 1, "HSA Văn " + a, "HSA", "SUBJECT", AnalysisFixtures.VAN_ID,
                    AttemptState.SCORED, null, fin, null, null, items);
        }

        JsonNode vanMissing = getAnalysis(student, wholeUrl);
        assertThat(vanMissing.at("/examLevel/level/code").asText()).isEqualTo("NOT_ENOUGH");
        assertThat(vanMissing.at("/examLevel/missingSubjects")).hasSize(1);
        assertThat(vanMissing.at("/examLevel/missingSubjects/0/code").asText()).isEqualTo("VAN");
        assertThat(vanMissing.at("/examLevel/missingSubjects/0/reason").asText()).isEqualTo("NOT_ENOUGH");

        Instant finFinal = NOW.minusSeconds(3600);
        fixtures.insertAttempt(student, exam, 1, "HSA Văn 4", "HSA", "SUBJECT", AnalysisFixtures.VAN_ID,
                AttemptState.SCORED, null, finFinal, null, null,
                List.of(
                        ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.VAN_ID, ItemOutcome.CORRECT, finFinal.minusSeconds(20), List.of(write.leafId())),
                        ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.VAN_ID, ItemOutcome.CORRECT, finFinal.minusSeconds(10), List.of(write.leafId()))));

        JsonNode eligible = getAnalysis(student, wholeUrl);
        assertThat(eligible.at("/examLevel/missingSubjects")).isEmpty();
        assertThat(eligible.at("/examLevel/level/code").asText()).isEqualTo("FAIR");
        assertThat(eligible.at("/examLevel/level/rate").asDouble()).isCloseTo(66.0 / 95.0, within(1e-12));
        assertThat(eligible.at("/examLevel/level/wilsonLower").asDouble()).isCloseTo(0.5960660384906856, within(1e-12));
        assertThat(eligible.at("/examLevel/level/wilsonUpper").asDouble()).isCloseTo(0.7782708077960055, within(1e-12));

        PracticeAnalysisPort.AnalysisBasis wholeBasis = practiceAnalysisPort.basis(
                student,
                new PracticeAnalysisPort.AnalysisScope("HSA", null, PracticeAnalysisPort.Range.D90));
        assertThat(wholeBasis.scopeLevel()).isNull();
        assertThat(wholeBasis.examLevel().level().code()).isEqualTo("FAIR");
        assertThat(wholeBasis.examLevel().level().rate()).isCloseTo(66.0 / 95.0, within(1e-12));
        assertThat(wholeBasis.examLevel().missingSubjects()).isEmpty();
        assertThat(wholeBasis.questionTypeStats()).isNull();
        assertThat(wholeBasis.difficultyStats()).isNull();
    }

    @Test
    void cr1_noAttemptsAndCoverageUnknownReturnExpectedPlanAndStabilityTrend() throws Exception {
        UUID emptyStudent = fixtures.createStudent("cr1-no-attempts");
        JsonNode noAttempts = getAnalysis(emptyStudent, "/api/v1/me/practice-analysis");
        assertThat(noAttempts.path("ruleVersion").asInt()).isEqualTo(3);
        assertThat(noAttempts.has("level")).isFalse();
        assertThat(noAttempts.has("examLevel")).isFalse();
        assertThat(noAttempts.has("practicePlan")).isFalse();
        assertThat(noAttempts.at("/stability/code").asText()).isEqualTo("NOT_ENOUGH");
        assertThat(noAttempts.at("/stability/attemptCount").asInt()).isZero();
        assertThat(noAttempts.at("/trend/code").asText()).isEqualTo("NOT_ENOUGH");
        assertThat(noAttempts.at("/trend/attemptCount").asInt()).isZero();

        UUID covStudent = fixtures.createStudent("cr1-cov-unknown");
        UUID exam = fixtures.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA No Groups", Map.of());
        for (int a = 0; a < 3; a++) {
            Instant fin = NOW.minusSeconds((3L - a) * 86400L);
            List<ItemSpec> items = new ArrayList<>();
            for (int i = 0; i < 15; i++) {
                items.add(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID,
                        i < 10 ? ItemOutcome.CORRECT : ItemOutcome.WRONG, fin.minusSeconds(10), List.of()));
            }
            fixtures.insertAttempt(covStudent, exam, 1, "No Group " + a, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                    AttemptState.SCORED, null, fin, null, null, items);
        }

        JsonNode covBody = getAnalysis(
                covStudent, "/api/v1/me/practice-analysis?kind=HSA&subjectItemId=" + AnalysisFixtures.TOAN_ID + "&range=D90");
        assertThat(covBody.at("/level/code").asText()).isEqualTo("FAIR");
        assertThat(covBody.at("/level/rate").asDouble()).isCloseTo(30.0 / 45.0, within(1e-9));
        assertThat(covBody.at("/scopeLabel/code").asText()).isEqualTo("NOT_ENOUGH");
        assertThat(covBody.at("/scopeLabel/coverageUnknown").asBoolean()).isTrue();
        assertThat(covBody.at("/practicePlan/kind").asText()).isEqualTo("FILL_GAP");
        assertThat(covBody.at("/practicePlan/coverageUnknown").asBoolean()).isTrue();
        assertThat(covBody.path("practicePlan").has("missingQuestions")).isFalse();
        assertThat(covBody.path("practicePlan").has("missingAttempts")).isFalse();
        assertThat(covBody.path("practicePlan").has("missingStrands")).isFalse();
    }

    @Test
    void ac110_ruleVersion3WritesNewAnalysisRunWithChapterStrandMinShareAndReusesOnReopen() throws Exception {
        UUID student = fixtures.createStudent("cr2-ac110-run");
        KnowledgeChain ch1 = fixtures.insertKnowledgeChain("CR2A", "Đại số", "Hàm số", "Cực trị");
        UUID exam = fixtures.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán CR2", Map.of());

        for (int a = 0; a < 3; a++) {
            Instant fin = NOW.minusSeconds((3L - a) * 86400L);
            List<ItemSpec> items = new ArrayList<>();
            for (int i = 0; i < 15; i++) {
                items.add(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID,
                        i < 12 ? ItemOutcome.CORRECT : ItemOutcome.WRONG, fin.minusSeconds(10), List.of(ch1.leafId())));
            }
            fixtures.insertAttempt(student, exam, 1, "HSA Toán " + a, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                    AttemptState.SCORED, null, fin, null, null, items);
        }

        // Seed a prior rule_version = 2 run for the same scope to prove v2 -> v3 inserts a new run.
        UUID legacyRunId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO attempt.analysis_run (
                    id, owner_id, exam_kind_code, subject_item_id, range_code,
                    rule_version, input_digest, thresholds, exam_versions,
                    strands, basis_items, labels, computed_at
                )
                VALUES (?, ?, 'HSA', ?, 'D90', 2, 'legacy-v2-digest', '{}'::jsonb, '[]'::jsonb,
                        '{}'::jsonb, '[]'::jsonb, '{}'::jsonb, ?)
                """,
                legacyRunId, student, AnalysisFixtures.TOAN_ID, java.sql.Timestamp.from(NOW.minusSeconds(600)));
        assertThat(fixtures.countAnalysisRuns(student)).isEqualTo(1);

        String url = "/api/v1/me/practice-analysis?kind=HSA&subjectItemId=" + AnalysisFixtures.TOAN_ID + "&range=D90";
        JsonNode first = getAnalysis(student, url);
        assertThat(first.path("ruleVersion").asInt()).isEqualTo(3);
        UUID v3RunId = UUID.fromString(first.path("analysisRunId").asText());
        assertThat(v3RunId).isNotEqualTo(legacyRunId);
        assertThat(fixtures.ruleVersionOfRun(v3RunId)).isEqualTo(3);
        assertThat(fixtures.countAnalysisRuns(student)).isEqualTo(2);

        String thresholdsJson = jdbc.queryForObject(
                "SELECT thresholds::text FROM attempt.analysis_run WHERE id = ?", String.class, v3RunId);
        JsonNode thresholds = objectMapper.readTree(thresholdsJson);
        assertThat(thresholds.path("chapterStrandMinShare").asDouble()).isCloseTo(0.10, within(1e-9));

        JsonNode reopened = getAnalysis(student, url);
        assertThat(reopened.path("analysisRunId").asText()).isEqualTo(v3RunId.toString());
        assertThat(fixtures.countAnalysisRuns(student)).isEqualTo(2);
    }

    @Test
    void adminEndpointReturnsStudentAnalysisEnforcesPermissionAndHandlesEmptyOrMissingUser() throws Exception {
        UUID student = fixtures.createStudent("admin-pa-student");
        UUID emptyStudent = fixtures.createStudent("admin-pa-empty");
        UUID hsaExam = fixtures.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "FULL", null, "HSA Full", Map.of());
        UUID qdaExam = fixtures.insertPublishedExamVersion(
                AnalysisFixtures.QDA_KIND_ID, "QDA", "FULL", null, "QDA Full", Map.of());

        Instant yesterday = NOW.minusSeconds(86400);
        Instant lastWeek = NOW.minusSeconds(7L * 86400);

        fixtures.insertAttempt(
                student, qdaExam, 1, "QDA Full", "QDA", "FULL", null,
                AttemptState.SCORED, null, lastWeek, new BigDecimal("100"), new BigDecimal("150"),
                List.of(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT, lastWeek, List.of())));
        fixtures.insertAttempt(
                student, hsaExam, 1, "HSA Full", "HSA", "FULL", null,
                AttemptState.SCORED, null, yesterday, new BigDecimal("115"), new BigDecimal("150"),
                List.of(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT, yesterday, List.of())));

        // 1. Admin with USER.LEARNING_VIEW reads target student's analysis (default kind = HSA)
        MvcResult adminRes = mockMvc.perform(get("/api/v1/admin/users/{userId}/practice-analysis", student)
                        .with(asUser(Permissions.USER_LEARNING_VIEW)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode adminBody = objectMapper.readTree(adminRes.getResponse().getContentAsString());
        assertThat(adminBody.at("/filters/selectedKindCode").asText()).isEqualTo("HSA");
        assertThat(adminBody.at("/filters/availableKinds")).hasSize(2);
        assertThat(adminBody.at("/summary/attemptCount").asInt()).isEqualTo(1);
        assertThat(adminBody.at("/fullExamScores/0/displayScore").decimalValue()).isEqualByComparingTo("115");

        // 2. Selecting another kind via query parameter works
        MvcResult qdaRes = mockMvc.perform(get("/api/v1/admin/users/{userId}/practice-analysis?kind=QDA", student)
                        .with(asUser(Permissions.USER_LEARNING_VIEW)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode qdaBody = objectMapper.readTree(qdaRes.getResponse().getContentAsString());
        assertThat(qdaBody.at("/filters/selectedKindCode").asText()).isEqualTo("QDA");
        assertThat(qdaBody.at("/fullExamScores/0/displayScore").decimalValue()).isEqualByComparingTo("100");

        // 3. Super admin (platform admin) passes every gate
        mockMvc.perform(get("/api/v1/admin/users/{userId}/practice-analysis", student)
                        .with(asPlatformAdmin()))
                .andExpect(status().isOk());

        // 4. Missing USER.LEARNING_VIEW -> 403; unauthenticated -> 401
        mockMvc.perform(get("/api/v1/admin/users/{userId}/practice-analysis", student)
                        .with(asUser(Permissions.USER_VIEW)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/users/{userId}/practice-analysis", student))
                .andExpect(status().isUnauthorized());

        // 5. Student with no scored attempts -> 200 with empty availableKinds & NO_SCORED_ATTEMPTS
        MvcResult emptyRes = mockMvc.perform(get("/api/v1/admin/users/{userId}/practice-analysis", emptyStudent)
                        .with(asUser(Permissions.USER_LEARNING_VIEW)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode emptyBody = objectMapper.readTree(emptyRes.getResponse().getContentAsString());
        assertThat(emptyBody.at("/filters/selectedKindCode").isNull()).isTrue();
        assertThat(emptyBody.at("/filters/availableKinds")).isEmpty();
        assertThat(emptyBody.at("/summary/attemptCount").asInt()).isZero();
        assertThat(emptyBody.at("/notices/0/code").asText()).isEqualTo("NO_SCORED_ATTEMPTS");

        // 6. Unknown user -> 404
        mockMvc.perform(get("/api/v1/admin/users/{userId}/practice-analysis", UUID.randomUUID())
                        .with(asUser(Permissions.USER_LEARNING_VIEW)))
                .andExpect(status().isNotFound());
    }

    private static int findDifficultyCount(JsonNode diffArray, String levelCode) {
        for (JsonNode row : diffArray) {
            if (levelCode.equals(row.path("levelCode").asText())) {
                return row.path("sampleQuestions").asInt();
            }
        }
        return 0;
    }

    private JsonNode getAnalysis(UUID student, String url) throws Exception {
        MvcResult res = mockMvc.perform(get(url).with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }
}
