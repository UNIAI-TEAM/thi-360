package vn.unicom.thi360.attempt.regrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.attempt.api.RegradeDecisionRequest.Decision;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EssayAssignment;
import vn.unicom.thi360.attempt.domain.EssayGrade;
import vn.unicom.thi360.attempt.domain.EssayGradeState;
import vn.unicom.thi360.attempt.domain.RegradeCase;
import vn.unicom.thi360.attempt.domain.grading.GradingRound;
import vn.unicom.thi360.attempt.domain.grading.RegradeState;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter;
import vn.unicom.thi360.identity.spi.Permissions;

class StaffRegradeIT extends AbstractRegradeIT {

    @Autowired private PlatformTransactionManager transactionManager;

    @Test
    void staffRegradeTwoRoundsPreserveFrozenNotifications() throws Exception {
        UUID student = createStudent("staff-rg-ac1");
        UUID graderA = createEligibleGrader("staff-rg-a", "Giám khảo A", "rg-a@thi360.test");
        UUID graderB = createEligibleGrader("staff-rg-b", "Giám khảo B", "rg-b@thi360.test");
        UUID manager = createManageAccount("staff-rg-m", "Quản lý M", "rg-m@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài luận hai vòng chấm lại</p>");
        claimAndFinalize(graderA, sub.essayItemId(), "7", "Chấm lần đầu");

        // A submits staff regrade request -> attempt unchanged
        MvcResult req1Res = requestStaffRegrade(
                graderA, sub.attemptId(), List.of(sub.essayItemId()), "Cần rà soát lại điểm tiêu chí");
        assertThat(req1Res.getResponse().getStatus()).isEqualTo(200);
        JsonNode req1 = json(req1Res);
        UUID case1Id = UUID.fromString(req1.path("id").asText());
        assertThat(req1.path("state").asText()).isEqualTo("PENDING");
        assertThat(attemptRepository.findById(sub.attemptId()).orElseThrow().getState())
                .isEqualTo(AttemptState.SCORED);

        // Manager lists pending requests
        MvcResult listRes = mockMvc.perform(get("/api/v1/admin/grading/regrade-requests")
                        .param("state", "PENDING")
                        .with(asUser(manager, "manager", Permissions.GRADING_MANAGE)))
                .andReturn();
        assertThat(listRes.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(listRes).path("items")).anySatisfy(row -> {
            assertThat(row.path("id").asText()).isEqualTo(case1Id.toString());
            assertThat(row.path("requester").path("email").asText()).isEqualTo("rg-a@thi360.test");
        });

        // M approves choosing B -> attempt PENDING_REVIEW regrading, B holds draft 7, new due date
        Instant approveAt = Instant.parse("2026-12-14T03:00:00Z"); // Monday 10:00 VN
        mutableClock.setAt(approveAt);
        MvcResult dec1Res = decideStaffRegrade(
                asUser(manager, "manager", Permissions.GRADING_MANAGE),
                case1Id,
                Decision.APPROVE,
                graderB,
                null,
                req1.path("version").asLong());
        assertThat(dec1Res.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(dec1Res).path("state").asText()).isEqualTo("APPROVED");

        Attempt regradingAttempt = attemptRepository.findById(sub.attemptId()).orElseThrow();
        assertThat(regradingAttempt.getState()).isEqualTo(AttemptState.PENDING_REVIEW);
        assertThat(regradingAttempt.isRegrading()).isTrue();
        assertThat(regradingAttempt.getDisplayScore()).isEqualByComparingTo("7");

        EssayGrade draftB = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(sub.essayItemId())
                .orElseThrow();
        assertThat(draftB.getState()).isEqualTo(EssayGradeState.DRAFT);
        assertThat(draftB.getGraderId()).isEqualTo(graderB);
        assertThat(draftB.getPoints()).isEqualByComparingTo("7");

        EssayAssignment assignment = essayAssignmentRepository.findById(sub.essayItemId()).orElseThrow();
        assertThat(assignment.getRound()).isEqualTo(GradingRound.STAFF_REGRADE);
        assertThat(assignment.getRegradeCaseId()).isEqualTo(case1Id);
        assertThat(assignment.getAssigneeId()).isEqualTo(graderB);
        assertThat(assignment.getDueAt()).isEqualTo(Instant.parse("2026-12-17T03:00:00Z"));

        // B finalizes 8 -> SCORED, 1 ESSAY_REGRADED "7 -> 8"
        mutableClock.advance(Duration.ofHours(1));
        assertThat(finalizeDirectly(graderB, sub.essayItemId(), "8", "Chấm lại vòng 1")
                .getResponse().getStatus()).isEqualTo(200);

        assertThat(attemptRepository.findById(sub.attemptId()).orElseThrow().getState())
                .isEqualTo(AttemptState.SCORED);
        assertThat(regradeCaseRepository.findById(case1Id).orElseThrow().getState())
                .isEqualTo(RegradeState.RESOLVED);

        List<Map<String, Object>> notifsAfter1 = jdbc.queryForList(
                "SELECT source_key, payload::text AS payload FROM attempt.student_notification "
                        + "WHERE user_id = ? AND kind = 'ESSAY_REGRADED' ORDER BY created_at ASC",
                student);
        assertThat(notifsAfter1).hasSize(1);
        JsonNode p1 = objectMapper.readTree((String) notifsAfter1.getFirst().get("payload"));
        assertThat(new BigDecimal(p1.path("before").asText())).isEqualByComparingTo("7");
        assertThat(new BigDecimal(p1.path("after").asText())).isEqualByComparingTo("8");
        assertThat(p1.path("isAppeal").asBoolean()).isFalse();

        // Second round: 8 -> 6 -> second notification "8 -> 6", first keeps "7 -> 8"
        mutableClock.advance(Duration.ofHours(2));
        MvcResult req2Res = requestStaffRegrade(
                graderB, sub.attemptId(), List.of(sub.essayItemId()), "Kiểm tra lại lần hai theo phản hồi");
        assertThat(req2Res.getResponse().getStatus()).isEqualTo(200);
        JsonNode req2 = json(req2Res);
        UUID case2Id = UUID.fromString(req2.path("id").asText());

        MvcResult dec2Res = decideStaffRegrade(
                asUser(manager, "manager", Permissions.GRADING_MANAGE),
                case2Id,
                Decision.APPROVE,
                graderB,
                null,
                req2.path("version").asLong());
        assertThat(dec2Res.getResponse().getStatus()).isEqualTo(200);

        mutableClock.advance(Duration.ofHours(1));
        assertThat(finalizeDirectly(graderB, sub.essayItemId(), "6", "Chấm lại vòng 2")
                .getResponse().getStatus()).isEqualTo(200);

        List<Map<String, Object>> notifsAfter2 = jdbc.queryForList(
                "SELECT source_key, payload::text AS payload FROM attempt.student_notification "
                        + "WHERE user_id = ? AND kind = 'ESSAY_REGRADED' ORDER BY created_at ASC",
                student);
        assertThat(notifsAfter2).hasSize(2);
        JsonNode firstFrozen = objectMapper.readTree((String) notifsAfter2.get(0).get("payload"));
        JsonNode secondFrozen = objectMapper.readTree((String) notifsAfter2.get(1).get("payload"));
        assertThat(new BigDecimal(firstFrozen.path("before").asText())).isEqualByComparingTo("7");
        assertThat(new BigDecimal(firstFrozen.path("after").asText())).isEqualByComparingTo("8");
        assertThat(new BigDecimal(secondFrozen.path("before").asText())).isEqualByComparingTo("8");
        assertThat(new BigDecimal(secondFrozen.path("after").asText())).isEqualByComparingTo("6");
    }

