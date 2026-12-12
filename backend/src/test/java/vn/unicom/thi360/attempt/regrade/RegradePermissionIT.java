package vn.unicom.thi360.attempt.regrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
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
}
