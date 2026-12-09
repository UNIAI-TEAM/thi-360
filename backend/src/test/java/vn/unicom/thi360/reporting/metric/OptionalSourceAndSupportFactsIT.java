package vn.unicom.thi360.reporting.metric;

import static org.junit.jupiter.api.Assertions.*;
import static vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset.TEST;
import static vn.unicom.thi360.reporting.metric.MetricEventConsumer.Feed.*;
import static vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Availability.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import vn.unicom.thi360.audit.spi.*;
import vn.unicom.thi360.reporting.metric.MetricFactHistory.ConfirmedPeriod;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.*;

@Testcontainers
@SpringJUnitConfig(OptionalSourceAndSupportFactsIT.Config.class)
class OptionalSourceAndSupportFactsIT {
    @Container static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");

    @TestConfiguration
    @EnableTransactionManagement
    @Import({MetricFactHistory.class, MetricEventConsumer.class, OperationalMetricProjection.class, MetricSnapshotReader.class})
    static class Config {
        @Bean FixtureMeasurements fixtureMeasurements() { return new FixtureMeasurements(); }
        @Bean DataSource dataSource() {
            var ds = new DriverManagerDataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
            Flyway.configure()
                    .dataSource(ds)
                    .schemas("reporting", "audit")
                    .locations("classpath:db/migration/audit", "classpath:db/migration/reporting")
                    .placeholders(Map.of("auditAppRole", PG.getUsername()))
                    .load().migrate();
            return ds;
        }
        @Bean JdbcTemplate jdbc(DataSource ds) { return new JdbcTemplate(ds); }
        @Bean DataSourceTransactionManager transactionManager(DataSource ds) { return new DataSourceTransactionManager(ds); }
    }

    static class FixtureMeasurements implements AiTaskUsageSource {
        final Map<Transition, Measurement> rows = new java.util.HashMap<>();
        public Optional<Measurement> measured(Transition event) { return Optional.ofNullable(rows.get(event)); }
    }
    @Autowired FixtureMeasurements measured;
    @Autowired MetricFactHistory store;
    @Autowired MetricSnapshotReader snapshots;
    @Autowired DataSourceTransactionManager transactions;
    @Autowired JdbcTemplate db;
    static final Instant START = Instant.parse("2026-12-01T17:00:00Z"), END = START.plusSeconds(86400);
    static final Optional<ConfirmedPeriod> COVERED = Optional.of(new ConfirmedPeriod(START, END));

    @Test
    @org.springframework.transaction.annotation.Transactional
    void repeatDeliveryCountsOnlyTheLatestMeasuredChargeOfEachTask() {
        var p = new Partition(MetricEventConsumer.Dataset.PREVIEW, AI_TASK, null);
        UUID user = UUID.randomUUID(), task = UUID.randomUUID(), second = UUID.randomUUID();
        var first = event("ai", "AI_TASK", "AI_TASK_RUNNING", task, Map.of("version", 1, "feature", "STRENGTH_WEAKNESS"));
        var completed = event("ai", "AI_TASK", "AI_TASK_COMPLETED", task, Map.of("version", 2, "feature", "STRENGTH_WEAKNESS"));
        var other = event("ai", "AI_TASK", "AI_TASK_COMPLETED", second, Map.of("version", 1, "feature", "STRENGTH_WEAKNESS"));
        measured.rows.put(new AiTaskUsageSource.Transition(p.dataset(), task, 1, first.id()),
                new AiTaskUsageSource.Measurement(user, 0));
        measured.rows.put(new AiTaskUsageSource.Transition(p.dataset(), task, 2, completed.id()),
                new AiTaskUsageSource.Measurement(user, 3));
        long m1 = store.importBatch(p, List.of(first), COVERED);
        long m2 = store.importBatch(p, List.of(completed, completed, first), COVERED);
        assertEquals(new UsageTotals(1, 3), read(p, m2).counts().orElseThrow().usage().orElseThrow());
        assertEquals(1, read(p, m2).counts().orElseThrow().distinctIds());
        assertEquals(new UsageTotals(1, 0), read(p, m1).counts().orElseThrow().usage().orElseThrow());
        // The second task had no measurement; keep its state/count, never infer its user or charge.
        long m3 = store.importBatch(p, List.of(other), COVERED);
        assertEquals(2, read(p, m3).counts().orElseThrow().distinctIds());
        assertTrue(read(p, m3).counts().orElseThrow().usage().isEmpty());
        var update = event("ai", "AI_TASK", "AI_TASK_COMPLETED", second, Map.of("version", 2, "feature", "STRENGTH_WEAKNESS"));
        measured.rows.put(new AiTaskUsageSource.Transition(p.dataset(), second, 2, update.id()),
                new AiTaskUsageSource.Measurement(user, 2));
        long m4 = store.importBatch(p, List.of(update), COVERED);
        assertEquals(new UsageTotals(1, 5), read(p, m4).counts().orElseThrow().usage().orElseThrow());
        assertTrue(read(p, m3).counts().orElseThrow().usage().isEmpty());
    }

