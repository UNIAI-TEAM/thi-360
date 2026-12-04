package vn.unicom.thi360.support.workflow;

import static vn.unicom.thi360.support.workflow.WorkflowBindings.time;
import static vn.unicom.thi360.support.workflow.WorkflowBindings.uuid;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import vn.unicom.thi360.support.workflow.spi.IncidentMembershipSource;

import java.util.*;

@Repository
class IncidentMembershipFeed implements IncidentMembershipSource {
    private final JdbcClient db;

    IncidentMembershipFeed(JdbcClient db) {
        this.db = db;
    }

    public Cut capture(Set<UUID> authorizedTeams) {
        var teams = Set.copyOf(authorizedTeams);
        if (teams.isEmpty()) throw new IllegalArgumentException("A team selection is required");
        return db.sql(
                        "SELECT *,statement_timestamp() AS captured_at FROM"
                            + " support.incident_membership_head WHERE singleton")
                .query(
                        (r, i) ->
                                new Cut(
                                        uuid(r, "epoch"),
                                        time(r, "covered_from"),
                                        r.getLong("bootstrap_through"),
                                        r.getLong("recorded_through"),
                                        time(r, "captured_at"),
                                        teams))
                .single();
    }

    @org.springframework.transaction.annotation.Transactional(
            readOnly = true,
            isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Page read(Cut cut, long afterExclusive, int limit) {
        if (limit < 1
                || limit > 500
                || afterExclusive < 0
                || afterExclusive > cut.through()
                || cut.through() < cut.bootstrapThrough())
            throw new IllegalArgumentException("Invalid membership page");
        var live = capture(cut.teams());
        if (!live.epoch().equals(cut.epoch())
                || !live.coveredFrom().equals(cut.coveredFrom())
                || live.bootstrapThrough() != cut.bootstrapThrough()
                || live.through() < cut.through())
            throw new IllegalStateException("Membership cut is unavailable");
        var rows =
                db.sql(
                                """
SELECT position,incident_id,incident_created_at,ticket_id,ticket_version,kind,
       CASE WHEN before_queue IN (:teams) THEN before_queue END AS before_queue,
       CASE WHEN after_queue IN (:teams) THEN after_queue END AS after_queue,effective_at,recorded_at
FROM support.incident_membership_fact WHERE position>:after AND position<=:through
AND (before_queue IN (:teams) OR after_queue IN (:teams)) ORDER BY position LIMIT :limit
""")
                        .param("teams", cut.teams())
                        .param("after", afterExclusive)
                        .param("through", cut.through())
                        .param("limit", limit + 1)
                        .query(
                                (r, i) ->
                                        new Fact(
                                                r.getLong("position"),
                                                uuid(r, "incident_id"),
                                                time(r, "incident_created_at"),
                                                uuid(r, "ticket_id"),
                                                r.getLong("ticket_version"),
                                                Kind.valueOf(r.getString("kind")),
                                                uuid(r, "before_queue"),
                                                uuid(r, "after_queue"),
                                                time(r, "effective_at"),
                                                time(r, "recorded_at")))
                        .list();
        return new Page(
                rows.stream().limit(limit).toList(),
                rows.size() > limit ? rows.get(limit - 1).position() : cut.through());
    }
}
