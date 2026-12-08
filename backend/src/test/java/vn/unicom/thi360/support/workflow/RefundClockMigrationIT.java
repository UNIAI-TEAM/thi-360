package vn.unicom.thi360.support.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import vn.unicom.thi360.support.PublishedExamSetSupport;

import java.util.Map;
import java.util.UUID;

@Testcontainers
class RefundClockMigrationIT {
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void upgradingARecordedTechnicalEmailDoesNotCreateRefundClockEvidence() {
        var ds =
                new DriverManagerDataSource(
                        PublishedExamSetSupport.createDatabase(PG, "flow_refund_clock_upgrade"),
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
        cfg.target("202612031112.1").load().migrate();
        var db = new JdbcTemplate(ds);
        var ticket = UUID.randomUUID();
        var actor = UUID.randomUUID();
        var queue = UUID.randomUUID();
        var change = UUID.randomUUID();
        db.update(
                "INSERT INTO"
                    + " support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,version,received_at)"
                    + " VALUES(?,?,'fixture',decode('00','hex'),?,'OTHER','WEB',1,now())",
                ticket,
                actor,
                queue);
        db.update(
                "INSERT INTO"
                    + " support.workflow_change(id,ticket_id,ticket_version,scope_version,action,occurred_at,actor_id,actor_realm,queue_id)"
                    + " VALUES(?,?,1,0,'CHANNEL_RECEIPT',now(),?,'APP',?)",
                change,
                ticket,
                actor,
                queue);
        db.update(
                "INSERT INTO"
                    + " support.channel_receipt(id,ticket_id,channel,source_reference,received_at,due_at,rule_version)"
                    + " VALUES(?,?,'EMAIL','fixture',now(),now()+interval '1"
                    + " day','TECHNICAL_24_WEEKDAY_V1')",
                change,
                ticket);
        var flyway = cfg.target("202612031112.2").load();
        flyway.migrate();
        flyway.validate();
        assertThat(
                        db.queryForObject(
                                "SELECT count(*) FROM support.refund_clock_evidence", Long.class))
                .isZero();
        assertThat(
                        db.queryForObject(
                                "SELECT id FROM support.channel_receipt WHERE ticket_id=?",
                                UUID.class,
                                ticket))
                .isEqualTo(change);
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }
}
