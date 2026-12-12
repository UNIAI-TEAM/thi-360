package vn.unicom.thi360.attempt.regrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.api.AssignGradingItemsRequest;
import vn.unicom.thi360.attempt.api.CreateRegradeRequest;
import vn.unicom.thi360.attempt.api.RegradeDecisionRequest.Decision;
import vn.unicom.thi360.identity.spi.Permissions;

class RegradePermissionIT extends AbstractRegradeIT {

    @Test
    void everyNewRegradeEndpointEnforcesRequiredPermissionAndLegacyReopenIs404() throws Exception {
        UUID id = UUID.randomUUID();
        UUID user = createManageAccount("perm-u", "Người dùng kiểm quyền", "perm-u@thi360.test");

        String createReqBody = "{\"attemptId\":\"" + id + "\",\"itemIds\":[\"" + id
                + "\"],\"reason\":\"Yêu cầu kiểm tra phân quyền hợp lệ\"}";
        String decisionBody = "{\"decision\":\"REJECT\",\"reason\":\"Từ chối kiểm quyền\",\"version\":0}";

        // POST /regrade-requests requires GRADING.MODIFY
        assertThat(mockMvc.perform(post("/api/v1/admin/grading/regrade-requests")
                        .with(asUser(user, "viewOnly", Permissions.GRADING_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createReqBody))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(mockMvc.perform(post("/api/v1/admin/grading/regrade-requests")
                        .with(asUser(user, "manageOnly", Permissions.GRADING_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createReqBody))
                .andReturn().getResponse().getStatus()).isEqualTo(403);

        // GET /regrade-requests, POST /regrade-requests/{id}/decision, GET /appeals, POST /appeals/{id}/decision require GRADING.MANAGE
        for (String perm : new String[] {Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY}) {
            assertThat(mockMvc.perform(get("/api/v1/admin/grading/regrade-requests")
                            .with(asUser(user, "u", perm)))
                    .andReturn().getResponse().getStatus()).isEqualTo(403);
            assertThat(mockMvc.perform(post("/api/v1/admin/grading/regrade-requests/{id}/decision", id)
                            .with(asUser(user, "u", perm))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(decisionBody))
                    .andReturn().getResponse().getStatus()).isEqualTo(403);
            assertThat(mockMvc.perform(get("/api/v1/admin/grading/appeals")
                            .with(asUser(user, "u", perm)))
                    .andReturn().getResponse().getStatus()).isEqualTo(403);
            assertThat(mockMvc.perform(post("/api/v1/admin/grading/appeals/{id}/decision", id)
                            .with(asUser(user, "u", perm))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(decisionBody))
                    .andReturn().getResponse().getStatus()).isEqualTo(403);
        }

        // Student cannot call admin regrade/appeal endpoints
        assertThat(mockMvc.perform(get("/api/v1/admin/grading/appeals").with(asStudent()))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(mockMvc.perform(post("/api/v1/admin/grading/regrade-requests")
                        .with(asStudent())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createReqBody))
                .andReturn().getResponse().getStatus()).isEqualTo(403);

        // Admin cannot call student appeal submission endpoint
        assertThat(mockMvc.perform(post("/api/v1/me/attempts/{id}/appeals", id)
                        .with(asUser(user, "mgr", Permissions.GRADING_MANAGE))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemIds\":[\"" + id + "\"],\"reason\":\"Admin gọi nhầm endpoint học viên phúc khảo\"}"))
                .andReturn().getResponse().getStatus()).isEqualTo(403);

        // Legacy POST /items/{id}/reopen is 404 even for platform admin
        assertThat(mockMvc.perform(post("/api/v1/admin/grading/items/{id}/reopen", id)
                        .with(asPlatformAdminUser(user, "superadmin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Cũ\"}"))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void staffRegradeRequestAppliesGradingAccessPolicyAndPlatformAdminBypassesGate() throws Exception {
        UUID student = createStudent("perm-r9-s");
        UUID graderA = createEligibleGrader("perm-r9-a", "Giám khảo A", "perm-r9-a@thi360.test");
        UUID graderB = createEligibleGrader("perm-r9-b", "Giám khảo B", "perm-r9-b@thi360.test");
        UUID manager = createManageAccount("perm-r9-m", "Quản lý M", "perm-r9-m@thi360.test");
        UUID platformAdmin = createManageAccount("perm-r9-pa", "Admin Nền Tảng", "perm-r9-pa@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm kiểm tra phạm vi phân công khi xin chấm lại</p>");

        MvcResult assignRes = mockMvc.perform(put("/api/v1/admin/grading/assignments")
                        .with(asUser(manager, "manager", Permissions.GRADING_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new AssignGradingItemsRequest(List.of(sub.essayItemId()), graderB, null))))
                .andReturn();
        assertThat(assignRes.getResponse().getStatus()).isEqualTo(200);
        claimAndFinalize(graderB, sub.essayItemId(), "7", "Giám khảo B chấm xong");

        // Grader A (only GRADING.MODIFY) does not own item assigned to B -> Hidden -> 404
        MvcResult hiddenRes = requestStaffRegrade(
                graderA, sub.attemptId(), List.of(sub.essayItemId()), "Giám khảo A không được xem câu của B");
        assertThat(hiddenRes.getResponse().getStatus()).isEqualTo(404);
        assertThat(json(hiddenRes).path("code").asText()).isEqualTo("GRADING_ITEM_NOT_FOUND");
        assertThat(regradeCaseRepository.findOpenByAttemptId(sub.attemptId())).isEmpty();

        // Platform admin bypasses assignment scope gate -> 200
        MvcResult adminReq = mockMvc.perform(post("/api/v1/admin/grading/regrade-requests")
                        .with(asPlatformAdminUser(platformAdmin, "superadmin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateRegradeRequest(
                                sub.attemptId(),
                                List.of(sub.essayItemId()),
                                "Admin nền tảng vượt cổng phạm vi gửi chấm lại"))))
                .andReturn();
        assertThat(adminReq.getResponse().getStatus()).isEqualTo(200);
        JsonNode adminCase = json(adminReq);
        assertThat(adminCase.path("state").asText()).isEqualTo("PENDING");

        // Reject admin case so assigned grader B can submit for their own item
        assertThat(decideStaffRegrade(
                        asUser(manager, "manager", Permissions.GRADING_MANAGE),
                        UUID.fromString(adminCase.path("id").asText()),
                        Decision.REJECT,
                        null,
                        "Đóng để kiểm tra người được giao",
                        adminCase.path("version").asLong())
                .getResponse().getStatus()).isEqualTo(200);

        MvcResult ownerReq = requestStaffRegrade(
                graderB, sub.attemptId(), List.of(sub.essayItemId()), "Giám khảo B xin chấm lại câu của mình");
        assertThat(ownerReq.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(ownerReq).path("state").asText()).isEqualTo("PENDING");
    }
}
