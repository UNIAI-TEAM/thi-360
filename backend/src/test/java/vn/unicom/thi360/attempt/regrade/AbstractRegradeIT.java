package vn.unicom.thi360.attempt.regrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.api.AttemptChoiceController.ConfirmPartChoiceRequest;
import vn.unicom.thi360.attempt.api.CreateRegradeRequest;
import vn.unicom.thi360.attempt.api.FinalAnswerChange;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.api.FinishPartRequest;
import vn.unicom.thi360.attempt.api.RegradeDecisionRequest;
import vn.unicom.thi360.attempt.api.RegradeDecisionRequest.Decision;
import vn.unicom.thi360.attempt.api.StartAttemptRequest;
import vn.unicom.thi360.attempt.api.SubmitAppealRequest;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.attempt.infrastructure.AttemptEventRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayAiDraftRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayAssignmentRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayGradeRepository;
import vn.unicom.thi360.attempt.infrastructure.RegradeCaseItemRepository;
import vn.unicom.thi360.attempt.infrastructure.RegradeCaseRepository;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.TestSecurity.SimulatedPrincipal;
import vn.unicom.thi360.shared.testapi.MutableClock;
import vn.unicom.thi360.support.PublishedExamSetSupport;

@Import(AttemptTestFixtures.MutableClockConfig.class)
abstract class AbstractRegradeIT extends AbstractIntegrationTest {

    protected static final UUID GRADER_SYSTEM_ROLE_ID =
            UUID.fromString("00000000-0000-7000-8000-000000000005");

    @DynamicPropertySource
    static void dsDatabase(DynamicPropertyRegistry registry) {
        PublishedExamSetSupport.useDatabase(registry, POSTGRES);
    }

    @Autowired protected ApplicationContext context;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected ObjectMapper objectMapper;
    @Autowired protected MutableClock mutableClock;
    @Autowired protected EntitlementGrantService grantService;
    @Autowired protected PublishedExamPort publishedExamPort;
    @Autowired protected AttemptRepository attemptRepository;
    @Autowired protected AttemptPartRepository attemptPartRepository;
    @Autowired protected AttemptItemRepository attemptItemRepository;
    @Autowired protected AttemptEventRepository attemptEventRepository;
    @Autowired protected EssayGradeRepository essayGradeRepository;
    @Autowired protected EssayAssignmentRepository essayAssignmentRepository;
    @Autowired protected EssayAiDraftRepository essayAiDraftRepository;
    @Autowired protected RegradeCaseRepository regradeCaseRepository;
    @Autowired protected RegradeCaseItemRepository regradeCaseItemRepository;
    @Autowired protected OutboxRelay outboxRelay;
    @MockitoSpyBean protected AuditRecorder auditRecorder;
    @MockitoSpyBean protected StudentNotificationWriter studentNotificationWriter;

    protected final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void initRegradeBase() {
        AttemptTestFixtures.ensureDsBuilt(context);
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        Mockito.reset(auditRecorder, studentNotificationWriter);
        drainAllOutbox();
    }

    @AfterEach
    void cleanupRegradeBase() {
        try {
            mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
            jdbc.update("DELETE FROM shared.system_setting WHERE key = 'grading.sla.workingDays'");
            for (UUID userId : createdUserIds) {
                jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
                jdbc.update("DELETE FROM identity.user_permission WHERE user_id = ?", userId);
                jdbc.update("DELETE FROM identity.user_role WHERE user_id = ?", userId);
                AttemptTestFixtures.cleanupUser(jdbc, userId);
            }
            createdUserIds.clear();
        } finally {
            Mockito.reset(auditRecorder, studentNotificationWriter);
        }
    }

    protected record EssaySubmission(UUID examId, UUID attemptId, UUID essayItemId, UUID singleChoiceItemId) {}

