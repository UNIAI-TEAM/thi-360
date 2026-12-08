package vn.unicom.thi360.audit.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.application.AuditArchiveJob;
import vn.unicom.thi360.audit.infrastructure.AuditPartitionManager;
import vn.unicom.thi360.audit.infrastructure.AuditPartitionManager.QuarterPartition;
import vn.unicom.thi360.audit.infrastructure.AuditProperties;
import org.springframework.transaction.PlatformTransactionManager;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.shared.outbox.OutboxRelay;

class OperationsEventDurabilityIT extends AbstractIntegrationTest {
    @Autowired AuditRecorder recorder;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired OutboxRelay relay;
    @Autowired AuditPartitionManager partitions;
    @Autowired AuditArchiveJob archive;
    @Autowired Clock clock;
    @Autowired PlatformTransactionManager txManager;

    @Test
    void concurrentPublicationsOfOneExamVersionLeaveOneAuditId() {
        String examId = UUID.randomUUID().toString();
        var published = AuditEvent.success("EXAM", "EXAM.PUBLISH", "exam", examId, null, Map.of("version", 7));
        Runnable publish = () -> tx.executeWithoutResult(s -> recorder.record(published));
        CompletableFuture.allOf(CompletableFuture.runAsync(publish), CompletableFuture.runAsync(publish)).join();
        relay.relayBatch();
        assertThat(jdbc.queryForList("""
                SELECT id FROM audit.audit_event WHERE target_id=? AND action='EXAM.PUBLISH'
                """, UUID.class, examId)).hasSize(1);
    }

