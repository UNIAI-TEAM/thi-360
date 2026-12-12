package vn.unicom.thi360.attempt.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.api.FinalAnswerChange;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.api.StartAttemptRequest;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.api.BulkQuestionStatusRequest;
import vn.unicom.thi360.questionbank.api.SaveQuestionRequest;
import vn.unicom.thi360.questionbank.domain.QuestionBody;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.reporting.query.AppliedReports;
import vn.unicom.thi360.reporting.query.ReportFilter;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.testapi.MutableClock;
import vn.unicom.thi360.support.PublishedExamSetSupport;

@Import({AttemptTestFixtures.MutableClockConfig.class, PreliminaryIsolationIT.ReportAccessConfig.class})
class PreliminaryIsolationIT extends AbstractIntegrationTest {

    @TestConfiguration
    static class ReportAccessConfig {
        @Bean
        @Primary
        OperationsAccess isolationTestAccess() {
            return mock(OperationsAccess.class);
        }
    }

    @DynamicPropertySource
    static void dsDatabase(DynamicPropertyRegistry registry) {
        PublishedExamSetSupport.useDatabase(registry, POSTGRES);
    }

    @Autowired private ApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MutableClock mutableClock;
    @Autowired private EntitlementGrantService grantService;
    @Autowired private PublishedExamPort publishedExamPort;
    @Autowired private AttemptRepository attemptRepository;
    @Autowired private AttemptItemRepository attemptItemRepository;
    @Autowired private OutboxRelay outboxRelay;
    @Autowired private AppliedReports appliedReports;
    @Autowired private OperationsAccess operationsAccess;

    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdQuestionIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        AttemptTestFixtures.ensureDsBuilt(context);
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        drainOutbox();
    }

    @AfterEach
    void tearDown() {
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        for (UUID userId : createdUserIds) {
            AttemptTestFixtures.cleanupUser(jdbc, userId);
        }
        createdUserIds.clear();
        AttemptTestFixtures.cleanupSyntheticQuestions(jdbc, createdQuestionIds);
        createdQuestionIds.clear();
    }

    @Test
    void ac6_preliminaryScoreNeverLeaksIntoOfficialColumnsRevisionsAnalysisOrLearningReport() throws Exception {
        ZoneId zone = ZoneId.of(ReportFilter.ZONE);
        LocalDate reportDay = LocalDate.of(2026, 8, 22);
        mutableClock.setAt(reportDay.atTime(9, 0).atZone(zone).toInstant());

        UUID student = createStudent("iso-student");
        UUID grader = createManager("iso-grader");
        Session owner = new Session(grader, Realm.APP, "iso-report-session");
        when(operationsAccess.currentSession()).thenReturn(owner);
        when(operationsAccess.scopeVersion(owner)).thenReturn(11L);
        when(operationsAccess.reportGroups(owner)).thenReturn(Set.of(MetricGroup.EXAM_LEARNING));

        UUID adminId = UUID.randomUUID();
        UUID mcqQ = createReadySingleChoiceQuestion(adminId);
        UUID essayQ1 = createReadyEssayQuestion(adminId);
        UUID essayQ2 = createReadyEssayQuestion(adminId);

        UUID examId = AttemptTestFixtures.dsExamId(jdbc, "DS-HSA-PART-MATH-MINI");
        var serving = publishedExamPort.findServing(examId).orElseThrow();
        GrantOrderResult.Line grantLine = AttemptTestFixtures.grantExam(
                grantService, student, examId, 2, List.of(), serving.version().versionNo());

        Attempt attempt = startAttempt(student, grantLine.entitlementId());
        List<AttemptItem> allItems = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attempt.getId());
        List<AttemptItem> leafItems = allItems.stream()
                .filter(i -> i.getQuestionType() != QuestionType.QUESTION_SET)
                .toList();
        assertThat(leafItems).hasSizeGreaterThanOrEqualTo(5);

        for (AttemptItem item : allItems) {
            if (item.getQuestionType() == QuestionType.QUESTION_SET) {
                jdbc.update("UPDATE attempt.attempt_item SET in_scope = false WHERE id = ?", item.getId());
            } else {
                jdbc.update("UPDATE attempt.attempt_item SET parent_item_id = NULL WHERE id = ?", item.getId());
            }
        }
        for (int i = 5; i < leafItems.size(); i++) {
            jdbc.update("UPDATE attempt.attempt_item SET in_scope = false WHERE id = ?", leafItems.get(i).getId());
        }

        List<FinalAnswerChange> answers = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            AttemptItem mcq = leafItems.get(i);
            jdbc.update(
                    "UPDATE attempt.attempt_item SET question_id = ?, question_version_no = 1, question_type = 'SINGLE_CHOICE', points_max = 10.0000, scoring_rule = NULL, option_order = '[\"o1\",\"o2\"]'::jsonb WHERE id = ?",
                    mcqQ,
                    mcq.getId());
            answers.add(new FinalAnswerChange(mcq.getId(), 1L, new AnswerValue.SingleChoice("o1")));
        }

        AttemptItem essay1 = leafItems.get(3);
        AttemptItem essay2 = leafItems.get(4);
        jdbc.update(
                "UPDATE attempt.attempt_item SET question_id = ?, question_version_no = 1, question_type = 'ESSAY', points_max = 10.0000, scoring_rule = NULL WHERE id = ?",
                essayQ1,
                essay1.getId());
        jdbc.update(
                "UPDATE attempt.attempt_item SET question_id = ?, question_version_no = 1, question_type = 'ESSAY', points_max = 10.0000, scoring_rule = NULL WHERE id = ?",
                essayQ2,
                essay2.getId());
        jdbc.update("UPDATE attempt.attempt_part SET max_points = 50.0000 WHERE attempt_id = ?", attempt.getId());

        answers.add(new FinalAnswerChange(essay1.getId(), 1L, new AnswerValue.Essay("<p>Tự luận 1</p>", 3)));
        answers.add(new FinalAnswerChange(essay2.getId(), 1L, new AnswerValue.Essay("<p>Tự luận 2</p>", 3)));

        UUID sessionId = claimSession(student, attempt.getId());
        submitAttempt(student, attempt.getId(), sessionId, answers);
        drainOutbox();

        insertReadyDraft(essay1.getId(), "HIGH", "7", "AI 1");
        insertReadyDraft(essay2.getId(), "MEDIUM", "6", "AI 2");

        ReportFilter examFilter = new ReportFilter(
                MetricGroup.EXAM_LEARNING,
                reportDay,
                reportDay,
                ReportFilter.ZONE,
                null,
                null,
                null,
                null,
                null,
                new ReportFilter.Dimensions(examId, null, null, null, null));

        // 1. State PENDING_REVIEW (both essays pending with AI drafts 7 + 6 -> preliminary 43)
        JsonNode pendingRes = getResultJson(student, attempt.getId());
        assertThat(pendingRes.path("preliminary").path("total").path("rawScore").decimalValue())
                .isEqualByComparingTo("43");
        assertThat(pendingRes.has("rawScore"))
                .withFailMessage("official raw score must stay null while pending")
                .isFalse();
        assertThat(pendingRes.has("displayScore"))
                .withFailMessage("official raw score must stay null while pending")
                .isFalse();
        assertDbOfficialScoresNull(attempt.getId());
        assertThat(officialRevisionCount(attempt.getId())).isZero();

        JsonNode analysisPending = getPracticeAnalysis(student);
        assertThat(analysisPending.at("/summary/countableCount").asInt()).isEqualTo(3);

        var reportPending = appliedReports.apply(examFilter);
        assertThat(reportPending.totals().get("awaitingGrade").value()).isEqualTo(1L);
        assertThat(reportPending.totals().get("scoreDistribution").availability())
                .isEqualTo(ReportSnapshotReader.Availability.CONFIRMED_ZERO);

        // 2. State PARTIAL FINAL (essay 1 finalized = 8, essay 2 still pending with AI 6 -> preliminary 44)
        mutableClock.advance(Duration.ofMinutes(2));
        claimAndFinalize(grader, essay1.getId(), new BigDecimal("8"), "Chốt câu 1");

        JsonNode partialRes = getResultJson(student, attempt.getId());
        assertThat(partialRes.path("preliminary").path("total").path("rawScore").decimalValue())
                .isEqualByComparingTo("44");
        assertThat(partialRes.has("rawScore"))
                .withFailMessage("official raw score must stay null while pending")
                .isFalse();
        assertThat(partialRes.has("displayScore"))
                .withFailMessage("official raw score must stay null while pending")
                .isFalse();
        assertDbOfficialScoresNull(attempt.getId());
        assertThat(officialRevisionCount(attempt.getId())).isZero();

        JsonNode analysisPartial = getPracticeAnalysis(student);
        assertThat(analysisPartial.at("/summary/countableCount").asInt()).isEqualTo(4);

        var reportPartial = appliedReports.apply(examFilter);
        assertThat(reportPartial.totals().get("awaitingGrade").value()).isEqualTo(1L);
        assertThat(reportPartial.totals().get("scoreDistribution").availability())
                .isEqualTo(ReportSnapshotReader.Availability.CONFIRMED_ZERO);

        // 3. State SCORED (essay 2 finalized = 9 != AI 6 -> official total = 47, never 43 or 44)
        mutableClock.advance(Duration.ofMinutes(2));
        claimAndFinalize(grader, essay2.getId(), new BigDecimal("9"), "Chốt câu 2");

        JsonNode scoredRes = getResultJson(student, attempt.getId());
        assertThat(scoredRes.path("state").asText()).isEqualTo("SCORED");
        assertThat(scoredRes.has("preliminary")).isFalse();
        assertThat(scoredRes.path("rawScore").decimalValue()).isEqualByComparingTo("47");
        assertThat(scoredRes.path("displayScore").decimalValue()).isEqualByComparingTo("47");

        Map<String, Object> scoredRow = jdbc.queryForMap(
                "SELECT raw_score, display_score, graded_at FROM attempt.attempt WHERE id = ?",
                attempt.getId());
        assertThat((BigDecimal) scoredRow.get("raw_score")).isEqualByComparingTo("47");
        assertThat((BigDecimal) scoredRow.get("display_score")).isEqualByComparingTo("47");
        assertThat(scoredRow.get("graded_at")).isNotNull();

        assertThat(officialRevisionCount(attempt.getId())).isEqualTo(1);
        BigDecimal revDisplay = jdbc.queryForObject(
                "SELECT display_score FROM attempt.official_grade_revision WHERE attempt_id = ?",
                BigDecimal.class,
                attempt.getId());
        assertThat(revDisplay).isEqualByComparingTo("47");

        JsonNode analysisScored = getPracticeAnalysis(student);
        assertThat(analysisScored.at("/summary/countableCount").asInt()).isEqualTo(5);

        var reportScored = appliedReports.apply(examFilter);
        assertThat(reportScored.totals().get("awaitingGrade").value()).isEqualTo(0L);
        var dist = reportScored.totals().get("scoreDistribution");
        assertThat(dist.availability()).isEqualTo(ReportSnapshotReader.Availability.DATA);
        assertThat(dist.distribution().getFirst().buckets().getFirst().display()).isEqualByComparingTo("47");

        // 4. State REGRADING (reopened essay 1 while AI drafts 7 & 6 still exist -> no preliminary, official stays 47)
        jdbc.update(
                "UPDATE attempt.attempt SET state = 'PENDING_REVIEW', regrading = true WHERE id = ?",
                attempt.getId());
        jdbc.update(
                "UPDATE attempt.attempt_item SET outcome = 'PENDING_REVIEW', earned_points = NULL WHERE id = ?",
                essay1.getId());

        JsonNode regradeRes = getResultJson(student, attempt.getId());
        assertThat(regradeRes.path("state").asText()).isEqualTo("PENDING_REVIEW");
        assertThat(regradeRes.path("regrading").asBoolean()).isTrue();
        assertThat(regradeRes.has("preliminary")).isFalse();
        assertThat(regradeRes.path("rawScore").decimalValue()).isEqualByComparingTo("47");
        assertThat(regradeRes.path("displayScore").decimalValue()).isEqualByComparingTo("47");
        assertThat(officialRevisionCount(attempt.getId())).isEqualTo(1);

        JsonNode analysisRegrade = getPracticeAnalysis(student);
        assertThat(analysisRegrade.at("/summary/countableCount").asInt()).isEqualTo(4);

        var reportRegrade = appliedReports.apply(examFilter);
        var regradeDist = reportRegrade.totals().get("scoreDistribution");
        assertThat(regradeDist.availability()).isEqualTo(ReportSnapshotReader.Availability.DATA);
        assertThat(regradeDist.distribution().getFirst().buckets().getFirst().display()).isEqualByComparingTo("47");
    }

    private void assertDbOfficialScoresNull(UUID attemptId) {
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT raw_score, display_score, graded_at FROM attempt.attempt WHERE id = ?",
                attemptId);
        assertThat(row.get("raw_score"))
                .withFailMessage("official raw score must stay null while pending")
                .isNull();
        assertThat(row.get("display_score"))
                .withFailMessage("official raw score must stay null while pending")
                .isNull();
        assertThat(row.get("graded_at")).isNull();
    }

    private int officialRevisionCount(UUID attemptId) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM attempt.official_grade_revision WHERE attempt_id = ?",
                Integer.class,
                attemptId);
        return count == null ? 0 : count;
    }

    private void insertReadyDraft(UUID itemId, String confidence, String points, String summary) {
        String draftJson = """
                {
                  "criteria": [],
                  "points": %s,
                  "summary": "%s",
                  "confidence": "%s"
                }
                """.formatted(points, summary, confidence);
        jdbc.update(
                """
                INSERT INTO attempt.essay_ai_draft
                    (item_id, auto_decision, auto_decided_at, state, failure, result_key, draft, output_id, published_at, version, updated_at)
                VALUES (?, 'REQUESTED', now(), 'READY', NULL, ?, ?::jsonb, gen_random_uuid(), now(), 0, now())
                ON CONFLICT (item_id) DO UPDATE SET
                    auto_decision = EXCLUDED.auto_decision,
                    auto_decided_at = EXCLUDED.auto_decided_at,
                    state = EXCLUDED.state,
                    failure = EXCLUDED.failure,
                    result_key = EXCLUDED.result_key,
                    draft = EXCLUDED.draft,
                    output_id = EXCLUDED.output_id,
                    published_at = EXCLUDED.published_at,
                    updated_at = EXCLUDED.updated_at
                """,
                itemId,
                "rk-" + itemId,
                draftJson);
    }

    private Attempt startAttempt(UUID student, UUID entitlementId) throws Exception {
        MvcResult startRes = mockMvc.perform(
                        post("/api/v1/me/attempts")
                                .with(AttemptTestFixtures.asExamUser(student, "learner"))
                                .header("Idempotency-Key", "iso-start-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new StartAttemptRequest(entitlementId, null))))
                .andReturn();
        assertThat(startRes.getResponse().getStatus()).isIn(200, 201, 202);
        UUID attemptId = UUID.fromString(objectMapper.readTree(startRes.getResponse().getContentAsString())
                .path("attemptId").asText());
        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline) {
            Attempt a = attemptRepository.findById(attemptId).orElseThrow();
            if (a.getState() == AttemptState.IN_PROGRESS) {
                return a;
            }
            Thread.sleep(50L);
        }
        throw new AssertionError("Attempt did not reach IN_PROGRESS: " + attemptId);
    }

    private UUID claimSession(UUID student, UUID attemptId) throws Exception {
        MvcResult res = mockMvc.perform(
                        post("/api/v1/me/attempts/{attemptId}/session", attemptId)
                                .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        return UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString())
                .path("sessionId").asText());
    }

    private void submitAttempt(UUID student, UUID attemptId, UUID sessionId, List<FinalAnswerChange> changes)
            throws Exception {
        MvcResult res = mockMvc.perform(
                        post("/api/v1/me/attempts/{attemptId}/submit", attemptId)
                                .with(AttemptTestFixtures.asExamUser(student, "learner"))
                                .header("Idempotency-Key", "iso-sub-" + UUID.randomUUID())
                                .header("X-Attempt-Session", sessionId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new SubmitAttemptRequest(changes))))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
    }

    private void claimAndFinalize(UUID graderId, UUID itemId, BigDecimal points, String comment) throws Exception {
        MvcResult claimRes = mockMvc.perform(
                        post("/api/v1/admin/grading/items/{itemId}/claim", itemId)
                                .with(asUser(graderId, "grader", Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY)))
                .andReturn();
        assertThat(claimRes.getResponse().getStatus()).isEqualTo(200);

        MvcResult finRes = mockMvc.perform(
                        post("/api/v1/admin/grading/items/{itemId}/finalize", itemId)
                                .with(asUser(graderId, "grader", Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(
                                        new FinalizeEssayRequest(null, null, points, comment))))
                .andReturn();
        assertThat(finRes.getResponse().getStatus()).isEqualTo(200);
    }

    private JsonNode getResultJson(UUID student, UUID attemptId) throws Exception {
        MvcResult res = mockMvc.perform(
                        get("/api/v1/me/attempts/{id}/result", attemptId)
                                .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private JsonNode getPracticeAnalysis(UUID student) throws Exception {
        MvcResult res = mockMvc.perform(
                        get("/api/v1/me/practice-analysis")
                                .param("kind", "HSA")
                                .param("range", "D90")
                                .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private UUID createReadySingleChoiceQuestion(UUID adminId) throws Exception {
        SaveQuestionRequest req = new SaveQuestionRequest(
                QuestionType.SINGLE_CHOICE,
                "TOAN",
                "G12",
                "NB",
                null,
                null,
                List.of(),
                List.of(),
                "<p>Câu hỏi trắc nghiệm cách ly</p>",
                "<p>Lời giải</p>",
                List.of(),
                List.of(),
                new QuestionBody.SingleChoiceBody(
                        QuestionType.SINGLE_CHOICE,
                        List.of(
                                new QuestionBody.ChoiceOption("o1", "<p>Đúng</p>", true),
                                new QuestionBody.ChoiceOption("o2", "<p>Sai</p>", false)),
                        true),
                "T17-ISO-SC-" + UUID.randomUUID().toString().substring(0, 8));
        return createAndReady(adminId, req);
    }

    private UUID createReadyEssayQuestion(UUID adminId) throws Exception {
        SaveQuestionRequest req = new SaveQuestionRequest(
                QuestionType.ESSAY,
                "TOAN",
                "G12",
                "TH",
                null,
                null,
                List.of(),
                List.of(),
                "<p>Đề bài tự luận cách ly</p>",
                "<p>Lời giải</p>",
                List.of(),
                List.of(),
                new QuestionBody.EssayBody(QuestionType.ESSAY, "<p>Hướng dẫn</p>", List.of(), null, 500),
                "T17-ISO-" + UUID.randomUUID().toString().substring(0, 8));
        return createAndReady(adminId, req);
    }

    private UUID createAndReady(UUID adminId, SaveQuestionRequest req) throws Exception {
        MvcResult created = mockMvc.perform(
                        post("/api/v1/admin/questions")
                                .with(asUser(adminId, "q-admin-iso", Permissions.QUESTION_MODIFY))
                                .header("Idempotency-Key", "iso-cr-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req)))
                .andReturn();
        assertThat(created.getResponse().getStatus()).isBetween(200, 201);
        UUID qId = UUID.fromString(objectMapper.readTree(created.getResponse().getContentAsString())
                .path("summary").path("id").asText());
        createdQuestionIds.add(qId);

        MvcResult readyRes = mockMvc.perform(
                        post("/api/v1/admin/questions/bulk/ready")
                                .with(asUser(adminId, "q-admin-iso", Permissions.QUESTION_MODIFY))
                                .header("Idempotency-Key", "iso-rd-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new BulkQuestionStatusRequest(List.of(qId)))))
                .andReturn();
        assertThat(readyRes.getResponse().getStatus()).isEqualTo(200);
        return qId;
    }

    private UUID createStudent(String label) {
        UUID id = AttemptTestFixtures.createStudentAccount(
                jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    private UUID createManager(String label) {
        UUID id = AttemptTestFixtures.createManageAccount(
                jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    private void drainOutbox() {
        while (outboxRelay.relayBatch(500) > 0) {
            // drain
        }
    }
}