    protected UUID createStudent(String label) {
        UUID id = AttemptTestFixtures.createStudentAccount(
                jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    protected UUID createManageAccount(String label, String fullName, String email) {
        UUID id = AttemptTestFixtures.createManageAccount(
                jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        jdbc.update(
                "UPDATE identity.user_account SET full_name = ?, email = ?, email_normalized = ? WHERE id = ?",
                fullName,
                email,
                email.toLowerCase(),
                id);
        return id;
    }

    protected UUID createEligibleGrader(String label, String fullName, String email) {
        UUID id = createManageAccount(label, fullName, email);
        jdbc.update(
                "INSERT INTO identity.user_role (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                id,
                GRADER_SYSTEM_ROLE_ID);
        return id;
    }

    protected EssaySubmission submitBcaEssay(UUID studentId, String html) throws Exception {
        UUID examId = AttemptTestFixtures.dsExamId(jdbc, "DS-BCA-FULL-MINI");
        ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
        GrantOrderResult.Line grant = AttemptTestFixtures.grantExam(
                grantService, studentId, examId, 2, List.of(), serving.version().versionNo());
        Attempt attempt = startAndAwaitOpen(studentId, UUID.randomUUID().toString(), grant.entitlementId());
        UUID sessionId = claimSession(studentId, attempt.getId());
        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId());
        List<AttemptItem> allItems = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attempt.getId());
        AttemptItem essayItem = allItems.stream()
                .filter(i -> i.getQuestionType() == QuestionType.ESSAY)
                .findFirst()
                .orElseThrow();
        UUID scItemId = allItems.stream()
                .filter(i -> i.isInScope() && i.getQuestionType() == QuestionType.SINGLE_CHOICE)
                .map(AttemptItem::getId)
                .findFirst()
                .orElseThrow();

        List<FinalAnswerChange> essayAnswer = List.of(
                new FinalAnswerChange(essayItem.getId(), 1L, new AnswerValue.Essay(html, null)));
        for (int idx = 0; idx < parts.size() - 1; idx++) {
            AttemptPart p = parts.get(idx);
            List<FinalAnswerChange> partFinals = p.getId().equals(essayItem.getPartId()) ? essayAnswer : List.of();
            MvcResult fin = mockMvc.perform(
                            post("/api/v1/me/attempts/{a}/parts/{p}/finish", attempt.getId(), p.getId())
                                    .with(AttemptTestFixtures.asExamUser(studentId, "learner"))
                                    .header("X-Attempt-Session", sessionId.toString())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(new FinishPartRequest(partFinals))))
                    .andReturn();
            assertThat(fin.getResponse().getStatus()).isEqualTo(200);
        }
        AttemptPart lastPart = parts.getLast();
        MvcResult choiceRes = mockMvc.perform(
                        post("/api/v1/me/attempts/{a}/parts/{p}/choice", attempt.getId(), lastPart.getId())
                                .with(AttemptTestFixtures.asExamUser(studentId, "learner"))
                                .header("Idempotency-Key", "ch-" + UUID.randomUUID())
                                .header("X-Attempt-Session", sessionId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new ConfirmPartChoiceRequest("CA2", null))))
                .andReturn();
        assertThat(choiceRes.getResponse().getStatus()).isEqualTo(202);
        awaitPartOpen(lastPart.getId());

