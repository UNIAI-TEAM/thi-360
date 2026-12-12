package vn.unicom.thi360.attempt.regrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.attempt.api.CreateRegradeRequest;
import vn.unicom.thi360.attempt.api.RegradeDecisionRequest;
import vn.unicom.thi360.attempt.api.RegradeDecisionRequest.Decision;
import vn.unicom.thi360.identity.spi.Permissions;

public final class RegradeTestSupport {

    private static final UUID GRADER_SYSTEM_ROLE_ID =
            UUID.fromString("00000000-0000-7000-8000-000000000005");

    private RegradeTestSupport() {}

    public static void approveStaffRegrade(
            MockMvc mockMvc,
            ObjectMapper objectMapper,
            JdbcTemplate jdbc,
            UUID requesterId,
            UUID managerId,
            UUID regraderId,
            UUID attemptId,
            UUID itemId,
            String reason,
            BiFunction<UUID, String, RequestPostProcessor> asPerm)
            throws Exception {
        jdbc.update(
                "INSERT INTO identity.user_role (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                regraderId,
                GRADER_SYSTEM_ROLE_ID);

        MvcResult reqRes = mockMvc.perform(post("/api/v1/admin/grading/regrade-requests")
                        .with(asPerm.apply(requesterId, Permissions.GRADING_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateRegradeRequest(attemptId, List.of(itemId), reason))))
                .andReturn();
        assertThat(reqRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode reqJson = objectMapper.readTree(reqRes.getResponse().getContentAsString());
        UUID caseId = UUID.fromString(reqJson.path("id").asText());
        long version = reqJson.path("version").asLong();

        MvcResult decRes = mockMvc.perform(post("/api/v1/admin/grading/regrade-requests/{id}/decision", caseId)
                        .with(asPerm.apply(managerId, Permissions.GRADING_MANAGE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new RegradeDecisionRequest(Decision.APPROVE, regraderId, null, version))))
                .andReturn();
        assertThat(decRes.getResponse().getStatus()).isEqualTo(200);
    }
}
