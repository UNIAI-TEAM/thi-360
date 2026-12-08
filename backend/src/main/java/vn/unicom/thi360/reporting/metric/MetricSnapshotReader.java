package vn.unicom.thi360.reporting.metric;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AiTask.Feature;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Feed;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Availability;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Counts;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Partition;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Reading;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Window;

/** Read-only API for REPORT. The caller must authorize each exact partition on apply and reopen. */
@Service
public class MetricSnapshotReader {
    public record Cut(Partition partition, Instant from, Instant until, OptionalLong watermark) {
        public Cut {
            Objects.requireNonNull(partition);
            if (!from.isBefore(until) || (watermark.isPresent() && watermark.getAsLong() <= 0))
                throw new IllegalArgumentException("Invalid METRIC cut");
        }
    }

    private final JdbcTemplate db;
    private final MetricFactHistory history;

    public MetricSnapshotReader(JdbcTemplate db, MetricFactHistory history) {
        this.db = db;
        this.history = history;
    }

    /** One database snapshot across requested partitions. A missing mark means unavailable;
     * only the current committed batch may attest the whole [from, until) period. */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Map<Partition, Cut> pin(Set<Partition> authorizedPartitions, Instant from, Instant until) {
        if (!from.isBefore(until)) throw new IllegalArgumentException("Invalid METRIC period");
        List<Partition> keys = List.copyOf(authorizedPartitions);
        if (keys.isEmpty()) return Map.of();
        // Coverage is stored in microseconds. Do not let a rounded SQL argument extend a proof.
        Instant upper = ceilMicros(until);
        return db.query("""
                SELECT k.ord, c.watermark
                FROM unnest(?::text[],?::text[],?::uuid[]) WITH ORDINALITY AS k(dataset,feed,team_id,ord)
                LEFT JOIN reporting.metric_partition p ON p.dataset=k.dataset AND p.feed=k.feed
                    AND p.team_id IS NOT DISTINCT FROM k.team_id
                LEFT JOIN reporting.metric_coverage c ON c.partition_id=p.id AND c.watermark=p.watermark
                    AND c.from_time<=? AND c.until_time>=?
                """, rs -> {
                    var cuts = new HashMap<Partition, Cut>();
                    while (rs.next()) {
                        Partition p = keys.get(rs.getInt("ord") - 1);
                        long mark = rs.getLong("watermark");
                        cuts.put(p, new Cut(p, from, until, rs.wasNull() ? OptionalLong.empty() : OptionalLong.of(mark)));
                    }
                    return Map.copyOf(cuts);
                }, new SqlArrayValue("text", keys.stream().map(p -> p.dataset().name()).toArray()),
                new SqlArrayValue("text", keys.stream().map(p -> p.feed().name()).toArray()),
                new SqlArrayValue("uuid", keys.stream().map(Partition::teamId).toArray()),
                Timestamp.from(from.truncatedTo(ChronoUnit.MICROS)), Timestamp.from(upper));
    }

    /** Reopen the saved cut, including a previously unavailable cut. Never look up a new mark here. */
    public Reading read(Cut cut, Optional<Feature> feature) {
        if (cut.watermark().isEmpty()) return new Reading(Availability.SOURCE_UNAVAILABLE, Optional.empty());
        return history.read(cut.partition(), new Window(cut.from(), cut.until(), cut.watermark().getAsLong()), feature);
    }

    /**
     * Union tickets for one metric, period and dataset. REPORT passes the exact currently
     * authorized selection and its saved cuts; shrinking the selection cannot reopen an old total.
     * Historical cuts remain immutable even when a newer batch covers a different period.
     */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Reading readSupport(Set<Partition> authorizedSelection, Map<Partition, Cut> savedCuts) {
        var selection = supportArgs(authorizedSelection, savedCuts);
        if (selection.isEmpty()) return unavailable();
        Long count = db.queryForObject(SUPPORT_FACTS + """
                SELECT CASE WHEN complete THEN (SELECT count(DISTINCT business_id) FROM facts) END FROM proof
                """, Long.class, selection.get());
        if (count == null) return unavailable();
        return new Reading(count == 0 ? Availability.CONFIRMED_ZERO : Availability.DATA,
                Optional.of(new Counts(count, Optional.empty())));
    }

    /** One deterministic original observation per member, not a lifecycle date or authorization. */
    public record SupportMember(UUID ticketId, UUID partitionId, UUID eventId,
                                long importOrder, Instant occurredAt) {}
    public record SupportPage(long distinctTickets, List<SupportMember> members) {}

