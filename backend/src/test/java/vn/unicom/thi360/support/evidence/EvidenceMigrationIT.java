package vn.unicom.thi360.support.evidence;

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

@Testcontainers
class EvidenceMigrationIT {
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void emptyOrUpgradedDatabaseAppliesEvidenceAfterIntake(boolean upgrade) {
        var source =
                new DriverManagerDataSource(
                        PublishedExamSetSupport.createDatabase(
                                PG, upgrade ? "file_upgrade" : "file_clean"),
                        PG.getUsername(),
                        PG.getPassword());
        var cfg =
                Flyway.configure()
                        .dataSource(source)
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
                                "reporting")
                        .placeholders(Map.of("auditAppRole", PG.getUsername()));
        var db = new JdbcTemplate(source);
        if (upgrade) {
            cfg.target("202612031105").load().migrate();
            assertThat(
                            db.queryForObject(
                                    "SELECT to_regclass('support.evidence')::text", String.class))
                    .isNull();
        }
        var flyway = cfg.target("latest").load();
        flyway.migrate();
        assertThat(
                        db.queryForList(
                                "SELECT tablename FROM pg_tables WHERE schemaname='support'",
                                String.class))
                .contains("evidence", "evidence_hold", "evidence_erasure", "message_file");
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        flyway.validate();
    }
}
