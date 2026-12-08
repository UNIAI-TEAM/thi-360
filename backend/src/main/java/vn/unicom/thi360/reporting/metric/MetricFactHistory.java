package vn.unicom.thi360.reporting.metric;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditEventView;
import vn.unicom.thi360.audit.spi.AiTask.Feature;
import vn.unicom.thi360.audit.spi.AiTask.State;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.*;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.*;
import java.util.HashMap;

/** Reporting-owned history. No background poll or source completeness is enabled by installing it. */
@Repository
public class MetricFactHistory {
    private final JdbcTemplate db;
    private final MetricEventConsumer consumer;
    private final OperationalMetricProjection projection;
    private final Optional<AiTaskUsageSource> usageSource;

    public MetricFactHistory(JdbcTemplate db, MetricEventConsumer consumer, OperationalMetricProjection projection,
                             Optional<AiTaskUsageSource> usageSource) {
        this.db = db;
        this.consumer = consumer;
        this.projection = projection;
        this.usageSource = usageSource;
    }

    public record ConfirmedPeriod(Instant from, Instant until) {
        public ConfirmedPeriod {
            // PostgreSQL stores microseconds. Never round a source attestation outwards.
            from = ceilMicros(Objects.requireNonNull(from));
            until = until.truncatedTo(ChronoUnit.MICROS);
            if (!from.isBefore(until)) throw new IllegalArgumentException("Invalid coverage");
        }
    }

    /** Import a scoped delivery and optional explicit source attestation in one transaction.
     * An omitted attestation records a new unavailable checkpoint; prior snapshots keep their old proof. */
    @Transactional
    public long importBatch(Partition p, List<AuditEventView> input, Optional<ConfirmedPeriod> attestation) {
        db.update("""
                INSERT INTO reporting.metric_partition(dataset,feed,team_id) VALUES (?,?,?)
                ON CONFLICT (dataset,feed,team_id) DO NOTHING
                """, p.dataset().name(), p.feed().name(), p.teamId());
        var checkpoint = db.queryForObject("""
                SELECT id,watermark FROM reporting.metric_partition WHERE dataset=? AND feed=?
                AND team_id IS NOT DISTINCT FROM ?::uuid FOR UPDATE
                """, (rs, n) -> new Checkpoint(rs.getObject(1, UUID.class), rs.getLong(2)),
                p.dataset().name(), p.feed().name(), p.teamId());
        long next = checkpoint.watermark();
        for (AuditEventView event : input) {
            var observed = consumer.consume(p.dataset(), Math.incrementExact(next), event);
            if (observed.isEmpty()) continue;
            Fact f = observed.get();
            if (f.feed() != p.feed() || !Objects.equals(f.teamId(), p.teamId()))
                throw new IllegalArgumentException("Event is outside the supplied source partition");
            int inserted = db.update("""
                    INSERT INTO reporting.metric_event_fact
                    (partition_id,event_id,business_id,occurred_at,import_order,task_version,feature,task_state)
                    VALUES (?,?,?,?,?,?,?,?) ON CONFLICT (partition_id,event_id) DO NOTHING
                    """, checkpoint.id(), f.eventId(), f.businessId(), Timestamp.from(f.occurredAt()), f.importOrder(),
                    f.taskVersion(), name(f.feature()), name(f.state()));
            if (inserted == 1) {
                next = f.importOrder();
                if (f.feed() == Feed.AI_TASK) {
                    var key = new AiTaskUsageSource.Transition(p.dataset(), f.businessId(), f.taskVersion(), f.eventId());
                    usageSource.flatMap(s -> s.measured(key)).ifPresent(measurement ->
                            db.update("UPDATE reporting.metric_event_fact SET ai_user_key=?,ai_units=? WHERE partition_id=? AND event_id=?",
                                    measurement.userKey(), measurement.units(), checkpoint.id(), f.eventId()));
                }
            }
        }
        long mark = Math.incrementExact(next);
        if (attestation.isPresent()) {
            var period = attestation.get();
            db.update("""
                    INSERT INTO reporting.metric_coverage(partition_id,watermark,from_time,until_time)
                    VALUES (?,?,?,?)
                    """, checkpoint.id(), mark, Timestamp.from(period.from()), Timestamp.from(period.until()));
        }
        db.update("UPDATE reporting.metric_partition SET watermark=? WHERE id=?", mark, checkpoint.id());
        return mark;
    }

    private record Checkpoint(UUID id, long watermark) {}
    private static String name(Enum<?> value) { return value == null ? null : value.name(); }
    private static Instant ceilMicros(Instant instant) {
        Instant floor = instant.truncatedTo(ChronoUnit.MICROS);
        return instant.equals(floor) ? floor : floor.plus(1, ChronoUnit.MICROS);
    }

    @Transactional(readOnly = true)
    public Reading read(Partition p, Window window, Optional<Feature> feature) {
        var proof = db.query("""
                SELECT p.id,c.from_time,c.until_time FROM reporting.metric_partition p
                JOIN reporting.metric_coverage c ON c.partition_id=p.id
                WHERE p.dataset=? AND p.feed=? AND p.team_id IS NOT DISTINCT FROM ?::uuid
                AND c.watermark=? AND c.from_time<=? AND c.until_time>=?
                """, (rs, n) -> new Proof(rs.getObject(1, UUID.class), new Coverage(p,
                        new Window(rs.getTimestamp(2).toInstant(), rs.getTimestamp(3).toInstant(), window.watermark()))),
                p.dataset().name(), p.feed().name(), p.teamId(), window.watermark(), Timestamp.from(window.from()),
                Timestamp.from(window.until())).stream().findFirst();
        if (proof.isEmpty()) return projection.read(p, window, feature, Optional.empty(), List.of());

        // For active tasks include earlier revisions; support only needs events inside the period.
        var from = Timestamp.from(ceilMicros(window.from()));
        var until = Timestamp.from(ceilMicros(window.until()));
        var usage = new HashMap<UUID, AiTaskUsageSource.Measurement>();
        var facts = db.query("""
                WITH active AS (
                    SELECT DISTINCT partition_id,business_id FROM reporting.metric_event_fact
                    WHERE partition_id=? AND import_order<=? AND occurred_at>=? AND occurred_at<?
                )
                SELECT f.* FROM active JOIN reporting.metric_event_fact f USING (partition_id,business_id)
                WHERE f.import_order<=? AND f.occurred_at<? AND (? OR f.occurred_at>=?)
                """, (rs,n) -> {
                    UUID event = rs.getObject("event_id", UUID.class);
                    UUID user = rs.getObject("ai_user_key", UUID.class);
                    if (user != null) usage.put(event, new AiTaskUsageSource.Measurement(user, rs.getLong("ai_units")));
                    return new Fact(p.dataset(), rs.getLong("import_order"), event,
                        rs.getTimestamp("occurred_at").toInstant(), p.feed(), rs.getObject("business_id", UUID.class),
                        p.teamId(), rs.getObject("task_version", Integer.class),
                        p.feed()==Feed.AI_TASK ? Feature.valueOf(rs.getString("feature")) : null,
                        p.feed()==Feed.AI_TASK ? State.valueOf(rs.getString("task_state")) : null); },
                proof.get().id(), window.watermark(), from, until, window.watermark(), until, p.feed()==Feed.AI_TASK, from);
        return projection.read(p, window, feature, Optional.of(proof.get().coverage()), facts, usage);
    }

    private record Proof(UUID id, Coverage coverage) {}
}
