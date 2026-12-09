package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.domain.PermissionEntity;
import vn.unicom.thi360.identity.domain.Role;
import vn.unicom.thi360.identity.domain.RoleStatus;
import vn.unicom.thi360.identity.domain.UserAccount;
import vn.unicom.thi360.identity.domain.UserRole;
import vn.unicom.thi360.identity.domain.UserSource;
import vn.unicom.thi360.identity.domain.UserStatus;
import vn.unicom.thi360.identity.infrastructure.PermissionRepository;
import vn.unicom.thi360.identity.infrastructure.RoleRepository;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.identity.infrastructure.UserRoleRepository;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Access;

class NonAssignablePermissionIT extends AbstractIntegrationTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PermissionRepository permissionRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private UserRoleRepository userRoleRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdRoleIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID userId : createdUserIds) {
            jdbcTemplate.update("DELETE FROM identity.user_permission WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM identity.user_role WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM identity.user_account WHERE id = ?", userId);
        }
        createdUserIds.clear();
        for (UUID roleId : createdRoleIds) {
            jdbcTemplate.update("DELETE FROM identity.role_permission WHERE role_id = ?", roleId);
            jdbcTemplate.update("DELETE FROM identity.role WHERE id = ?", roleId);
        }
        createdRoleIds.clear();
    }

    @Test
    void permissionCatalogForRbacScreenExcludesNonAssignablePermissionAndPlatformAdminStillPassesGate()
            throws Exception {
        mockMvc.perform(get("/api/v1/admin/permissions").with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].code", hasItem(Permissions.USER_VIEW)))
                .andExpect(jsonPath("$[*].code", not(hasItem(Permissions.AI_CONFIG_MANAGE))));

        mockMvc.perform(get("/api/v1/admin/permissions")
                        .param("q", Permissions.AI_CONFIG_MANAGE)
                        .with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        mockMvc.perform(get("/api/v1/admin/ai/config").with(asPlatformAdmin()))
                .andExpect(status().isOk());
    }

    @Test
    void roleServiceRejectsAssigningNonAssignablePermissionOnCreateAndUpdate() throws Exception {
        String code = "NON_ASSIGN_" + suffix();
        mockMvc.perform(post("/api/v1/admin/roles")
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", code,
                                "name", "Role with AI config",
                                "access", "MANAGE",
                                "permissionCodes", List.of(Permissions.AI_CONFIG_MANAGE)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PERMISSION_NOT_ASSIGNABLE"));
        assertThat(roleRepository.findByCodeNormalized(code.toLowerCase())).isEmpty();

        Role role = createRole("NON_ASSIGN_UPD_" + suffix());
        mockMvc.perform(put("/api/v1/admin/roles/{id}/permissions", role.getId())
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "permissionCodes", List.of(Permissions.USER_VIEW, Permissions.AI_CONFIG_MANAGE)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PERMISSION_NOT_ASSIGNABLE"));

        Long rolePermCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM identity.role_permission WHERE role_id = ?",
                Long.class,
                role.getId());
        assertThat(rolePermCount).isZero();
    }

    @Test
    void userAuthzServiceRejectsDirectAssignmentOfNonAssignablePermission() throws Exception {
        UserAccount user = createManageUser("direct.nonassign." + suffix());

        mockMvc.perform(put("/api/v1/admin/users/{id}/permissions", user.getId())
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "permissionCodes", List.of(Permissions.AI_CONFIG_MANAGE),
                                "reason", "Attempt direct AI config grant"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PERMISSION_NOT_ASSIGNABLE"));

        Long userPermCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM identity.user_permission WHERE user_id = ?",
                Long.class,
                user.getId());
        assertThat(userPermCount).isZero();
    }

    @Test
    void bulkAuthzServiceRejectsNonAssignablePermissionOnPreviewAndApply() throws Exception {
        UserAccount user = createManageUser("bulk.nonassign." + suffix());
        PermissionEntity aiPerm = permissionRepository.findByCode(Permissions.AI_CONFIG_MANAGE).orElseThrow();

        String body = objectMapper.writeValueAsString(Map.of(
                "userIds", List.of(user.getId()),
                "action", "GRANT",
                "target", "PERMISSION",
                "permissionIds", List.of(aiPerm.getId()),
                "reason", "Attempt bulk AI config grant"));

        mockMvc.perform(post("/api/v1/admin/authz/bulk/preview")
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PERMISSION_NOT_ASSIGNABLE"));

        mockMvc.perform(post("/api/v1/admin/authz/bulk")
                        .with(asPlatformAdmin())
                        .header("Idempotency-Key", "nonassign-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PERMISSION_NOT_ASSIGNABLE"));

        Long userPermCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM identity.user_permission WHERE user_id = ?",
                Long.class,
                user.getId());
        assertThat(userPermCount).isZero();
    }

    private Role createRole(String code) {
        Role role = new Role(
                Ids.newId(), code, code, null, Access.MANAGE, false, RoleStatus.ACTIVE, Instant.now(), null);
        roleRepository.save(role);
        createdRoleIds.add(role.getId());
        return role;
    }

    private UserAccount createManageUser(String username) {
        UUID id = Ids.newId();
        long seq = jdbcTemplate.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        UserAccount ua = new UserAccount(
                id,
                String.format("U%06d", seq),
                username,
                "Test " + username,
                username + "@thi360.test",
                null,
                UserSource.ADMIN_CREATED,
                UserStatus.ACTIVE,
                false,
                Instant.now(),
                null);
        userAccountRepository.save(ua);
        createdUserIds.add(id);

        Role contentAdmin = roleRepository.findByCodeNormalized("content_admin").orElseThrow();
        userRoleRepository.save(new UserRole(id, contentAdmin.getId(), null, Instant.now()));
        return ua;
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