    @Test
    void reopeningAStoredCheckpointKeepsHistoricalStatesAndCoverage() {
        var p = new Partition(TEST, AI_TASK, null);
        var task = UUID.randomUUID();
        var queued = event("ai", "AI_TASK", "AI_TASK_REQUESTED", task, Map.of("version", 1, "feature", "STRENGTH_WEAKNESS"));
        var completed = event("ai", "AI_TASK", "AI_TASK_COMPLETED", task, Map.of("version", 2, "feature", "STRENGTH_WEAKNESS"));
        long empty = store.importBatch(p, List.of(), COVERED);
        long processing = store.importBatch(p, List.of(queued), COVERED);
        long done = store.importBatch(p, List.of(completed, queued), COVERED);
        long gap = store.importBatch(p, List.of(), Optional.empty());
        assertEquals(CONFIRMED_ZERO, read(p, empty).availability());
        assertEquals(new TaskCounts(1,0,0), read(p, processing).counts().orElseThrow().tasks().orElseThrow());
        assertEquals(new TaskCounts(0,1,0), read(p, done).counts().orElseThrow().tasks().orElseThrow());
        assertEquals(SOURCE_UNAVAILABLE, read(p, gap).availability());
        assertTrue(read(p, gap).counts().isEmpty());
        assertEquals(2, db.queryForObject("SELECT count(*) FROM reporting.metric_event_fact WHERE business_id=?",
                Integer.class, task));
    }

