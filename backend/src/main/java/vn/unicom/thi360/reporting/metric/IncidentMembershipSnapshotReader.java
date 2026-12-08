package vn.unicom.thi360.reporting.metric;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.*;
import vn.unicom.thi360.support.workflow.spi.IncidentMembershipSource;
import vn.unicom.thi360.support.workflow.spi.IncidentMembershipSource.*;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowGraph;
import java.util.Objects;
import org.springframework.transaction.annotation.Isolation;

/** Historical state comes only from FLOW's commit stream. Current FLOW visibility never reconstructs history. */
@Service
public class IncidentMembershipSnapshotReader {
    private final JdbcTemplate db;
    private final TransactionTemplate writes;
    private final Optional<IncidentMembershipSource> source;
    private final Optional<SupportWorkflowGraph> graph;

    public IncidentMembershipSnapshotReader(JdbcTemplate db, PlatformTransactionManager transactions, Optional<IncidentMembershipSource> source,
                                            Optional<SupportWorkflowGraph> graph) {
        this.db = db;
        this.writes = new TransactionTemplate(transactions);
        this.source = source;
        this.graph = graph;
    }

    /** Trusted import: dataset identifies the configured producer, not a label chosen by a report filter.
     * Caller authorizes exactly these teams. A missing cut is unavailable and must not be repinned on reopen. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Optional<UUID> capture(Dataset dataset, Set<UUID> authorizedTeams, Instant from, Instant until) {
        var teams = Set.copyOf(authorizedTeams);
        if (!from.isBefore(until)) throw new IllegalArgumentException("Invalid incident period");
        // The published FLOW feed is the operational dataset. It carries no preview/test discriminator.
        if (dataset != Dataset.OFFICIAL || teams.isEmpty() || source.isEmpty()) return Optional.empty();
        var provider = source.get();
        Cut cut;
        Optional<Set<Membership>> members;
        try {
            cut = provider.capture(teams);
            if (cut == null || !teams.equals(cut.teams()) || cut.epoch() == null || cut.coveredFrom() == null
                    || cut.capturedAt() == null || cut.bootstrapThrough() < 0 || cut.through() < cut.bootstrapThrough()
                    || cut.capturedAt().isBefore(cut.coveredFrom()) || until.isAfter(cut.capturedAt())) return Optional.empty();
            members = memberships(provider, cut, from, until);
        } catch (DataAccessException | IllegalStateException sourceUnavailable) {
            return Optional.empty();
        }
        return members.map(rows -> writes.execute(tx -> persist(dataset, teams, from, until, cut, rows)));
    }

    private UUID persist(Dataset dataset, Set<UUID> teams, Instant from, Instant until, Cut cut, Set<Membership> rows) {
        UUID id = UUID.randomUUID();
        db.update("""
                INSERT INTO reporting.incident_membership_snapshot
                (id,dataset,team_ids,epoch,bootstrap_through,source_through,covered_from,captured_at,period_from,period_until)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """, id, dataset.name(), teamArray(teams), cut.epoch(), cut.bootstrapThrough(), cut.through(),
                Timestamp.from(cut.coveredFrom()), Timestamp.from(cut.capturedAt()), Timestamp.from(from), Timestamp.from(until));
        if (!rows.isEmpty()) db.batchUpdate("""
                INSERT INTO reporting.incident_membership_snapshot_row(snapshot_id,team_id,incident_id) VALUES (?,?,?)
                """, rows, 500, (ps, member) -> {
                    ps.setObject(1,id); ps.setObject(2,member.queue()); ps.setObject(3,member.incident());
                });
        return id;
    }

    record Membership(UUID queue, UUID incident, Instant created) {}

    static Optional<Set<Membership>> memberships(IncidentMembershipSource provider, Cut cut, Instant from, Instant until) {
        var active = new HashMap<UUID,Membership>();
        var creation = new HashMap<UUID,Instant>();
        long after = 0;
        do {
            Page page = provider.read(cut, after, 500);
            if (page == null || page.facts() == null || page.scannedThrough() > cut.through()
                    || page.scannedThrough() < after || (after < cut.through() && page.scannedThrough() == after))
                return Optional.empty();
            long prior = after;
            for (Fact f : page.facts()) {
                if (f == null || f.kind() == null || f.ticketId() == null || f.incidentId() == null
                        || f.incidentCreatedAt() == null || f.position() <= prior || f.position() > page.scannedThrough()
                        || (f.kind() == Kind.BASELINE) != (f.position() <= cut.bootstrapThrough())) return Optional.empty();
                prior = f.position();
                var before = f.beforeQueue();
                var next = f.afterQueue();
                if ((before != null && !cut.teams().contains(before)) || (next != null && !cut.teams().contains(next))
                        || (before == null && next == null)) return Optional.empty();
                if (switch (f.kind()) {
                    case BASELINE, LINK -> before != null || next == null;
                    case UNLINK -> before == null || next != null;
                    case MOVE -> Objects.equals(before,next);
                }) return Optional.empty();
                Instant oldCreated = creation.putIfAbsent(f.incidentId(), f.incidentCreatedAt());
                if (oldCreated != null && !oldCreated.equals(f.incidentCreatedAt())) return Optional.empty();
                var old = active.get(f.ticketId());
                if (before == null ? old != null : old == null || !before.equals(old.queue())
                        || !old.incident().equals(f.incidentId())) return Optional.empty();
                if (next == null) active.remove(f.ticketId());
                else active.put(f.ticketId(), new Membership(next, f.incidentId(), f.incidentCreatedAt()));
            }
            after = page.scannedThrough();
        } while (after < cut.through());
        var unique = new HashSet<Membership>();
        for (var member : active.values())
            if (!member.created().isBefore(from) && member.created().isBefore(until)) unique.add(member);
        return Optional.of(Set.copyOf(unique));
    }

    /** Apply and reopen require the identical current authorized selection and independent live incident access.
     * Losing visibility invalidates the reading; do not return a silently smaller historical total. */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public Reading read(Dataset dataset, Set<UUID> authorizedTeams, Optional<UUID> saved) {
        var teams = Set.copyOf(authorizedTeams);
        if (teams.isEmpty() || saved.isEmpty() || graph.isEmpty()) return unavailable();
        var id = saved.get();
        boolean exact = Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM reporting.incident_membership_snapshot
                              WHERE id=? AND dataset=? AND team_ids=?::uuid[])
                """, Boolean.class, id, dataset.name(), teamArray(teams)));
        if (!exact) return unavailable();
        List<UUID> ids = db.queryForList("""
                SELECT DISTINCT incident_id FROM reporting.incident_membership_snapshot_row WHERE snapshot_id=?
                """, UUID.class, id);
        for (int i=0; i<ids.size(); i+=200) {
            var batch = Set.copyOf(ids.subList(i,Math.min(i+200,ids.size())));
            if (!graph.get().visibleIncidents(batch).containsAll(batch)) return unavailable();
        }
        return new Reading(ids.isEmpty() ? Availability.CONFIRMED_ZERO : Availability.DATA,
                Optional.of(new Counts(ids.size(), Optional.empty())));
    }

    private static SqlArrayValue teamArray(Set<UUID> teams) {
        return new SqlArrayValue("uuid",teams.stream().sorted().toArray());
    }
    private static Reading unavailable() { return new Reading(Availability.SOURCE_UNAVAILABLE, Optional.empty()); }
}
