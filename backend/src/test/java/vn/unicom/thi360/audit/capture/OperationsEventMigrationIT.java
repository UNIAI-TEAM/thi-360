package vn.unicom.thi360.audit.capture;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import vn.unicom.thi360.AbstractIntegrationTest;

class OperationsEventMigrationIT extends AbstractIntegrationTest {
    @Autowired JdbcTemplate admin;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void installAndUpgradeWithOrderedMigrations(boolean upgrade) {
        String database = "event_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE DATABASE " + database);
        var source = new SimpleDriverDataSource(new org.postgresql.Driver(),
                "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database,
                POSTGRES.getUsername(), POSTGRES.getPassword());
        var jdbc = new JdbcTemplate(source);
        var settings = Flyway.configure().dataSource(source).defaultSchema("shared")
                .schemas("shared", "identity", "catalog", "audit", "classroom", "questionbank", "exam",
                        "commerce", "attempt", "support", "reporting")
                .locations("classpath:db/migration").placeholders(Map.of("auditAppRole", POSTGRES.getUsername()))
                .outOfOrder(false);
        UUID legacy = UUID.randomUUID();
        if (upgrade) {
            var prior = java.util.Arrays.stream(settings.load().info().all())
                    .map(info -> info.getVersion()).filter(java.util.Objects::nonNull)
                    .filter(v -> v.compareTo(org.flywaydb.core.api.MigrationVersion.fromVersion("202612031101")) < 0)
                    .max(org.flywaydb.core.api.MigrationVersion::compareTo).orElseThrow();
            settings.target(prior).load().migrate();
            jdbc.update("""
                    INSERT INTO audit.audit_event(id,module,action,before,outcome,actor_type)
                    VALUES (?,'identity','LEGACY','{"email":"legacy@example.test"}'::jsonb,1,1)
                    """, legacy);
            settings.target("202612031102").load().migrate();
            assertThat(jdbc.queryForList("""
                    SELECT version FROM shared.flyway_schema_history WHERE version >= '202612031101'
                    AND success ORDER BY installed_rank
                    """, String.class)).containsExactly("202612031101", "202612031102");
        }
        var flyway = settings.target("latest").load();
        flyway.migrate();
        flyway.validate();
        assertThat(jdbc.queryForList("""
                SELECT version FROM shared.flyway_schema_history WHERE version IN
                ('202612031101','202612031102','202612031103','202612031104')
                AND success ORDER BY installed_rank
                """, String.class)).containsExactly("202612031101", "202612031102", "202612031103", "202612031104");
        if (upgrade) {
            assertThat(jdbc.queryForObject("SELECT before->>'email' FROM audit.audit_event WHERE id=?",
                    String.class, legacy)).isEqualTo("legacy@example.test");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.operation_transition", Long.class)).isZero();
        }
    }
}