    @Test
    void unsuccessfulSourceTransactionLeavesNeitherClaimNorDelivery() {
        String id = UUID.randomUUID().toString();
        var event = AuditEvent.success("EXAM", "EXAM.PUBLISH", "exam", id, null, Map.of("version", 1));
        tx.executeWithoutResult(status -> {
            recorder.record(event);
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.operation_transition WHERE target_id=?",
                Long.class, UUID.fromString(id))).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM shared.outbox_event WHERE payload->>'targetId'=?",
                Long.class, id)).isZero();
    }

    @Test
    void correctionReferencesOriginalAndRejectsUnknownOriginalWithoutPublishing() {
        UUID target = UUID.randomUUID();
        tx.executeWithoutResult(s -> recorder.record(AuditEvent.success("EXAM", "EXAM.PUBLISH", "exam",
                target.toString(), null, Map.of("version", 1))));
        UUID original = jdbc.queryForObject("SELECT event_id FROM audit.operation_transition WHERE target_id=?",
                UUID.class, target);
        var correction = AuditEvent.builder("EXAM", "EXAM.CORRECTION").target("exam", target.toString(), null)
                .transition(UUID.randomUUID()).corrects(original).build();
        tx.executeWithoutResult(s -> recorder.record(correction));
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> recorder.record(
                AuditEvent.builder("EXAM", "EXAM.CORRECTION").target("exam", target.toString(), null)
                        .transition(UUID.randomUUID()).corrects(UUID.randomUUID()).build())))
                .isInstanceOf(DataAccessException.class);
        assertThat(jdbc.queryForList("""
                SELECT corrects_event_id FROM audit.operation_transition WHERE target_id=?
                AND corrects_event_id IS NOT NULL
                """, UUID.class, target)).containsExactly(original);
        relay.relayBatch();
        assertThat(jdbc.queryForObject("SELECT action FROM audit.audit_event WHERE id=?", String.class, original))
                .isEqualTo("EXAM.PUBLISH");
    }

    @Test
    void redeliveryAfterArchiveKeepsTheOriginalColdRecordAndDoesNotReopenTheQuarter() {
        Instant at = Instant.parse("2019-03-31T23:59:59Z");
        UUID event = UUID.randomUUID(), delivery = UUID.randomUUID(), target = UUID.randomUUID();
        tx.executeWithoutResult(s -> {
            partitions.assumeMaintenanceRoleForTransaction();
            partitions.ensureQuarterPartitionFor(at);
            partitions.resetRole();
            jdbc.update("""
                    INSERT INTO shared.outbox_event(id,topic,payload,created_at,next_attempt_at)
                    VALUES (?,'audit',jsonb_build_object('id',CAST(? AS text),'occurredAt',CAST(? AS text),
                        'module','EXAM','action','EXAM.PUBLISH','targetType','exam','targetId',CAST(? AS text),
                        'after',jsonb_build_object('version',7)),?,?)
                    """, delivery, event, at.toString(), target, java.sql.Timestamp.from(at), java.sql.Timestamp.from(at));
        });
        relayDueDelivery(delivery);
        assertThat(jdbc.queryForObject("SELECT id FROM audit.audit_event WHERE target_id=?", UUID.class,
                target.toString())).isEqualTo(event);
        var job = new AuditArchiveJob(partitions, new AuditProperties(8), recorder, txManager,
                Clock.fixed(Instant.parse("2021-07-01T00:00:00Z"), ZoneOffset.UTC));
        assertThat(job.run().archivedPartitions()).contains("audit_event_2019q1");
        assertThat(jdbc.update("UPDATE shared.outbox_event SET processed_at=NULL WHERE id=?", delivery)).isOne();
        relayDueDelivery(delivery);
        assertThat(partitions.isQuarterPartitionAttached(2019, 1)).isFalse();
        assertThat(jdbc.queryForList("""
                SELECT id FROM audit.audit_event_archive WHERE target_id=? AND after->>'version'='7'
                """, UUID.class, target.toString())).containsExactly(event);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE id=?", Long.class, event)).isZero();
    }

    private void relayDueDelivery(UUID delivery) {
        assertThat(jdbc.queryForObject("""
                SELECT processed_at IS NULL AND failed_at IS NULL AND attempts=0 AND next_attempt_at<=?
                FROM shared.outbox_event WHERE id=?
                """, Boolean.class, java.sql.Timestamp.from(clock.instant()), delivery)).isTrue();
        assertThat(relay.relayBatch()).isPositive();
        assertThat(jdbc.queryForObject("""
                SELECT processed_at IS NOT NULL AND last_error IS NULL AND attempts=0
                FROM shared.outbox_event WHERE id=?
                """, Boolean.class, delivery)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void twoRelayWorkersAndArchiveConvergeInBothLockOrders(boolean archiveFirst) throws Exception {
        int year = archiveFirst ? 2014 : 2015;
        var quarter = QuarterPartition.of(year, 1);
        var at = java.sql.Timestamp.from(quarter.startInclusive().plusSeconds(1));
        UUID event = UUID.randomUUID(), target = UUID.randomUUID();
        tx.executeWithoutResult(s -> {
            partitions.assumeMaintenanceRoleForTransaction();
            partitions.ensureQuarterPartition(year, 1);
            partitions.resetRole();
            jdbc.update("""
                    INSERT INTO audit.audit_event(id,occurred_at,actor_type,module,action,target_type,target_id,outcome)
                    VALUES (?,?,3,'EXAM','EXAM.PUBLISH','exam',?,1)
                    """, event, at, target.toString());
            for (int i=0; i<2; i++) {
                jdbc.update("""
                        INSERT INTO shared.outbox_event(id,topic,payload,created_at,next_attempt_at)
                        VALUES (?,'audit',jsonb_build_object('id',CAST(? AS text),'occurredAt',CAST(? AS text),
                            'module','EXAM','action','EXAM.PUBLISH','targetType','exam','targetId',CAST(? AS text)),?,?)
                        """, UUID.randomUUID(), event, at.toInstant().toString(), target, at, at);
            }
        });
        try (var gate = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword()); var pool = Executors.newFixedThreadPool(3)) {
            gate.setAutoCommit(false);
            try (var stmt = gate.prepareStatement("SELECT pg_advisory_xact_lock(?,?)")) {
                stmt.setInt(1, 0x41554454);
                stmt.setInt(2, 0);
                stmt.execute();
            }
            try {
                var archiving = archiveFirst ? pool.submit(() -> archive.archivePartition(quarter)) : null;
                if (archiveFirst) awaitWaiters(1);
                var first = pool.submit(() -> relay.relayBatch(1));
                var second = pool.submit(() -> relay.relayBatch(1));
                awaitWaiters(archiveFirst ? 3 : 2);
                if (!archiveFirst) {
                    archiving = pool.submit(() -> archive.archivePartition(quarter));
                    awaitWaiters(3);
                }
                gate.commit();
                assertThat(first.get(15, TimeUnit.SECONDS)).isOne();
                assertThat(second.get(15, TimeUnit.SECONDS)).isOne();
                assertThat(archiving.get(15, TimeUnit.SECONDS)).isOne();
            } finally {
                gate.rollback();
            }
        }
        assertThat(partitions.isQuarterPartitionAttached(year, 1)).isFalse();
        assertThat(jdbc.queryForList("SELECT id FROM audit.audit_event_archive WHERE target_id=?", UUID.class,
                target.toString())).containsExactly(event);
    }

    private void awaitWaiters(int count) {
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(12)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM pg_locks WHERE locktype='advisory' AND NOT granted
                        AND classid=CAST(? AS oid) AND objid=CAST(? AS oid)
                        """, Integer.class, 0x41554454, 0)).isEqualTo(count));
    }
}
