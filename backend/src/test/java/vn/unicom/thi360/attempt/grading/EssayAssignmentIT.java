package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.attempt.api.EssayCriterionInput;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.api.SaveEssayDraftRequest;
import vn.unicom.thi360.attempt.domain.EssayAssignment;
import vn.unicom.thi360.identity.spi.Permissions;

class EssayAssignmentIT extends AbstractGradingOpsIT {

    @Test
    void assignRestrictsClaimAndVisibility() throws Exception {
        UUID student = createStudent("assign-ac3-st");
        UUID graderA = createEligibleGrader("assign-ac3-a", "Nguyễn Minh An", "assign.ac3.a@test.local");
        UUID graderB = createEligibleGrader("assign-ac3-b", "Trần Quốc Bình", "assign.ac3.b@test.local");
        UUID manager = createGraderAccount("assign-ac3-m", "Quản Lý Phân Công", "assign.ac3.m@test.local");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài kiểm phân công câu C</p>");

        MvcResult assignRes = performAssign(asManageOnly(manager, "mgr"), List.of(sub.essayItemId()), graderA, null);
        assertThat(assignRes.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(assignRes).path("results").get(0).path("outcome").asText()).isEqualTo("ASSIGNED");

        // B cannot claim -> 409 GRADING_ASSIGNED_TO_OTHER containing A's full name
        MvcResult claimB = performClaim(asModifyOnly(graderB, "grader.b"), sub.essayItemId());
        assertThat(claimB.getResponse().getStatus()).isEqualTo(409);
        JsonNode errB = json(claimB);
        assertThat(errB.path("code").asText()).isEqualTo("GRADING_ASSIGNED_TO_OTHER");
        assertThat(errB.path("message").asText()).contains("Nguyễn Minh An");

        // B's queue does not contain C
        JsonNode listB = json(mockMvc.perform(
                        get("/api/v1/admin/grading/items")
                                .param("exam", sub.examId().toString())
                                .with(asModifyOnly(graderB, "grader.b")))
                .andReturn());
        assertThat(listB.path("items")).extracting(n -> n.path("itemId").asText())
                .doesNotContain(sub.essayItemId().toString());

        // A can see (assignee=me) and claim C
        JsonNode listA = json(mockMvc.perform(
                        get("/api/v1/admin/grading/items")
                                .param("assignee", "me")
                                .param("exam", sub.examId().toString())
                                .with(asModifyOnly(graderA, "grader.a")))
                .andReturn());
        assertThat(listA.path("items")).hasSize(1);
        assertThat(listA.path("items").get(0).path("assignee").path("fullName").asText()).isEqualTo("Nguyễn Minh An");
        assertThat(listA.path("items").get(0).path("assignee").path("email").asText()).isEqualTo("assign.ac3.a@test.local");

        assertThat(performClaim(asModifyOnly(graderA, "grader.a"), sub.essayItemId()).getResponse().getStatus())
                .isEqualTo(200);
    }

