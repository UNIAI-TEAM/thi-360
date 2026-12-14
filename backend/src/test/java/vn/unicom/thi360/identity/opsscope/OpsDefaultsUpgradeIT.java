package vn.unicom.thi360.identity.opsscope;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.application.PermissionCatalogSync;
import vn.unicom.thi360.identity.domain.PermissionEntity;
import vn.unicom.thi360.identity.domain.Role;
import vn.unicom.thi360.identity.infrastructure.PermissionRepository;
import vn.unicom.thi360.identity.infrastructure.RolePermissionRepository;
import vn.unicom.thi360.identity.infrastructure.RoleRepository;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.identity.spi.Permissions;

class OpsDefaultsUpgradeIT extends AbstractIntegrationTest {

    private static final String OPS_UPGRADE_KEY = "identity.permission_upgrade.ops_defaults";

    @Autowired private PermissionCatalogSync catalogSync;
    @Autowired private PermissionRepository permissionRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void freshDbSeedsExpectedOperationsDefaultsForAllSystemRoles() {
        assertThat(codesOfRole("system_admin"))
                .hasSize(35)
                .contains(
                        Permissions.SUPPORT_VIEW,
                        Permissions.SUPPORT_MODIFY,
                        Permissions.SUPPORT_MANAGE,
                        Permissions.REPORT_VIEW,
                        Permissions.REPORT_EXPORT);
        assertThat(codesOfRole("operations"))
                .hasSize(16)
                .contains(Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY, Permissions.REPORT_VIEW)
                .doesNotContain(Permissions.SUPPORT_MANAGE, Permissions.REPORT_EXPORT);
        assertThat(codesOfRole("content_admin"))
                .hasSize(11)
                .doesNotContain(
                        Permissions.SUPPORT_VIEW,
                        Permissions.SUPPORT_MODIFY,
                        Permissions.SUPPORT_MANAGE,
                        Permissions.REPORT_VIEW,
                        Permissions.REPORT_EXPORT);
        assertThat(codesOfRole("grader")).containsExactlyInAnyOrder(Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY);
        assertThat(codesOfRole("student")).isEmpty();
    }

