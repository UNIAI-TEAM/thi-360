package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

import vn.unicom.thi360.support.PublishedExamSetSupport;

import java.util.Map;
import java.util.UUID;

@Testcontainers
class RefundCreditUpgradeIT {
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void cleanMigrationsInstallClockBeforeCreditWithoutEvidence() {
        verifyOrderedUpgrade(false);
    }

    @Test
    void existingRecordedRefundDoesNotAcquireCreditEvidenceOnUpgrade() {
        verifyOrderedUpgrade(true);
    }

    private void verifyOrderedUpgrade(boolean populated) {
        var ds =
                new DriverManagerDataSource(
                        PublishedExamSetSupport.createDatabase(PG, populated ? "flow_credit_upgrade" : "flow_credit_clean"),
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
                                "reporting")
                        .placeholders(Map.of("auditAppRole", PG.getUsername()));
        var db = new JdbcTemplate(ds);
        RefundCreditFixture.Source historical = null;
        java.util.List<UUID> ledger = java.util.List.of();
        if (populated) {
            cfg.target("202612031112.1").load().migrate();
            historical = RefundCreditFixture.recordedRefund(db, UUID.randomUUID());
            ledger = db.queryForList("SELECT id FROM commerce.money_transition WHERE refund_id=?",
                    UUID.class, historical.refund());
            assertThat(ledger).hasSize(1);
        }
        var clocks = cfg.target("202612031112.2").load();
        clocks.migrate();
        clocks.validate();
        assertThat(db.queryForObject("SELECT count(*) FROM support.refund_clock_evidence", Integer.class)).isZero();
        assertThat(db.queryForObject("SELECT to_regclass('commerce.refund_credit_verification') IS NULL", Boolean.class)).isTrue();
        var credit = cfg.target("202612031113").load();
        credit.migrate();
        credit.validate();
        var sequence = db.queryForList("""
                SELECT version FROM shared.flyway_schema_history
                WHERE success AND version IN ('202612031112','202612031112.1','202612031112.2','202612031113')
                ORDER BY installed_rank
                """, String.class);
        assertThat(sequence).containsExactly("202612031112","202612031112.1","202612031112.2","202612031113");
        if (populated) {
            assertThat(db.queryForList("SELECT id FROM commerce.money_transition WHERE refund_id=?",
                    UUID.class, historical.refund())).isEqualTo(ledger);
        }
        assertThat(db.queryForObject("SELECT count(*) FROM support.refund_clock_evidence", Integer.class)).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM commerce.refund_credit_verification", Integer.class)).isZero();
        assertThat(credit.migrate().migrationsExecuted).isZero();
    }
}
