package vn.unicom.thi360.identity.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupRecord;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;

class SupportGroupAdminApiIT extends AbstractKeycloakIntegrationTest {

    private static final String BASE = "/api/v1/admin/support/groups";
    private static final String USERS_BASE = "/api/v1/admin/users";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private KeycloakIdentityClient keycloak;
    @Autowired private SupportGroupAdministration groupAdmin;
    @Autowired private OutboxRelay outboxRelay;
    @Autowired private ObjectMapper mapper;
    @Value("${thi360.security.admin-origins[0]}") private String adminOrigin;

    private static int ipCounter = 10;

    private record StaffAccount(UUID id, String username, Cookie cookie) {}

    @Test
    void listRequiresSupportManage() throws Exception {
        StaffAccount noManage = createStaff("USER.VIEW", "SUPPORT.VIEW", "SUPPORT.MODIFY");
        SupportGroupRecord existing = createGroup("Nhóm kiểm quyền", "Permission check team");
        int countBefore = groupCount();

        mockMvc.perform(get(BASE).cookie(noManage.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(BASE + "/" + existing.id()).cookie(noManage.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(BASE)
                        .header("Origin", adminOrigin)
                        .cookie(noManage.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("nameVi", "Nhóm trái phép", "nameEn", "Unauthorized team"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(put(BASE + "/" + existing.id())
                        .header("Origin", adminOrigin)
                        .cookie(noManage.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("nameVi", "Đổi tên trái phép", "nameEn", "Unauthorized rename", "version", existing.version()))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(BASE + "/" + existing.id() + "/suspend")
                        .header("Origin", adminOrigin)
                        .cookie(noManage.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("version", existing.version()))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(BASE + "/" + existing.id() + "/reopen")
                        .header("Origin", adminOrigin)
                        .cookie(noManage.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("version", existing.version()))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(BASE + "/" + existing.id() + "/make-intake")
                        .header("Origin", adminOrigin)
                        .cookie(noManage.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("version", existing.version()))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(BASE + "/" + existing.id() + "/members").cookie(noManage.cookie()))
                .andExpect(status().isForbidden());

        assertThat(groupCount()).isEqualTo(countBefore);
        String nameAfter = jdbc.queryForObject(
                "SELECT name_vi FROM identity.support_group WHERE id = ?", String.class, existing.id());
        assertThat(nameAfter).isEqualTo(existing.nameVi());

        Cookie platform = loginPlatformAdmin();
        String suffix = shortId();
        var createdBody = mockMvc.perform(post(BASE)
                        .header("Origin", adminOrigin)
                        .cookie(platform)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("nameVi", "Nhóm quản trị " + suffix, "nameEn", "Platform team " + suffix))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.intake").value(false))
                .andExpect(jsonPath("$.activeMemberCount").value(0))
                .andExpect(jsonPath("$.canManageMembers").value(true))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        JsonNode created = mapper.readTree(createdBody);
        UUID createdId = UUID.fromString(created.required("id").asText());
        int v0 = created.required("version").asInt();

        mockMvc.perform(put(BASE + "/" + createdId)
                        .header("Origin", adminOrigin)
                        .cookie(platform)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("nameVi", "Nhóm đổi tên " + suffix, "nameEn", "Renamed team " + suffix, "version", v0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nameVi").value("Nhóm đổi tên " + suffix))
                .andExpect(jsonPath("$.version").value(v0 + 1));

        mockMvc.perform(post(BASE + "/" + createdId + "/suspend")
                        .header("Origin", adminOrigin)
                        .cookie(platform)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("version", v0 + 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"))
                .andExpect(jsonPath("$.version").value(v0 + 2));

        mockMvc.perform(post(BASE + "/" + createdId + "/reopen")
                        .header("Origin", adminOrigin)
                        .cookie(platform)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("version", v0 + 2))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.version").value(v0 + 3));
    }

    @Test
    void manageOnlyUserSeesAllGroupsIncludingSuspendedCountsActiveMembersAndValidatesFields() throws Exception {
        SupportGroupRecord activeGroup = createGroup("Hỗ trợ thanh toán", "Payment support");
        SupportGroupRecord suspendedGroup = createGroup("Nhóm tạm ngưng", "Suspended team");
        suspendedGroup = groupAdmin.suspend(suspendedGroup.id(), suspendedGroup.version());

        UUID activeMember = insertAppUser("Nguyễn Văn An", "an.member." + shortId(), "an.member@example.com", 2, false);
        UUID inactiveMember = insertAppUser("Lê Thị Hoa", "hoa.inactive." + shortId(), "hoa@example.com", 3, false);
        UUID deletedMember = insertAppUser("Đinh Văn Long", "long.deleted." + shortId(), "long@example.com", 2, true);
        insertQueueGrant(activeMember, activeGroup.id());
        insertQueueGrant(inactiveMember, activeGroup.id());
        insertQueueGrant(deletedMember, activeGroup.id());

        StaffAccount managerOnly = createStaff("SUPPORT.MANAGE");

        var listRes = mockMvc.perform(get(BASE).cookie(managerOnly.cookie()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        JsonNode list = mapper.readTree(listRes);
        JsonNode foundActive = findById(list, activeGroup.id());
        JsonNode foundSuspended = findById(list, suspendedGroup.id());

        assertThat(foundActive).isNotNull();
        assertThat(foundActive.required("nameVi").asText()).isEqualTo(activeGroup.nameVi());
        assertThat(foundActive.required("nameEn").asText()).isEqualTo(activeGroup.nameEn());
        assertThat(foundActive.required("status").asText()).isEqualTo("ACTIVE");
        assertThat(foundActive.required("activeMemberCount").asLong()).isEqualTo(1L);
        assertThat(foundActive.required("canManageMembers").asBoolean()).isFalse();

        assertThat(foundSuspended).isNotNull();
        assertThat(foundSuspended.required("status").asText()).isEqualTo("INACTIVE");
        assertThat(foundSuspended.required("activeMemberCount").asLong()).isEqualTo(0L);

        var membersRes = mockMvc.perform(get(BASE + "/" + activeGroup.id() + "/members").cookie(managerOnly.cookie()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        JsonNode members = mapper.readTree(membersRes);
        assertThat(members).hasSize(3);
        JsonNode activeRow = findByField(members, "userId", activeMember.toString());
        assertThat(activeRow).isNotNull();
        assertThat(activeRow.required("displayName").asText()).isEqualTo("Nguyễn Văn An");
        assertThat(activeRow.required("emailMasked").asText()).isEqualTo("an***@example.com");
        assertThat(activeRow.required("active").asBoolean()).isTrue();

        JsonNode inactiveRow = findByField(members, "userId", inactiveMember.toString());
        assertThat(inactiveRow).isNotNull();
        assertThat(inactiveRow.required("active").asBoolean()).isFalse();

        // Validation errors (400 with fieldErrors)
        mockMvc.perform(post(BASE)
                        .header("Origin", adminOrigin)
                        .cookie(managerOnly.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("nameVi", "   ", "nameEn", ""))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.length()").value(2));

        mockMvc.perform(post(BASE)
                        .header("Origin", adminOrigin)
                        .cookie(managerOnly.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("nameVi", "a".repeat(81), "nameEn", "Valid name"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("nameVi"));

        mockMvc.perform(post(BASE)
                        .header("Origin", adminOrigin)
                        .cookie(managerOnly.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "nameVi", "  " + activeGroup.nameVi().toUpperCase(Locale.ROOT) + "  ",
                                "nameEn", "Unique English " + shortId()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPORT_GROUP_NAME_TAKEN"));

        mockMvc.perform(put(BASE + "/" + activeGroup.id())
                        .header("Origin", adminOrigin)
                        .cookie(managerOnly.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("nameVi", "Tên mới", "nameEn", "New name"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("version"));

        mockMvc.perform(put(BASE + "/" + activeGroup.id())
                        .header("Origin", adminOrigin)
                        .cookie(managerOnly.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("nameVi", "Tên mới " + shortId(), "nameEn", "New name " + shortId(), "version", 999))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
    }

    @Test
    void groupMemberManagementEnforcesPermissionsCandidateFiltersAndInactiveRules() throws Exception {
        SupportGroupRecord group1 = createGroup("Nhóm thanh toán", "Billing team");
        SupportGroupRecord group2 = createGroup("Nhóm kỹ thuật", "Tech team");
        Cookie platform = loginPlatformAdmin();

        String tag = shortId();
        UUID targetB = insertAppUser("Trần Minh B " + tag, "minhb." + tag, "minhb." + tag + "@example.com", 2, false);
        UUID existingMember = insertAppUser("Phạm Thành Viên " + tag, "member." + tag, "member." + tag + "@example.com", 2, false);
        UUID inactiveCandidate = insertAppUser("Vũ Ngừng " + tag, "inactive." + tag, "inactive." + tag + "@example.com", 3, false);
        insertQueueGrant(existingMember, group1.id());

        // Platform admin adds and removes B via shared ops-scope API; members & profile stay in sync with identical audit
        mockMvc.perform(post(USERS_BASE + "/" + targetB + "/ops-scope/grants")
                        .header("Origin", adminOrigin)
                        .cookie(platform)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "kind", "QUEUE",
                                "groupId", group1.id().toString(),
                                "reason", "Bổ sung trực ca thanh toán"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.scope.supportGroups[0].id").value(group1.id().toString()));

        var membersAfterAdd = mapper.readTree(mockMvc.perform(get(BASE + "/" + group1.id() + "/members").cookie(platform))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(findByField(membersAfterAdd, "userId", targetB.toString())).isNotNull();

        flushOutbox();
        Integer grantAuditCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit.audit_event
                WHERE action = 'OPS_SCOPE_GRANT'
                  AND target_type = 'USER'
                  AND target_id = ?
                  AND actor_type = 2
                  AND reason = 'Bổ sung trực ca thanh toán'
                """, Integer.class, targetB.toString());
        assertThat(grantAuditCount).isEqualTo(1);

        mockMvc.perform(post(USERS_BASE + "/" + targetB + "/ops-scope/revocations")
                        .header("Origin", adminOrigin)
                        .cookie(platform)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "kind", "QUEUE",
                                "groupId", group1.id().toString(),
                                "reason", "Chuyển ca khác"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));

        var membersAfterRemove = mapper.readTree(mockMvc.perform(get(BASE + "/" + group1.id() + "/members").cookie(platform))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(findByField(membersAfterRemove, "userId", targetB.toString())).isNull();

        // H has SUPPORT.MANAGE without USER.ASSIGN -> can read members, cannot search candidates or mutate
        StaffAccount userH = createStaff("SUPPORT.MANAGE");
        mockMvc.perform(get(BASE + "/" + group1.id() + "/members").cookie(userH.cookie()))
                .andExpect(status().isOk());
        mockMvc.perform(get(BASE + "/" + group1.id() + "/member-candidates").cookie(userH.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(USERS_BASE + "/" + targetB + "/ops-scope/grants")
                        .header("Origin", adminOrigin)
                        .cookie(userH.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("kind", "QUEUE", "groupId", group1.id().toString(), "reason", "H thử thêm"))))
                .andExpect(status().isForbidden());

        // K is APP staff with SUPPORT.MANAGE + USER.ASSIGN + SUPPORT.VIEW + group1 (NOT group2)
        StaffAccount userK = createStaff("SUPPORT.MANAGE", "USER.ASSIGN", "SUPPORT.VIEW");
        jdbc.update("UPDATE identity.user_account SET full_name = ? WHERE id = ?", "Quản lý K " + tag, userK.id());
        insertQueueGrant(userK.id(), group1.id());

        mockMvc.perform(get(BASE + "/" + group1.id()).cookie(userK.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canManageMembers").value(true));
        mockMvc.perform(get(BASE + "/" + group2.id()).cookie(userK.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canManageMembers").value(false));

        // K cannot search candidates or grant for group2 (outside K's scope)
        mockMvc.perform(get(BASE + "/" + group2.id() + "/member-candidates").cookie(userK.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(USERS_BASE + "/" + targetB + "/ops-scope/grants")
                        .header("Origin", adminOrigin)
                        .cookie(userK.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("kind", "QUEUE", "groupId", group2.id().toString(), "reason", "Ngoài phạm vi"))))
                .andExpect(status().isForbidden());

        // Candidate search by shared tag returns ONLY targetB (excludes self K, existingMember, inactiveCandidate)
        var candidates = mapper.readTree(mockMvc.perform(get(BASE + "/" + group1.id() + "/member-candidates")
                        .param("q", tag)
                        .cookie(userK.cookie()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).required("userId").asText()).isEqualTo(targetB.toString());
        assertThat(candidates.get(0).required("emailMasked").asText()).isEqualTo("mi***@example.com");

        // K adds B, duplicate add returns changed=false without second audit, then K removes B
        mockMvc.perform(post(USERS_BASE + "/" + targetB + "/ops-scope/grants")
                        .header("Origin", adminOrigin)
                        .cookie(userK.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("kind", "QUEUE", "groupId", group1.id().toString(), "reason", "K thêm B"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));

        mockMvc.perform(post(USERS_BASE + "/" + targetB + "/ops-scope/grants")
                        .header("Origin", adminOrigin)
                        .cookie(userK.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("kind", "QUEUE", "groupId", group1.id().toString(), "reason", "K thêm lặp"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(false));

        flushOutbox();
        Integer kGrantCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit.audit_event
                WHERE action = 'OPS_SCOPE_GRANT' AND target_type = 'USER' AND target_id = ? AND actor_id = ?
                """, Integer.class, targetB.toString(), userK.id());
        assertThat(kGrantCount).isEqualTo(1);

        // Suspend group1: K can still remove B, but cannot add anyone to suspended group1 (409 SUPPORT_GROUP_INACTIVE)
        groupAdmin.suspend(group1.id(), group1.version());

        mockMvc.perform(post(USERS_BASE + "/" + targetB + "/ops-scope/revocations")
                        .header("Origin", adminOrigin)
                        .cookie(userK.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("kind", "QUEUE", "groupId", group1.id().toString(), "reason", "K gỡ khi tạm ngưng"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));

        mockMvc.perform(post(USERS_BASE + "/" + targetB + "/ops-scope/grants")
                        .header("Origin", adminOrigin)
                        .cookie(userK.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("kind", "QUEUE", "groupId", group1.id().toString(), "reason", "Thêm vào nhóm tạm ngưng"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPORT_GROUP_INACTIVE"));

        // Reopen group1, deactivate targetB -> grant returns 409 OPS_SCOPE_TARGET_INACTIVE
        groupAdmin.reopen(group1.id(), group1.version() + 1);
        jdbc.update("UPDATE identity.user_account SET status = 3 WHERE id = ?", targetB);

        mockMvc.perform(post(USERS_BASE + "/" + targetB + "/ops-scope/grants")
                        .header("Origin", adminOrigin)
                        .cookie(userK.cookie())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("kind", "QUEUE", "groupId", group1.id().toString(), "reason", "Người dùng vừa ngừng"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OPS_SCOPE_TARGET_INACTIVE"));
    }

    private void flushOutbox() {
        while (outboxRelay.relayBatch(500) > 0) {
            // Drain pending audit outbox events into audit.audit_event.
        }
    }

    private SupportGroupRecord createGroup(String nameVi, String nameEn) {
        String suffix = shortId();
        return groupAdmin.create(nameVi + " " + suffix, nameEn + " " + suffix);
    }

    private int groupCount() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM identity.support_group", Integer.class);
        return count == null ? 0 : count;
    }

    private Cookie loginPlatformAdmin() throws Exception {
        var response = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"platform\",\"password\":\"" + TEST_PLATFORM_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        return response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
    }

    private StaffAccount createStaff(String... permissionCodes) throws Exception {
        String suffix = shortId();
        String username = "sgapi." + suffix;
        UUID userId = keycloak.createUser(new KeycloakIdentityClient.CreateUserCommand(
                username, null, "SG", "Api", "Valid@1234", true, false, true));
        jdbc.update("""
                INSERT INTO identity.user_account (id, code, username, username_normalized, full_name, source, status)
                VALUES (?, ?, ?, ?, 'SG Api User', 1, 2)
                """, userId, "SG-" + suffix, username, username.toLowerCase(Locale.ROOT));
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
        return new StaffAccount(userId, username, response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE));
    }

    private UUID insertAppUser(String fullName, String username, String email, int status, boolean deleted) {
        UUID userId = UUID.randomUUID();
        String suffix = userId.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, email, email_normalized, full_name, source, status, deleted_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, CASE WHEN ? THEN now() ELSE NULL END)
                """,
                userId,
                "U-" + suffix,
                username,
                username.toLowerCase(Locale.ROOT),
                email,
                email == null ? null : email.toLowerCase(Locale.ROOT),
                fullName,
                status,
                deleted);
        return userId;
    }

    private void insertQueueGrant(UUID userId, UUID groupId) {
        jdbc.update("""
                INSERT INTO identity.ops_group_grant (realm, principal_id, kind, group_key)
                VALUES ('APP', ?, 'QUEUE', ?)
                ON CONFLICT DO NOTHING
                """, userId, groupId.toString());
    }

    private JsonNode findById(JsonNode array, UUID id) {
        return findByField(array, "id", id.toString());
    }

    private JsonNode findByField(JsonNode array, String field, String value) {
        for (JsonNode item : array) {
            if (value.equals(item.path(field).asText())) {
                return item;
            }
        }
        return null;
    }

    private String json(Object value) throws Exception {
        return mapper.writeValueAsString(value);
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static synchronized String freshIp() {
        int value = ++ipCounter;
        return "10.221." + ((value / 250) % 250) + "." + ((value % 250) + 1);
    }
}
