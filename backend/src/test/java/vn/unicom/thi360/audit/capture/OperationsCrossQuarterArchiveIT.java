package vn.unicom.thi360.audit.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.audit.application.AuditArchiveJob;
import vn.unicom.thi360.audit.application.AuditOutboxHandler;
import vn.unicom.thi360.audit.infrastructure.AuditPartitionManager;
import vn.unicom.thi360.audit.infrastructure.AuditPartitionManager.QuarterPartition;
import vn.unicom.thi360.audit.infrastructure.AuditProperties;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.shared.outbox.OutboxEventRepository;
import vn.unicom.thi360.shared.outbox.OutboxRelay;

class OperationsCrossQuarterArchiveIT extends AbstractIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired NamedParameterJdbcTemplate named;
    @Autowired TransactionTemplate tx;
    @Autowired PlatformTransactionManager txManager;
    @Autowired AuditPartitionManager partitions;
    @Autowired AuditOutboxHandler handler;
    @Autowired AuditRecorder recorder;
    @Autowired OutboxEventRepository outbox;
    @Autowired Clock clock;
    private final UUID delivery = UUID.randomUUID();

    @AfterEach
    void clearOwnedDeliveryAfterWorkersSettle() {
        jdbc.update("DELETE FROM shared.outbox_event WHERE id=?", delivery);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void newDeliveryInAnotherQuarterSurvivesArchive(boolean archiveFirst) throws Exception {
        var a = QuarterPartition.of(archiveFirst ? 2004 : 2005, 1);
        var b = QuarterPartition.of(a.year(), 2);
        UUID old = UUID.randomUUID(), fresh = UUID.randomUUID();
        tx.executeWithoutResult(s -> {
            partitions.assumeMaintenanceRoleForTransaction();
            partitions.ensureQuarterPartition(a.year(), a.quarter());
            partitions.ensureQuarterPartition(b.year(), b.quarter());
            partitions.ensureArchiveYearPartition(a.year());
            partitions.resetRole();
            jdbc.update("""
                    INSERT INTO audit.audit_event(id,occurred_at,actor_type,module,action,outcome)
                    VALUES (?,?,3,'EXAM','EXAM.PUBLISH',1)
                    """, old, Timestamp.from(a.startInclusive()));
            var at = Timestamp.from(b.startInclusive());
            jdbc.update("""
                    INSERT INTO shared.outbox_event(id,topic,payload,created_at,next_attempt_at)
                    VALUES (?,'audit',jsonb_build_object('id',CAST(? AS text),'occurredAt',CAST(? AS text),
                        'module','EXAM','action','EXAM.PUBLISH','targetType','exam','targetId',CAST(? AS text)),?,?)
                    """, delivery, fresh, b.startInclusive().toString(), UUID.randomUUID(), at, at);
        });

        var release = new CountDownLatch(1);
        var ready = new CompletableFuture<Void>();
        var archivePid = new CompletableFuture<Integer>();
        var relayPid = new CompletableFuture<Integer>();
        var observed = new AuditPartitionManager(jdbc, named) {
            @Override public void lockQuarterForArchive(QuarterPartition quarter) {
                archivePid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                super.lockQuarterForArchive(quarter);
                if (archiveFirst) holdTransaction(ready, release);
            }
        };
        var archive = new AuditArchiveJob(observed, new AuditProperties(8), recorder, txManager, clock);
        var relay = new OutboxRelay(outbox, txManager, clock);
        relay.register("audit", event -> {
            assertThat(event.getId()).isEqualTo(delivery);
            relayPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            handler.handle(event);
            if (!archiveFirst) holdTransaction(ready, release);
        });

        try (var pool = Executors.newFixedThreadPool(2)) {
            try {
                var archived = archiveFirst ? CompletableFuture.supplyAsync(() -> archive.archivePartition(a), pool) : null;
                var processed = archiveFirst ? null : CompletableFuture.supplyAsync(() -> relay.relayBatch(1), pool);
                CompletableFuture.anyOf(ready, archiveFirst ? archived : processed).get(12, TimeUnit.SECONDS);
                assertThat(ready.isDone()).isTrue();
                if (archiveFirst) processed = CompletableFuture.supplyAsync(() -> relay.relayBatch(1), pool);
                else archived = CompletableFuture.supplyAsync(() -> archive.archivePartition(a), pool);
                int archiveSession = archivePid.get(12, TimeUnit.SECONDS);
                int relaySession = relayPid.get(12, TimeUnit.SECONDS);
                int blocker = archiveFirst ? archiveSession : relaySession;
                int waiter = archiveFirst ? relaySession : archiveSession;
                await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT ?=ANY(pg_blocking_pids(?))", Boolean.class, blocker, waiter)).isTrue());
                System.out.printf("archiveFirst=%s archivePid=%d relayPid=%d locks=%s%n",
                        archiveFirst, archiveSession, relaySession, jdbc.queryForList("""
                            SELECT pid,locktype,relation::regclass::text AS relation,mode,granted
                            FROM pg_locks WHERE pid IN (?,?) AND (NOT granted OR locktype='advisory'
                            OR relation IN ('audit.audit_event'::regclass, to_regclass(?))) ORDER BY pid,mode
                            """, archiveSession, relaySession, "audit." + a.tableName()));
                release.countDown();
                assertThat(archived.get(15, TimeUnit.SECONDS)).isOne();
                assertThat(processed.get(15, TimeUnit.SECONDS)).isOne();
            } finally {
                release.countDown();
            }
        }
        assertThat(partitions.isQuarterPartitionAttached(a.year(), a.quarter())).isFalse();
        assertThat(jdbc.queryForList("SELECT id FROM audit.audit_event_archive WHERE id IN (?,?)",
                UUID.class, old, fresh)).containsExactly(old);
        assertThat(jdbc.queryForList("SELECT id FROM audit.audit_event WHERE id IN (?,?)",
                UUID.class, old, fresh)).containsExactly(fresh);
        assertThat(jdbc.queryForObject("""
                SELECT processed_at IS NOT NULL AND failed_at IS NULL AND attempts=0
                FROM shared.outbox_event WHERE id=?
                """, Boolean.class, delivery)).isTrue();
    }

    private static void holdTransaction(CompletableFuture<Void> ready, CountDownLatch release) {
        ready.complete(null);
        try {
            assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