    @Test
    void transferKeepsDraft() throws Exception {
        UUID student = createStudent("assign-ac4-st");
        UUID graderA = createEligibleGrader("assign-ac4-a", "Giám khảo An", "assign.ac4.a@test.local");
        UUID graderB = createEligibleGrader("assign-ac4-b", "Giám khảo Bình", "assign.ac4.b@test.local");
        UUID manager = createGraderAccount("assign-ac4-m", "Quản Lý Chuyển Nháp", "assign.ac4.m@test.local");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài kiểm chuyển giữ nháp D</p>");

        // B claims unassigned item D and saves draft 3 + 2
        MvcResult claimB = performClaim(asModifyOnly(graderB, "grader.b"), sub.essayItemId());
        assertThat(claimB.getResponse().getStatus()).isEqualTo(200);
        long vB = json(claimB).path("version").asLong();
        MvcResult draftB = performSaveDraft(
                asModifyOnly(graderB, "grader.b"),
                sub.essayItemId(),
                new SaveEssayDraftRequest(
                        List.of(
                                new EssayCriterionInput("c1", new BigDecimal("3"), "Ý 1"),
                                new EssayCriterionInput("c2", new BigDecimal("2"), "Ý 2")),
                        new BigDecimal("5"),
                        "Nháp của B",
                        vB));
        assertThat(draftB.getResponse().getStatus()).isEqualTo(200);
        long vBAfterSave = json(draftB).path("version").asLong();

        MvcResult assignRes = performAssign(asManageOnly(manager, "mgr"), List.of(sub.essayItemId()), graderA, null);
        assertThat(assignRes.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(assignRes).path("results").get(0).path("outcome").asText()).isEqualTo("ASSIGNED");
        drainAllOutbox();

        List<AuditRow> transferAudits = findAuditRows(sub.essayItemId().toString(), "ESSAY_ASSIGNED");
        assertThat(transferAudits).hasSize(1);
        AuditRow transferAudit = transferAudits.getFirst();
        assertThat(transferAudit.actorId()).isEqualTo(manager);
        assertThat(transferAudit.action()).isEqualTo("ESSAY_ASSIGNED");
        assertThat(transferAudit.targetType()).isEqualTo("ATTEMPT_ITEM");
        assertThat(transferAudit.targetId()).isEqualTo(sub.essayItemId().toString());
        assertThat(transferAudit.after().path("assigneeId").asText()).isEqualTo(graderA.toString());
        assertThat(transferAudit.after().path("draftTransferred").asBoolean()).isTrue();

        // A opens detail -> sees draft 3 + 2 held immediately by A
        MvcResult detailA = performGetDetail(asModifyOnly(graderA, "grader.a"), sub.essayItemId());
        assertThat(detailA.getResponse().getStatus()).isEqualTo(200);
        JsonNode activeA = json(detailA).path("activeGrade");
        assertThat(activeA.path("graderId").asText()).isEqualTo(graderA.toString());
        assertThat(activeA.path("state").asText()).isEqualTo("DRAFT");
        assertThat(new BigDecimal(activeA.path("points").asText())).isEqualByComparingTo("5");
        assertThat(activeA.path("comment").asText()).isEqualTo("Nháp của B");
        assertThat(activeA.path("criteria")).hasSize(2);
        assertThat(new BigDecimal(activeA.path("criteria").get(0).path("points").asText())).isEqualByComparingTo("3");
        assertThat(new BigDecimal(activeA.path("criteria").get(1).path("points").asText())).isEqualByComparingTo("2");

        // B tries to save draft -> 409 GRADING_CLAIMED
        MvcResult saveB = performSaveDraft(
                asModifyOnly(graderB, "grader.b"),
                sub.essayItemId(),
                new SaveEssayDraftRequest(null, new BigDecimal("6"), "Ghi đè", vBAfterSave));
        assertThat(saveB.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(saveB).path("code").asText()).isEqualTo("GRADING_CLAIMED");
    }

    @Test
    void unassignKeepsHolder() throws Exception {
        UUID student = createStudent("assign-ac5-st");
        UUID graderA = createEligibleGrader("assign-ac5-a", "Giám khảo Giữ A", "assign.ac5.a@test.local");
        UUID graderB = createEligibleGrader("assign-ac5-b", "Giám khảo Đè B", "assign.ac5.b@test.local");
        UUID manager = createGraderAccount("assign-ac5-m", "Quản Lý Bỏ Giao", "assign.ac5.m@test.local");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài kiểm bỏ giao E</p>");
        assertThat(performAssign(asManageOnly(manager, "mgr"), List.of(sub.essayItemId()), graderA, null)
                .getResponse().getStatus()).isEqualTo(200);

        MvcResult claimA = performClaim(asModifyOnly(graderA, "grader.a"), sub.essayItemId());
        assertThat(claimA.getResponse().getStatus()).isEqualTo(200);
        long v0 = json(claimA).path("version").asLong();

        // Manager unassigns E
        MvcResult unassignRes = performAssign(asManageOnly(manager, "mgr"), List.of(sub.essayItemId()), null, null);
        assertThat(unassignRes.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(unassignRes).path("results").get(0).path("outcome").asText()).isEqualTo("UNASSIGNED");

        // A still saves draft
        MvcResult saveA = performSaveDraft(
                asModifyOnly(graderA, "grader.a"),
                sub.essayItemId(),
                new SaveEssayDraftRequest(null, new BigDecimal("7.50"), "A vẫn giữ", v0));
        assertThat(saveA.getResponse().getStatus()).isEqualTo(200);

        // B cannot claim before 30 min -> 409 GRADING_CLAIMED
        mutableClock.advance(Duration.ofMinutes(20));
        MvcResult claimBEarly = performClaim(asModifyOnly(graderB, "grader.b"), sub.essayItemId());
        assertThat(claimBEarly.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(claimBEarly).path("code").asText()).isEqualTo("GRADING_CLAIMED");

        // After 30 min idle -> B takes over cleanly
        mutableClock.advance(Duration.ofMinutes(10).plusSeconds(1));
        MvcResult claimBTakeover = performClaim(asModifyOnly(graderB, "grader.b"), sub.essayItemId());
        assertThat(claimBTakeover.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(claimBTakeover).path("graderId").asText()).isEqualTo(graderB.toString());
    }