        MvcResult subRes = mockMvc.perform(
                        post("/api/v1/me/attempts/{a}/submit", attempt.getId())
                                .with(AttemptTestFixtures.asExamUser(studentId, "learner"))
                                .header("Idempotency-Key", "sub-" + UUID.randomUUID())
                                .header("X-Attempt-Session", sessionId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new SubmitAttemptRequest(List.of()))))
                .andReturn();
        assertThat(subRes.getResponse().getStatus()).isEqualTo(200);
        drainAllOutbox();
        awaitAttemptState(attempt.getId(), AttemptState.PENDING_REVIEW);
        return new EssaySubmission(examId, attempt.getId(), essayItem.getId(), scItemId);
    }

    protected UUID addSecondEssayItem(UUID attemptId, UUID existingEssayItemId, int displayNo, String pointsMax)
            throws Exception {
        AttemptItem template = attemptItemRepository.findById(existingEssayItemId).orElseThrow();
        UUID newItemId = Ids.newId();
        jdbc.update(
                """
                INSERT INTO attempt.attempt_item
                    (id, attempt_id, part_id, subject_item_id, section_id, component_code, block_id,
                     ord, display_no, unit_count, question_id, question_version_no, question_type, points_max,
                     in_scope, answer, answer_seq, flagged, outcome, grading_detail, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, 'ESSAY', ?::numeric,
                        true, ?::jsonb, 1, false, 'PENDING_REVIEW', '{"wordCount":3}'::jsonb, 0)
                """,
                newItemId,
                attemptId,
                template.getPartId(),
                template.getSubjectItemId(),
                template.getSectionId(),
                template.getComponentCode(),
                template.getBlockId(),
                template.getOrd() + 100,
                displayNo,
                template.getQuestionId(),
                template.getQuestionVersionNo(),
                pointsMax,
                objectMapper.writeValueAsString(new AnswerValue.Essay("<p>Bài viết tự luận 2</p>", 4)));
        Instant slaStart = attemptRepository.findById(attemptId).orElseThrow().getFinishedAt();
        if (slaStart == null) {
            slaStart = mutableClock.instant();
        }
        jdbc.update(
                """
                INSERT INTO attempt.essay_assignment
                    (item_id, round, sla_start_at, due_at, version)
                VALUES (?, 'FIRST', ?, ?, 0)
                ON CONFLICT (item_id) DO UPDATE
                SET round = EXCLUDED.round, sla_start_at = EXCLUDED.sla_start_at, due_at = EXCLUDED.due_at
                """,
                newItemId,
                Timestamp.from(slaStart),
                Timestamp.from(slaStart.plus(Duration.ofDays(3))));
        return newItemId;
    }

    protected void claimAndFinalize(UUID graderId, UUID itemId, String points, String comment) throws Exception {
        MvcResult claimRes = mockMvc.perform(post("/api/v1/admin/grading/items/{id}/claim", itemId)
                        .with(asUser(graderId, "grader", Permissions.GRADING_MODIFY)))
                .andReturn();
        assertThat(claimRes.getResponse().getStatus()).isEqualTo(200);
        MvcResult finRes = mockMvc.perform(post("/api/v1/admin/grading/items/{id}/finalize", itemId)
                        .with(asUser(graderId, "grader", Permissions.GRADING_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new FinalizeEssayRequest(null, null, new BigDecimal(points), comment))))
                .andReturn();
        assertThat(finRes.getResponse().getStatus()).isEqualTo(200);
    }

    protected MvcResult finalizeDirectly(UUID graderId, UUID itemId, String points, String comment) throws Exception {
        return mockMvc.perform(post("/api/v1/admin/grading/items/{id}/finalize", itemId)
                        .with(asUser(graderId, "grader", Permissions.GRADING_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new FinalizeEssayRequest(null, null, new BigDecimal(points), comment))))
                .andReturn();
    }

    protected MvcResult requestStaffRegrade(UUID requesterId, UUID attemptId, List<UUID> itemIds, String reason)
            throws Exception {
        return mockMvc.perform(post("/api/v1/admin/grading/regrade-requests")
                        .with(asUser(requesterId, "requester", Permissions.GRADING_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateRegradeRequest(attemptId, itemIds, reason))))
                .andReturn();
    }

    protected MvcResult decideStaffRegrade(
            RequestPostProcessor actor, UUID caseId, Decision decision, UUID regraderId, String reason, long version)
            throws Exception {
        return mockMvc.perform(post("/api/v1/admin/grading/regrade-requests/{id}/decision", caseId)
                        .with(actor)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new RegradeDecisionRequest(decision, regraderId, reason, version))))
                .andReturn();
    }

    protected MvcResult submitAppeal(
            UUID studentId, UUID attemptId, List<UUID> itemIds, String reason, String idempotencyKey)
            throws Exception {
        var builder = post("/api/v1/me/attempts/{attemptId}/appeals", attemptId)
                .with(AttemptTestFixtures.asExamUser(studentId, "learner"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new SubmitAppealRequest(itemIds, reason)));
        if (idempotencyKey != null) {
            builder = builder.header("Idempotency-Key", idempotencyKey);
        }
        return mockMvc.perform(builder).andReturn();
    }

    protected MvcResult decideAppeal(
            RequestPostProcessor actor, UUID caseId, Decision decision, UUID regraderId, String reason, long version)
            throws Exception {
        return mockMvc.perform(post("/api/v1/admin/grading/appeals/{id}/decision", caseId)
                        .with(actor)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new RegradeDecisionRequest(decision, regraderId, reason, version))))
                .andReturn();
    }

    protected MvcResult getResult(UUID studentId, UUID attemptId) throws Exception {
        return mockMvc.perform(get("/api/v1/me/attempts/{attemptId}/result", attemptId)
                        .with(AttemptTestFixtures.asExamUser(studentId, "learner")))
                .andReturn();
    }

    protected MvcResult getGradingDetail(RequestPostProcessor actor, UUID itemId) throws Exception {
        return mockMvc.perform(get("/api/v1/admin/grading/items/{itemId}", itemId).with(actor))
                .andReturn();
    }

    protected RequestPostProcessor asPlatformAdminUser(UUID userId, String username) {
        return testSecuritySupport.apply(new SimulatedPrincipal(userId, username, "MASTER", true, List.of()));
    }

    protected Attempt startAndAwaitOpen(UUID userId, String key, UUID entitlementId) throws Exception {
        MvcResult startRes = mockMvc.perform(post("/api/v1/me/attempts")
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new StartAttemptRequest(entitlementId, null))))
                .andReturn();
        assertThat(startRes.getResponse().getStatus()).isEqualTo(202);
        UUID attemptId = UUID.fromString(json(startRes).path("attemptId").asText());
        return awaitAttemptState(attemptId, AttemptState.IN_PROGRESS);
    }

    protected UUID claimSession(UUID userId, UUID attemptId) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/me/attempts/{id}/session", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        return UUID.fromString(json(res).path("sessionId").asText());
    }

    protected void awaitPartOpen(UUID partId) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline) {
            if (attemptPartRepository.findById(partId).orElseThrow().getState() == PartState.OPEN) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for part " + partId + " to reach OPEN");
    }

    protected Attempt awaitAttemptState(UUID attemptId, AttemptState... targets) throws InterruptedException {
        Set<AttemptState> targetSet = EnumSet.noneOf(AttemptState.class);
        targetSet.addAll(List.of(targets));
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline) {
            Attempt current = attemptRepository.findById(attemptId).orElse(null);
            if (current != null && targetSet.contains(current.getState())) {
                return current;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for attempt " + attemptId + " -> " + targetSet);
    }

    protected void drainAllOutbox() {
        while (outboxRelay.relayBatch(500) > 0) {
        }
    }

    protected JsonNode json(MvcResult res) throws Exception {
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }
}
