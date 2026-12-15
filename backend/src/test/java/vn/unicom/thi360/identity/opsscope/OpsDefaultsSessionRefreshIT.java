package vn.unicom.thi360.identity.opsscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTParser;
import jakarta.servlet.http.Cookie;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import vn.unicom.thi360.identity.application.AuthzSnapshotService;
import vn.unicom.thi360.identity.application.PermissionCatalogSync;
import vn.unicom.thi360.identity.infrastructure.RoleRepository;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.Realm;

class OpsDefaultsSessionRefreshIT extends OpsScopeTestSupport {

    private static final String OPS_UPGRADE_KEY = "identity.permission_upgrade.ops_defaults";

    @Autowired private PermissionCatalogSync catalogSync;
    @Autowired private AuthzSnapshotService authzSnapshotService;
    @Autowired private RoleRepository roleRepository;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void activeSessionsReceiveUpgradedPermissionsOnNextRequestWithoutReloginAndEmptyScopeStillHidesData()
            throws Exception {
        UUID systemAdminRoleId = roleRepository.findByCodeNormalized("system_admin").orElseThrow().getId();
        UUID operationsRoleId = roleRepository.findByCodeNormalized("operations").orElseThrow().getId();

        LoggedInUser sysAdmin = createUserWithRole(systemAdminRoleId);
        LoggedInUser opsUser = createUserWithRole(operationsRoleId);

        try {
            jdbc.update("DELETE FROM shared.system_setting WHERE key = ?", OPS_UPGRADE_KEY);
            removeGrants(systemAdminRoleId,
                    Permissions.SUPPORT_VIEW,
                    Permissions.SUPPORT_MODIFY,
                    Permissions.SUPPORT_MANAGE,
                    Permissions.REPORT_VIEW,
                    Permissions.REPORT_EXPORT,
                    Permissions.REPORT_MANAGE);
            removeGrants(operationsRoleId,
                    Permissions.SUPPORT_VIEW,
                    Permissions.SUPPORT_MODIFY,
                    Permissions.REPORT_VIEW);
            jdbc.update("""
                    DELETE FROM identity.user_permission
                    WHERE permission_id IN (SELECT id FROM identity.permission WHERE code IN (?, ?))
                    """, Permissions.SUPPORT_MANAGE, Permissions.REPORT_MANAGE);
            jdbc.update("""
                    DELETE FROM identity.role_permission
                    WHERE permission_id IN (SELECT id FROM identity.permission WHERE code IN (?, ?))
                    """, Permissions.SUPPORT_MANAGE, Permissions.REPORT_MANAGE);
            jdbc.update(
                    "DELETE FROM identity.permission WHERE code IN (?, ?)",
                    Permissions.SUPPORT_MANAGE,
                    Permissions.REPORT_MANAGE);
            authzSnapshotService.evict(sysAdmin.userId());
            authzSnapshotService.evict(opsUser.userId());

            Set<String> sysPermsBefore = fetchMePermissions(sysAdmin.cookie());
            Set<String> opsPermsBefore = fetchMePermissions(opsUser.cookie());
            assertThat(sysPermsBefore).doesNotContain(
                    Permissions.SUPPORT_VIEW,
                    Permissions.SUPPORT_MODIFY,
                    Permissions.SUPPORT_MANAGE,
                    Permissions.REPORT_VIEW,
                    Permissions.REPORT_EXPORT,
                    Permissions.REPORT_MANAGE);
            assertThat(opsPermsBefore).doesNotContain(
                    Permissions.SUPPORT_VIEW,
                    Permissions.SUPPORT_MODIFY,
                    Permissions.REPORT_VIEW);
            mockMvc.perform(get("/api/v1/admin/operations/entries").cookie(opsUser.cookie()))
                    .andExpect(status().isForbidden());

            catalogSync.sync();

            Set<String> sysPermsAfter = fetchMePermissions(sysAdmin.cookie());
            Set<String> opsPermsAfter = fetchMePermissions(opsUser.cookie());
            assertThat(sysPermsAfter).contains(
                    Permissions.SUPPORT_VIEW,
                    Permissions.SUPPORT_MODIFY,
                    Permissions.SUPPORT_MANAGE,
                    Permissions.REPORT_VIEW,
                    Permissions.REPORT_EXPORT,
                    Permissions.REPORT_MANAGE);
            assertThat(opsPermsAfter)
                    .contains(Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY, Permissions.REPORT_VIEW)
                    .doesNotContain(Permissions.SUPPORT_MANAGE, Permissions.REPORT_EXPORT, Permissions.REPORT_MANAGE);

            mockMvc.perform(get("/api/v1/admin/operations/entries").cookie(opsUser.cookie()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.desk").value(false))
                    .andExpect(jsonPath("$.reports").value(false))
                    .andExpect(jsonPath("$.journal").value(false));
            assertThat(access.queues(opsUser.session(), QueueAction.VIEW)).isEmpty();
            assertThat(access.reportGroups(opsUser.session())).isEmpty();

            removeGrants(systemAdminRoleId, Permissions.REPORT_EXPORT);
            authzSnapshotService.evictByRole(systemAdminRoleId);
            catalogSync.sync();
            assertThat(fetchMePermissions(sysAdmin.cookie())).doesNotContain(Permissions.REPORT_EXPORT);
        } finally {
            restoreGrants(systemAdminRoleId,
                    Permissions.SUPPORT_VIEW,
                    Permissions.SUPPORT_MODIFY,
                    Permissions.SUPPORT_MANAGE,
                    Permissions.REPORT_VIEW,
                    Permissions.REPORT_EXPORT,
                    Permissions.REPORT_MANAGE);
            restoreGrants(operationsRoleId,
                    Permissions.SUPPORT_VIEW,
                    Permissions.SUPPORT_MODIFY,
                    Permissions.REPORT_VIEW);
            jdbc.update("DELETE FROM shared.system_setting WHERE key = ?", OPS_UPGRADE_KEY);
            catalogSync.sync();
            authzSnapshotService.evictByRole(systemAdminRoleId);
            authzSnapshotService.evictByRole(operationsRoleId);
        }
    }

    private LoggedInUser createUserWithRole(UUID roleId) throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String username = "refresh." + suffix;
        UUID userId = keycloak.createUser(new vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient.CreateUserCommand(
                username, null, "Refresh", "User", "Valid@1234", true, false, true));
        jdbc.update("""
                INSERT INTO identity.user_account (id, code, username, username_normalized, full_name, source, status)
                VALUES (?, ?, ?, ?, 'Refresh User', 1, 2)
                """, userId, "R-" + suffix, username, username.toLowerCase(Locale.ROOT));
        jdbc.update("INSERT INTO identity.user_role (user_id, role_id) VALUES (?, ?)", userId, roleId);

        var response = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"" + username + "\",\"password\":\"Valid@1234\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        Cookie at = response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
        String sid = JWTParser.parse(at.getValue()).getJWTClaimsSet().getStringClaim("sid");
        return new LoggedInUser(userId, at, new OperationsAccess.Session(userId, Realm.APP, sid));
    }

    private Set<String> fetchMePermissions(Cookie cookie) throws Exception {
        String body = mockMvc.perform(get("/api/v1/me").cookie(cookie))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode root = objectMapper.readTree(body);
        Set<String> perms = new HashSet<>();
        for (JsonNode node : root.path("permissions")) {
            perms.add(node.asText());
        }
        return perms;
    }

    private void removeGrants(UUID roleId, String... codes) {
        for (String code : codes) {
            jdbc.update("""
                    DELETE FROM identity.role_permission
                    WHERE role_id = ?
                      AND permission_id IN (SELECT id FROM identity.permission WHERE code = ?)
                    """, roleId, code);
        }
    }

    private void restoreGrants(UUID roleId, String... codes) {
        for (String code : codes) {
            jdbc.update("""
                    INSERT INTO identity.role_permission (role_id, permission_id, granted_at)
                    SELECT ?, p.id, now()
                    FROM identity.permission p
                    WHERE p.code = ?
                      AND NOT EXISTS (
                          SELECT 1 FROM identity.role_permission rp
                          WHERE rp.role_id = ? AND rp.permission_id = p.id
                      )
                    """, roleId, code, roleId);
        }
    }

    private record LoggedInUser(UUID userId, Cookie cookie, OperationsAccess.Session session) {}
}