    @Test
    void dropAiPracticeMetricMigrationDeletesLegacyPracticeRowsAndEnforcesConstraint() {
        String dbName = "rep_drop_practice_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        db.execute("CREATE DATABASE " + dbName);
        try {
            String url = PG.getJdbcUrl().replace("/" + PG.getDatabaseName(), "/" + dbName);
            var ds = new DriverManagerDataSource(url, PG.getUsername(), PG.getPassword());
            Flyway.configure()
                    .dataSource(ds)
                    .schemas("reporting", "audit")
                    .locations("classpath:db/migration/audit", "classpath:db/migration/reporting")
                    .placeholders(Map.of("auditAppRole", PG.getUsername()))
                    .target("202612081201")
                    .load()
                    .migrate();
            var isolated = new JdbcTemplate(ds);
            UUID partitionId = UUID.randomUUID();
            UUID practiceEvent = UUID.randomUUID();
            UUID practiceArchiveEvent = UUID.randomUUID();
            UUID explanationEvent = UUID.randomUUID();
            UUID taskId = UUID.randomUUID();
            isolated.update("""
                    INSERT INTO reporting.metric_partition(id, dataset, feed, team_id)
                    VALUES (?, 'OFFICIAL', 'AI_TASK', NULL)
                    """, partitionId);
            isolated.update("""
                    INSERT INTO reporting.metric_event_fact
                        (partition_id, event_id, business_id, occurred_at, import_order, task_version, feature, task_state)
                    VALUES
                        (?, ?, ?, now(), 1, 1, 'PRACTICE', 'COMPLETED'),
                        (?, ?, ?, now(), 2, 1, 'EXPLANATION', 'COMPLETED')
                    """, partitionId, practiceEvent, taskId, partitionId, explanationEvent, taskId);
            isolated.update("""
                    INSERT INTO audit.audit_event
                        (id, occurred_at, actor_type, module, action, target_type, target_id, after, outcome)
                    VALUES
                        (?, now(), 3, 'ai', 'AI_TASK_COMPLETED', 'AI_TASK', ?, '{"feature":"PRACTICE","version":1}'::jsonb, 1),
                        (?, now(), 3, 'ai', 'AI_TASK_COMPLETED', 'AI_TASK', ?, '{"feature":"EXPLANATION","version":1}'::jsonb, 1)
                    """, practiceEvent, taskId.toString(), explanationEvent, taskId.toString());
            isolated.update("""
                    INSERT INTO audit.audit_event_archive
                        (id, occurred_at, actor_type, module, action, target_type, target_id, after, outcome)
                    VALUES
                        (?, now(), 3, 'ai', 'AI_TASK_COMPLETED', 'AI_TASK', ?, '{"feature":"PRACTICE","version":1}'::jsonb, 1)
                    """, practiceArchiveEvent, taskId.toString());
            isolated.update("""
                    INSERT INTO audit.operation_transition
                        (module, target_type, target_id, transition_key, event_id, occurred_at, corrects_event_id)
                    VALUES
                        ('ai', 'AI_TASK', ?, 'AI_TASK_COMPLETED:1', ?, now(), NULL),
                        ('ai', 'AI_TASK', ?, 'AI_TASK_COMPLETED:2', ?, now(), ?)
                    """, taskId, practiceEvent, taskId, explanationEvent, practiceEvent);

            Flyway.configure()
                    .dataSource(ds)
                    .schemas("reporting", "audit")
                    .locations("classpath:db/migration/audit", "classpath:db/migration/reporting")
                    .placeholders(Map.of("auditAppRole", PG.getUsername()))
                    .load()
                    .migrate();

            assertEquals(0, isolated.queryForObject(
                    "SELECT count(*) FROM reporting.metric_event_fact WHERE feature = 'PRACTICE'",
                    Integer.class));
            assertEquals(1, isolated.queryForObject(
                    "SELECT count(*) FROM reporting.metric_event_fact WHERE feature = 'EXPLANATION'",
                    Integer.class));
            assertEquals(0, isolated.queryForObject(
                    "SELECT count(*) FROM audit.audit_event WHERE id = ?",
                    Integer.class, practiceEvent));
            assertEquals(1, isolated.queryForObject(
                    "SELECT count(*) FROM audit.audit_event WHERE id = ?",
                    Integer.class, explanationEvent));
            assertEquals(0, isolated.queryForObject(
                    "SELECT count(*) FROM audit.audit_event_archive WHERE id = ?",
                    Integer.class, practiceArchiveEvent));
            assertEquals(0, isolated.queryForObject(
                    "SELECT count(*) FROM audit.operation_transition WHERE event_id = ?",
                    Integer.class, practiceEvent));
            assertEquals(1, isolated.queryForObject(
                    "SELECT count(*) FROM audit.operation_transition WHERE event_id = ? AND corrects_event_id IS NULL",
                    Integer.class, explanationEvent));
            assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> isolated.update("""
                    INSERT INTO reporting.metric_event_fact
                        (partition_id, event_id, business_id, occurred_at, import_order, task_version, feature, task_state)
                    VALUES (?, ?, ?, now(), 3, 1, 'PRACTICE', 'COMPLETED')
                    """, partitionId, UUID.randomUUID(), UUID.randomUUID()));
            assertThrows(org.springframework.dao.DataAccessException.class, () -> isolated.update(
                    "DELETE FROM audit.audit_event WHERE id = ?", explanationEvent));
            assertThrows(org.springframework.dao.DataAccessException.class, () -> isolated.update(
                    "DELETE FROM audit.operation_transition WHERE event_id = ?", explanationEvent));
        } finally {
            db.execute("DROP DATABASE IF EXISTS " + dbName + " WITH (FORCE)");
        }
    }

    @Test
    void invalidScopedBatchRollsBackIncludingThePartialTicketAndCoverage() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), ticket = UUID.randomUUID();
        var p = new Partition(TEST, TICKET_RECEIVED, a);
        var good = event("support", "TICKET", "TICKET_RECEIVED", ticket, Map.of("ticketId", ticket, "teamId", a));
        UUID other = UUID.randomUUID();
        var bad = event("support", "TICKET", "TICKET_RECEIVED", other, Map.of("ticketId", other, "teamId", b));
        assertThrows(IllegalArgumentException.class, () -> store.importBatch(p, List.of(good, bad), COVERED));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM reporting.metric_event_fact WHERE event_id=?",
                Integer.class, good.id()));
        long mark = store.importBatch(p, List.of(good, good), COVERED);
        assertEquals(1, read(p, mark).counts().orElseThrow().distinctIds());
        assertEquals(SOURCE_UNAVAILABLE, read(new Partition(TEST, TICKET_RESOLVED, a), mark).availability());
        assertEquals(SOURCE_UNAVAILABLE, read(new Partition(TEST, TICKET_RECEIVED, b), mark).availability());
    }

    @Test
    void reportPinsOnlyCommittedBatchesAndCanReopenM1AfterM2() {
        UUID team = UUID.randomUUID(), ticket = UUID.randomUUID();
        var support = new Partition(TEST, TICKET_RECEIVED, team);
        var ai = new Partition(MetricEventConsumer.Dataset.PREVIEW, AI_TASK, null);
        var requested = Set.of(support, ai);
        long m1 = store.importBatch(support, List.of(), COVERED);
        var first = snapshots.pin(requested, START, END);
        assertEquals(requested, first.keySet());
        assertEquals(m1, first.get(support).watermark().orElseThrow());
        assertEquals(CONFIRMED_ZERO, snapshots.read(first.get(support), Optional.empty()).availability());
        assertTrue(first.get(ai).watermark().isEmpty());

        var received = event("support", "TICKET", "TICKET_RECEIVED", ticket, Map.of("ticketId", ticket, "teamId", team));
        var marks = new TransactionTemplate(transactions).execute(tx -> {
            long supportMark = store.importBatch(support, List.of(received), COVERED);
            long aiMark = store.importBatch(ai, List.of(), COVERED);
            // A separate committed reader must see neither half of this transaction.
            assertEquals(first, snapshots.pin(requested, START, END));
            return List.of(supportMark, aiMark);
        });
        var second = snapshots.pin(requested, START, END);
        assertEquals(marks.getFirst().longValue(), second.get(support).watermark().orElseThrow());
        assertEquals(marks.getLast().longValue(), second.get(ai).watermark().orElseThrow());
        assertEquals(1, snapshots.read(second.get(support), Optional.empty()).counts().orElseThrow().distinctIds());
        assertEquals(CONFIRMED_ZERO, snapshots.read(second.get(ai), Optional.empty()).availability());
        assertEquals(CONFIRMED_ZERO, snapshots.read(first.get(support), Optional.empty()).availability());
        assertEquals(SOURCE_UNAVAILABLE, snapshots.read(first.get(ai), Optional.empty()).availability());
        assertEquals(Set.of(ai), snapshots.pin(Set.of(ai), START, END).keySet());
        assertTrue(snapshots.pin(Set.of(), START, END).isEmpty());
    }

    @Test
    void pinNeverFallsBackToOlderCoverageOrRoundsARequestedPeriodInwards() {
        var p = new Partition(TEST, TICKET_RESOLVED, UUID.randomUUID());
        var keys = Set.of(p);
        store.importBatch(p, List.of(), COVERED);
        var saved = snapshots.pin(keys, START, END).get(p);
        assertTrue(saved.watermark().isPresent());
        assertTrue(snapshots.pin(keys, START.minusNanos(1), END).get(p).watermark().isEmpty());
        assertTrue(snapshots.pin(keys, START, END.plusNanos(1)).get(p).watermark().isEmpty());
        store.importBatch(p, List.of(), Optional.of(new ConfirmedPeriod(START, END.minusSeconds(1))));
        assertTrue(snapshots.pin(keys, START, END).get(p).watermark().isEmpty());
        store.importBatch(p, List.of(), Optional.empty());
        var outage = snapshots.pin(keys, START, END).get(p);
        assertTrue(outage.watermark().isEmpty());
        assertTrue(snapshots.read(outage, Optional.empty()).counts().isEmpty());
        assertEquals(CONFIRMED_ZERO, snapshots.read(saved, Optional.empty()).availability());
    }

    @Test
    void multiTeamSupportUnionsCanonicalTicketsAtEachSavedCut() {
        for (var feed : List.of(TICKET_RECEIVED, TICKET_RESOLVED)) {
            var a = new Partition(TEST, feed, UUID.randomUUID());
            var b = new Partition(TEST, feed, UUID.randomUUID());
            var hidden = new Partition(TEST, feed, UUID.randomUUID());
            var selected = Set.of(a, b);
            UUID moved = UUID.randomUUID(), incident = UUID.randomUUID();
            store.importBatch(a, List.of(), COVERED);
            store.importBatch(b, List.of(), COVERED);
            var empty = snapshots.pin(selected, START, END);
            assertEquals(CONFIRMED_ZERO, snapshots.readSupport(selected, empty).availability());
            store.importBatch(a, List.of(ticket(a, moved, incident), ticket(a, UUID.randomUUID(), incident)), COVERED);
            store.importBatch(b, List.of(ticket(b, moved, incident), ticket(b, UUID.randomUUID(), incident)), COVERED);
            store.importBatch(hidden, List.of(ticket(hidden, UUID.randomUUID(), incident)), COVERED);
            var m1 = snapshots.pin(selected, START, END);
            // Each team has two tickets; their union has three. Shared incident references do not collapse different tickets.
            assertEquals(3, snapshots.readSupport(selected, m1).counts().orElseThrow().distinctIds());
            store.importBatch(b, List.of(ticket(b, UUID.randomUUID(), incident)), COVERED);
            assertEquals(4, snapshots.readSupport(selected, snapshots.pin(selected, START, END)).counts().orElseThrow().distinctIds());
            assertEquals(3, snapshots.readSupport(selected, m1).counts().orElseThrow().distinctIds());
            assertTrue(snapshots.readSupport(Set.of(a), m1).counts().isEmpty());
            assertTrue(snapshots.readSupport(selected, Map.of(a, m1.get(a))).counts().isEmpty());
            assertTrue(snapshots.readSupport(selected, Map.of(a, m1.get(a), b, m1.get(a))).counts().isEmpty());
            store.importBatch(b, List.of(), Optional.empty());
            assertTrue(snapshots.readSupport(selected, snapshots.pin(selected, START, END)).counts().isEmpty());
            var bad = new MetricSnapshotReader.Cut(b, START, END, java.util.OptionalLong.of(Long.MAX_VALUE));
            assertTrue(snapshots.readSupport(selected, Map.of(a,m1.get(a),b,bad)).counts().isEmpty());
        }
    }

    @Test
    void officialMemberPagesReconcileOriginalFactsAcrossQueuesAndLaterImports() {
        for (var feed : List.of(TICKET_RECEIVED, TICKET_RESOLVED)) {
            var a = new Partition(MetricEventConsumer.Dataset.OFFICIAL, feed, UUID.randomUUID());
            var b = new Partition(a.dataset(), feed, UUID.randomUUID());
            var hidden = new Partition(a.dataset(), feed, UUID.randomUUID());
            var selected = Set.of(a, b);
            UUID incident = UUID.randomUUID(), moved = UUID.randomUUID(), single = UUID.randomUUID();
            var aMoved = ticket(a, moved, incident);
            var bMoved = ticket(b, moved, incident);
            var aSingle = ticket(a, single, incident);
            store.importBatch(a, List.of(), COVERED);
            assertTrue(snapshots.readSupportMembers(selected, snapshots.pin(selected, START, END), Optional.empty(), 1).isEmpty());
            store.importBatch(b, List.of(), COVERED);
            var empty = snapshots.pin(selected, START, END);
            assertEquals(new MetricSnapshotReader.SupportPage(0, List.of()),
                    snapshots.readSupportMembers(selected, empty, Optional.empty(), 1).orElseThrow());

            store.importBatch(a, List.of(aMoved, aSingle), COVERED);
            store.importBatch(b, List.of(bMoved), COVERED);
            store.importBatch(hidden, List.of(ticket(hidden, UUID.randomUUID(), incident)), COVERED);
            var saved = snapshots.pin(selected, START, END);
            var page1 = snapshots.readSupportMembers(selected, saved, Optional.empty(), 1).orElseThrow();
            assertEquals(1, page1.members().size());
            store.importBatch(b, List.of(ticket(b, UUID.randomUUID(), incident), ticket(b, single, incident)), COVERED);
            assertEquals(3, snapshots.readSupport(selected, snapshots.pin(selected, START, END)).counts().orElseThrow().distinctIds());
            var page2 = snapshots.readSupportMembers(selected, saved, Optional.of(page1.members().getFirst().ticketId()), 1).orElseThrow();
            assertEquals(1, page2.members().size());
            var last = snapshots.readSupportMembers(selected, saved, Optional.of(page2.members().getFirst().ticketId()), 1).orElseThrow();
            long count = snapshots.readSupport(selected, saved).counts().orElseThrow().distinctIds();
            assertEquals(2, count);
            assertEquals(count, page1.distinctTickets());
            assertEquals(count, page2.distinctTickets());
            assertEquals(new MetricSnapshotReader.SupportPage(count, List.of()), last);
            var one = page1.members().getFirst();
            var two = page2.members().getFirst();
            assertEquals(Set.of(moved, single), Set.of(one.ticketId(), two.ticketId()));
            for (var row : List.of(one, two)) {
                assertEquals(START, row.occurredAt());
                assertTrue(row.ticketId().equals(single) ? row.eventId().equals(aSingle.id())
                        : Set.of(aMoved.id(), bMoved.id()).contains(row.eventId()));
                assertEquals(1, db.queryForObject("""
                        SELECT count(*) FROM reporting.metric_event_fact WHERE partition_id=? AND event_id=?
                        AND business_id=? AND import_order=? AND occurred_at=?
                        """, Integer.class, row.partitionId(), row.eventId(), row.ticketId(), row.importOrder(),
                        java.sql.Timestamp.from(row.occurredAt())));
            }
            assertEquals(page1, snapshots.readSupportMembers(selected, saved, Optional.empty(), 1).orElseThrow());
            assertTrue(snapshots.readSupportMembers(Set.of(a), saved, Optional.empty(), 1).isEmpty());
            var restricted = snapshots.pin(Set.of(a), START, END);
            assertEquals(Set.of(aMoved.id(), aSingle.id()), snapshots.readSupportMembers(Set.of(a), restricted,
                    Optional.empty(), 2).orElseThrow().members().stream().map(MetricSnapshotReader.SupportMember::eventId)
                    .collect(java.util.stream.Collectors.toSet()));
            var bad = new MetricSnapshotReader.Cut(b, START, END, java.util.OptionalLong.of(Long.MAX_VALUE));
            assertTrue(snapshots.readSupportMembers(selected, Map.of(a,saved.get(a),b,bad), Optional.empty(), 1).isEmpty());
            var test = new Partition(TEST, feed, a.teamId());
            store.importBatch(test, List.of(ticket(test, single, incident)), COVERED);
            assertTrue(snapshots.readSupportMembers(Set.of(test), snapshots.pin(Set.of(test), START, END), Optional.empty(), 1).isEmpty());
        }
    }

    private static AuditEventView ticket(Partition p, UUID ticket, UUID incident) {
        return event("support", "TICKET", p.feed().name(), ticket,
                Map.of("ticketId", ticket, "teamId", p.teamId(), "referenceId", incident));
    }

    private Reading read(Partition p, long mark) {
        return store.read(p, new Window(START, END, mark), Optional.empty());
    }
    private static AuditEventView event(String module, String type, String action, UUID id, Map<String,Object> after) {
        return new AuditEventView(UUID.randomUUID(), START, null, null, List.of(), AuditActorType.SYSTEM, module, action,
                type, id.toString(), null, null, after, null, AuditOutcome.SUCCESS, null, null, null);
    }
}
