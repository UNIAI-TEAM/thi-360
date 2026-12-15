package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.application.PermissionCatalogSync;
import vn.unicom.thi360.identity.spi.Permissions;

class OpsScopeUpgradeIT extends AbstractIntegrationTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired PermissionCatalogSync catalog;
    @Autowired EntityManager entityManager;
    @Autowired Flyway flyway;

    @Test
    void productionOrderUpgradeKeepsStoredRoleGrants() {
        String database = "ops_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE DATABASE " + database);
        try {
            String url = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + database);
            var db = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
            var config = Flyway.configure().dataSource(db).defaultSchema("shared")
                    .schemas(flyway.getConfiguration().getSchemas()).locations("classpath:db/migration")
                    .placeholders(flyway.getConfiguration().getPlaceholders()).outOfOrder(false);
            config.target("202612012326").load().migrate();
            var isolated = new JdbcTemplate(db);
            UUID permission = UUID.randomUUID();
            isolated.update("""
                    INSERT INTO identity.permission(id,code,bit_index,scope,name,group_code)
                    VALUES (?, 'USER.VIEW', 0, 1, 'View', 'USER')
                    """, permission);
            isolated.update("""
                    INSERT INTO identity.role_permission(role_id,permission_id)
                    SELECT id,? FROM identity.role WHERE code_normalized = 'operations'
                    """, permission);
            String grants = "SELECT role_id,permission_id,granted_by,granted_at FROM identity.role_permission";
            var before = isolated.queryForList(grants);
            assertThat(before).isNotEmpty();
            var upgrade = config.target("latest").load();
            upgrade.migrate();
            assertThat(isolated.queryForList("""
                    SELECT version FROM shared.flyway_schema_history
                    WHERE version IN ('202612031101','202612031102') AND success ORDER BY installed_rank
                    """, String.class)).containsExactly("202612031101", "202612031102");
            assertThat(isolated.queryForList(grants)).containsExactlyInAnyOrderElementsOf(before);
            assertThat(upgrade.migrate().migrationsExecuted).isZero();
        } finally {
            jdbc.execute("DROP DATABASE " + database + " WITH (FORCE)");
        }
    }

    @Test
    @Transactional
    void upgradeKeepsExistingCustomizationsAndGrantsOperationsDefaultsOnce() {
        jdbc.update("DELETE FROM shared.system_setting WHERE key = 'identity.permission_upgrade.ops_defaults'");
        jdbc.update("DELETE FROM identity.user_permission WHERE permission_id IN "
                + "(SELECT id FROM identity.permission WHERE bit_index IN (27, 28, 29, 30, 35, 36))");
        jdbc.update("DELETE FROM identity.role_permission WHERE permission_id IN "
                + "(SELECT id FROM identity.permission WHERE bit_index IN (27, 28, 29, 30, 35, 36))");
        jdbc.update("DELETE FROM identity.permission WHERE bit_index IN (35, 36)");
        // Emptied system role on an installed catalog must not regain non-R-8 permissions.
        jdbc.update("DELETE FROM identity.role_permission WHERE role_id IN "
                + "(SELECT id FROM identity.role WHERE code_normalized = 'system_admin')");
        jdbc.update("""
                DELETE FROM identity.role_permission WHERE role_id IN
                  (SELECT id FROM identity.role WHERE code_normalized = 'operations')
                AND permission_id IN (SELECT id FROM identity.permission WHERE code = 'ORDER.RECOVER')
                """);
        List<Map<String, Object>> oldGrants = grants();
        assertThat(oldGrants).isNotEmpty();
        List<Map<String, Object>> oldCatalog = legacyCatalog();

        catalog.sync();
        entityManager.flush();

        assertThat(legacyCatalog()).containsExactlyElementsOf(oldCatalog);
        assertThat(jdbc.queryForList("""
                SELECT code FROM identity.permission WHERE bit_index IN (27, 28, 29, 30, 35, 36) ORDER BY bit_index
                """, String.class))
                .containsExactly("SUPPORT.VIEW", "SUPPORT.MODIFY", "REPORT.VIEW", "REPORT.EXPORT", "SUPPORT.MANAGE", "REPORT.MANAGE");

        List<Map<String, Object>> afterFirstSync = grants();
        assertThat(afterFirstSync)
                .as("existing grant rows preserved verbatim after upgrade")
                .containsAll(oldGrants);
        List<Map.Entry<String, String>> addedPairs = afterFirstSync.stream()
                .filter(row -> !oldGrants.contains(row))
                .map(row -> Map.entry((String) row.get("role"), (String) row.get("permission")))
                .toList();
        assertThat(addedPairs).containsExactlyInAnyOrder(
                Map.entry("SYSTEM_ADMIN", Permissions.SUPPORT_VIEW),
                Map.entry("SYSTEM_ADMIN", Permissions.SUPPORT_MODIFY),
                Map.entry("SYSTEM_ADMIN", Permissions.SUPPORT_MANAGE),
                Map.entry("SYSTEM_ADMIN", Permissions.REPORT_VIEW),
                Map.entry("SYSTEM_ADMIN", Permissions.REPORT_EXPORT),
                Map.entry("SYSTEM_ADMIN", Permissions.REPORT_MANAGE),
                Map.entry("OPERATIONS", Permissions.SUPPORT_VIEW),
                Map.entry("OPERATIONS", Permissions.SUPPORT_MODIFY),
                Map.entry("OPERATIONS", Permissions.REPORT_VIEW));
        assertThat(afterFirstSync).hasSize(oldGrants.size() + addedPairs.size());
        assertThat(roleCodes("system_admin")).containsExactlyInAnyOrder(
                Permissions.SUPPORT_VIEW,
                Permissions.SUPPORT_MODIFY,
                Permissions.SUPPORT_MANAGE,
                Permissions.REPORT_VIEW,
                Permissions.REPORT_EXPORT,
                Permissions.REPORT_MANAGE);
        assertThat(roleCodes("operations"))
                .contains(Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY, Permissions.REPORT_VIEW)
                .doesNotContain(Permissions.ORDER_RECOVER, Permissions.SUPPORT_MANAGE, Permissions.REPORT_EXPORT, Permissions.REPORT_MANAGE);

        catalog.sync();
        entityManager.flush();
        assertThat(grants()).as("grant rows after restart").containsExactlyElementsOf(afterFirstSync);
    }

    @Test
    @Transactional
    void freshDefaultsGrantOperationsPermissionsToAgreedRolesAndCustomGrantSurvivesRestart() {
        assertThat(roleCodes("system_admin")).contains(
                Permissions.SUPPORT_VIEW,
                Permissions.SUPPORT_MODIFY,
                Permissions.SUPPORT_MANAGE,
                Permissions.REPORT_VIEW,
                Permissions.REPORT_EXPORT,
                Permissions.REPORT_MANAGE);
        assertThat(roleCodes("operations"))
                .contains(Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY, Permissions.REPORT_VIEW)
                .doesNotContain(Permissions.SUPPORT_MANAGE, Permissions.REPORT_EXPORT, Permissions.REPORT_MANAGE);
        assertThat(roleCodes("content_admin")).doesNotContain(
                Permissions.SUPPORT_VIEW,
                Permissions.SUPPORT_MODIFY,
                Permissions.SUPPORT_MANAGE,
                Permissions.REPORT_VIEW,
                Permissions.REPORT_EXPORT,
                Permissions.REPORT_MANAGE);

        UUID roleId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO identity.role (id, code, code_normalized, name, access)
                VALUES (?, 'OPS-ACCESS-REPORT', 'ops-access-report', 'Synthetic report reader', 1)
                """, roleId);
        assertThat(jdbc.update("""
                INSERT INTO identity.role_permission (role_id, permission_id)
                SELECT ?, id FROM identity.permission WHERE code = 'REPORT.VIEW'
                """, roleId)).isOne();
        List<Map<String, Object>> expectedGrants = grants();

        catalog.sync();
        entityManager.flush();
        assertThat(grants()).containsExactlyElementsOf(expectedGrants);
    }

    private Set<String> roleCodes(String codeNormalized) {
        return Set.copyOf(jdbc.queryForList("""
                SELECT p.code
                FROM identity.role_permission rp
                JOIN identity.role r ON r.id = rp.role_id
                JOIN identity.permission p ON p.id = rp.permission_id
                WHERE r.code_normalized = ?
                """, String.class, codeNormalized));
    }

    private List<Map<String, Object>> grants() {
        return jdbc.queryForList("""
                SELECT r.code AS role, p.code AS permission, rp.granted_at, rp.granted_by
                FROM identity.role_permission rp JOIN identity.role r ON r.id = rp.role_id
                JOIN identity.permission p ON p.id = rp.permission_id ORDER BY r.code, p.code
                """);
    }

    private List<Map<String, Object>> legacyCatalog() {
        return jdbc.queryForList("""
                SELECT id, code, bit_index FROM identity.permission WHERE bit_index < 27 ORDER BY bit_index
                """);
    }
}
