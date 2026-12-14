package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.SecurityProperties;
import vn.unicom.thi360.shared.security.TestSecurity.SimulatedPrincipal;

@ActiveProfiles({"api", "openapi", "test"})
class EssayContractIT extends AbstractIntegrationTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SecurityProperties securityProperties;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private record AdminRoute(
            String label,
            String openApiPath,
            String openApiMethod,
            List<String> allowedPermissions,
            String deniedPermission,
            Supplier<MockHttpServletRequestBuilder> requestFactory) {}

    @Test
    void allB14EndpointsAreInOpenApiAndEnforcePermissionGates() throws Exception {
        String rawOpenApi = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        JsonNode root = objectMapper.readTree(rawOpenApi);
        JsonNode paths = root.path("paths");
        JsonNode schemas = root.path("components").path("schemas");

        assertThat(schemas.path("ExamDetailResponse").path("properties").has("aiEssayDraft")).isTrue();
        assertThat(schemas.path("GradingQueueItemView").path("properties").has("assignee")).isTrue();
        assertThat(schemas.path("GradingQueueItemView").path("properties").has("dueAt")).isTrue();
        assertThat(schemas.path("GradingQueueItemView").path("properties").has("overdue")).isTrue();
        assertThat(schemas.path("GradingQueueItemView").path("properties").has("ai")).isTrue();
        assertThat(schemas.path("GradingQueueCountsResponse").path("properties").has("overdue")).isTrue();
        assertThat(schemas.path("GradingQueueCountsResponse").path("properties").has("myOverdue")).isTrue();
        assertThat(schemas.path("GradingRubricCriterionView").path("properties").has("max")).isTrue();
        assertThat(schemas.path("EssayCriterionScore").path("properties").has("max")).isTrue();
        assertThat(schemas.path("GradingAssignmentView").path("properties").has("version")).isTrue();
        assertThat(schemas.path("GradingItemDetailResponse").path("properties").has("assignment")).isTrue();
        assertThat(schemas.path("GradingItemDetailResponse").path("properties").has("aiDraft")).isTrue();
        assertThat(schemas.path("GradingItemDetailResponse").path("properties").has("canRunAi")).isTrue();
        assertThat(schemas.path("GradingItemDetailResponse").path("properties").has("regrade")).isTrue();
        assertThat(schemas.path("AttemptResultResponse").path("properties").has("preliminary")).isTrue();
        assertThat(schemas.path("AttemptResultResponse").path("properties").has("essayAiPending")).isTrue();
        assertThat(schemas.path("AttemptResultResponse").path("properties").has("appeal")).isTrue();
        assertThat(schemas.path("AttemptReviewItem").path("properties").has("preliminary")).isTrue();
        assertThat(schemas.path("AttemptReviewEssayCriterionScore").path("properties").has("max")).isTrue();
        assertThat(schemas.path("AttemptReviewEssayCriterionScore").path("properties").has("name")).isTrue();

        UUID id = Ids.newId();
        String origin = securityProperties.adminOrigins().getFirst();
        List<AdminRoute> adminRoutes = List.of(
                new AdminRoute(
                        "PATCH ai-essay-draft",
                        "/api/v1/admin/exams/{id}/ai-essay-draft",
                        "patch",
                        List.of(Permissions.EXAM_MODIFY),
                        Permissions.EXAM_VIEW,
                        () -> patch("/api/v1/admin/exams/{id}/ai-essay-draft", id)
                                .header(HttpHeaders.ORIGIN, origin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"enabled\":true}")),
                new AdminRoute(
                        "GET grading items",
                        "/api/v1/admin/grading/items",
                        "get",
                        List.of(Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY, Permissions.GRADING_MANAGE),
                        Permissions.EXAM_VIEW,
                        () -> get("/api/v1/admin/grading/items")),
                new AdminRoute(
                        "GET grading counts",
                        "/api/v1/admin/grading/items/counts",
                        "get",
                        List.of(Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY, Permissions.GRADING_MANAGE),
                        Permissions.EXAM_VIEW,
                        () -> get("/api/v1/admin/grading/items/counts")),
                new AdminRoute(
                        "GET grading detail",
                        "/api/v1/admin/grading/items/{itemId}",
                        "get",
                        List.of(Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY, Permissions.GRADING_MANAGE),
                        Permissions.EXAM_VIEW,
                        () -> get("/api/v1/admin/grading/items/{itemId}", id)),
                new AdminRoute(
                        "POST ai-draft run",
                        "/api/v1/admin/grading/items/{itemId}/ai-draft/run",
                        "post",
                        List.of(Permissions.GRADING_MODIFY),
                        Permissions.GRADING_MANAGE,
                        () -> post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", id)
                                .header(HttpHeaders.ORIGIN, origin)),
                new AdminRoute(
                        "PUT assignments",
                        "/api/v1/admin/grading/assignments",
                        "put",
                        List.of(Permissions.GRADING_MANAGE),
                        Permissions.GRADING_MODIFY,
                        () -> put("/api/v1/admin/grading/assignments")
                                .header(HttpHeaders.ORIGIN, origin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"itemIds\":[\"" + id + "\"],\"assigneeId\":null}")),
                new AdminRoute(
                        "PUT due",
                        "/api/v1/admin/grading/items/{itemId}/due",
                        "put",
                        List.of(Permissions.GRADING_MANAGE),
                        Permissions.GRADING_MODIFY,
                        () -> put("/api/v1/admin/grading/items/{itemId}/due", id)
                                .header(HttpHeaders.ORIGIN, origin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"dueAt\":\"2026-12-20T00:00:00Z\",\"version\":1}")),
                new AdminRoute(
                        "GET graders",
                        "/api/v1/admin/grading/graders",
                        "get",
                        List.of(Permissions.GRADING_MANAGE),
                        Permissions.GRADING_MODIFY,
                        () -> get("/api/v1/admin/grading/graders").param("q", "ng")),
                new AdminRoute(
                        "GET settings",
                        "/api/v1/admin/grading/settings",
                        "get",
                        List.of(Permissions.GRADING_MANAGE),
                        Permissions.GRADING_MODIFY,
                        () -> get("/api/v1/admin/grading/settings")),
                new AdminRoute(
                        "PUT settings",
                        "/api/v1/admin/grading/settings",
                        "put",
                        List.of(Permissions.GRADING_MANAGE),
                        Permissions.GRADING_MODIFY,
                        () -> put("/api/v1/admin/grading/settings")
                                .header(HttpHeaders.ORIGIN, origin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"defaultWorkingDays\":3,\"version\":1}")),
                new AdminRoute(
                        "GET stats",
                        "/api/v1/admin/grading/stats",
                        "get",
                        List.of(Permissions.GRADING_MANAGE),
                        Permissions.GRADING_MODIFY,
                        () -> get("/api/v1/admin/grading/stats")),
                new AdminRoute(
                        "POST regrade-requests",
                        "/api/v1/admin/grading/regrade-requests",
                        "post",
                        List.of(Permissions.GRADING_MODIFY),
                        Permissions.GRADING_MANAGE,
                        () -> post("/api/v1/admin/grading/regrade-requests")
                                .header(HttpHeaders.ORIGIN, origin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"attemptId\":\"" + id + "\",\"itemIds\":[\"" + id
                                        + "\"],\"reason\":\"Can cham lai cau tu luan nay\"}")),
                new AdminRoute(
                        "GET regrade-requests",
                        "/api/v1/admin/grading/regrade-requests",
                        "get",
                        List.of(Permissions.GRADING_MANAGE),
                        Permissions.GRADING_MODIFY,
                        () -> get("/api/v1/admin/grading/regrade-requests")),
                new AdminRoute(
                        "POST regrade-requests decision",
                        "/api/v1/admin/grading/regrade-requests/{id}/decision",
                        "post",
                        List.of(Permissions.GRADING_MANAGE),
                        Permissions.GRADING_MODIFY,
                        () -> post("/api/v1/admin/grading/regrade-requests/{id}/decision", id)
                                .header(HttpHeaders.ORIGIN, origin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"decision\":\"REJECT\",\"reason\":\"Khong du can cu\",\"version\":1}")),
                new AdminRoute(
                        "GET appeals",
                        "/api/v1/admin/grading/appeals",
                        "get",
                        List.of(Permissions.GRADING_MANAGE),
                        Permissions.GRADING_MODIFY,
                        () -> get("/api/v1/admin/grading/appeals")),
                new AdminRoute(
                        "POST appeals decision",
                        "/api/v1/admin/grading/appeals/{id}/decision",
                        "post",
                        List.of(Permissions.GRADING_MANAGE),
                        Permissions.GRADING_MODIFY,
                        () -> post("/api/v1/admin/grading/appeals/{id}/decision", id)
                                .header(HttpHeaders.ORIGIN, origin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"decision\":\"REJECT\",\"reason\":\"Khong du can cu\",\"version\":1}")));

        for (AdminRoute route : adminRoutes) {
            assertThat(paths.path(route.openApiPath()).has(route.openApiMethod()))
                    .as("OpenAPI contains %s %s", route.openApiMethod(), route.openApiPath())
                    .isTrue();

            assertThat(statusOf(route.requestFactory().get())).as("%s anonymous", route.label()).isEqualTo(401);
            assertThat(statusOf(route.requestFactory().get().with(asStudent())))
                    .as("%s student", route.label())
                    .isEqualTo(403);
            assertThat(statusOf(route.requestFactory().get().with(asUser(route.deniedPermission()))))
                    .as("%s missing permission", route.label())
                    .isEqualTo(403);

            for (String allowed : route.allowedPermissions()) {
                int allowedStatus = statusOf(route.requestFactory().get().with(asUser(allowed)));
                assertThat(allowedStatus)
                        .as("%s with %s passes authz", route.label(), allowed)
                        .isNotIn(400, 401, 403);
            }

            int adminStatus = statusOf(route.requestFactory().get().with(asPlatformAdmin()));
            assertThat(adminStatus)
                    .as("%s platform admin passes authz", route.label())
                    .isNotIn(400, 401, 403);
        }

        UUID learnerId = Ids.newId();
        insertActiveLearner(learnerId);
        RequestPostProcessor learner = testSecuritySupport.apply(
                new SimulatedPrincipal(learnerId, "essay-contract-student", "STUDENT", false, List.of()));
        try {
            List<StudentRoute> studentRoutes = List.of(
                    new StudentRoute(
                            "GET notifications",
                            "/api/v1/me/notifications",
                            "get",
                            () -> get("/api/v1/me/notifications")),
                    new StudentRoute(
                            "GET unread-count",
                            "/api/v1/me/notifications/unread-count",
                            "get",
                            () -> get("/api/v1/me/notifications/unread-count")),
                    new StudentRoute(
                            "POST mark read",
                            "/api/v1/me/notifications/{id}/read",
                            "post",
                            () -> post("/api/v1/me/notifications/{id}/read", id)),
                    new StudentRoute(
                            "POST read-all",
                            "/api/v1/me/notifications/read-all",
                            "post",
                            () -> post("/api/v1/me/notifications/read-all")),
                    new StudentRoute(
                            "POST submit appeal",
                            "/api/v1/me/attempts/{attemptId}/appeals",
                            "post",
                            () -> post("/api/v1/me/attempts/{attemptId}/appeals", id)
                                    .header("Idempotency-Key", Ids.newId().toString())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"itemIds\":[\"" + id
                                            + "\"],\"reason\":\"Em muon phuc khao lai cau tu luan nay vi diem chua khop\"}")));

            for (StudentRoute route : studentRoutes) {
                assertThat(paths.path(route.openApiPath()).has(route.openApiMethod()))
                        .as("OpenAPI contains %s %s", route.openApiMethod(), route.openApiPath())
                        .isTrue();
                assertThat(statusOf(route.requestFactory().get())).as("%s anonymous", route.label()).isEqualTo(401);
                assertThat(statusOf(route.requestFactory().get().with(asUser(Permissions.GRADING_MANAGE))))
                        .as("%s admin forbidden", route.label())
                        .isEqualTo(403);
                int learnerStatus = statusOf(route.requestFactory().get().with(learner));
                assertThat(learnerStatus)
                        .as("%s active learner passes authz", route.label())
                        .isNotIn(400, 401, 403);
            }
        } finally {
            jdbcTemplate.update("DELETE FROM identity.user_account WHERE id = ?", learnerId);
        }
    }

    @Test
    void readGateAcceptsAnyGradingPermission() throws Exception {
        for (String perm : new String[] {
            Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY, Permissions.GRADING_MANAGE
        }) {
            for (String path : new String[] {"/api/v1/admin/grading/items", "/api/v1/admin/grading/items/counts"}) {
                int status = statusOf(get(path).with(asUser(perm)));
                assertThat(status)
                        .withFailMessage("GET %s with %s: expected 200 but was %d", path, perm, status)
                        .isEqualTo(200);
            }
            String detailPath = "/api/v1/admin/grading/items/" + UUID.randomUUID();
            int detailStatus = statusOf(get(detailPath).with(asUser(perm)));
            assertThat(detailStatus)
                    .withFailMessage("GET %s with %s: expected non-401/403 but was %d", detailPath, perm, detailStatus)
                    .isNotIn(401, 403);
        }

        assertThat(statusOf(get("/api/v1/admin/grading/items").with(asPlatformAdmin()))).isEqualTo(200);
        assertThat(statusOf(get("/api/v1/admin/grading/items/counts").with(asPlatformAdmin()))).isEqualTo(200);
        assertThat(statusOf(get("/api/v1/admin/grading/items").with(asUser(Permissions.EXAM_VIEW)))).isEqualTo(403);
        assertThat(statusOf(get("/api/v1/admin/grading/items/counts").with(asUser(Permissions.EXAM_VIEW))))
                .isEqualTo(403);
        assertThat(statusOf(get("/api/v1/admin/grading/items/" + UUID.randomUUID()).with(asUser(Permissions.EXAM_VIEW))))
                .isEqualTo(403);
    }

    private record StudentRoute(
            String label,
            String openApiPath,
            String openApiMethod,
            Supplier<MockHttpServletRequestBuilder> requestFactory) {}

    private int statusOf(MockHttpServletRequestBuilder builder) throws Exception {
        MvcResult result = mockMvc.perform(builder).andReturn();
        return result.getResponse().getStatus();
    }

    private void insertActiveLearner(UUID userId) {
        Long seq = jdbcTemplate.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        String userCode = String.format("U%06d", seq);
        Instant now = Instant.now();
        String username = "contract-st-" + userId.toString().substring(0, 8);
        String email = username + "@test.local";
        jdbcTemplate.update(
                """
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     source, status, must_change_password, created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, 2, false, ?, ?, ?, ?, 0)
                """,
                userId, userCode, username, username.toLowerCase(), "Contract Student", email, email.toLowerCase(),
                java.sql.Timestamp.from(now), userId, java.sql.Timestamp.from(now), userId);
    }
}
