package vn.unicom.thi360.support.intake;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

import vn.unicom.thi360.support.PublishedExamSetSupport;

import java.util.Map;

@Testcontainers
class SupportMigrationIT {
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void installsSupportTablesOnceInProductionOrder(boolean upgrade) {
        var ds =
                new DriverManagerDataSource(
                        PublishedExamSetSupport.createDatabase(
                                PG, upgrade ? "support_upgrade" : "support_clean"),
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
        if (upgrade) {
            cfg.target("202612031104").load().migrate();
            assertThat(
                            jdbc.queryForObject(
                                    "select to_regclass('support.ticket')::text", String.class))
                    .isNull();
        }
        var flyway = cfg.target("latest").load();
        flyway.migrate();
        assertThat(
                        jdbc.queryForList(
                                "select tablename from pg_tables where schemaname='support'",
                                String.class))
                .contains("ticket", "message", "message_file");
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        flyway.validate();
    }
}
