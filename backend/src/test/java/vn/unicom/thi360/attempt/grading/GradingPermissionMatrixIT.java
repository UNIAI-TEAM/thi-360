package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.api.SaveEssayDraftRequest;
import vn.unicom.thi360.identity.spi.Permissions;

class GradingPermissionMatrixIT extends AbstractGradingOpsIT {

    @Test
    void modifyOnlyCannotReadItemAssignedToOther() throws Exception {
        UUID student1 = createStudent("perm-ac1-st1");
        UUID student2 = createStudent("perm-ac1-st2");
        UUID student3 = createStudent("perm-ac1-st3");
        UUID assigneeA = createEligibleGrader("perm-ac1-a", "Người Chấm A", "perm.ac1.a@test.local");
        UUID graderB = createGraderAccount("perm-ac1-b", "Người Chấm B", "perm.ac1.b@test.local");
        UUID managerM = createGraderAccount("perm-ac1-m", "Quản Lý Chấm M", "perm.ac1.m@test.local");

        // O-17: direct permission grants without role-normalization pulling GRADING.VIEW
        UUID emptyManageRole = createManageRole("perm-empty-" + UUID.randomUUID().toString().substring(0, 6));
        assignRole(graderB, emptyManageRole);
        grantDirectPermission(graderB, Permissions.GRADING_MODIFY);
        assignRole(managerM, emptyManageRole);
        grantDirectPermission(managerM, Permissions.GRADING_MANAGE);

        EssaySubmission itemForA = submitBcaEssay(student1, "<p>Câu giao cho A</p>");
        EssaySubmission itemForB = submitBcaEssay(student2, "<p>Câu giao cho B</p>");
        EssaySubmission itemUnassigned = submitBcaEssay(student3, "<p>Câu chưa giao</p>");

        RequestPostProcessor manageOnly = asManageOnly(managerM, "manager.m");
        RequestPostProcessor modifyOnlyB = asModifyOnly(graderB, "grader.b");
        RequestPostProcessor graderRoleB = asUser(graderB, "grader.role", Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY);

        assertThat(performAssign(manageOnly, List.of(itemForA.essayItemId()), assigneeA, null).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performAssign(manageOnly, List.of(itemForB.essayItemId()), graderB, null).getResponse().getStatus())
                .isEqualTo(200);

        // MODIFY only: item assigned to A -> 404 GRADING_ITEM_NOT_FOUND
        MvcResult hiddenRes = performGetDetail(modifyOnlyB, itemForA.essayItemId());
        int hiddenStatus = hiddenRes.getResponse().getStatus();
        String hiddenCode = hiddenStatus == 200 ? "" : json(hiddenRes).path("code").asText();
        assertThat(hiddenStatus)
                .withFailMessage("expected 404 GRADING_ITEM_NOT_FOUND but was %d", hiddenStatus)
                .isEqualTo(404);
        assertThat(hiddenCode)
                .withFailMessage("expected 404 GRADING_ITEM_NOT_FOUND but was %d %s", hiddenStatus, hiddenCode)
                .isEqualTo("GRADING_ITEM_NOT_FOUND");

        // MODIFY only: sees unassigned and own item in detail, list, and counts
        assertThat(performGetDetail(modifyOnlyB, itemForB.essayItemId()).getResponse().getStatus()).isEqualTo(200);
        assertThat(performGetDetail(modifyOnlyB, itemUnassigned.essayItemId()).getResponse().getStatus()).isEqualTo(200);

        JsonNode modifyList = json(mockMvc.perform(
                        get("/api/v1/admin/grading/items")
                                .param("exam", itemForA.examId().toString())
                                .with(modifyOnlyB))
                .andReturn());
        assertThat(modifyList.path("items")).extracting(n -> n.path("itemId").asText())
                .contains(itemForB.essayItemId().toString(), itemUnassigned.essayItemId().toString())
                .doesNotContain(itemForA.essayItemId().toString());

        JsonNode modifyCounts = json(mockMvc.perform(
                        get("/api/v1/admin/grading/items/counts")
                                .param("exam", itemForA.examId().toString())
                                .with(modifyOnlyB))
                .andReturn());
        assertThat(modifyCounts.path("total").asLong()).isEqualTo(2L);

        // MODIFY only can claim, save, finalize own item; denied on management endpoints
        MvcResult claimOwn = performClaim(modifyOnlyB, itemForB.essayItemId());
        assertThat(claimOwn.getResponse().getStatus()).isEqualTo(200);
        long v0 = json(claimOwn).path("version").asLong();
        assertThat(performSaveDraft(modifyOnlyB, itemForB.essayItemId(),
                new SaveEssayDraftRequest(null, new BigDecimal("8.00"), "Nháp B", v0)).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performFinalize(modifyOnlyB, itemForB.essayItemId(),
                new FinalizeEssayRequest(null, null, new BigDecimal("8.00"), "Chốt B")).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performAssign(modifyOnlyB, List.of(itemUnassigned.essayItemId()), graderB, null).getResponse().getStatus())
                .isEqualTo(403);

        // Grader role (VIEW + MODIFY): denied on assign/due/regrade-requests/appeals/stats/settings
        assertThat(performAssign(graderRoleB, List.of(itemUnassigned.essayItemId()), graderB, null).getResponse().getStatus())
                .isEqualTo(403);
        assertThat(performUpdateDue(graderRoleB, itemUnassigned.essayItemId(), Instant.now().plus(Duration.ofDays(5)), 0L)
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(performGetSettings(graderRoleB).getResponse().getStatus()).isEqualTo(403);
        assertThat(mockMvc.perform(get("/api/v1/admin/grading/stats").with(graderRoleB)).andReturn().getResponse().getStatus())
                .isEqualTo(403);
        assertThat(mockMvc.perform(get("/api/v1/admin/grading/regrade-requests").with(graderRoleB)).andReturn().getResponse().getStatus())
                .isEqualTo(403);
        assertThat(mockMvc.perform(get("/api/v1/admin/grading/appeals").with(graderRoleB)).andReturn().getResponse().getStatus())
                .isEqualTo(403);
        assertThat(mockMvc.perform(
                        post("/api/v1/admin/grading/regrade-requests/{id}/decision", UUID.randomUUID())
                                .with(graderRoleB)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"decision\":\"REJECT\",\"reason\":\"Khong du\",\"version\":0}"))
                .andReturn().getResponse().getStatus()).isEqualTo(403);

        // MANAGE only: sees all 3 items (including A's), can assign, cannot claim/save/finalize (403)
        assertThat(performGetDetail(manageOnly, itemForA.essayItemId()).getResponse().getStatus()).isEqualTo(200);
        assertThat(performGetDetail(manageOnly, itemForB.essayItemId()).getResponse().getStatus()).isEqualTo(200);
        assertThat(performGetDetail(manageOnly, itemUnassigned.essayItemId()).getResponse().getStatus()).isEqualTo(200);

        JsonNode manageList = json(mockMvc.perform(
                        get("/api/v1/admin/grading/items")
                                .param("exam", itemForA.examId().toString())
                                .with(manageOnly))
                .andReturn());
        assertThat(manageList.path("items")).extracting(n -> n.path("itemId").asText())
                .contains(
                        itemForA.essayItemId().toString(),
                        itemForB.essayItemId().toString(),
                        itemUnassigned.essayItemId().toString());
        assertThat(performClaim(manageOnly, itemForA.essayItemId()).getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void platformAdmin() throws Exception {
        UUID student1 = createStudent("perm-pa-st1");
        UUID student2 = createStudent("perm-pa-st2");
        UUID graderA = createEligibleGrader("perm-pa-a", "Giám khảo A", "perm.pa.a@test.local");

        EssaySubmission itemUnclaimed = submitBcaEssay(student1, "<p>Câu giao A chưa ai giữ</p>");
        EssaySubmission itemClaimedByA = submitBcaEssay(student2, "<p>Câu giao A đang giữ</p>");

        RequestPostProcessor platformAdmin = asPlatformAdmin();
        assertThat(performAssign(platformAdmin, List.of(itemUnclaimed.essayItemId(), itemClaimedByA.essayItemId()), graderA, null)
                .getResponse().getStatus()).isEqualTo(200);

        // Unclaimed item assigned to A -> platform admin can claim, save, finalize
        MvcResult claimRes = performClaim(platformAdmin, itemUnclaimed.essayItemId());
        assertThat(claimRes.getResponse().getStatus()).isEqualTo(200);
        long v0 = json(claimRes).path("version").asLong();
        assertThat(performSaveDraft(platformAdmin, itemUnclaimed.essayItemId(),
                new SaveEssayDraftRequest(null, new BigDecimal("9.00"), "PA nháp", v0)).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performFinalize(platformAdmin, itemUnclaimed.essayItemId(),
                new FinalizeEssayRequest(null, null, new BigDecimal("9.00"), "PA chốt")).getResponse().getStatus())
                .isEqualTo(200);

        // Item actively held by A (< 30m) -> platform admin gets 409 GRADING_CLAIMED
        assertThat(performClaim(asModifyOnly(graderA, "grader.a"), itemClaimedByA.essayItemId())
                .getResponse().getStatus()).isEqualTo(200);
        mutableClock.advance(Duration.ofMinutes(10));
        MvcResult conflictRes = performClaim(platformAdmin, itemClaimedByA.essayItemId());
        assertThat(conflictRes.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(conflictRes).path("code").asText()).isEqualTo("GRADING_CLAIMED");
    }
}
