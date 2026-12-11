package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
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
import vn.unicom.thi360.shared.security.Access;

class GraderRoleMigrationIT extends AbstractIntegrationTest {

    private static final UUID GRADER_ROLE_ID = UUID.fromString("00000000-0000-7000-8000-000000000005");
    private static final String MIGRATION_PATH = "db/migration/identity/V202612120900__grader_role.sql";

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private PermissionRepository permissionRepository;

    @Autowired
    private RolePermissionRepository rolePermissionRepository;

    @Autowired
    private PermissionCatalogSync permissionCatalogSync;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void freshDb_seedsGraderWithTwoPermissionsAndGrantsGradingManageToAdminRoles() {
        Role grader = roleRepository.findByCodeNormalized("grader").orElseThrow();
        assertThat(grader.getId()).isEqualTo(GRADER_ROLE_ID);
        assertThat(grader.getAccess()).isEqualTo(Access.MANAGE);
        assertThat(grader.isSystem()).isTrue();
        assertThat(codesOfRole("grader"))
                .containsExactlyInAnyOrder(Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY);

        PermissionEntity manage = permissionRepository.findByCode(Permissions.GRADING_MANAGE).orElseThrow();
        assertThat(manage.getBitIndex()).isEqualTo(32);

        assertThat(codesOfRole("system_admin")).contains(Permissions.GRADING_MANAGE);
        assertThat(codesOfRole("content_admin")).contains(Permissions.GRADING_MANAGE);
        assertThat(codesOfRole("operations")).doesNotContain(Permissions.GRADING_MANAGE);
        assertThat(codesOfRole("student")).doesNotContain(Permissions.GRADING_MANAGE);
    }

    @Test
    void existingInstalledDb_afterMigrationAndSync_populatesGraderAndGradingManage() throws Exception {
        String migrationSql = new ClassPathResource(MIGRATION_PATH).getContentAsString(StandardCharsets.UTF_8);

        try {
            jdbcTemplate.update("DELETE FROM identity.role_permission WHERE role_id = ?", GRADER_ROLE_ID);
            jdbcTemplate.update("DELETE FROM identity.role WHERE code_normalized = 'grader'");
            jdbcTemplate.update(
                    "DELETE FROM identity.role_permission WHERE permission_id IN"
                            + " (SELECT id FROM identity.permission WHERE code = ?)",
                    Permissions.GRADING_MANAGE);
            jdbcTemplate.update(
                    "DELETE FROM identity.permission WHERE code = ?",
                    Permissions.GRADING_MANAGE);

            assertThat(roleRepository.findByCodeNormalized("grader")).isEmpty();
            assertThat(permissionRepository.findByCode(Permissions.GRADING_MANAGE)).isEmpty();
            assertThat(permissionRepository.count()).isEqualTo(Permission.values().length - 1L);

            executeMigrationStatements(migrationSql);

            assertThat(codesOfRole("grader"))
                    .containsExactlyInAnyOrder(Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY);

            permissionCatalogSync.sync();

            assertThat(permissionRepository.findByCode(Permissions.GRADING_MANAGE))
                    .isPresent()
                    .get()
                    .extracting(PermissionEntity::getBitIndex)
                    .isEqualTo(32);
            assertThat(codesOfRole("grader"))
                    .containsExactlyInAnyOrder(Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY);
            assertThat(codesOfRole("system_admin")).contains(Permissions.GRADING_MANAGE);
            assertThat(codesOfRole("content_admin")).contains(Permissions.GRADING_MANAGE);
            assertThat(codesOfRole("operations")).doesNotContain(Permissions.GRADING_MANAGE);
            assertThat(codesOfRole("student")).doesNotContain(Permissions.GRADING_MANAGE);

            executeMigrationStatements(migrationSql);
            permissionCatalogSync.sync();
            assertThat(codesOfRole("grader"))
                    .containsExactlyInAnyOrder(Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY);
        } finally {
            executeMigrationStatements(migrationSql);
            permissionCatalogSync.sync();
        }
    }

    private void executeMigrationStatements(String sql) {
        for (String statement : sql.split(";")) {
            String trimmed = statement.trim();
            if (!trimmed.isEmpty()) {
                jdbcTemplate.execute(trimmed);
            }
        }
    }

    private Set<String> codesOfRole(String normalizedRoleCode) {
        Role role = roleRepository.findByCodeNormalized(normalizedRoleCode).orElseThrow();
        Set<UUID> permissionIds = rolePermissionRepository.findAllByIdRoleId(role.getId()).stream()
                .map(rp -> rp.getId().getPermissionId())
                .collect(Collectors.toSet());
        return permissionRepository.findAllById(permissionIds).stream()
                .map(PermissionEntity::getCode)
                .collect(Collectors.toSet());
    }
}
