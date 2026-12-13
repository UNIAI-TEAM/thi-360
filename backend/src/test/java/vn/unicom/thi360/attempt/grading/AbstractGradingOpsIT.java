package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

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
import vn.unicom.thi360.attempt.api.AssignGradingItemsRequest;
import vn.unicom.thi360.attempt.api.AttemptChoiceController.ConfirmPartChoiceRequest;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.api.FinalAnswerChange;
import vn.unicom.thi360.attempt.api.FinishPartRequest;
import vn.unicom.thi360.attempt.api.SaveEssayDraftRequest;
import vn.unicom.thi360.attempt.api.StartAttemptRequest;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.api.UpdateGradingDueRequest;
import vn.unicom.thi360.attempt.api.UpdateGradingSettingsRequest;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EssayAiDraftRecord;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.attempt.domain.grading.EssayAiAutoDecision;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft;
import vn.unicom.thi360.attempt.infrastructure.AttemptEventRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayAiDraftRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayAssignmentRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayGradeRepository;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.testapi.MutableClock;
import vn.unicom.thi360.support.PublishedExamSetSupport;

@Import(AttemptTestFixtures.MutableClockConfig.class)
abstract class AbstractGradingOpsIT extends AbstractIntegrationTest {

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
    @Autowired protected QuestionSourcePort questionSourcePort;
    @Autowired protected OutboxRelay outboxRelay;
    @MockitoSpyBean protected AuditRecorder auditRecorder;
    @MockitoSpyBean protected StudentNotificationWriter studentNotificationWriter;

    protected final List<UUID> createdUserIds = new ArrayList<>();
    protected final List<UUID> createdRoleIds = new ArrayList<>();

    @BeforeEach
    void initDsAndClock() {
        AttemptTestFixtures.ensureDsBuilt(context);
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        Mockito.reset(auditRecorder, studentNotificationWriter);
        drainAllOutbox();
    }