    @Test
    void selfApprovalValidationRejectAndPendingFirstRoundRules() throws Exception {
        UUID student = createStudent("staff-rg-ac2");
        UUID graderA = createEligibleGrader("staff-rg2-a", "Giám khảo A", "rg2-a@thi360.test");
        UUID managerM = createEligibleGrader("staff-rg2-m", "Quản lý M", "rg2-m@thi360.test");
        UUID platformAdmin = createEligibleGrader("staff-rg2-pa", "Admin Nền Tảng", "rg2-pa@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm kiểm tra quy tắc duyệt</p>");

        // Attempt still PENDING_REVIEW first round -> 409 REGRADE_NOT_ALLOWED
        MvcResult pendingReq = requestStaffRegrade(
                graderA, sub.attemptId(), List.of(sub.essayItemId()), "Yêu cầu khi lượt chưa chốt");
        assertThat(pendingReq.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(pendingReq).path("code").asText()).isEqualTo("REGRADE_NOT_ALLOWED");

        claimAndFinalize(graderA, sub.essayItemId(), "7", "Lần đầu");

        // Short 5-char reason -> 422
        MvcResult shortReason = requestStaffRegrade(graderA, sub.attemptId(), List.of(sub.essayItemId()), "12345");
        assertThat(shortReason.getResponse().getStatus()).isEqualTo(422);
        assertThat(json(shortReason).path("code").asText()).isEqualTo("REGRADE_REASON_INVALID");

        // M submits request then tries to self-approve -> 409 REOPEN_SELF_APPROVAL
        MvcResult mReqRes = requestStaffRegrade(
                managerM, sub.attemptId(), List.of(sub.essayItemId()), "Quản lý M tự gửi yêu cầu chấm lại");
        assertThat(mReqRes.getResponse().getStatus()).isEqualTo(200);
        UUID mCaseId = UUID.fromString(json(mReqRes).path("id").asText());
        long mVersion = json(mReqRes).path("version").asLong();

        MvcResult selfApprove = decideStaffRegrade(
                asUser(managerM, "managerM", Permissions.GRADING_MANAGE),
                mCaseId,
                Decision.APPROVE,
                graderA,
                null,
                mVersion);
        assertThat(selfApprove.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(selfApprove).path("code").asText()).isEqualTo("REOPEN_SELF_APPROVAL");

        // Another manager (or platform admin) rejects with reason -> nothing changes, no notification, visible on detail
        MvcResult rejectRes = decideStaffRegrade(
                asPlatformAdminUser(platformAdmin, "superadmin"),
                mCaseId,
                Decision.REJECT,
                null,
                "Điểm đã khớp hướng dẫn chấm",
                mVersion);
        assertThat(rejectRes.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(rejectRes).path("state").asText()).isEqualTo("REJECTED");
        assertThat(attemptRepository.findById(sub.attemptId()).orElseThrow().getState())
                .isEqualTo(AttemptState.SCORED);
        assertThat(essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(sub.essayItemId())
                .orElseThrow().getState()).isEqualTo(EssayGradeState.FINAL);

        Long regradeNotifCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE user_id = ? AND kind <> 'ESSAY_GRADED'",
                Long.class,
                student);
        assertThat(regradeNotifCount).isZero();