    /** REPORT-only: use the original OFFICIAL selection/cuts on every page; independently authorize live details.
     * Empty optional = uncovered; present with zero total = confirmed empty. Resume after the last ticket UUID.
     * Compare the full distinct membership with the saved cell before releasing any export. */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Optional<SupportPage> readSupportMembers(Set<Partition> originalSelection, Map<Partition, Cut> savedCuts,
                                                    Optional<UUID> afterTicketId, int limit) {
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("Expected page size 1..500");
        if (originalSelection.stream().anyMatch(p -> p.dataset() != MetricEventConsumer.Dataset.OFFICIAL))
            return Optional.empty();
        var selection = supportArgs(originalSelection, savedCuts);
        if (selection.isEmpty()) return Optional.empty();
        var args = new ArrayList<>(Arrays.asList(selection.get()));
        args.add(afterTicketId.orElse(null));
        args.add(limit);
        return db.query(SUPPORT_FACTS + """
                , members AS (
                    SELECT DISTINCT ON (business_id) business_id, partition_id, event_id, import_order, occurred_at
                    FROM facts ORDER BY business_id, occurred_at, partition_id, event_id
                ), page AS (
                    SELECT m.* FROM members m CROSS JOIN (SELECT ?::uuid AS cursor_id) cursor_arg
                    WHERE cursor_id IS NULL OR business_id > cursor_id
                    ORDER BY business_id LIMIT ?
                )
                SELECT totals.n, page.* FROM
                    (SELECT (SELECT count(*) FROM members) AS n FROM proof WHERE complete) totals
                    LEFT JOIN page ON true ORDER BY business_id
                """, rs -> {
                    if (!rs.next()) return Optional.empty();
                    long total = rs.getLong("n");
                    var rows = new ArrayList<SupportMember>();
                    do {
                        var id = rs.getObject("business_id", UUID.class);
                        if (id != null) rows.add(new SupportMember(id, rs.getObject("partition_id", UUID.class),
                                rs.getObject("event_id", UUID.class), rs.getLong("import_order"),
                                rs.getTimestamp("occurred_at").toInstant()));
                    } while (rs.next());
                    return Optional.of(new SupportPage(total, List.copyOf(rows)));
                }, args.toArray());
    }

    private static final String SUPPORT_FACTS = """
            WITH requested AS (
                SELECT * FROM unnest(?::uuid[],?::bigint[]) AS r(team_id,mark)
            ), covered AS (
                SELECT p.id,r.mark FROM requested r
                JOIN reporting.metric_partition p ON p.team_id=r.team_id AND p.dataset=? AND p.feed=?
                JOIN reporting.metric_coverage c ON c.partition_id=p.id AND c.watermark=r.mark
                    AND c.from_time<=? AND c.until_time>=?
            ), proof AS (
                SELECT (SELECT count(*) FROM covered)=(SELECT count(*) FROM requested) AS complete
            ), facts AS (
                SELECT f.* FROM covered k JOIN reporting.metric_event_fact f
                    ON f.partition_id=k.id AND f.import_order<=k.mark
                WHERE f.occurred_at>=? AND f.occurred_at<?
            )
            """;

    private static Optional<Object[]> supportArgs(Set<Partition> authorizedSelection, Map<Partition, Cut> savedCuts) {
        if (authorizedSelection.isEmpty() || !authorizedSelection.equals(savedCuts.keySet())) return Optional.empty();
        List<Partition> selected = List.copyOf(authorizedSelection);
        Partition first = selected.getFirst();
        if (first.feed() != Feed.TICKET_RECEIVED && first.feed() != Feed.TICKET_RESOLVED)
            throw new IllegalArgumentException("Expected received or resolved ticket metric");
        Cut period = savedCuts.get(first);
        if (period == null) return Optional.empty();
        for (Partition p : selected) {
            Cut c = savedCuts.get(p);
            if (p.dataset() != first.dataset() || p.feed() != first.feed() || c == null || !p.equals(c.partition())
                    || c.watermark().isEmpty() || !period.from().equals(c.from()) || !period.until().equals(c.until()))
                return Optional.empty();
        }

        return Optional.of(new Object[]{new SqlArrayValue("uuid", selected.stream().map(Partition::teamId).toArray()),
                new SqlArrayValue("bigint", selected.stream().map(p -> savedCuts.get(p).watermark().orElseThrow()).toArray()),
                first.dataset().name(), first.feed().name(), Timestamp.from(period.from().truncatedTo(ChronoUnit.MICROS)),
                Timestamp.from(ceilMicros(period.until())), Timestamp.from(ceilMicros(period.from())),
                Timestamp.from(ceilMicros(period.until()))});
    }

    private static Instant ceilMicros(Instant instant) {
        Instant floor = instant.truncatedTo(ChronoUnit.MICROS);
        return floor.equals(instant) ? floor : floor.plus(1, ChronoUnit.MICROS);
    }

    private static Reading unavailable() {
        return new Reading(Availability.SOURCE_UNAVAILABLE, Optional.empty());
    }
}