    @AfterEach
    void cleanupCreatedState() {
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
            for (UUID roleId : createdRoleIds) {
                jdbc.update("DELETE FROM identity.role_permission WHERE role_id = ?", roleId);
                jdbc.update("DELETE FROM identity.role WHERE id = ?", roleId);
            }
            createdRoleIds.clear();
        } finally {
            Mockito.reset(auditRecorder, studentNotificationWriter);
        }
    }

    protected record EssaySubmission(UUID examId, UUID attemptId, UUID essayItemId) {}

    protected UUID createStudent(String label) {
        UUID id = AttemptTestFixtures.createStudentAccount(
                jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    protected UUID createGraderAccount(String label, String fullName, String email) {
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
        UUID id = createGraderAccount(label, fullName, email);
        UUID roleId = createManageRole("gr-el-" + UUID.randomUUID().toString().substring(0, 6), Permissions.GRADING_MODIFY);
        assignRole(id, roleId);
        return id;
    }

    protected UUID createManageRole(String code, String... permCodes) {
        UUID roleId = Ids.newId();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO identity.role (id, code, code_normalized, name, access, is_system, status, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, 1, false, 1, ?, ?, 0)
                """,
                roleId,
                code,
                code.toLowerCase(),
                code,
                now,
                now);
        createdRoleIds.add(roleId);
        if (permCodes != null) {
            for (String permCode : permCodes) {
                jdbc.update(
                        """
                        INSERT INTO identity.role_permission (role_id, permission_id)
                        SELECT ?, p.id FROM identity.permission p WHERE p.code = ?
                        ON CONFLICT DO NOTHING
                        """,
                        roleId,
                        permCode);
            }
        }
        return roleId;
    }

    protected void assignRole(UUID userId, UUID roleId) {
        jdbc.update(
                "INSERT INTO identity.user_role (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                userId,
                roleId);
    }

    protected void grantDirectPermission(UUID userId, String permCode) {
        int inserted = jdbc.update(
                """
                INSERT INTO identity.user_permission (user_id, permission_id, granted_by, granted_at, reason)
                SELECT ?, p.id, ?, now(), 'test-grant' FROM identity.permission p WHERE p.code = ?
                ON CONFLICT DO NOTHING
                """,
                userId,
                userId,
                permCode);
        assertThat(inserted).isEqualTo(1);
    }

    protected EssaySubmission submitBcaEssay(UUID studentId, String html) throws Exception {
        UUID examId = AttemptTestFixtures.dsExamId(jdbc, "DS-BCA-FULL-MINI");
        ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
        GrantOrderResult.Line grant = AttemptTestFixtures.grantExam(
                grantService, studentId, examId, 2, List.of(), serving.version().versionNo());
        Attempt attempt = startAndAwaitOpen(studentId, UUID.randomUUID().toString(), grant.entitlementId());
        UUID sessionId = claimSession(studentId, attempt.getId());
        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId());
        AttemptItem essayItem = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attempt.getId())
                .stream()
                .filter(i -> i.getQuestionType() == QuestionType.ESSAY)
                .findFirst()
                .orElseThrow();

        List<FinalAnswerChange> essayAnswer = html == null
                ? List.of()
                : List.of(new FinalAnswerChange(essayItem.getId(), 1L, new AnswerValue.Essay(html, null)));
        for (int idx = 0; idx < parts.size() - 1; idx++) {
            AttemptPart p = parts.get(idx);
            List<FinalAnswerChange> partFinals = p.getId().equals(essayItem.getPartId()) ? essayAnswer : List.of();
            MvcResult fin = mockMvc.perform(
                            post("/api/v1/me/attempts/{attemptId}/parts/{partId}/finish", attempt.getId(), p.getId())
                                    .with(AttemptTestFixtures.asExamUser(studentId, "learner"))
                                    .header("X-Attempt-Session", sessionId.toString())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(new FinishPartRequest(partFinals))))
                    .andReturn();
            assertThat(fin.getResponse().getStatus()).isEqualTo(200);
        }
        AttemptPart lastPart = parts.getLast();
        MvcResult choiceRes = mockMvc.perform(
                        post("/api/v1/me/attempts/{attemptId}/parts/{partId}/choice", attempt.getId(), lastPart.getId())
                                .with(AttemptTestFixtures.asExamUser(studentId, "learner"))
                                .header("Idempotency-Key", "ch-" + UUID.randomUUID())
                                .header("X-Attempt-Session", sessionId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new ConfirmPartChoiceRequest("CA2", null))))
                .andReturn();
        assertThat(choiceRes.getResponse().getStatus()).isEqualTo(202);
        awaitPartState(lastPart.getId(), PartState.OPEN);

        List<FinalAnswerChange> submitFinals = lastPart.getId().equals(essayItem.getPartId()) ? essayAnswer : List.of();
        MvcResult subRes = mockMvc.perform(
                        post("/api/v1/me/attempts/{attemptId}/submit", attempt.getId())
                                .with(AttemptTestFixtures.asExamUser(studentId, "learner"))
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .header("X-Attempt-Session", sessionId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new SubmitAttemptRequest(submitFinals))))
                .andReturn();
        assertThat(subRes.getResponse().getStatus()).isEqualTo(200);
        drainAllOutbox();

        Attempt reloaded = attemptRepository.findById(attempt.getId()).orElseThrow();
        return new EssaySubmission(reloaded.getExamId(), reloaded.getId(), essayItem.getId());
    }

    protected UUID addSecondEssayItem(UUID attemptId, AttemptItem template, BigDecimal pointsMax) throws Exception {
        UUID newItemId = Ids.newId();
        jdbc.update(
                """
                INSERT INTO attempt.attempt_item (
                    id, attempt_id, part_id, subject_item_id, section_id, component_code, block_id,
                    ord, display_no, unit_count, question_id, question_version_no, question_type,
                    points_max, in_scope, answer, answer_seq, flagged, outcome, grading_detail, version
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, 'ESSAY', ?, true, ?::jsonb, 1, false, 'PENDING_REVIEW', '{"wordCount":3}'::jsonb, 0)
                """,
                newItemId,
                attemptId,
                template.getPartId(),
                template.getSubjectItemId(),
                template.getSectionId(),
                template.getComponentCode(),
                template.getBlockId(),
                template.getOrd() + 100,
                template.getDisplayNo() != null ? template.getDisplayNo() + 1 : 99,
                template.getQuestionId(),
                template.getQuestionVersionNo(),
                pointsMax,
                objectMapper.writeValueAsString(new AnswerValue.Essay("<p>Bài tự luận hai</p>", 3)));
        return newItemId;
    }

    protected Attempt startAndAwaitOpen(UUID userId, String keyPrefix, UUID entitlementId) throws Exception {
        MvcResult startRes = mockMvc.perform(
                        post("/api/v1/me/attempts")
                                .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                                .header("Idempotency-Key", keyPrefix + "-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new StartAttemptRequest(entitlementId, null))))
                .andReturn();
        assertThat(startRes.getResponse().getStatus()).isEqualTo(202);
        UUID attemptId = UUID.fromString(json(startRes).path("attemptId").asText());
        return awaitAttemptState(attemptId, AttemptState.IN_PROGRESS);
    }

    protected UUID claimSession(UUID userId, UUID attemptId) throws Exception {
        MvcResult res = mockMvc.perform(
                        post("/api/v1/me/attempts/{attemptId}/session", attemptId)
                                .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        return UUID.fromString(json(res).path("sessionId").asText());
    }

    protected Attempt awaitAttemptState(UUID attemptId, AttemptState... targets) throws InterruptedException {
        Set<AttemptState> targetSet = EnumSet.noneOf(AttemptState.class);
        targetSet.addAll(List.of(targets));
        long deadlineNanos = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadlineNanos) {
            Attempt current = attemptRepository.findById(attemptId).orElse(null);
            if (current != null && targetSet.contains(current.getState())) {
                return current;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for attempt " + attemptId + " to reach " + targetSet);
    }

    protected AttemptPart awaitPartState(UUID partId, PartState... targets) throws InterruptedException {
        Set<PartState> targetSet = EnumSet.noneOf(PartState.class);
        targetSet.addAll(List.of(targets));
        long deadlineNanos = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadlineNanos) {
            AttemptPart current = attemptPartRepository.findById(partId).orElse(null);
            if (current != null && targetSet.contains(current.getState())) {
                return current;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for part " + partId + " to reach " + targetSet);
    }

    protected MvcResult performGetDetail(RequestPostProcessor user, UUID itemId) throws Exception {
        return mockMvc.perform(get("/api/v1/admin/grading/items/{itemId}", itemId).with(user)).andReturn();
    }

    protected MvcResult performClaim(RequestPostProcessor user, UUID itemId) throws Exception {
        return mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/claim", itemId).with(user)).andReturn();
    }

    protected MvcResult performSaveDraft(RequestPostProcessor user, UUID itemId, SaveEssayDraftRequest req)
            throws Exception {
        return mockMvc.perform(
                        put("/api/v1/admin/grading/items/{itemId}", itemId)
                                .with(user)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req)))
                .andReturn();
    }

    protected MvcResult performFinalize(RequestPostProcessor user, UUID itemId, FinalizeEssayRequest req)
            throws Exception {
        var builder = post("/api/v1/admin/grading/items/{itemId}/finalize", itemId).with(user);
        if (req != null) {
            builder = builder.contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(req));
        }
        return mockMvc.perform(builder).andReturn();
    }

    protected MvcResult performAssign(
            RequestPostProcessor user, List<UUID> itemIds, UUID assigneeId, Instant dueAt) throws Exception {
        return mockMvc.perform(
                        put("/api/v1/admin/grading/assignments")
                                .with(user)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(
                                        new AssignGradingItemsRequest(itemIds, assigneeId, dueAt))))
                .andReturn();
    }

    protected MvcResult performUpdateDue(
            RequestPostProcessor user, UUID itemId, Instant dueAt, long version) throws Exception {
        return mockMvc.perform(
                        put("/api/v1/admin/grading/items/{itemId}/due", itemId)
                                .with(user)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new UpdateGradingDueRequest(dueAt, version))))
                .andReturn();
    }

    protected MvcResult performGetSettings(RequestPostProcessor user) throws Exception {
        return mockMvc.perform(get("/api/v1/admin/grading/settings").with(user)).andReturn();
    }

    protected MvcResult performUpdateSettings(
            RequestPostProcessor user, Integer defaultWorkingDays, Long version) throws Exception {
        return mockMvc.perform(
                        put("/api/v1/admin/grading/settings")
                                .with(user)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(
                                        new UpdateGradingSettingsRequest(defaultWorkingDays, version))))
                .andReturn();
    }

    protected RequestPostProcessor asModifyOnly(UUID userId, String username) {
        return asUser(userId, username, Permissions.GRADING_MODIFY);
    }

    protected RequestPostProcessor asManageOnly(UUID userId, String username) {
        return asUser(userId, username, Permissions.GRADING_MANAGE);
    }

    protected JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    protected record AuditRow(
            UUID id,
            UUID actorId,
            String action,
            String targetType,
            String targetId,
            JsonNode before,
            JsonNode after) {}

    protected List<AuditRow> findAuditRows(String targetId, String action) {
        return jdbc.query(
                """
                SELECT id, actor_id, action, target_type, target_id,
                       before::text AS before_json, after::text AS after_json
                FROM audit.audit_event
                WHERE module = 'attempt' AND action = ? AND target_id = ?
                ORDER BY occurred_at ASC, id ASC
                """,
                (rs, rowNum) -> {
                    try {
                        String beforeJson = rs.getString("before_json");
                        String afterJson = rs.getString("after_json");
                        return new AuditRow(
                                rs.getObject("id", UUID.class),
                                rs.getObject("actor_id", UUID.class),
                                rs.getString("action"),
                                rs.getString("target_type"),
                                rs.getString("target_id"),
                                beforeJson == null ? objectMapper.nullNode() : objectMapper.readTree(beforeJson),
                                afterJson == null ? objectMapper.nullNode() : objectMapper.readTree(afterJson));
                    } catch (Exception ex) {
                        throw new IllegalStateException("Failed to parse audit row JSON", ex);
                    }
                },
                action,
                targetId);
    }

    private EssayAiDraftRecord loadOrCreateAiDraft(UUID itemId, Instant now) {
        return essayAiDraftRepository
                .findById(itemId)
                .orElseGet(() -> EssayAiDraftRecord.forAutoDecision(itemId, EssayAiAutoDecision.REQUESTED, now));
    }

    protected void seedAiDraftGenerating(UUID itemId, String resultKey, Instant now) {
        EssayAiDraftRecord record = loadOrCreateAiDraft(itemId, now);
        record.markGenerating(resultKey, now);
        essayAiDraftRepository.saveAndFlush(record);
    }

    protected void seedAiDraftReady(UUID itemId, String resultKey, EssayAiDraft draft, UUID outputId, Instant now) {
        EssayAiDraftRecord record = loadOrCreateAiDraft(itemId, now);
        record.markGenerating(resultKey, now);
        record.publish(draft, outputId, now);
        essayAiDraftRepository.saveAndFlush(record);
    }

    protected void drainAllOutbox() {
        int batch;
        do {
            batch = outboxRelay.relayBatch(500);
        } while (batch > 0);
    }
}