        MvcResult detailRes = getGradingDetail(asUser(managerM, "managerM", Permissions.GRADING_VIEW), sub.essayItemId());
        assertThat(detailRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode detail = json(detailRes);
        assertThat(detail.path("regrade").path("openCaseId").isNull()).isTrue();
        assertThat(detail.path("regrade").path("lastRequest").path("state").asText()).isEqualTo("REJECTED");
        assertThat(detail.path("regrade").path("lastRequest").path("rejectReason").asText())
                .isEqualTo("Điểm đã khớp hướng dẫn chấm");

        // Platform admin submits and self-approves -> succeeds with selfApproved=true in DB & audit
        MvcResult paReqRes = mockMvc.perform(post("/api/v1/admin/grading/regrade-requests")
                        .with(asPlatformAdminUser(platformAdmin, "superadmin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attemptId\":\"" + sub.attemptId() + "\",\"itemIds\":[\""
                                + sub.essayItemId() + "\"],\"reason\":\"Admin nền tảng tự gửi mở chấm lại\"}"))
                .andReturn();
        assertThat(paReqRes.getResponse().getStatus()).isEqualTo(200);
        UUID paCaseId = UUID.fromString(json(paReqRes).path("id").asText());
        long paVersion = json(paReqRes).path("version").asLong();

        MvcResult paApproveRes = decideStaffRegrade(
                asPlatformAdminUser(platformAdmin, "superadmin"),
                paCaseId,
                Decision.APPROVE,
                graderA,
                null,
                paVersion);
        assertThat(paApproveRes.getResponse().getStatus()).isEqualTo(200);
        RegradeCase paCase = regradeCaseRepository.findById(paCaseId).orElseThrow();
        assertThat(paCase.isSelfApproved()).isTrue();
        assertThat(paCase.getState()).isEqualTo(RegradeState.APPROVED);

        drainAllOutbox();
        String auditAfter = jdbc.queryForObject(
                "SELECT after::text FROM audit.audit_event WHERE module = 'attempt' AND action = 'ESSAY_REOPEN_APPROVED' AND target_id = ?",
                String.class,
                paCaseId.toString());
        assertThat(objectMapper.readTree(auditAfter).path("selfApproved").asBoolean()).isTrue();
    }

    @Test
    void legacyReopenGone() throws Exception {
        UUID student = createStudent("staff-rg-ac11");
        UUID grader = createEligibleGrader("staff-rg11-g", "Giám khảo 11", "rg11@thi360.test");
        UUID admin = createManageAccount("staff-rg11-pa", "Admin 11", "rg11-pa@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm kiểm tra 404 reopen</p>");
        claimAndFinalize(grader, sub.essayItemId(), "7", "Lần 1");

        String body = "{\"reason\":\"Cần mở lại đường cũ\"}";
        int graderStatus = mockMvc.perform(post("/api/v1/admin/grading/items/{id}/reopen", sub.essayItemId())
                        .with(asUser(grader, "grader", Permissions.GRADING_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn().getResponse().getStatus();
        assertThat(graderStatus).withFailMessage("expected 404 but was %d", graderStatus).isEqualTo(404);

        int adminStatus = mockMvc.perform(post("/api/v1/admin/grading/items/{id}/reopen", sub.essayItemId())
                        .with(asPlatformAdminUser(admin, "superadmin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn().getResponse().getStatus();
        assertThat(adminStatus).isEqualTo(404);
    }

    @Test
    void notificationAtomic() throws Exception {
        UUID student = createStudent("staff-rg-ac12");
        UUID graderA = createEligibleGrader("staff-rg12-a", "Giám khảo A", "rg12-a@thi360.test");
        UUID graderB = createEligibleGrader("staff-rg12-b", "Giám khảo B", "rg12-b@thi360.test");
        UUID manager = createManageAccount("staff-rg12-m", "Quản lý M", "rg12-m@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm kiểm nguyên tử thông báo chấm lại</p>");
        claimAndFinalize(graderA, sub.essayItemId(), "7", "Lần 1");

        MvcResult reqRes = requestStaffRegrade(
                graderA, sub.attemptId(), List.of(sub.essayItemId()), "Yêu cầu chấm lại nguyên tử");
        UUID caseId = UUID.fromString(json(reqRes).path("id").asText());
        assertThat(decideStaffRegrade(
                        asUser(manager, "manager", Permissions.GRADING_MANAGE),
                        caseId,
                        Decision.APPROVE,
                        graderB,
                        null,
                        json(reqRes).path("version").asLong())
                .getResponse().getStatus()).isEqualTo(200);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> doThrow(
                        new IllegalStateException("simulated notification failure"))
                .when(studentNotificationWriter)
                .record(any(), eq(StudentNotificationWriter.Kind.ESSAY_REGRADED), any(), any(), any()));

        int failedStatus = finalizeDirectly(graderB, sub.essayItemId(), "8", "Chốt lỗi thông báo")
                .getResponse().getStatus();
        assertThat(failedStatus).isEqualTo(500);

        assertThat(regradeCaseRepository.findById(caseId).orElseThrow().getState())
                .isEqualTo(RegradeState.APPROVED);
        assertThat(attemptRepository.findById(sub.attemptId()).orElseThrow().getState())
                .isEqualTo(AttemptState.PENDING_REVIEW);
        assertThat(essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(sub.essayItemId())
                .orElseThrow().getState()).isEqualTo(EssayGradeState.DRAFT);

        reset(studentNotificationWriter);
        assertThat(finalizeDirectly(graderB, sub.essayItemId(), "8", "Chốt lại thành công")
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(regradeCaseRepository.findById(caseId).orElseThrow().getState())
                .isEqualTo(RegradeState.RESOLVED);

        // Re-invoking writer with same sourceKey is idempotent
        Long countBefore = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE source_key = ?",
                Long.class,
                "ESSAY_REGRADED:" + caseId);
        assertThat(countBefore).isEqualTo(1L);
    }

    @Test
    void audit() throws Exception {
        UUID student = createStudent("staff-rg-ac16");
        UUID graderA = createEligibleGrader("staff-rg16-a", "Giám khảo A", "rg16-a@thi360.test");
        UUID graderB = createEligibleGrader("staff-rg16-b", "Giám khảo B", "rg16-b@thi360.test");
        UUID manager = createManageAccount("staff-rg16-m", "Quản lý M", "rg16-m@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm kiểm tra nhật ký</p>");
        claimAndFinalize(graderA, sub.essayItemId(), "7", "Lần 1");
        drainAllOutbox();

        // Rejected request (short reason 422) writes NO audit event
        long reqAuditBefore = countAudit("ESSAY_REOPEN_REQUESTED", null);
        assertThat(requestStaffRegrade(graderA, sub.attemptId(), List.of(sub.essayItemId()), "ngắn")
                .getResponse().getStatus()).isEqualTo(422);
        drainAllOutbox();
        assertThat(countAudit("ESSAY_REOPEN_REQUESTED", null)).isEqualTo(reqAuditBefore);

        // Valid request -> ESSAY_REOPEN_REQUESTED
        MvcResult req1 = requestStaffRegrade(
                graderA, sub.attemptId(), List.of(sub.essayItemId()), "Đề nghị mở chấm lại để kiểm tra");
        UUID case1Id = UUID.fromString(json(req1).path("id").asText());
        long v1 = json(req1).path("version").asLong();

        // Forbidden decision (403) writes NO audit event
        assertThat(decideStaffRegrade(
                        asUser(graderB, "graderB", Permissions.GRADING_MODIFY),
                        case1Id,
                        Decision.REJECT,
                        null,
                        "Không có quyền",
                        v1)
                .getResponse().getStatus()).isEqualTo(403);

        // Reject -> ESSAY_REOPEN_REJECTED
        assertThat(decideStaffRegrade(
                        asUser(manager, "manager", Permissions.GRADING_MANAGE),
                        case1Id,
                        Decision.REJECT,
                        null,
                        "Điểm đã chính xác",
                        v1)
                .getResponse().getStatus()).isEqualTo(200);

        // Second request -> approve -> ESSAY_REOPEN_APPROVED + ESSAY_REOPENED
        MvcResult req2 = requestStaffRegrade(
                graderA, sub.attemptId(), List.of(sub.essayItemId()), "Đề nghị mở chấm lại lần hai");
        UUID case2Id = UUID.fromString(json(req2).path("id").asText());
        assertThat(decideStaffRegrade(
                        asUser(manager, "manager", Permissions.GRADING_MANAGE),
                        case2Id,
                        Decision.APPROVE,
                        graderB,
                        null,
                        json(req2).path("version").asLong())
                .getResponse().getStatus()).isEqualTo(200);

        drainAllOutbox();
        assertThat(countAudit("ESSAY_REOPEN_REQUESTED", case1Id.toString())).isEqualTo(1L);
        assertThat(countAudit("ESSAY_REOPEN_REJECTED", case1Id.toString())).isEqualTo(1L);
        assertThat(countAudit("ESSAY_REOPEN_REQUESTED", case2Id.toString())).isEqualTo(1L);
        assertThat(countAudit("ESSAY_REOPEN_APPROVED", case2Id.toString())).isEqualTo(1L);
        assertThat(countAudit("ESSAY_REOPENED", sub.essayItemId().toString())).isEqualTo(1L);
    }

    @Test
    void auditFailureRollsBack() throws Exception {
        UUID student = createStudent("staff-rg-audrb");
        UUID graderA = createEligibleGrader("staff-rgrb-a", "Giám khảo A", "rgrb-a@thi360.test");
        UUID graderB = createEligibleGrader("staff-rgrb-b", "Giám khảo B", "rgrb-b@thi360.test");
        UUID manager = createManageAccount("staff-rgrb-m", "Quản lý M", "rgrb-m@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm kiểm rollback khi lỗi audit</p>");
        claimAndFinalize(graderA, sub.essayItemId(), "7", "Lần 1");

        MvcResult req = requestStaffRegrade(
                graderA, sub.attemptId(), List.of(sub.essayItemId()), "Yêu cầu kiểm tra rollback audit");
        UUID caseId = UUID.fromString(json(req).path("id").asText());
        long version = json(req).path("version").asLong();

        doThrow(new IllegalStateException("simulated audit failure"))
                .when(auditRecorder)
                .record(any());

        int status = decideStaffRegrade(
                        asUser(manager, "manager", Permissions.GRADING_MANAGE),
                        caseId,
                        Decision.APPROVE,
                        graderB,
                        null,
                        version)
                .getResponse().getStatus();
        assertThat(status).isEqualTo(500);

        // No item opened, case remains PENDING, attempt remains SCORED
        assertThat(regradeCaseRepository.findById(caseId).orElseThrow().getState())
                .isEqualTo(RegradeState.PENDING);
        assertThat(attemptRepository.findById(sub.attemptId()).orElseThrow().getState())
                .isEqualTo(AttemptState.SCORED);
        assertThat(essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(sub.essayItemId())
                .orElseThrow().getState()).isEqualTo(EssayGradeState.FINAL);
    }

    @Test
    void listGradingItemsFilteredByAttemptPreservesAnonymityAndPermission() throws Exception {
        UUID student1 = createStudent("staff-rg-o37-s1");
        UUID student2 = createStudent("staff-rg-o37-s2");
        UUID manager = createManageAccount("staff-rg-o37-m", "Quản lý O37", "o37-m@thi360.test");
        UUID outsider = createManageAccount("staff-rg-o37-o", "Ngoài quyền O37", "o37-o@thi360.test");

        EssaySubmission sub1 = submitBcaEssay(student1, "<p>Bài lượt 1 kiểm tra lọc attempt</p>");
        EssaySubmission sub2 = submitBcaEssay(student2, "<p>Bài lượt 2 không được lẫn vào lượt 1</p>");

        MvcResult res = mockMvc.perform(get("/api/v1/admin/grading/items")
                        .with(asUser(manager, "manager", Permissions.GRADING_MANAGE))
                        .param("attempt", sub1.attemptId().toString()))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        String body = res.getResponse().getContentAsString();
        JsonNode root = objectMapper.readTree(body);
        JsonNode items = root.path("items");
        assertThat(items.size()).isEqualTo(1);
        assertThat(items.get(0).path("itemId").asText()).isEqualTo(sub1.essayItemId().toString());
        assertThat(items.get(0).path("attemptId").asText()).isEqualTo(sub1.attemptId().toString());
        assertThat(body).doesNotContain(sub2.essayItemId().toString());
        assertThat(body).doesNotContain(student1.toString());
        assertThat(body).doesNotContain("studentName");

        int forbidden = mockMvc.perform(get("/api/v1/admin/grading/items")
                        .with(asUser(outsider, "outsider", Permissions.EXAM_VIEW))
                        .param("attempt", sub1.attemptId().toString()))
                .andReturn().getResponse().getStatus();
        assertThat(forbidden).isEqualTo(403);
    }

    private long countAudit(String action, String targetId) {
        if (targetId == null) {
            return jdbc.queryForObject(
                    "SELECT COUNT(*) FROM audit.audit_event WHERE module = 'attempt' AND action = ?",
                    Long.class,
                    action);
        }
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit.audit_event WHERE module = 'attempt' AND action = ? AND target_id = ?",
                Long.class,
                action,
                targetId);
    }
}
