package vn.unicom.thi360.reporting.metric;

import static org.junit.jupiter.api.Assertions.*;
import static vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset.*;
import static vn.unicom.thi360.reporting.metric.MetricEventConsumer.Feed.*;
import static vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Availability.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.audit.application.capture.AiTaskCapture;
import vn.unicom.thi360.audit.spi.*;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.*;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.*;

class OptionalSourceAndSupportProjectionTest {
    // UTC boundaries of two consecutive local business days.
    private static final Instant D0 = Instant.parse("2026-12-01T17:00:00Z");
    private static final Instant D1 = D0.plusSeconds(86400), D2 = D1.plusSeconds(86400);
    private final UUID team = UUID.randomUUID();
    private final MetricEventConsumer consumer = new MetricEventConsumer();
    private final OperationalMetricProjection projection = new OperationalMetricProjection();
    private final List<Fact> history = new ArrayList<>();
    private final Partition ai = new Partition(OFFICIAL, AI_TASK, null);

    @Test
    void receivedAndResolvedUseSeparateClocksAndAssignedTeam() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        var received = ticket(AuditEvent.Operation.TICKET_RECEIVED, a, team);
        var replay = view(received, D0);
        add(OFFICIAL, 1, replay);
        add(OFFICIAL, 2, replay);
        add(OFFICIAL, 3, view(ticket(AuditEvent.Operation.TICKET_RECEIVED, b, team), D0.plusSeconds(60)));
        add(OFFICIAL, 4, view(ticket(AuditEvent.Operation.TICKET_SUPPLEMENTED, a, team), D0));
        add(OFFICIAL, 5, view(ticket(AuditEvent.Operation.FILE_PROCESSED, a, team), D0));
        add(OFFICIAL, 6, view(ticket(AuditEvent.Operation.TICKET_RECEIVED, UUID.randomUUID(), UUID.randomUUID()), D0));
        add(TEST, 7, view(ticket(AuditEvent.Operation.TICKET_RECEIVED, UUID.randomUUID(), team), D0));
        add(OFFICIAL, 8, view(ticket(AuditEvent.Operation.TICKET_RESOLVED, a, team), D1));
        var first = new Window(D0, D1, 8);
        var second = new Window(D1, D2, 8);
        var intake = new Partition(OFFICIAL, TICKET_RECEIVED, team);
        var resolved = new Partition(OFFICIAL, TICKET_RESOLVED, team);
        assertEquals(2, total(confirmed(intake, first)));
        assertEquals(0, total(confirmed(intake, second)));
        assertEquals(0, total(confirmed(resolved, first)));
        assertEquals(1, total(confirmed(resolved, second)));
        assertEquals(0, total(confirmed(resolved, new Window(D1, D2, 7))));
        assertTrue(confirmed(intake, first).counts().orElseThrow().tasks().isEmpty());
        assertEquals(SOURCE_UNAVAILABLE, read(ai, first, Optional.empty()).availability());
    }

    @Test
    void realAiCaptureSeparatesVersionsAndStatesEvenWhenOneVersionHasTwoStates() {
        UUID task = UUID.randomUUID();
        List<AuditEvent> events = new ArrayList<>();
        var producer = new AiTaskCapture(events::add);
        producer.record(task, UUID.randomUUID(), AiTask.Feature.STRENGTH_WEAKNESS, AiTask.State.REQUESTED, 1, null);
        producer.record(task, UUID.randomUUID(), AiTask.Feature.STRENGTH_WEAKNESS, AiTask.State.FAILED, 1,
                AiTask.Failure.TIMEOUT);
        producer.record(task, UUID.randomUUID(), AiTask.Feature.STRENGTH_WEAKNESS, AiTask.State.COMPLETED, 2, null);
        var queued = view(events.get(0), D0);
        add(OFFICIAL, 1, queued);
        add(OFFICIAL, 2, view(events.get(1), D0));
        add(OFFICIAL, 4, queued); // retry after the terminal state at the same business time
        add(OFFICIAL, 6, view(events.get(2), D1));
        add(PREVIEW, 5, view(events.get(0), D1));
        // A lower revision arriving after completion cannot replace version 2.
        add(OFFICIAL, 7, view(events.get(1), D1.plusSeconds(1)));
        java.util.Collections.reverse(history);
        assertEquals(new TaskCounts(1, 0, 0), tasks(confirmed(ai, new Window(D0, D1, 1))));
        assertEquals(new TaskCounts(0, 0, 1), tasks(confirmed(ai, new Window(D0, D1, 7))));
        assertEquals(new TaskCounts(0, 1, 0), tasks(confirmed(ai, new Window(D0, D2, 7))));
        assertEquals(1, total(confirmed(ai, new Window(D0, D2, 7))));
        var w = new Window(D0, D2, 7);
        var noMatch = projection.read(ai, w, Optional.of(AiTask.Feature.EXPLANATION),
                Optional.of(new Coverage(ai, w)), history);
        assertEquals(NO_MATCH, noMatch.availability());
        assertTrue(noMatch.counts().isEmpty());
    }

    @Test
    void onlyPositiveCoverageOfTheRequestedPeriodPartitionAndSnapshotCanReturnZero() {
        Window w = new Window(D0, D2, 9);
        assertEquals(CONFIRMED_ZERO, confirmed(ai, w).availability());
        assertEquals(0, total(confirmed(ai, w)));
        var proofs = List.of(
                new Coverage(ai, new Window(D0, D1, 9)),
                new Coverage(ai, new Window(D0, D2, 8)),
                new Coverage(new Partition(TEST, AI_TASK, null), w),
                new Coverage(new Partition(OFFICIAL, TICKET_RECEIVED, team), w));
        for (Coverage other : proofs) {
            var missing = read(ai, w, Optional.of(other));
            assertEquals(SOURCE_UNAVAILABLE, missing.availability());
            assertTrue(missing.counts().isEmpty());
        }
        assertTrue(read(ai, w, Optional.empty()).counts().isEmpty());
    }

    @Test
    void unversionedAiEvidenceCannotBecomeAConfirmedEmptyImport() {
        var invalid = AuditEvent.builder("ai", "AI_TASK_RUNNING").target("AI_TASK", UUID.randomUUID().toString(), null)
                .after(Map.of("feature", "EXPLANATION")).build();
        assertThrows(IllegalArgumentException.class, () -> add(OFFICIAL, 1, view(invalid, D0)));
        assertTrue(history.isEmpty());
    }

    private static AuditEvent ticket(AuditEvent.Operation operation, UUID ticket, UUID team) {
        return operation.on(ticket, UUID.randomUUID())
                .after(Map.of("ticketId", ticket.toString(), "teamId", team.toString())).build();
    }

    private static AuditEventView view(AuditEvent e, Instant at) {
        return new AuditEventView(UUID.randomUUID(), at, e.actorId(), null, null, e.actorType(), e.module(),
                e.action(), e.targetType(), e.targetId(), null, null, e.after(), null, e.outcome(),
                e.errorCode(), null, null);
    }

    private void add(Dataset dataset, long order, AuditEventView e) {
        consumer.consume(dataset, order, e).ifPresent(history::add);
    }
    private Reading read(Partition partition, Window w, Optional<Coverage> coverage) {
        return projection.read(partition, w, Optional.empty(), coverage, history);
    }
    private Reading confirmed(Partition partition, Window w) {
        return read(partition, w, Optional.of(new Coverage(partition, w)));
    }
    private static long total(Reading reading) { return reading.counts().orElseThrow().distinctIds(); }
    private static TaskCounts tasks(Reading reading) { return reading.counts().orElseThrow().tasks().orElseThrow(); }
}