    @Test
    void upgradeWithoutMarkerGrantsOpsDefaultsOncePreservesCustomizationsAndNeverRegrantsRemovedPermissions()
            throws Exception {
        UUID systemAdminId = roleId("system_admin");
        UUID operationsId = roleId("operations");
        UUID contentAdminId = roleId("content_admin");
        Set<String> contentBefore = codesOfRole("content_admin");

        try {
            jdbc.update("DELETE FROM shared.system_setting WHERE key = ?", OPS_UPGRADE_KEY);
            removeGrants(systemAdminId,
                    Permissions.SUPPORT_VIEW,
                    Permissions.SUPPORT_MODIFY,
                    Permissions.SUPPORT_MANAGE,
                    Permissions.REPORT_VIEW,
                    Permissions.REPORT_EXPORT,
                    Permissions.CLASS_MODIFY);
            removeGrants(operationsId,
                    Permissions.SUPPORT_VIEW,
                    Permissions.SUPPORT_MODIFY,
                    Permissions.REPORT_VIEW);
            jdbc.update("""
                    DELETE FROM identity.user_permission
                    WHERE permission_id IN (SELECT id FROM identity.permission WHERE code = ?)
                    """, Permissions.SUPPORT_MANAGE);
            jdbc.update("""
                    DELETE FROM identity.role_permission
                    WHERE permission_id IN (SELECT id FROM identity.permission WHERE code = ?)
                    """, Permissions.SUPPORT_MANAGE);
            jdbc.update("DELETE FROM identity.permission WHERE code = ?", Permissions.SUPPORT_MANAGE);
            addGrant(operationsId, Permissions.AUDIT_VIEW);

            catalogSync.sync();

            PermissionEntity supportManage = permissionRepository.findByCode(Permissions.SUPPORT_MANAGE).orElseThrow();
            assertThat(supportManage.getBitIndex()).isEqualTo(Permission.SUPPORT_MANAGE.bitIndex());

            assertThat(codesOfRole("system_admin"))
                    .contains(
                            Permissions.SUPPORT_VIEW,
                            Permissions.SUPPORT_MODIFY,
                            Permissions.SUPPORT_MANAGE,
                            Permissions.REPORT_VIEW,
                            Permissions.REPORT_EXPORT)
                    .doesNotContain(Permissions.CLASS_MODIFY);
            assertThat(codesOfRole("operations"))
                    .contains(
                            Permissions.SUPPORT_VIEW,
                            Permissions.SUPPORT_MODIFY,
                            Permissions.REPORT_VIEW,
                            Permissions.AUDIT_VIEW)
                    .doesNotContain(Permissions.SUPPORT_MANAGE, Permissions.REPORT_EXPORT);
            assertThat(codesOfRole("content_admin")).containsExactlyInAnyOrderElementsOf(contentBefore);

            String markerJson = jdbc.queryForObject(
                    "SELECT value::text FROM shared.system_setting WHERE key = ?",
                    String.class,
                    OPS_UPGRADE_KEY);
            JsonNode marker = objectMapper.readTree(markerJson);
            assertThat(marker.get("applied").asBoolean()).isTrue();
            assertThat(marker.get("outcome").asText()).isEqualTo("applied");
            assertThat(marker.get("granted").asInt()).isEqualTo(7);

            removeGrants(systemAdminId, Permissions.REPORT_EXPORT, Permissions.SUPPORT_MANAGE);
            catalogSync.sync();

            assertThat(codesOfRole("system_admin"))
                    .doesNotContain(Permissions.REPORT_EXPORT, Permissions.SUPPORT_MANAGE);
            assertThat(codesOfRole("operations")).contains(Permissions.AUDIT_VIEW);
        } finally {
            removeGrants(operationsId, Permissions.AUDIT_VIEW);
            restoreGrants(systemAdminId,
                    Permissions.SUPPORT_VIEW,
                    Permissions.SUPPORT_MODIFY,
                    Permissions.SUPPORT_MANAGE,
                    Permissions.REPORT_VIEW,
                    Permissions.REPORT_EXPORT,
                    Permissions.CLASS_MODIFY);
            restoreGrants(operationsId,
                    Permissions.SUPPORT_VIEW,
                    Permissions.SUPPORT_MODIFY,
                    Permissions.REPORT_VIEW);
            restoreGrants(contentAdminId, contentBefore.toArray(String[]::new));
            jdbc.update("DELETE FROM shared.system_setting WHERE key = ?", OPS_UPGRADE_KEY);
            catalogSync.sync();
        }
    }

    @Test
    void existingMarkerPreventsRegrantingRemovedOperationsPermissions() {
        UUID operationsId = roleId("operations");
        try {
            catalogSync.sync();
            removeGrants(operationsId, Permissions.REPORT_VIEW);

            catalogSync.sync();

            assertThat(codesOfRole("operations")).doesNotContain(Permissions.REPORT_VIEW);
        } finally {
            restoreGrants(operationsId, Permissions.REPORT_VIEW);
        }
    }

    private UUID roleId(String codeNormalized) {
        Role role = roleRepository.findByCodeNormalized(codeNormalized).orElseThrow();
        return role.getId();
    }

    private Set<String> codesOfRole(String codeNormalized) {
        UUID id = roleId(codeNormalized);
        Set<UUID> permIds = rolePermissionRepository.findAllByIdRoleId(id).stream()
                .map(rp -> rp.getId().getPermissionId())
                .collect(Collectors.toSet());
        return permissionRepository.findAllById(permIds).stream()
                .map(PermissionEntity::getCode)
                .collect(Collectors.toSet());
    }

    private void addGrant(UUID roleId, String code) {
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
            addGrant(roleId, code);
        }
    }
}