    @Test
    void eligibility() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        UUID student = createStudent("assign-ac7-st");
        UUID manager = createGraderAccount("assign-ac7-m", "Quản Lý Tìm", "assign.ac7.m@test.local");

        UUID roleModify = createManageRole("elig-mod-" + tag, Permissions.GRADING_MODIFY);
        UUID roleViewOnly = createManageRole("elig-view-" + tag, Permissions.GRADING_VIEW);

        UUID activeViaRole = createGraderAccount("elig-r-" + tag, "Nguyen Van Role " + tag, "nguyen.role." + tag + "@test.local");
        assignRole(activeViaRole, roleModify);

        UUID activeDirect = createGraderAccount("elig-d-" + tag, "Nguyen Thi Direct " + tag, "nguyen.direct." + tag + "@test.local");
        assignRole(activeDirect, roleViewOnly);
        grantDirectPermission(activeDirect, Permissions.GRADING_MODIFY);

        UUID inactiveGrader = createGraderAccount("elig-in-" + tag, "Nguyen Inactive " + tag, "nguyen.inact." + tag + "@test.local");
        assignRole(inactiveGrader, roleModify);
        jdbc.update("UPDATE identity.user_account SET status = 3 WHERE id = ?", inactiveGrader);

        UUID viewOnlyUser = createGraderAccount("elig-v-" + tag, "Nguyen ViewOnly " + tag, "nguyen.view." + tag + "@test.local");
        assignRole(viewOnlyUser, roleViewOnly);

        MvcResult searchRes = mockMvc.perform(
                        get("/api/v1/admin/grading/graders")
                                .param("q", "nguyen")
                                .with(asManageOnly(manager, "mgr")))
                .andReturn();
        assertThat(searchRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode options = json(searchRes);
        assertThat(options).extracting(n -> n.path("userId").asText())
                .contains(activeViaRole.toString(), activeDirect.toString())
                .doesNotContain(inactiveGrader.toString(), viewOnlyUser.toString());

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài kiểm điều kiện người chấm</p>");
        MvcResult badAssign = performAssign(asManageOnly(manager, "mgr"), List.of(sub.essayItemId()), viewOnlyUser, null);
        assertThat(badAssign.getResponse().getStatus()).isEqualTo(422);
        assertThat(json(badAssign).path("code").asText()).isEqualTo("GRADER_NOT_ELIGIBLE");

        MvcResult inactiveAssign = performAssign(asManageOnly(manager, "mgr"), List.of(sub.essayItemId()), inactiveGrader, null);
        assertThat(inactiveAssign.getResponse().getStatus()).isEqualTo(422);
        assertThat(json(inactiveAssign).path("code").asText()).isEqualTo("GRADER_NOT_ELIGIBLE");
    }

