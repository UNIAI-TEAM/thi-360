package vn.unicom.thi360.support.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import vn.unicom.thi360.support.PublishedExamSetSupport;

import java.util.Map;
import java.util.UUID;

@Testcontainers
class SupportFlowMigrationIT {
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void migratesCleanAndPreservesExistingReceipts(boolean upgrade) {
        var ds =
                new DriverManagerDataSource(
                        PublishedExamSetSupport.createDatabase(
                                PG, upgrade ? "flow_upgrade" : "flow_clean"),
                        PG.getUsername(),
                        PG.getPassword());
        var cfg =
                Flyway.configure()
                        .dataSource(ds)
                        .outOfOrder(false)
                        .defaultSchema("shared")
                        .schemas(
                                "shared",
                                "identity",
                                "catalog",
                                "audit",
                                "classroom",
                                "questionbank",
                                "exam",
                                "commerce",
                                "attempt",
                                "support",
                                "reporting",
                                "ai")
                        .placeholders(Map.of("auditAppRole", PG.getUsername()));
        var jdbc = new JdbcTemplate(ds);
        UUID id = UUID.randomUUID();
        if (upgrade) {
            cfg.target("202612031108").load().migrate();
            jdbc.update(
                    """
INSERT INTO support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,received_at)
VALUES(?,?,'old-ticket',decode('00','hex'),?,'OTHER','ANDROID','2026-01-01T03:00:00Z')
""",
                    id,
                    UUID.randomUUID(),
                    UUID.randomUUID());
        }
        var flyway = cfg.target("latest").load();
        flyway.migrate();
        flyway.validate();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support.workflow_change", Long.class))
                .isZero();
        if (upgrade) {
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM support.ticket WHERE id=? AND"
                                        + " received_at='2026-01-01T03:00:00Z' AND scope_version=0"
                                        + " AND version=0 AND assignee_id IS NULL",
                                    Long.class,
                                    id))
                    .isEqualTo(1L);
        }
    }
}
