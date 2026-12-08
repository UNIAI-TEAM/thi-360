package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import vn.unicom.thi360.audit.spi.AuditQuery;
import vn.unicom.thi360.audit.spi.AuditEventView;
import vn.unicom.thi360.reporting.metric.IncidentMembershipSnapshotReader;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Feed;
import vn.unicom.thi360.reporting.metric.MetricFactHistory;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Partition;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Window;
import vn.unicom.thi360.shared.api.PageQuery;
import vn.unicom.thi360.shared.outbox.OutboxRelay;

class SupportWorkflowMetricIT extends SupportHttpFixture {
    @Autowired MetricFactHistory metrics;
    @Autowired IncidentMembershipSnapshotReader incidents;
    @Autowired AuditQuery events;
    @Autowired OutboxRelay relay;

    private Instant dbTime() {
        return jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class).toInstant();
    }

    @Test void twoTicketsOneIncidentAndOneClosureSurviveRedelivery() throws Exception {
        Instant from = dbTime();
        UUID first = create(login(false, ANDROID), ANDROID);
        newAccount();
        UUID second = create(login(false, IOS), IOS);
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var desk = login(true, null);
        String root = "/api/v1/admin/support";
        var incident = UUID.fromString(ok(send(desk, null, root + "/incidents",
                Map.of("queueId", QUEUE, "title", "Source count fixture"))).required("incidentId").asText());
        for (var id : List.of(first, second)) {
            ok(send(desk, null, root + "/tickets/" + id + "/incident-links", Map.of("expectedVersion", 0,
                    "incidentId", incident, "action", "LINK", "reason", "Same interruption")));
        }
        String path = root + "/tickets/" + first;
        ok(send(desk, null, path + "/assignments", Map.of("expectedVersion", 1)));
        ok(send(desk, null, path + "/closure", Map.of("expectedVersion", 2,
                "conclusion", "Restored", "publicResponse", "Available again")));
        while (relay.relayBatch(500) > 0) {}
        var until = dbTime();
        var recorded = List.of(first, second).stream().flatMap(id ->
                events.findByTarget("TICKET", id.toString(), new PageQuery(0, 50, Sort.by("occurredAt")))
                        .items().stream()).toList();
        // Audit events use the application clock; the incident feed uses a PostgreSQL cut.
        // Select the actual business days from the former instead of comparing two host clocks.
        var zone = java.time.ZoneId.of("Asia/Ho_Chi_Minh");
        var firstDay = recorded.stream().map(AuditEventView::occurredAt).min(Instant::compareTo).orElseThrow()
                .atZone(zone).toLocalDate();
        var lastDay = recorded.stream().map(AuditEventView::occurredAt).max(Instant::compareTo).orElseThrow()
                .atZone(zone).toLocalDate();
        var start = firstDay.atStartOfDay(zone).toInstant();
        var end = lastDay.plusDays(1).atStartOfDay(zone).toInstant();
        for (Feed feed : List.of(Feed.TICKET_RECEIVED, Feed.TICKET_RESOLVED)) {
            var scoped = recorded.stream().filter(e -> feed.name().equals(e.action())).toList();
            assertThat(scoped).as("permanent events from support for %s", feed)
                    .hasSize(feed == Feed.TICKET_RECEIVED ? 2 : 1);
            var partition = new Partition(Dataset.TEST, feed, QUEUE);
            // The fixture certifies only its own closed batch on this isolated DB.
            var coverage = Optional.of(new MetricFactHistory.ConfirmedPeriod(start, end));
            metrics.importBatch(partition, scoped, coverage);
            long replay = metrics.importBatch(partition, scoped, coverage);
            var read = metrics.read(partition, new Window(start, end, replay), Optional.empty());
            assertThat(read.counts().orElseThrow().distinctIds()).isEqualTo(feed == Feed.TICKET_RECEIVED ? 2 : 1);
        }
        var snapshot = incidents.capture(Dataset.OFFICIAL, Set.of(QUEUE), from, until).orElseThrow();
        assertThat(jdbc.queryForList("SELECT DISTINCT incident_id FROM reporting.incident_membership_snapshot_row WHERE snapshot_id=?",
                UUID.class, snapshot)).containsExactly(incident);
    }
}
