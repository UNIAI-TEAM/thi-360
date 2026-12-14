package vn.unicom.thi360.identity.opsscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jwt.JWTParser;
import jakarta.servlet.http.Cookie;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ActorRef;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;

abstract class OpsScopeTestSupport extends AbstractKeycloakIntegrationTest {

    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected KeycloakIdentityClient keycloak;
    @Autowired protected OperationsAccess access;
    @Autowired protected OperationsScopeAdministration scopeAdmin;
    @Autowired protected SessionStore sessions;

    protected record StaffUser(UUID id, String username, UUID roleId, Cookie cookie, ActorRef actorRef) {}

    protected void ensureSupportGroupTable() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS identity.support_group (
                    id uuid PRIMARY KEY,
                    name_vi text NOT NULL CHECK (char_length(btrim(name_vi)) BETWEEN 1 AND 80),
                    name_en text NOT NULL CHECK (char_length(btrim(name_en)) BETWEEN 1 AND 80),
                    name_vi_norm text NOT NULL CHECK (btrim(name_vi_norm) <> ''),
                    name_en_norm text NOT NULL CHECK (btrim(name_en_norm) <> ''),
                    status text NOT NULL CHECK (status IN ('ACTIVE', 'INACTIVE')),
                    intake boolean NOT NULL DEFAULT false,
                    version int NOT NULL DEFAULT 0 CHECK (version >= 0),
                    created_at timestamptz NOT NULL DEFAULT now(),
                    created_by uuid,
                    updated_at timestamptz NOT NULL DEFAULT now(),
                    updated_by uuid,
                    CONSTRAINT uq_support_group_name_vi_norm UNIQUE (name_vi_norm),
                    CONSTRAINT uq_support_group_name_en_norm UNIQUE (name_en_norm),
                    CHECK (NOT intake OR status = 'ACTIVE')
                )
                """);
    }

    protected UUID createSupportGroup(String nameVi, String nameEn, boolean active) {
        ensureSupportGroupTable();
        UUID id = UUID.randomUUID();
        String suffix = id.toString().substring(0, 8);
        String uniqueVi = nameVi + " " + suffix;
        String uniqueEn = nameEn + " " + suffix;
        return insertSupportGroupExact(id, uniqueVi, uniqueEn, active);
    }

    protected UUID insertSupportGroupExact(UUID id, String nameVi, String nameEn, boolean active) {
        ensureSupportGroupTable();
        jdbc.update("""
                INSERT INTO identity.support_group (id, name_vi, name_en, name_vi_norm, name_en_norm, status, intake)
                VALUES (?, ?, ?, ?, ?, ?, false)
                """,
                id,
                nameVi,
                nameEn,
                nameVi.strip().toLowerCase(Locale.ROOT),
                nameEn.strip().toLowerCase(Locale.ROOT),
                active ? "ACTIVE" : "INACTIVE");
        return id;
    }

    protected ActorRef loginPlatformAdmin() throws Exception {
        var response = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"platform\",\"password\":\"" + TEST_PLATFORM_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        Cookie at = response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
        var claims = JWTParser.parse(at.getValue()).getJWTClaimsSet();
        return new ActorRef(
                Realm.MASTER,
                UUID.fromString(claims.getSubject()),
                "platform",
                claims.getStringClaim("sid"));
    }

    protected StaffUser createStaff(String... permissionCodes) throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String username = "ops." + suffix;
        UUID userId = keycloak.createUser(new KeycloakIdentityClient.CreateUserCommand(
                username, null, "Ops", "Staff", "Valid@1234", true, false, true));
        jdbc.update("""
                INSERT INTO identity.user_account (id, code, username, username_normalized, full_name, source, status)
                VALUES (?, ?, ?, ?, 'Ops Staff', 1, 2)
                """, userId, "U-" + suffix, username, username.toLowerCase(Locale.ROOT));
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
        Cookie at = response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
        String sid = JWTParser.parse(at.getValue()).getJWTClaimsSet().getStringClaim("sid");
        return new StaffUser(userId, username, roleId, at, new ActorRef(Realm.APP, userId, username, sid));
    }

    protected UUID insertAppUser(int status, boolean deleted) {
        UUID userId = UUID.randomUUID();
        String suffix = userId.toString().substring(0, 8);
        String username = "target." + suffix;
        jdbc.update("""
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, source, status, deleted_at)
                VALUES (?, ?, ?, ?, 'Target User', 1, ?, CASE WHEN ? THEN now() ELSE NULL END)
                """, userId, "T-" + suffix, username, username.toLowerCase(Locale.ROOT), status, deleted);
        return userId;
    }

    protected void insertRawGrant(UUID principalId, String kind, String groupKey) {
        jdbc.update("""
                INSERT INTO identity.ops_group_grant (realm, principal_id, kind, group_key)
                VALUES ('APP', ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, principalId, kind, groupKey);
    }

    private static int ipCounter = 10;

    protected static synchronized String freshIp() {
        int value = ++ipCounter;
        return "10.220." + ((value / 250) % 250) + "." + ((value % 250) + 1);
    }
}
