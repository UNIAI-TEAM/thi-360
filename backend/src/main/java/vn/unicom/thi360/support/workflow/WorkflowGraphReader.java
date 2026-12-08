package vn.unicom.thi360.support.workflow;

import static vn.unicom.thi360.support.workflow.WorkflowBindings.uuid;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowGraph;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource.Action;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

@Repository
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class WorkflowGraphReader implements SupportWorkflowGraph {
    private final JdbcClient db;
    private final OperationsAccess access;
    private static final String VISIBLE_EDGES =
            """
FROM support.workflow_change w
JOIN support.ticket ticket ON ticket.id=w.ticket_id
LEFT JOIN support.incident i ON i.id=w.incident_id AND
"""
                    + TicketWorkflow.VISIBLE_INCIDENT
                    + " WHERE ticket.queue_id IN (:groups)";
    private static final String EDGES =
            "SELECT w.id,w.action,w.ticket_id,i.id AS visible_incident,w.occurred_at " + VISIBLE_EDGES;

    WorkflowGraphReader(JdbcClient db, OperationsAccess access) {
        this.db = db;
        this.access = access;
    }

    public Set<UUID> visibleIncidents(Set<UUID> ids) {
        if (ids.isEmpty()) return Set.of();
        var s = access.currentSession();
        var groups = access.queues(s, QueueAction.VIEW);
        if (groups.isEmpty()) return Set.of();
        return Set.copyOf(
                db.sql(
                                "SELECT i.id FROM support.incident i WHERE i.id=ANY(:ids) AND "
                                        + TicketWorkflow.VISIBLE_INCIDENT)
                        .params(TicketWorkflow.visibility(s, groups))
                        .param("ids", new SqlArrayValue("uuid", ids.toArray()))
                        .query(UUID.class)
                        .list());
    }

    public Map<UUID, Edge> visibleChanges(Set<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        var s = access.currentSession();
        var groups = access.queues(s, QueueAction.VIEW);
        if (groups.isEmpty()) return Map.of();
        return db.sql(EDGES + " AND w.id=ANY(:ids)")
                .params(TicketWorkflow.visibility(s, groups))
                .param("ids", new SqlArrayValue("uuid", ids.toArray()))
                .query(
                        r -> {
                            Map<UUID, Edge> result = new HashMap<>();
                            while (r.next()) {
                                var e = edge(r);
                                result.put(e.changeId(), e);
                            }
                            return Map.copyOf(result);
                        });
    }

    public Page page(Origin origin, UUID id, UUID after, int limit) {
        if (limit < 1 || limit > 100)
            throw new IllegalArgumentException("Page size must be 1 to 100");
        Objects.requireNonNull(origin);
        var s = access.currentSession();
        var groups = access.queues(s, QueueAction.VIEW);
        if (groups.isEmpty()) {
            if (after != null) throw TicketWorkflow.invalid();
            return new Page(List.of(), null);
        }
        String order = origin == Origin.TICKET ? "ticket_version" : "incident_revision";
        String visibleOrigin = origin == Origin.TICKET ? "w.ticket_id=:id" : "i.id=:id";
        var scope = TicketWorkflow.visibility(s, groups);
        Long boundary =
                after == null
                        ? null
                        : db.sql(
                                        "SELECT w."
                                                + order
                                                + " "
                                                + VISIBLE_EDGES
                                                + " AND "
                                                + visibleOrigin
                                                + " AND w.id=:after")
                                .params(scope)
                                .param("id", id)
                                .param("after", after)
                                .query(Long.class)
                                .optional()
                                .orElseThrow(TicketWorkflow::invalid);
        String continuation = after == null ? "" : " AND w." + order + "<:boundary";
        var query =
                db.sql(
                                EDGES
                                        + " AND "
                                        + visibleOrigin
                                        + continuation
                                        + " ORDER BY w."
                                        + order
                                        + " DESC LIMIT :n")
                        .params(scope)
                        .param("id", id)
                        .param("n", limit + 1);
        if (after != null) query = query.param("boundary", boundary);
        var rows = query.query((r, i) -> edge(r)).list();
        return new Page(
                rows.stream().limit(limit).toList(),
                rows.size() > limit ? rows.get(limit - 1).changeId() : null);
    }

    private static Edge edge(ResultSet r) throws SQLException {
        return new Edge(
                uuid(r, "id"),
                Action.valueOf(r.getString("action")),
                uuid(r, "ticket_id"),
                uuid(r, "visible_incident"),
                r.getTimestamp("occurred_at").toInstant());
    }
}
