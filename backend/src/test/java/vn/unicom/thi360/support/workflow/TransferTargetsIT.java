package vn.unicom.thi360.support.workflow;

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
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupRecord;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;

class TransferTargetsIT extends AbstractKeycloakIntegrationTest {

    private static final String SUPPORT_BASE = "/api/v1/admin/support";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private KeycloakIdentityClient keycloak;
    @Autowired private SupportGroupAdministration groupAdmin;
    @Autowired private SupportGroupDirectory groupDirectory;
    @Autowired private ObjectMapper mapper;

    private static int ipCounter = 10;

    private record StaffAccount(UUID id, String username, Cookie cookie) {}

    @Test
    void deskTargetMatrixMasksOutOfScopeNotFoundReturnsEmptyListsAndRequiresModify() throws Exception {
        SupportGroupRecord group1 = createGroup("Nhóm xử lý một", "Desk team one");
        SupportGroupRecord group2 = createGroup("Nhóm xử lý hai", "Desk team two");
        UUID learner = insertLearner();
        UUID ticketInGroup1 = insertTicket(learner, group1.id());
        UUID ticketInGroup2 = insertTicket(learner, group2.id());
        UUID missingTicket = UUID.randomUUID();

        // Staff with SUPPORT.VIEW + SUPPORT.MODIFY and exactly ONE active group (group1)
        StaffAccount oneGroupStaff = createStaff("SUPPORT.VIEW", "SUPPORT.MODIFY");
        insertQueueGrant(oneGroupStaff.id(), group1.id());

        var outOfScopeRes = mockMvc.perform(
                        get(SUPPORT_BASE + "/tickets/" + ticketInGroup2 + "/transfer-queues").cookie(oneGroupStaff.cookie()))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsByteArray();
        var missingRes = mockMvc.perform(
                        get(SUPPORT_BASE + "/tickets/" + missingTicket + "/transfer-queues").cookie(oneGroupStaff.cookie()))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(mapper.readTree(outOfScopeRes).path("code").asText())
                .isEqualTo(mapper.readTree(missingRes).path("code").asText());

        // Only 1 active group (same as ticket's queue) -> transfer-queues is 200 [], incidents/queues has group1
        mockMvc.perform(get(SUPPORT_BASE + "/tickets/" + ticketInGroup1 + "/transfer-queues").cookie(oneGroupStaff.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(get(SUPPORT_BASE + "/incidents/queues").cookie(oneGroupStaff.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].queueId").value(group1.id().toString()))
                .andExpect(jsonPath("$[0].nameVi").value(group1.nameVi()))
                .andExpect(jsonPath("$[0].nameEn").value(group1.nameEn()));

        // Staff with SUPPORT.VIEW + SUPPORT.MODIFY and NO groups -> incidents/queues 200 [], transfer-queues 404 for real & missing
        StaffAccount noGroupStaff = createStaff("SUPPORT.VIEW", "SUPPORT.MODIFY");
        mockMvc.perform(get(SUPPORT_BASE + "/incidents/queues").cookie(noGroupStaff.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get(SUPPORT_BASE + "/tickets/" + ticketInGroup1 + "/transfer-queues").cookie(noGroupStaff.cookie()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(SUPPORT_BASE + "/tickets/" + missingTicket + "/transfer-queues").cookie(noGroupStaff.cookie()))
                .andExpect(status().isNotFound());

        // Staff lacking SUPPORT.MODIFY -> 403 on both target endpoints
        StaffAccount viewOnlyStaff = createStaff("SUPPORT.VIEW");
        insertQueueGrant(viewOnlyStaff.id(), group1.id());
        mockMvc.perform(get(SUPPORT_BASE + "/tickets/" + ticketInGroup1 + "/transfer-queues").cookie(viewOnlyStaff.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(SUPPORT_BASE + "/incidents/queues").cookie(viewOnlyStaff.cookie()))
                .andExpect(status().isForbidden());
    }

    @Test
    void suspendedGroupDisappearsFromPickersReappearsOnReopenAndPlatformAdminSeesUnassignedGroup() throws Exception {
        UUID intakeId = groupDirectory.intakeGroupId();
        SupportGroupRecord payGroup = createGroup("Hỗ trợ thanh toán", "Payment support");
        UUID learner = insertLearner();
        UUID intakeTicket = insertTicket(learner, intakeId);

        StaffAccount staffP = createStaff("SUPPORT.VIEW", "SUPPORT.MODIFY");
        insertQueueGrant(staffP.id(), intakeId);
        insertQueueGrant(staffP.id(), payGroup.id());
        Cookie platform = loginPlatformAdmin();
        UUID targetUser = insertLearner();

        // Active payGroup appears in transfer-queues and incidents/queues with bilingual names
        var beforeTransfer = readJson(get(SUPPORT_BASE + "/tickets/" + intakeTicket + "/transfer-queues").cookie(staffP.cookie()));
        assertThat(beforeTransfer).hasSize(1);
        assertThat(beforeTransfer.get(0).required("queueId").asText()).isEqualTo(payGroup.id().toString());
        assertThat(beforeTransfer.get(0).required("nameVi").asText()).isEqualTo(payGroup.nameVi());
        assertThat(beforeTransfer.get(0).required("nameEn").asText()).isEqualTo(payGroup.nameEn());

        var beforeIncident = readJson(get(SUPPORT_BASE + "/incidents/queues").cookie(staffP.cookie()));
        assertThat(idsOf(beforeIncident, "queueId")).contains(intakeId.toString(), payGroup.id().toString());

        // Suspend payGroup -> disappears from transfer-queues, incidents/queues, and grantable-groups (even for platform admin)
        SupportGroupRecord suspended = groupAdmin.suspend(payGroup.id(), payGroup.version());

        assertThat(idsOf(readJson(get(SUPPORT_BASE + "/tickets/" + intakeTicket + "/transfer-queues").cookie(staffP.cookie())), "queueId"))
                .doesNotContain(payGroup.id().toString());
        assertThat(idsOf(readJson(get(SUPPORT_BASE + "/incidents/queues").cookie(staffP.cookie())), "queueId"))
                .doesNotContain(payGroup.id().toString());
        assertThat(idsOf(readJson(get(SUPPORT_BASE + "/tickets/" + intakeTicket + "/transfer-queues").cookie(platform)), "queueId"))
                .doesNotContain(payGroup.id().toString());
        assertThat(idsOf(readJson(get("/api/v1/admin/users/" + targetUser + "/ops-scope/grantable-groups").cookie(platform)), "id"))
                .doesNotContain(payGroup.id().toString());

        // Reopen payGroup -> reappears in all pickers
        groupAdmin.reopen(suspended.id(), suspended.version());

        assertThat(idsOf(readJson(get(SUPPORT_BASE + "/tickets/" + intakeTicket + "/transfer-queues").cookie(staffP.cookie())), "queueId"))
                .contains(payGroup.id().toString());
        assertThat(idsOf(readJson(get(SUPPORT_BASE + "/incidents/queues").cookie(staffP.cookie())), "queueId"))
                .contains(payGroup.id().toString());
        assertThat(idsOf(readJson(get("/api/v1/admin/users/" + targetUser + "/ops-scope/grantable-groups").cookie(platform)), "id"))
                .contains(payGroup.id().toString());

        // AC-31: brand-new group with zero assigned members is immediately visible to platform admin in all three pickers
        SupportGroupRecord brandNew = createGroup("Nhóm mới chưa gán", "Brand new unassigned team");

        var reportTeams = readJson(get("/api/v1/admin/reports/support-teams").cookie(platform));
        assertThat(idsOf(reportTeams, "id")).contains(brandNew.id().toString());

        var platformTransfers = readJson(get(SUPPORT_BASE + "/tickets/" + intakeTicket + "/transfer-queues").cookie(platform));
        assertThat(idsOf(platformTransfers, "queueId")).contains(brandNew.id().toString());

        var platformGrantable = readJson(get("/api/v1/admin/users/" + targetUser + "/ops-scope/grantable-groups").cookie(platform));
        assertThat(idsOf(platformGrantable, "id")).contains(brandNew.id().toString());
    }

    private JsonNode readJson(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req) throws Exception {
        byte[] bytes = mockMvc.perform(req)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        return mapper.readTree(bytes);
    }

    private List<String> idsOf(JsonNode array, String field) {
        List<String> ids = new ArrayList<>();
        for (JsonNode item : array) {
            ids.add(item.required(field).asText());
        }
        return ids;
    }

    private SupportGroupRecord createGroup(String nameVi, String nameEn) {
        String suffix = shortId();
        return groupAdmin.create(nameVi + " " + suffix, nameEn + " " + suffix);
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
        String username = "tt." + suffix;
        UUID userId = keycloak.createUser(new KeycloakIdentityClient.CreateUserCommand(
                username, null, "TT", "Staff", "Valid@1234", true, false, true));
        jdbc.update("""
                INSERT INTO identity.user_account (id, code, username, username_normalized, full_name, source, status)
                VALUES (?, ?, ?, ?, 'TT Staff', 1, 2)
                """, userId, "TT-" + suffix, username, username.toLowerCase(Locale.ROOT));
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

    private UUID insertLearner() {
        UUID id = UUID.randomUUID();
        String suffix = id.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO identity.user_account (id, code, username, username_normalized, full_name, source, status)
                VALUES (?, ?, ?, ?, 'Học viên đích', 1, 2)
                """, id, "LD-" + suffix, "ld." + suffix, "ld." + suffix);
        return id;
    }

    private UUID insertTicket(UUID ownerId, UUID queueId) {
        UUID id = UUID.randomUUID();
        String suffix = id.toString().substring(0, 6).toUpperCase(Locale.ROOT);
        jdbc.update("""
                INSERT INTO support.ticket
                    (id, code, owner_id, request_key, fingerprint, queue_id, category, channel, received_at)
                VALUES (?, ?, ?, ?, decode('05060708', 'hex'), ?, 'OTHER', 'WEB', now())
                """, id, "HT261216" + suffix, ownerId, "req-" + id, queueId);
        return id;
    }

    private void insertQueueGrant(UUID userId, UUID groupId) {
        jdbc.update("""
                INSERT INTO identity.ops_group_grant (realm, principal_id, kind, group_key)
                VALUES ('APP', ?, 'QUEUE', ?)
                ON CONFLICT DO NOTHING
                """, userId, groupId.toString());
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static synchronized String freshIp() {
        int value = ++ipCounter;
        return "10.223." + ((value / 250) % 250) + "." + ((value % 250) + 1);
    }
}