    @Test
    void audit() throws Exception {
        UUID student = createStudent("assign-audit-st");
        UUID graderA = createEligibleGrader("assign-audit-a", "Giám khảo Audit", "assign.audit.a@test.local");
        UUID ineligible = createGraderAccount("assign-audit-no", "Không Quyền", "assign.audit.no@test.local");
        UUID manager = createGraderAccount("assign-audit-m", "Quản Lý Audit", "assign.audit.m@test.local");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài kiểm audit phân công</p>");
        RequestPostProcessor mgr = asManageOnly(manager, "mgr");

        // Rejected calls (403, 422) must NOT write audit events
        assertThat(performAssign(asModifyOnly(graderA, "grader.a"), List.of(sub.essayItemId()), graderA, null)
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(performAssign(mgr, List.of(sub.essayItemId()), ineligible, null).getResponse().getStatus())
                .isEqualTo(422);
        drainAllOutbox();
        assertThat(findAuditRows(sub.essayItemId().toString(), "ESSAY_ASSIGNED")).isEmpty();

        assertThat(performAssign(mgr, List.of(sub.essayItemId()), graderA, null).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performAssign(mgr, List.of(sub.essayItemId()), null, null).getResponse().getStatus())
                .isEqualTo(200);
        drainAllOutbox();

        List<AuditRow> assignedRows = findAuditRows(sub.essayItemId().toString(), "ESSAY_ASSIGNED");
        assertThat(assignedRows).hasSize(1);
        AuditRow assigned = assignedRows.getFirst();
        assertThat(assigned.actorId()).isEqualTo(manager);
        assertThat(assigned.action()).isEqualTo("ESSAY_ASSIGNED");
        assertThat(assigned.targetType()).isEqualTo("ATTEMPT_ITEM");
        assertThat(assigned.targetId()).isEqualTo(sub.essayItemId().toString());
        assertThat(assigned.before().path("assigneeId").isNull()).isTrue();
        assertThat(assigned.after().path("assigneeId").asText()).isEqualTo(graderA.toString());
        assertThat(assigned.after().path("draftTransferred").asBoolean()).isFalse();

        List<AuditRow> unassignedRows = findAuditRows(sub.essayItemId().toString(), "ESSAY_UNASSIGNED");
        assertThat(unassignedRows).hasSize(1);
        AuditRow unassigned = unassignedRows.getFirst();
        assertThat(unassigned.actorId()).isEqualTo(manager);
        assertThat(unassigned.action()).isEqualTo("ESSAY_UNASSIGNED");
        assertThat(unassigned.targetType()).isEqualTo("ATTEMPT_ITEM");
        assertThat(unassigned.targetId()).isEqualTo(sub.essayItemId().toString());
        assertThat(unassigned.before().path("assigneeId").asText()).isEqualTo(graderA.toString());
        assertThat(unassigned.after().path("assigneeId").isNull()).isTrue();

        assertThat(performClaim(asModifyOnly(graderA, "grader.a"), sub.essayItemId()).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performFinalize(asModifyOnly(graderA, "grader.a"), sub.essayItemId(),
                new FinalizeEssayRequest(null, null, new BigDecimal("10"), "Xong")).getResponse().getStatus())
                .isEqualTo(200);
        MvcResult afterFinal = performAssign(mgr, List.of(sub.essayItemId()), graderA, null);
        assertThat(afterFinal.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(afterFinal).path("results").get(0).path("outcome").asText())
                .isEqualTo("ESSAY_ALREADY_FINALIZED");
        drainAllOutbox();
        assertThat(findAuditRows(sub.essayItemId().toString(), "ESSAY_ASSIGNED")).hasSize(1);
    }

    @Test
    void auditFailureRollsBack() throws Exception {
        UUID student = createStudent("assign-rb-st");
        UUID graderA = createEligibleGrader("assign-rb-a", "Giám khảo Rollback", "assign.rb.a@test.local");
        UUID manager = createGraderAccount("assign-rb-m", "Quản Lý Rollback", "assign.rb.m@test.local");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài kiểm rollback khi audit lỗi</p>");
        doThrow(new IllegalStateException("simulated audit failure")).when(auditRecorder).record(any());

        MvcResult res = performAssign(asManageOnly(manager, "mgr"), List.of(sub.essayItemId()), graderA, null);
        assertThat(res.getResponse().getStatus()).isEqualTo(500);

        EssayAssignment reloaded = essayAssignmentRepository.findById(sub.essayItemId()).orElseThrow();
        assertThat(reloaded.getAssigneeId()).isNull();
    }
}
