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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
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
    private static final String AUDIT_BASE = "/api/v1/admin/audit-events";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private KeycloakIdentityClient keycloak;
    @Autowired private SupportGroupAdministration groupAdmin;
    @Autowired private OutboxRelay outboxRelay;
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

    private record GroupRow(UUID id, String nameVi, String nameEn, String status, boolean intake, int version) {}

    private record ScopeAuditRow(
            String action, String reason, String afterGroupId, String beforeGroupId, int actorType) {}

    @Test
    void listRequiresSupportManage() throws Exception {
        StaffAccount noManage = createStaff("USER.VIEW", "SUPPORT.VIEW", "SUPPORT.MODIFY");
        SupportGroupRecord existing = createGroup("Nhóm kiểm quyền", "Permission check team");
        int countBefore = groupCount();
        GroupRow existingBefore = loadGroupRow(existing.id());
        GroupRow intakeBefore = loadCurrentIntakeRow();
        assertThat(existingBefore.id()).isNotEqualTo(intakeBefore.id());

        mockMvc.perform(get(BASE).cookie(noManage.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(BASE + "/" + existing.id()).cookie(noManage.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(writePost(BASE, noManage.auth(), Map.of("nameVi", "Nhóm trái phép", "nameEn", "Unauthorized team")))
                .andExpect(status().isForbidden());
        mockMvc.perform(writePut(
                        BASE + "/" + existing.id(),
                        noManage.auth(),
                        Map.of("nameVi", "Đổi tên trái phép", "nameEn", "Unauthorized rename", "version", existing.version())))
                .andExpect(status().isForbidden());
        mockMvc.perform(writePost(BASE + "/" + existing.id() + "/suspend", noManage.auth(), Map.of("version", existing.version())))
                .andExpect(status().isForbidden());
        mockMvc.perform(writePost(BASE + "/" + existing.id() + "/reopen", noManage.auth(), Map.of("version", existing.version())))
                .andExpect(status().isForbidden());
        mockMvc.perform(writePost(BASE + "/" + existing.id() + "/make-intake", noManage.auth(), Map.of("version", existing.version())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(BASE + "/" + existing.id() + "/members").cookie(noManage.cookie()))
                .andExpect(status().isForbidden());

        assertThat(groupCount()).isEqualTo(countBefore);
        assertThat(loadGroupRow(existing.id())).isEqualTo(existingBefore);
        assertThat(loadGroupRow(intakeBefore.id())).isEqualTo(intakeBefore);
        assertThat(intakeGroupIds()).containsExactly(intakeBefore.id());

        AuthSession platform = loginPlatformAdmin();
        String suffix = shortId();
        var createdBody = mockMvc.perform(writePost(
                        BASE, platform, Map.of("nameVi", "Nhóm quản trị " + suffix, "nameEn", "Platform team " + suffix)))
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

        var platformList = mapper.readTree(mockMvc.perform(get(BASE).cookie(platform.access()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(findById(platformList, createdId)).isNotNull();

        mockMvc.perform(get(BASE + "/" + createdId).cookie(platform.access()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(createdId.toString()))
                .andExpect(jsonPath("$.version").value(v0));

        mockMvc.perform(get(BASE + "/" + createdId + "/members").cookie(platform.access()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(writePut(
                        BASE + "/" + createdId,
                        platform,
                        Map.of("nameVi", "Nhóm đổi tên " + suffix, "nameEn", "Renamed team " + suffix, "version", v0)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nameVi").value("Nhóm đổi tên " + suffix))
                .andExpect(jsonPath("$.version").value(v0 + 1));

        mockMvc.perform(writePost(BASE + "/" + createdId + "/suspend", platform, Map.of("version", v0 + 1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"))
                .andExpect(jsonPath("$.version").value(v0 + 2));

        mockMvc.perform(writePost(BASE + "/" + createdId + "/reopen", platform, Map.of("version", v0 + 2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.version").value(v0 + 3));

        try {
            mockMvc.perform(writePost(BASE + "/" + createdId + "/make-intake", platform, Map.of("version", v0 + 3)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(createdId.toString()))
                    .andExpect(jsonPath("$.status").value("ACTIVE"))
                    .andExpect(jsonPath("$.intake").value(true))
                    .andExpect(jsonPath("$.version").value(v0 + 4));

            assertThat(intakeGroupIds()).containsExactly(createdId);
            GroupRow oldIntakeAfter = loadGroupRow(intakeBefore.id());
            assertThat(oldIntakeAfter.intake()).isFalse();
            assertThat(oldIntakeAfter.version()).isEqualTo(intakeBefore.version() + 1);
        } finally {
            GroupRow currentOldIntake = loadGroupRow(intakeBefore.id());
            if (!currentOldIntake.intake()) {
                groupAdmin.makeIntake(intakeBefore.id(), currentOldIntake.version(), null);
            }
        }
        assertThat(intakeGroupIds()).containsExactly(intakeBefore.id());
    }

    @Test
    void manageOnlyUserSeesAllGroupsIncludingSuspendedCountsActiveMembersAndValidatesFields() throws Exception {
        SupportGroupRecord activeGroup = createGroup("Hỗ trợ thanh toán", "Payment support");
        SupportGroupRecord suspendedGroup = createGroup("Nhóm tạm ngưng", "Suspended team");
        suspendedGroup = groupAdmin.suspend(suspendedGroup.id(), suspendedGroup.version(), null);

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

        mockMvc.perform(writePost(BASE, managerOnly.auth(), Map.of("nameVi", "   ", "nameEn", "")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.length()").value(2));

        mockMvc.perform(writePost(BASE, managerOnly.auth(), Map.of("nameVi", "a".repeat(81), "nameEn", "Valid name")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("nameVi"));

        mockMvc.perform(writePost(
                        BASE,
                        managerOnly.auth(),
                        Map.of(
                                "nameVi", "  " + activeGroup.nameVi().toUpperCase(Locale.ROOT) + "  ",
                                "nameEn", "Unique English " + shortId())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPORT_GROUP_NAME_TAKEN"));

        mockMvc.perform(writePut(
                        BASE + "/" + activeGroup.id(),
                        managerOnly.auth(),
                        Map.of("nameVi", "Tên mới", "nameEn", "New name")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("version"));

        mockMvc.perform(writePut(
                        BASE + "/" + activeGroup.id(),
                        managerOnly.auth(),
                        Map.of("nameVi", "Tên mới " + shortId(), "nameEn", "New name " + shortId(), "version", 999)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
    }

    @Test
    void groupMemberManagementEnforcesPermissionsCandidateFiltersAndInactiveRules() throws Exception {
        SupportGroupRecord group1 = createGroup("Nhóm thanh toán", "Billing team");
        SupportGroupRecord group2 = createGroup("Nhóm kỹ thuật", "Tech team");
        AuthSession platform = loginPlatformAdmin();

        String tag = shortId();
        UUID targetB = insertAppUser("Trần Minh B " + tag, "minhb." + tag, "minhb." + tag + "@example.com", 2, false);
        UUID existingMember = insertAppUser("Phạm Thành Viên " + tag, "member." + tag, "member." + tag + "@example.com", 2, false);
        UUID inactiveCandidate = insertAppUser("Vũ Ngừng " + tag, "inactive." + tag, "inactive." + tag + "@example.com", 3, false);
        insertQueueGrant(existingMember, group1.id());

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB + "/ops-scope/grants",
                        platform,
                        Map.of(
                                "kind", "QUEUE",
                                "groupId", group1.id().toString(),
                                "reason", "Bổ sung trực ca thanh toán")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.scope.supportGroups[0].id").value(group1.id().toString()));

        var membersAfterAdd = mapper.readTree(mockMvc.perform(get(BASE + "/" + group1.id() + "/members").cookie(platform.access()))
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

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB + "/ops-scope/revocations",
                        platform,
                        Map.of(
                                "kind", "QUEUE",
                                "groupId", group1.id().toString(),
                                "reason", "Chuyển ca khác")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));

        var membersAfterRemove = mapper.readTree(mockMvc.perform(get(BASE + "/" + group1.id() + "/members").cookie(platform.access()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(findByField(membersAfterRemove, "userId", targetB.toString())).isNull();

        StaffAccount userH = createStaff("SUPPORT.MANAGE");
        mockMvc.perform(get(BASE + "/" + group1.id() + "/members").cookie(userH.cookie()))
                .andExpect(status().isOk());
        mockMvc.perform(get(BASE + "/" + group1.id() + "/member-candidates").cookie(userH.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB + "/ops-scope/grants",
                        userH.auth(),
                        Map.of("kind", "QUEUE", "groupId", group1.id().toString(), "reason", "H thử thêm")))
                .andExpect(status().isForbidden());

        StaffAccount userK = createStaff("SUPPORT.MANAGE", "USER.ASSIGN", "SUPPORT.VIEW");
        jdbc.update("UPDATE identity.user_account SET full_name = ? WHERE id = ?", "Quản lý K " + tag, userK.id());

        mockMvc.perform(get(BASE + "/" + group1.id()).cookie(userK.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canManageMembers").value(true));
        mockMvc.perform(get(BASE + "/" + group2.id()).cookie(userK.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canManageMembers").value(true));

        StaffAccount userD = createStaff("USER.ASSIGN", "SUPPORT.VIEW");
        insertQueueGrant(userD.id(), group1.id());
        mockMvc.perform(get(BASE + "/" + group2.id() + "/member-candidates").cookie(userD.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB + "/ops-scope/grants",
                        userD.auth(),
                        Map.of("kind", "QUEUE", "groupId", group2.id().toString(), "reason", "Ngoài phạm vi")))
                .andExpect(status().isForbidden());

        var candidates = mapper.readTree(mockMvc.perform(get(BASE + "/" + group1.id() + "/member-candidates")
                        .param("q", tag)
                        .cookie(userK.cookie()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).required("userId").asText()).isEqualTo(targetB.toString());
        assertThat(candidates.get(0).required("emailMasked").asText()).isEqualTo("mi***@example.com");

        flushOutbox();
        int totalAuditsBeforeK = countAllScopeAudits(targetB);
        assertThat(loadScopeAudits(userK.id(), targetB)).isEmpty();

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB + "/ops-scope/grants",
                        userK.auth(),
                        Map.of("kind", "QUEUE", "groupId", group1.id().toString(), "reason", "K thêm B")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));

        assertMembershipMatchesOpsScope(userK.cookie(), platform.access(), group1.id(), targetB, true);
        flushOutbox();
        ScopeAuditRow expectedGrant = new ScopeAuditRow("OPS_SCOPE_GRANT", "K thêm B", group1.id().toString(), null, 1);
        assertThat(loadScopeAudits(userK.id(), targetB)).containsExactly(expectedGrant);
        assertThat(countAllScopeAudits(targetB)).isEqualTo(totalAuditsBeforeK + 1);

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB + "/ops-scope/grants",
                        userK.auth(),
                        Map.of("kind", "QUEUE", "groupId", group1.id().toString(), "reason", "K thêm lặp")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(false));

        assertMembershipMatchesOpsScope(userK.cookie(), platform.access(), group1.id(), targetB, true);
        flushOutbox();
        assertThat(loadScopeAudits(userK.id(), targetB)).containsExactly(expectedGrant);
        assertThat(countAllScopeAudits(targetB)).isEqualTo(totalAuditsBeforeK + 1);

        groupAdmin.suspend(group1.id(), group1.version(), null);

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB + "/ops-scope/revocations",
                        userK.auth(),
                        Map.of("kind", "QUEUE", "groupId", group1.id().toString(), "reason", "K gỡ khi tạm ngưng")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));

        assertMembershipMatchesOpsScope(userK.cookie(), platform.access(), group1.id(), targetB, false);
        flushOutbox();
        ScopeAuditRow expectedRevoke = new ScopeAuditRow(
                "OPS_SCOPE_REVOKE", "K gỡ khi tạm ngưng", group1.id().toString(), group1.id().toString(), 1);
        assertThat(loadScopeAudits(userK.id(), targetB)).containsExactly(expectedGrant, expectedRevoke);
        assertThat(countAllScopeAudits(targetB)).isEqualTo(totalAuditsBeforeK + 2);

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB + "/ops-scope/grants",
                        userK.auth(),
                        Map.of("kind", "QUEUE", "groupId", group1.id().toString(), "reason", "Thêm vào nhóm tạm ngưng")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPORT_GROUP_INACTIVE"));

        assertMembershipMatchesOpsScope(userK.cookie(), platform.access(), group1.id(), targetB, false);
        flushOutbox();
        assertThat(loadScopeAudits(userK.id(), targetB)).containsExactly(expectedGrant, expectedRevoke);
        assertThat(countAllScopeAudits(targetB)).isEqualTo(totalAuditsBeforeK + 2);

        groupAdmin.reopen(group1.id(), group1.version() + 1, null);
        jdbc.update("UPDATE identity.user_account SET status = 3 WHERE id = ?", targetB);

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB + "/ops-scope/grants",
                        userK.auth(),
                        Map.of("kind", "QUEUE", "groupId", group1.id().toString(), "reason", "Người dùng vừa ngừng")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OPS_SCOPE_TARGET_INACTIVE"));

        assertMembershipMatchesOpsScope(userK.cookie(), platform.access(), group1.id(), targetB, false);
        flushOutbox();
        assertThat(loadScopeAudits(userK.id(), targetB)).containsExactly(expectedGrant, expectedRevoke);
        assertThat(countAllScopeAudits(targetB)).isEqualTo(totalAuditsBeforeK + 2);
    }

    @Test
    void supportManageWithAssignAndViewManagesMembersOfNewlyCreatedGroupWithoutMembership() throws Exception {
        String tag = shortId();
        UUID targetB = insertAppUser("Nguyễn B " + tag, "nguyenb." + tag, "nguyenb." + tag + "@example.com", 2, false);
        StaffAccount sysAdmin = createStaffWithSystemRole("system_admin");
        jdbc.update("UPDATE identity.user_account SET full_name = ? WHERE id = ?", "Quản trị S " + tag, sysAdmin.id());

        var createdBody = mockMvc.perform(writePost(
                        BASE,
                        sysAdmin.auth(),
                        Map.of("nameVi", "Nhóm mới sysadmin " + tag, "nameEn", "SysAdmin new team " + tag)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.canManageMembers").value(true))
                .andReturn().getResponse().getContentAsByteArray();
        UUID newGroupId = UUID.fromString(mapper.readTree(createdBody).required("id").asText());

        mockMvc.perform(get(BASE + "/" + newGroupId).cookie(sysAdmin.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canManageMembers").value(true));

        var candidates = mapper.readTree(mockMvc.perform(get(BASE + "/" + newGroupId + "/member-candidates")
                        .param("q", tag)
                        .cookie(sysAdmin.cookie()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(findByField(candidates, "userId", targetB.toString())).isNotNull();
        assertThat(findByField(candidates, "userId", sysAdmin.id().toString())).isNull();

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB + "/ops-scope/grants",
                        sysAdmin.auth(),
                        Map.of("kind", "QUEUE", "groupId", newGroupId.toString(), "reason", "SysAdmin thêm B")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));

        assertMembershipMatchesOpsScope(sysAdmin.cookie(), sysAdmin.cookie(), newGroupId, targetB, true);

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + targetB + "/ops-scope/revocations",
                        sysAdmin.auth(),
                        Map.of("kind", "QUEUE", "groupId", newGroupId.toString(), "reason", "SysAdmin gỡ B")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));

        assertMembershipMatchesOpsScope(sysAdmin.cookie(), sysAdmin.cookie(), newGroupId, targetB, false);

        flushOutbox();
        assertThat(loadScopeAudits(sysAdmin.id(), targetB)).containsExactly(
                new ScopeAuditRow("OPS_SCOPE_GRANT", "SysAdmin thêm B", newGroupId.toString(), null, 1),
                new ScopeAuditRow("OPS_SCOPE_REVOKE", "SysAdmin gỡ B", newGroupId.toString(), newGroupId.toString(), 1));

        mockMvc.perform(writePost(
                        USERS_BASE + "/" + sysAdmin.id() + "/ops-scope/grants",
                        sysAdmin.auth(),
                        Map.of("kind", "QUEUE", "groupId", newGroupId.toString(), "reason", "Tự thêm mình")))
                .andExpect(status().isForbidden());

        StaffAccount assignerNoManage = createStaff("USER.ASSIGN", "SUPPORT.VIEW");
        mockMvc.perform(get(BASE + "/" + newGroupId + "/member-candidates").cookie(assignerNoManage.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(BASE + "/" + UUID.randomUUID() + "/member-candidates").cookie(assignerNoManage.cookie()))
                .andExpect(status().isForbidden());
    }

    @Test
    void lifecycleActionsRecordTrimmedReasonInAuditAndAuditApi() throws Exception {
        AuthSession platform = loginPlatformAdmin();
        SupportGroupRecord group = createGroup("Nhóm lý do", "Reason team");
        GroupRow intakeBefore = loadCurrentIntakeRow();

        mockMvc.perform(writePost(
                        BASE + "/" + group.id() + "/suspend",
                        platform,
                        Map.of("version", group.version(), "reason", "  Gộp nhóm từ 16/12  ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"))
                .andExpect(jsonPath("$.version").value(group.version() + 1));

        flushOutbox();
        assertThat(latestGroupAuditReason(group.id(), "SUPPORT_GROUP_SUSPEND")).isEqualTo("Gộp nhóm từ 16/12");
        assertAuditApiLatestReason(platform.access(), group.id(), "SUPPORT_GROUP_SUSPEND", "Gộp nhóm từ 16/12");

        mockMvc.perform(writePost(
                        BASE + "/" + group.id() + "/reopen",
                        platform,
                        Map.of("version", group.version() + 1, "reason", "\t Mở lại đợt tuyển sinh \n")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.version").value(group.version() + 2));

        flushOutbox();
        assertThat(latestGroupAuditReason(group.id(), "SUPPORT_GROUP_REOPEN")).isEqualTo("Mở lại đợt tuyển sinh");
        assertAuditApiLatestReason(platform.access(), group.id(), "SUPPORT_GROUP_REOPEN", "Mở lại đợt tuyển sinh");

        try {
            mockMvc.perform(writePost(
                            BASE + "/" + group.id() + "/make-intake",
                            platform,
                            Map.of("version", group.version() + 2, "reason", "  Chuyển làm nhóm tiếp nhận chính  ")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.intake").value(true))
                    .andExpect(jsonPath("$.version").value(group.version() + 3));

            flushOutbox();
            assertThat(latestGroupAuditReason(group.id(), "SUPPORT_GROUP_SET_INTAKE"))
                    .isEqualTo("Chuyển làm nhóm tiếp nhận chính");
            assertAuditApiLatestReason(
                    platform.access(), group.id(), "SUPPORT_GROUP_SET_INTAKE", "Chuyển làm nhóm tiếp nhận chính");
        } finally {
            GroupRow currentOldIntake = loadGroupRow(intakeBefore.id());
            if (!currentOldIntake.intake()) {
                mockMvc.perform(writePost(
                                BASE + "/" + intakeBefore.id() + "/make-intake",
                                platform,
                                Map.of("version", currentOldIntake.version())))
                        .andExpect(status().isOk());
            }
        }
        assertThat(intakeGroupIds()).containsExactly(intakeBefore.id());
    }

    @Test
    void lifecycleActionsRejectReasonOver500CharsWithoutMutationOrAudit() throws Exception {
        AuthSession platform = loginPlatformAdmin();
        SupportGroupRecord group = createGroup("Nhóm vượt độ dài", "Too long reason team");
        GroupRow intakeBefore = loadCurrentIntakeRow();
        String tooLong = "r".repeat(501);

        flushOutbox();
        GroupRow beforeSuspend = loadGroupRow(group.id());
        int auditsBefore = countGroupAudits(group.id());

        mockMvc.perform(writePost(
                        BASE + "/" + group.id() + "/suspend",
                        platform,
                        Map.of("version", group.version(), "reason", tooLong)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.length()").value(1))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("reason"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("SIZE"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("Lý do tối đa 500 ký tự"));

        flushOutbox();
        assertThat(loadGroupRow(group.id())).isEqualTo(beforeSuspend);
        assertThat(countGroupAudits(group.id())).isEqualTo(auditsBefore);

        mockMvc.perform(writePost(
                        BASE + "/" + group.id() + "/make-intake",
                        platform,
                        Map.of("version", group.version(), "reason", "  " + tooLong + "  ")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.length()").value(1))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("reason"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("SIZE"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("Lý do tối đa 500 ký tự"));

        flushOutbox();
        assertThat(loadGroupRow(group.id())).isEqualTo(beforeSuspend);
        assertThat(intakeGroupIds()).containsExactly(intakeBefore.id());
        assertThat(countGroupAudits(group.id())).isEqualTo(auditsBefore);

        mockMvc.perform(writePost(
                        BASE + "/" + group.id() + "/suspend",
                        platform,
                        Map.of("version", group.version())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"));

        flushOutbox();
        GroupRow beforeReopen = loadGroupRow(group.id());
        int auditsBeforeReopen = countGroupAudits(group.id());

        mockMvc.perform(writePost(
                        BASE + "/" + group.id() + "/reopen",
                        platform,
                        Map.of("version", beforeReopen.version(), "reason", tooLong)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.length()").value(1))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("reason"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("SIZE"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("Lý do tối đa 500 ký tự"));

        flushOutbox();
        assertThat(loadGroupRow(group.id())).isEqualTo(beforeReopen);
        assertThat(countGroupAudits(group.id())).isEqualTo(auditsBeforeReopen);
    }

    @Test
    void lifecycleActionsReasonMatrixCoversOmittedEmptyBlankExact500AndUnchangedNoOp() throws Exception {
        AuthSession platform = loginPlatformAdmin();
        GroupRow intakeBefore = loadCurrentIntakeRow();
        String exact500 = "x".repeat(500);

        SupportGroupRecord group = createGroup("Nhóm ma trận", "Matrix team");
        int v = group.version();

        mockMvc.perform(writePost(BASE + "/" + group.id() + "/suspend", platform, Map.of("version", v)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"));
        v++;
        flushOutbox();
        assertThat(latestGroupAuditReason(group.id(), "SUPPORT_GROUP_SUSPEND")).isNull();
        assertAuditApiLatestReason(platform.access(), group.id(), "SUPPORT_GROUP_SUSPEND", null);

        int auditsBeforeNoOpSuspend = countGroupAudits(group.id());
        mockMvc.perform(writePost(
                        BASE + "/" + group.id() + "/suspend",
                        platform,
                        Map.of("version", v, "reason", "Lý do không đổi trạng thái")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"))
                .andExpect(jsonPath("$.version").value(v));
        flushOutbox();
        assertThat(countGroupAudits(group.id())).isEqualTo(auditsBeforeNoOpSuspend);

        mockMvc.perform(writePost(BASE + "/" + group.id() + "/reopen", platform, Map.of("version", v)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        v++;
        flushOutbox();
        assertThat(latestGroupAuditReason(group.id(), "SUPPORT_GROUP_REOPEN")).isNull();
        assertAuditApiLatestReason(platform.access(), group.id(), "SUPPORT_GROUP_REOPEN", null);

        int auditsBeforeNoOpReopen = countGroupAudits(group.id());
        mockMvc.perform(writePost(
                        BASE + "/" + group.id() + "/reopen",
                        platform,
                        Map.of("version", v, "reason", "Lý do mở lại lặp")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.version").value(v));
        flushOutbox();
        assertThat(countGroupAudits(group.id())).isEqualTo(auditsBeforeNoOpReopen);

        mockMvc.perform(writePost(BASE + "/" + group.id() + "/suspend", platform, Map.of("version", v, "reason", "")))
                .andExpect(status().isOk());
        v++;
        flushOutbox();
        assertThat(latestGroupAuditReason(group.id(), "SUPPORT_GROUP_SUSPEND")).isNull();

        mockMvc.perform(writePost(BASE + "/" + group.id() + "/reopen", platform, Map.of("version", v, "reason", "")))
                .andExpect(status().isOk());
        v++;
        flushOutbox();
        assertThat(latestGroupAuditReason(group.id(), "SUPPORT_GROUP_REOPEN")).isNull();

        mockMvc.perform(writePost(
                        BASE + "/" + group.id() + "/suspend", platform, Map.of("version", v, "reason", "   \t\n  ")))
                .andExpect(status().isOk());
        v++;
        flushOutbox();
        assertThat(latestGroupAuditReason(group.id(), "SUPPORT_GROUP_SUSPEND")).isNull();

        mockMvc.perform(writePost(
                        BASE + "/" + group.id() + "/reopen", platform, Map.of("version", v, "reason", "   \t\n  ")))
                .andExpect(status().isOk());
        v++;
        flushOutbox();
        assertThat(latestGroupAuditReason(group.id(), "SUPPORT_GROUP_REOPEN")).isNull();

        mockMvc.perform(writePost(
                        BASE + "/" + group.id() + "/suspend",
                        platform,
                        Map.of("version", v, "reason", "  " + exact500 + "  ")))
                .andExpect(status().isOk());
        v++;
        flushOutbox();
        assertThat(latestGroupAuditReason(group.id(), "SUPPORT_GROUP_SUSPEND")).isEqualTo(exact500);
        assertAuditApiLatestReason(platform.access(), group.id(), "SUPPORT_GROUP_SUSPEND", exact500);

        mockMvc.perform(writePost(
                        BASE + "/" + group.id() + "/reopen",
                        platform,
                        Map.of("version", v, "reason", "  " + exact500 + "  ")))
                .andExpect(status().isOk());
        v++;
        flushOutbox();
        assertThat(latestGroupAuditReason(group.id(), "SUPPORT_GROUP_REOPEN")).isEqualTo(exact500);
        assertAuditApiLatestReason(platform.access(), group.id(), "SUPPORT_GROUP_REOPEN", exact500);

        SupportGroupRecord intakeOther = createGroup("Nhóm tiếp nhận phụ", "Secondary intake");
        try {
            mockMvc.perform(writePost(BASE + "/" + group.id() + "/make-intake", platform, Map.of("version", v)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.intake").value(true));
            v++;
            flushOutbox();
            assertThat(latestGroupAuditReason(group.id(), "SUPPORT_GROUP_SET_INTAKE")).isNull();
            assertAuditApiLatestReason(platform.access(), group.id(), "SUPPORT_GROUP_SET_INTAKE", null);

            int auditsBeforeNoOpIntake = countGroupAudits(group.id());
            mockMvc.perform(writePost(
                            BASE + "/" + group.id() + "/make-intake",
                            platform,
                            Map.of("version", v, "reason", "Đặt tiếp nhận lặp")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.intake").value(true))
                    .andExpect(jsonPath("$.version").value(v));
            flushOutbox();
            assertThat(countGroupAudits(group.id())).isEqualTo(auditsBeforeNoOpIntake);

            mockMvc.perform(writePost(
                            BASE + "/" + intakeOther.id() + "/make-intake",
                            platform,
                            Map.of("version", intakeOther.version(), "reason", "")))
                    .andExpect(status().isOk());
            flushOutbox();
            assertThat(latestGroupAuditReason(intakeOther.id(), "SUPPORT_GROUP_SET_INTAKE")).isNull();

            mockMvc.perform(writePost(
                            BASE + "/" + group.id() + "/make-intake",
                            platform,
                            Map.of("version", loadGroupRow(group.id()).version(), "reason", "   \t\n  ")))
                    .andExpect(status().isOk());
            flushOutbox();
            assertThat(latestGroupAuditReason(group.id(), "SUPPORT_GROUP_SET_INTAKE")).isNull();

            mockMvc.perform(writePost(
                            BASE + "/" + intakeOther.id() + "/make-intake",
                            platform,
                            Map.of("version", loadGroupRow(intakeOther.id()).version(), "reason", "  " + exact500 + "  ")))
                    .andExpect(status().isOk());
            flushOutbox();
            assertThat(latestGroupAuditReason(intakeOther.id(), "SUPPORT_GROUP_SET_INTAKE")).isEqualTo(exact500);
            assertAuditApiLatestReason(platform.access(), intakeOther.id(), "SUPPORT_GROUP_SET_INTAKE", exact500);
        } finally {
            GroupRow currentOldIntake = loadGroupRow(intakeBefore.id());
            if (!currentOldIntake.intake()) {
                groupAdmin.makeIntake(intakeBefore.id(), currentOldIntake.version(), null);
            }
        }
        assertThat(intakeGroupIds()).containsExactly(intakeBefore.id());
    }

    private void assertMembershipMatchesOpsScope(
            Cookie groupMembersCookie, Cookie opsScopeCookie, UUID groupId, UUID targetUserId, boolean expectedMember)
            throws Exception {
        JsonNode members = mapper.readTree(mockMvc.perform(get(BASE + "/" + groupId + "/members").cookie(groupMembersCookie))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        JsonNode opsScope = mapper.readTree(mockMvc.perform(get(USERS_BASE + "/" + targetUserId + "/ops-scope").cookie(opsScopeCookie))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());

        boolean inMembers = findByField(members, "userId", targetUserId.toString()) != null;
        boolean inOpsScope = findById(opsScope.required("supportGroups"), groupId) != null;
        assertThat(inMembers).isEqualTo(expectedMember);
        assertThat(inOpsScope).isEqualTo(expectedMember);
    }

    private GroupRow loadGroupRow(UUID id) {
        return jdbc.queryForObject("""
                SELECT id, name_vi, name_en, status, intake, version
                FROM identity.support_group
                WHERE id = ?
                """,
                (rs, rowNum) -> new GroupRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("name_vi"),
                        rs.getString("name_en"),
                        rs.getString("status"),
                        rs.getBoolean("intake"),
                        rs.getInt("version")),
                id);
    }

    private GroupRow loadCurrentIntakeRow() {
        List<UUID> ids = intakeGroupIds();
        assertThat(ids).hasSize(1);
        return loadGroupRow(ids.getFirst());
    }

    private List<UUID> intakeGroupIds() {
        return jdbc.queryForList(
                "SELECT id FROM identity.support_group WHERE intake = true ORDER BY id",
                UUID.class);
    }

    private List<ScopeAuditRow> loadScopeAudits(UUID actorId, UUID targetUserId) {
        return jdbc.query("""
                SELECT action, reason, "after"->>'groupId' AS after_group_id, "before"->>'groupId' AS before_group_id, actor_type
                FROM audit.audit_event
                WHERE action IN ('OPS_SCOPE_GRANT', 'OPS_SCOPE_REVOKE')
                  AND target_type = 'USER'
                  AND target_id = ?
                  AND actor_id = ?
                ORDER BY occurred_at ASC, id ASC
                """,
                (rs, rowNum) -> new ScopeAuditRow(
                        rs.getString("action"),
                        rs.getString("reason"),
                        rs.getString("after_group_id"),
                        rs.getString("before_group_id"),
                        rs.getInt("actor_type")),
                targetUserId.toString(),
                actorId);
    }

    private int countAllScopeAudits(UUID targetUserId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit.audit_event
                WHERE action IN ('OPS_SCOPE_GRANT', 'OPS_SCOPE_REVOKE')
                  AND target_type = 'USER'
                  AND target_id = ?
                """, Integer.class, targetUserId.toString());
        return count == null ? 0 : count;
    }

    private String latestGroupAuditReason(UUID groupId, String action) {
        List<String> reasons = jdbc.query("""
                SELECT reason FROM audit.audit_event
                WHERE target_type = 'SUPPORT_GROUP'
                  AND target_id = ?
                  AND action = ?
                ORDER BY occurred_at DESC, id DESC
                LIMIT 1
                """, (rs, rowNum) -> rs.getString("reason"), groupId.toString(), action);
        assertThat(reasons).hasSize(1);
        return reasons.getFirst();
    }

    private int countGroupAudits(UUID groupId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit.audit_event
                WHERE target_type = 'SUPPORT_GROUP'
                  AND target_id = ?
                """, Integer.class, groupId.toString());
        return count == null ? 0 : count;
    }

    private void assertAuditApiLatestReason(Cookie accessCookie, UUID groupId, String action, String expectedReason)
            throws Exception {
        JsonNode page = mapper.readTree(mockMvc.perform(get(AUDIT_BASE)
                        .param("targetType", "SUPPORT_GROUP")
                        .param("targetId", groupId.toString())
                        .param("action", action)
                        .cookie(accessCookie))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        JsonNode items = page.required("items");
        assertThat(items.size()).isGreaterThanOrEqualTo(1);
        JsonNode reasonNode = items.get(0).path("reason");
        if (expectedReason == null) {
            assertThat(reasonNode.isMissingNode() || reasonNode.isNull()).isTrue();
        } else {
            assertThat(reasonNode.asText()).isEqualTo(expectedReason);
        }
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

    private MockHttpServletRequestBuilder writePut(String url, AuthSession auth, Object body) throws Exception {
        return put(url)
                .header("Origin", adminOrigin)
                .header(AuthCookieService.XSRF_HEADER, auth.xsrf().getValue())
                .cookie(auth.cookies())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(body));
    }

    private SupportGroupRecord createGroup(String nameVi, String nameEn) {
        String suffix = shortId();
        return groupAdmin.create(nameVi + " " + suffix, nameEn + " " + suffix);
    }

    private int groupCount() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM identity.support_group", Integer.class);
        return count == null ? 0 : count;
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
        return new StaffAccount(userId, username, extractAuthSession(response));
    }

    private StaffAccount createStaffWithSystemRole(String normalizedRoleCode) throws Exception {
        String suffix = shortId();
        String username = "sgapi.sys." + suffix;
        UUID userId = keycloak.createUser(new KeycloakIdentityClient.CreateUserCommand(
                username, null, "SG", "SysAdmin", "Valid@1234", true, false, true));
        jdbc.update("""
                INSERT INTO identity.user_account (id, code, username, username_normalized, full_name, source, status)
                VALUES (?, ?, ?, ?, 'SG SysAdmin', 1, 2)
                """, userId, "SGS-" + suffix, username, username.toLowerCase(Locale.ROOT));
        UUID roleId = jdbc.queryForObject(
                "SELECT id FROM identity.role WHERE code_normalized = ?", UUID.class, normalizedRoleCode);
        jdbc.update("INSERT INTO identity.user_role (user_id, role_id) VALUES (?, ?)", userId, roleId);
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
