package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import vn.unicom.thi360.support.PublishedExamSetSupport;

@Testcontainers
class RemoveOpsDelegationMigrationIT {
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void cleanMigrationRemovesDelegationAndInstallsManualRefundCreditSchema() {
        var ds = new DriverManagerDataSource(
                PublishedExamSetSupport.createDatabase(PG, "x7_clean"),
                PG.getUsername(),
                PG.getPassword());
        var flyway = configure(ds).load();
        flyway.migrate();
        flyway.validate();

        var db = new JdbcTemplate(ds);
        assertPostMigrationSchema(db);
        assertSelfApprovalRejectedByDatabase(db);
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }

    @Test
    void upgradeFromPreviousMigrationDropsDelegationAndPreservesExistingRefundVerification() {
        var ds = new DriverManagerDataSource(
                PublishedExamSetSupport.createDatabase(PG, "x7_upgrade"),
                PG.getUsername(),
                PG.getPassword());
        var db = new JdbcTemplate(ds);

        var pre = configure(ds).target("202612150340").load();
        pre.migrate();

        assertThat(db.queryForObject("SELECT to_regclass('support.business_calendar_year') IS NOT NULL", Boolean.class))
                .isTrue();
        assertThat(db.queryForObject("SELECT to_regclass('identity.ops_delegation') IS NOT NULL", Boolean.class))
                .isTrue();

        UUID makerId = UUID.randomUUID();
        UUID reviewerId = UUID.randomUUID();
        UUID correctionId = UUID.randomUUID();
        db.update("""
                INSERT INTO attempt.score_correction(
                    id, question_id, issued_question_version, rule_version, evidence_id,
                    maker_id, maker_realm, created_at, state, version, rule_digest,
                    decided_at, reviewer_id, reviewer_realm, delegation_id, delegation_version, reviewer_session)
                VALUES (?, ?, 1, 2, ?, ?, 'APP', now(), 'APPROVED', 2, repeat('a', 64),
                        now(), ?, 'APP', ?, 1, 'sess-pre')
                """, correctionId, UUID.randomUUID(), UUID.randomUUID(), makerId, reviewerId, UUID.randomUUID());

        var src = RefundCreditFixture.recordedRefund(db, makerId);
        UUID legacyDocId = UUID.randomUUID();
        // 2020-12-15T18:00:00Z == 2020-12-16 01:00:00+07:00 -> Vietnam date must be 2020-12-16.
        Instant effectiveAt = Instant.parse("2020-12-15T18:00:00Z");
        Instant verifiedAt = Instant.parse("2020-12-16T02:00:00Z");
        db.update("""
                INSERT INTO commerce.refund_credit_verification(
                    refund_id, decision_id, payment_id, order_id, approval_revision,
                    document_id, effective_at, verified_at, verifier_id, verifier_realm)
                VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, 'APP')
                """,
                src.refund(), src.decision(), src.payment(), src.order(),
                legacyDocId, Timestamp.from(effectiveAt), Timestamp.from(verifiedAt), reviewerId);

        var upgraded = configure(ds).load();
        upgraded.migrate();
        upgraded.validate();

        assertPostMigrationSchema(db);
        assertSelfApprovalRejectedByDatabase(db);

        assertThat(db.queryForMap(
                "SELECT state, reviewer_id, reviewer_session FROM attempt.score_correction WHERE id = ?",
                correctionId))
                .containsEntry("state", "APPROVED")
                .containsEntry("reviewer_id", reviewerId)
                .containsEntry("reviewer_session", "sess-pre");

        var verification = db.queryForMap(
                "SELECT document_id, effective_date FROM commerce.refund_credit_verification WHERE refund_id = ?",
                src.refund());
        assertThat(verification.get("document_id")).isEqualTo(legacyDocId.toString());
        assertThat(((java.sql.Date) verification.get("effective_date")).toLocalDate())
                .isEqualTo(LocalDate.of(2020, 12, 16));

        var src2 = RefundCreditFixture.recordedRefund(db, makerId);
        db.update("""
                INSERT INTO commerce.refund_credit_verification(
                    refund_id, decision_id, payment_id, order_id, approval_revision,
                    document_id, effective_date, verified_at, verifier_id, verifier_realm)
                VALUES (?, ?, ?, ?, 1, 'VCB-SAME-DAY/01', DATE '2020-12-16', '2020-12-15 17:05:00+00', ?, 'APP')
                """, src2.refund(), src2.decision(), src2.payment(), src2.order(), reviewerId);

        var src3 = RefundCreditFixture.recordedRefund(db, makerId);
        assertThatThrownBy(() -> db.update("""
                INSERT INTO commerce.refund_credit_verification(
                    refund_id, decision_id, payment_id, order_id, approval_revision,
                    document_id, effective_date, verified_at, verifier_id, verifier_realm)
                VALUES (?, ?, ?, ?, 1, '   ', DATE '2020-12-16', '2020-12-16 05:00:00+00', ?, 'APP')
                """, src3.refund(), src3.decision(), src3.payment(), src3.order(), reviewerId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("""
                INSERT INTO commerce.refund_credit_verification(
                    refund_id, decision_id, payment_id, order_id, approval_revision,
                    document_id, effective_date, verified_at, verifier_id, verifier_realm)
                VALUES (?, ?, ?, ?, 1, 'VCB-FUTURE', DATE '2020-12-17', '2020-12-16 16:59:59+00', ?, 'APP')
                """, src3.refund(), src3.decision(), src3.payment(), src3.order(), reviewerId))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(upgraded.migrate().migrationsExecuted).isZero();
    }

    private static void assertPostMigrationSchema(JdbcTemplate db) {
        assertThat(db.queryForObject("SELECT to_regclass('support.business_calendar_year') IS NOT NULL", Boolean.class))
                .isTrue();
        assertThat(db.queryForObject("SELECT to_regclass('identity.ops_delegation') IS NULL", Boolean.class))
                .isTrue();
        assertThat(db.queryForObject("""
                SELECT count(*) FROM pg_proc p
                JOIN pg_namespace n ON n.oid = p.pronamespace
                WHERE n.nspname = 'identity' AND p.proname = 'ops_delegation_changed'
                """, Integer.class)).isZero();
        assertThat(db.queryForObject("""
                SELECT count(*) FROM pg_proc p
                JOIN pg_namespace n ON n.oid = p.pronamespace
                WHERE n.nspname = 'identity' AND p.proname = 'advance_ops_scope'
                """, Integer.class)).isOne();
        assertThat(db.queryForList("""
                SELECT column_name FROM information_schema.columns
                WHERE table_schema = 'attempt' AND table_name = 'score_correction'
                  AND column_name IN ('delegation_id', 'delegation_version')
                """, String.class)).isEmpty();
        List<Map<String, Object>> creditCols = db.queryForList("""
                SELECT column_name, data_type FROM information_schema.columns
                WHERE table_schema = 'commerce' AND table_name = 'refund_credit_verification'
                  AND column_name IN ('document_id', 'effective_date', 'effective_at')
                ORDER BY column_name
                """);
        assertThat(creditCols).containsExactly(
                Map.of("column_name", "document_id", "data_type", "text"),
                Map.of("column_name", "effective_date", "data_type", "date"));
    }

    private static void assertSelfApprovalRejectedByDatabase(JdbcTemplate db) {
        UUID sameActor = UUID.randomUUID();
        assertThatThrownBy(() -> db.update("""
                INSERT INTO attempt.score_correction(
                    id, question_id, issued_question_version, rule_version, evidence_id,
                    maker_id, maker_realm, created_at, state, version, rule_digest,
                    decided_at, reviewer_id, reviewer_realm, reviewer_session)
                VALUES (?, ?, 1, 2, ?, ?, 'MASTER', now(), 'APPROVED', 2, repeat('b', 64),
                        now(), ?, 'MASTER', 'sess-self')
                """, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), sameActor, sameActor))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static org.flywaydb.core.api.configuration.FluentConfiguration configure(DriverManagerDataSource ds) {
        return Flyway.configure()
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
                        "ai",
                        "notification")
                .locations("classpath:db/migration")
                .placeholders(Map.of("auditAppRole", PG.getUsername()));
    }
}
