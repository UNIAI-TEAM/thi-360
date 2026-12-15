package vn.unicom.thi360.identity.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupRecord;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;

class UserOpsScopeApiIT extends AbstractKeycloakIntegrationTest {

    private static final String USERS_BASE = "/api/v1/admin/users";
    private static final String GROUPS_BASE = "/api/v1/admin/support/groups";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private KeycloakIdentityClient keycloak;
    @Autowired private SupportGroupAdministration groupAdmin;
    @Autowired private AuditRecorder audit;
    @Autowired private OutboxRelay outboxRelay;
    @Autowired private TransactionTemplate tx;
    @Autowired private ObjectMapper mapper;
    @Value("${thi360.security.admin-origins[0]}") private String adminOrigin;

    private static int ipCounter = 10;

    private record AuthSession(Cookie access, Cookie xsrf) {
        Cookie[] cookies() {
            return new Cookie[] {access, xsrf};
        }
    }

    private record StaffAccount(UUID id, String username, AuthSession auth) {
        Cookie cookie() {
            return auth.access();
        }
    }

    @Test
    void readMatrixAndGrantableGroupsFollowR9AndR6() throws Exception {
        SupportGroupRecord group1 = createGroup("Tiếp nhận nội bộ", "Internal intake");
        SupportGroupRecord group2 = createGroup("Hỗ trợ đối soát", "Reconciliation support");
        SupportGroupRecord suspendedGroup = createGroup("Nhóm ngừng nhận", "Paused support");
        suspendedGroup = groupAdmin.suspend(suspendedGroup.id(), suspendedGroup.version(), null);

        StaffAccount targetB = createStaff("SUPPORT.VIEW");
        insertGrant(targetB.id(), "QUEUE", group2.id().toString());
        insertGrant(targetB.id(), "METRIC", "COMMERCE");

        StaffAccount viewOnly = createStaff("USER.VIEW");
        mockMvc.perform(get(USERS_BASE + "/" + targetB.id() + "/ops-scope").cookie(viewOnly.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(targetB.id().toString()))
                .andExpect(jsonPath("$.targetActive").value(true))
                .andExpect(jsonPath("$.supportGroups.length()").value(1))
                .andExpect(jsonPath("$.supportGroups[0].id").value(group2.id().toString()))
                .andExpect(jsonPath("$.supportGroups[0].nameVi").value(group2.nameVi()))
                .andExpect(jsonPath("$.supportGroups[0].nameEn").value(group2.nameEn()))
                .andExpect(jsonPath("$.supportGroups[0].canRevoke").value(false))
                .andExpect(jsonPath("$.metricGroups[0]").value("COMMERCE"))
                .andExpect(jsonPath("$.manageableMetricGroups.length()").value(0))
                .andExpect(jsonPath("$.canGrantSupportGroup").value(false))
                .andExpect(jsonPath("$.canRevokeSupportGroup").value(false))
                .andExpect(jsonPath("$.canGrantMetricGroup").value(false))
                .andExpect(jsonPath("$.canRevokeMetricGroup").value(false));

        mockMvc.perform(get(GROUPS_BASE).cookie(viewOnly.cookie())).andExpect(status().isForbidden());
        mockMvc.perform(get(GROUPS_BASE + "/" + group1.id() + "/member-candidates").cookie(viewOnly.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(USERS_BASE + "/" + targetB.id() + "/ops-scope/grantable-groups").cookie(viewOnly.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB.id() + "/ops-scope/grants",
                        viewOnly.auth(),
                        Map.of("kind", "QUEUE", "groupId", group1.id().toString(), "reason", "Không đủ quyền")))
                .andExpect(status().isForbidden());
        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB.id() + "/ops-scope/revocations",
                        viewOnly.auth(),
                        Map.of("kind", "QUEUE", "groupId", group2.id().toString(), "reason", "Không đủ quyền")))
                .andExpect(status().isForbidden());

        StaffAccount assignerD = createStaff("USER.ASSIGN", "SUPPORT.VIEW");
        insertGrant(assignerD.id(), "QUEUE", group1.id().toString());
        insertGrant(assignerD.id(), "QUEUE", suspendedGroup.id().toString());

        var dGrantable = mapper.readTree(mockMvc.perform(
                        get(USERS_BASE + "/" + targetB.id() + "/ops-scope/grantable-groups").cookie(assignerD.cookie()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(dGrantable).hasSize(1);
        assertThat(dGrantable.get(0).required("id").asText()).isEqualTo(group1.id().toString());
        assertThat(dGrantable.get(0).required("nameVi").asText()).isEqualTo(group1.nameVi());
        assertThat(dGrantable.get(0).required("nameEn").asText()).isEqualTo(group1.nameEn());

        var byEn = mapper.readTree(mockMvc.perform(
                        get(USERS_BASE + "/" + targetB.id() + "/ops-scope/grantable-groups")
                                .param("q", "internal")
                                .cookie(assignerD.cookie()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(byEn).hasSize(1);
        assertThat(byEn.get(0).required("id").asText()).isEqualTo(group1.id().toString());

        StaffAccount emptyAssigner = createStaff("USER.ASSIGN", "SUPPORT.VIEW");
        mockMvc.perform(get(USERS_BASE + "/" + targetB.id() + "/ops-scope/grantable-groups").cookie(emptyAssigner.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        AuthSession platform = loginPlatformAdmin();
        var platformGrantable = mapper.readTree(mockMvc.perform(
                        get(USERS_BASE + "/" + targetB.id() + "/ops-scope/grantable-groups").cookie(platform.access()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        List<String> ids = new ArrayList<>();
        platformGrantable.forEach(item -> ids.add(item.required("id").asText()));
        assertThat(ids).contains(group1.id().toString());
        assertThat(ids).doesNotContain(group2.id().toString(), suspendedGroup.id().toString());
    }

    @Test
    void grantingScopeOpensDeskAndReportsImmediatelyAndRejectsInvalidReasonWithoutAudit() throws Exception {
        SupportGroupRecord payGroup = createGroup("Hỗ trợ thanh toán", "Payment support");
        UUID learnerId = insertLearner();
        UUID ticketId = insertTicket(learnerId, payGroup.id());
        tx.executeWithoutResult(ignored -> audit.record(AuditEvent.Operation.TICKET_RECEIVED
                .on(ticketId, UUID.randomUUID())
                .after(Map.of("ticketId", ticketId.toString(), "teamId", payGroup.id().toString()))
                .build()));
        flushOutbox();

        StaffAccount staffB = createStaff("SUPPORT.VIEW", "SUPPORT.MODIFY", "REPORT.VIEW", "AUDIT.VIEW");
        AuthSession platform = loginPlatformAdmin();

        mockMvc.perform(get("/api/v1/admin/support/tickets/search")
                        .param("filterVersion", "1")
                        .cookie(staffB.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + staffB.id() + "/ops-scope/grants",
                        platform,
                        Map.of(
                                "kind", "QUEUE",
                                "groupId", payGroup.id().toString(),
                                "reason", "Nhận ca thanh toán từ 15/12")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));

        var searchBody = mapper.readTree(mockMvc.perform(get("/api/v1/admin/support/tickets/search")
                        .param("filterVersion", "1")
                        .cookie(staffB.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andReturn().getResponse().getContentAsByteArray());
        JsonNode entry = searchBody.required("items").get(0);
        assertThat(entry.required("ticketId").asText()).isEqualTo(ticketId.toString());
        assertThat(entry.required("queueNameVi").asText()).isEqualTo(payGroup.nameVi());
        assertThat(entry.required("queueNameEn").asText()).isEqualTo(payGroup.nameEn());

        var auditBody = mapper.readTree(mockMvc.perform(get("/api/v1/admin/audit-events")
                        .param("targetType", "TICKET")
                        .param("targetId", ticketId.toString())
                        .cookie(staffB.cookie()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(auditBody.required("items")).hasSize(1);
        JsonNode auditItem = auditBody.required("items").get(0);
        assertThat(auditItem.required("targetLabel").asText()).isEqualTo(payGroup.nameVi());
        assertThat(auditItem.required("after").required("queueNameVi").asText()).isEqualTo(payGroup.nameVi());
        assertThat(auditItem.required("after").required("queueNameEn").asText()).isEqualTo(payGroup.nameEn());

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + staffB.id() + "/ops-scope/grants",
                        platform,
                        Map.of(
                                "kind", "METRIC",
                                "metricGroup", "COMMERCE",
                                "reason", "Mở báo cáo thương mại")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.scope.metricGroups[0]").value("COMMERCE"));

        var dictOn = mapper.readTree(mockMvc.perform(get("/api/v1/admin/reports/dictionary").cookie(staffB.cookie()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(hasGroup(dictOn, "COMMERCE")).isTrue();

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + staffB.id() + "/ops-scope/revocations",
                        platform,
                        Map.of(
                                "kind", "METRIC",
                                "metricGroup", "COMMERCE",
                                "reason", "Đóng báo cáo thương mại")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.scope.metricGroups.length()").value(0));

        var dictOff = mapper.readTree(mockMvc.perform(get("/api/v1/admin/reports/dictionary").cookie(staffB.cookie()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(hasGroup(dictOff, "COMMERCE")).isFalse();

        flushOutbox();
        int auditBefore = countScopeAudits(staffB.id());
        for (String badReason : List.of("", "   \t  ", "r".repeat(501))) {
            mockMvc.perform(writePost(
                            USERS_BASE + "/" + staffB.id() + "/ops-scope/grants",
                            platform,
                            Map.of(
                                    "kind", "METRIC",
                                    "metricGroup", "AI",
                                    "reason", badReason)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("reason"));
        }
        flushOutbox();
        assertThat(countScopeAudits(staffB.id())).isEqualTo(auditBefore);
    }

    @Test
    void managePermissionsGrantAllSupportAndReportGroupsWithoutOpeningData() throws Exception {
        SupportGroupRecord activeGroup = createGroup("Nhóm mới quản trị", "Fresh managed team");
        SupportGroupRecord suspendedGroup = createGroup("Nhóm tạm ngưng quản trị", "Suspended managed team");
        suspendedGroup = groupAdmin.suspend(suspendedGroup.id(), suspendedGroup.version(), null);
        UUID learnerId = insertLearner();
        UUID ticketId = insertTicket(learnerId, activeGroup.id());

        StaffAccount targetB = createStaff("SUPPORT.VIEW", "REPORT.VIEW");
        StaffAccount managerS = createStaff(
                "USER.VIEW", "USER.ASSIGN",
                "SUPPORT.VIEW", "SUPPORT.MODIFY", "SUPPORT.MANAGE",
                "REPORT.VIEW", "REPORT.EXPORT", "REPORT.MANAGE");

        mockMvc.perform(get("/api/v1/admin/support/tickets/search")
                        .param("filterVersion", "1")
                        .cookie(managerS.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        mockMvc.perform(get("/api/v1/admin/support/tickets/" + ticketId).cookie(managerS.cookie()))
                .andExpect(status().isNotFound());
        var dictBefore = mapper.readTree(mockMvc.perform(get("/api/v1/admin/reports/dictionary").cookie(managerS.cookie()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(hasGroup(dictBefore, "COMMERCE")).isFalse();
        assertThat(hasGroup(dictBefore, "SUPPORT")).isFalse();
        mockMvc.perform(get("/api/v1/admin/reports/support-teams").cookie(managerS.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(writePost(
                        "/api/v1/admin/reports/snapshots",
                        managerS.auth(),
                        Map.of("filterVersion", 1, "filter", Map.of(
                                "group", "COMMERCE", "fromDate", "2025-11-10", "toDate", "2025-11-12"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get(USERS_BASE + "/" + targetB.id() + "/ops-scope").cookie(managerS.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canGrantSupportGroup").value(true))
                .andExpect(jsonPath("$.canRevokeSupportGroup").value(true))
                .andExpect(jsonPath("$.canGrantMetricGroup").value(true))
                .andExpect(jsonPath("$.canRevokeMetricGroup").value(true))
                .andExpect(jsonPath("$.manageableMetricGroups.length()").value(4));

        var grantable = mapper.readTree(mockMvc.perform(
                        get(USERS_BASE + "/" + targetB.id() + "/ops-scope/grantable-groups").cookie(managerS.cookie()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        List<String> grantableIds = new ArrayList<>();
        grantable.forEach(item -> grantableIds.add(item.required("id").asText()));
        assertThat(grantableIds).contains(activeGroup.id().toString());
        assertThat(grantableIds).doesNotContain(suspendedGroup.id().toString());

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB.id() + "/ops-scope/grants",
                        managerS.auth(),
                        Map.of("kind", "QUEUE", "groupId", activeGroup.id().toString(), "reason", "Cấp nhóm mới")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.scope.supportGroups[0].id").value(activeGroup.id().toString()))
                .andExpect(jsonPath("$.scope.supportGroups[0].canRevoke").value(true));

        for (String metric : List.of("COMMERCE", "EXAM_LEARNING", "AI", "SUPPORT")) {
            mockMvc.perform(writePost(
                            USERS_BASE + "/" + targetB.id() + "/ops-scope/grants",
                            managerS.auth(),
                            Map.of("kind", "METRIC", "metricGroup", metric, "reason", "Cấp báo cáo " + metric)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.changed").value(true));
        }

        mockMvc.perform(get(USERS_BASE + "/" + targetB.id() + "/ops-scope").cookie(managerS.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metricGroups.length()").value(4));

        for (String metric : List.of("COMMERCE", "EXAM_LEARNING", "AI", "SUPPORT")) {
            mockMvc.perform(writePost(
                            USERS_BASE + "/" + targetB.id() + "/ops-scope/revocations",
                            managerS.auth(),
                            Map.of("kind", "METRIC", "metricGroup", metric, "reason", "Gỡ báo cáo " + metric)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.changed").value(true));
        }

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB.id() + "/ops-scope/revocations",
                        managerS.auth(),
                        Map.of("kind", "QUEUE", "groupId", activeGroup.id().toString(), "reason", "Gỡ nhóm mới")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));

        mockMvc.perform(get(USERS_BASE + "/" + managerS.id() + "/ops-scope").cookie(managerS.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canGrantSupportGroup").value(false))
                .andExpect(jsonPath("$.canRevokeSupportGroup").value(false))
                .andExpect(jsonPath("$.canGrantMetricGroup").value(false))
                .andExpect(jsonPath("$.canRevokeMetricGroup").value(false))
                .andExpect(jsonPath("$.manageableMetricGroups.length()").value(0));

        mockMvc.perform(get(USERS_BASE + "/" + managerS.id() + "/ops-scope/grantable-groups").cookie(managerS.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + managerS.id() + "/ops-scope/grants",
                        managerS.auth(),
                        Map.of("kind", "QUEUE", "groupId", activeGroup.id().toString(), "reason", "Tự gán nhóm")))
                .andExpect(status().isForbidden());
        mockMvc.perform(writePost(
                        USERS_BASE + "/" + managerS.id() + "/ops-scope/grants",
                        managerS.auth(),
                        Map.of("kind", "METRIC", "metricGroup", "COMMERCE", "reason", "Tự gán báo cáo")))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/support/tickets/search")
                        .param("filterVersion", "1")
                        .cookie(managerS.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        mockMvc.perform(get("/api/v1/admin/support/tickets/" + ticketId).cookie(managerS.cookie()))
                .andExpect(status().isNotFound());
        var dictAfter = mapper.readTree(mockMvc.perform(get("/api/v1/admin/reports/dictionary").cookie(managerS.cookie()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(hasGroup(dictAfter, "COMMERCE")).isFalse();
        assertThat(hasGroup(dictAfter, "SUPPORT")).isFalse();
        mockMvc.perform(get("/api/v1/admin/reports/support-teams").cookie(managerS.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(writePost(
                        "/api/v1/admin/reports/snapshots",
                        managerS.auth(),
                        Map.of("filterVersion", 1, "filter", Map.of(
                                "group", "COMMERCE", "fromDate", "2025-11-10", "toDate", "2025-11-12"))))
                .andExpect(status().isForbidden());

        StaffAccount reportNoManage = createStaff("USER.VIEW", "USER.ASSIGN", "REPORT.VIEW");
        mockMvc.perform(get(USERS_BASE + "/" + targetB.id() + "/ops-scope").cookie(reportNoManage.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canGrantMetricGroup").value(false))
                .andExpect(jsonPath("$.canRevokeMetricGroup").value(false))
                .andExpect(jsonPath("$.manageableMetricGroups.length()").value(0));
        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB.id() + "/ops-scope/grants",
                        reportNoManage.auth(),
                        Map.of("kind", "METRIC", "metricGroup", "COMMERCE", "reason", "Thiếu REPORT.MANAGE")))
                .andExpect(status().isForbidden());
    }

    private void flushOutbox() {
        while (outboxRelay.relayBatch(500) > 0) {}
    }

    private MockHttpServletRequestBuilder writePost(String url, AuthSession auth, Object body) throws Exception {
        return post(url)
                .header("Origin", adminOrigin)
                .header(AuthCookieService.XSRF_HEADER, auth.xsrf().getValue())
                .cookie(auth.cookies())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(body));
    }

    private boolean hasGroup(JsonNode definitions, String group) {
        for (JsonNode def : definitions) {
            if (group.equals(def.path("group").asText())) {
                return true;
            }
        }
        return false;
    }

    private int countScopeAudits(UUID targetUserId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit.audit_event
                WHERE action IN ('OPS_SCOPE_GRANT', 'OPS_SCOPE_REVOKE')
                  AND target_type = 'USER'
                  AND target_id = ?
                """, Integer.class, targetUserId.toString());
        return count == null ? 0 : count;
    }

    private SupportGroupRecord createGroup(String nameVi, String nameEn) {
        String suffix = shortId();
        return groupAdmin.create(nameVi + " " + suffix, nameEn + " " + suffix);
    }

    private AuthSession loginPlatformAdmin() throws Exception {
        var response = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"platform\",\"password\":\"" + TEST_PLATFORM_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        return extractAuthSession(response);
    }

    private StaffAccount createStaff(String... permissionCodes) throws Exception {
        String suffix = shortId();
        String username = "osapi." + suffix;
        UUID userId = keycloak.createUser(new KeycloakIdentityClient.CreateUserCommand(
                username, null, "OS", "Api", "Valid@1234", true, false, true));
        jdbc.update("""
                INSERT INTO identity.user_account (id, code, username, username_normalized, full_name, source, status)
                VALUES (?, ?, ?, ?, 'OS Api User', 1, 2)
                """, userId, "OS-" + suffix, username, username.toLowerCase(Locale.ROOT));
        UUID roleId = UUID.randomUUID();
        String roleCode = "r." + roleId;
        jdbc.update(
                "INSERT INTO identity.role (id, code, code_normalized, name, access) VALUES (?, ?, ?, ?, 1)",
                roleId, roleCode, roleCode, roleCode);
        jdbc.update("INSERT INTO identity.user_role (user_id, role_id) VALUES (?, ?)", userId, roleId);
        for (String code : permissionCodes) {
            int added = jdbc.update("""
                    INSERT INTO identity.role_permission (role_id, permission_id)
                    SELECT ?, id FROM identity.permission WHERE code = ?
                    """, roleId, code);
            assertThat(added).isOne();
        }
        var response = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"" + username + "\",\"password\":\"Valid@1234\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        return new StaffAccount(userId, username, extractAuthSession(response));
    }

    private AuthSession extractAuthSession(org.springframework.mock.web.MockHttpServletResponse response) {
        Cookie access = response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
        Cookie xsrf = response.getCookie(AuthCookieService.XSRF_COOKIE);
        assertThat(access).isNotNull();
        assertThat(xsrf).isNotNull();
        return new AuthSession(access, xsrf);
    }

    private UUID insertLearner() {
        UUID id = UUID.randomUUID();
        String suffix = id.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO identity.user_account (id, code, username, username_normalized, full_name, source, status)
                VALUES (?, ?, ?, ?, 'Học viên test', 1, 2)
                """, id, "HV-" + suffix, "hv." + suffix, "hv." + suffix);
        return id;
    }

    private UUID insertTicket(UUID ownerId, UUID queueId) {
        UUID id = UUID.randomUUID();
        String suffix = id.toString().substring(0, 6).toUpperCase(Locale.ROOT);
        jdbc.update("""
                INSERT INTO support.ticket
                    (id, code, owner_id, request_key, fingerprint, queue_id, category, channel, received_at)
                VALUES (?, ?, ?, ?, decode('01020304', 'hex'), ?, 'OTHER', 'WEB', now())
                """, id, "HT261215" + suffix, ownerId, "req-" + id, queueId);
        return id;
    }

    private void insertGrant(UUID userId, String kind, String key) {
        jdbc.update("""
                INSERT INTO identity.ops_group_grant (realm, principal_id, kind, group_key)
                VALUES ('APP', ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, userId, kind, key);
    }

    private String json(Object value) throws Exception {
        return mapper.writeValueAsString(value);
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static synchronized String freshIp() {
        int value = ++ipCounter;
        return "10.222." + ((value / 250) % 250) + "." + ((value % 250) + 1);
    }
}
