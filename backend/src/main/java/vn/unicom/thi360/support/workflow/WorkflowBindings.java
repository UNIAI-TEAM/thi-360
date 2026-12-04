package vn.unicom.thi360.support.workflow;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

import vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;

@Repository
class WorkflowBindings implements SupportWorkflowSource {
    private final JdbcClient db;

    WorkflowBindings(JdbcClient db) {
        this.db = db;
    }

    public Map<UUID, Ticket> tickets(Set<UUID> ids) {
        return exact(
                ids,
                """
SELECT t.*, (SELECT min(received_at) FROM support.message WHERE ticket_id=t.id
    AND kind IN ('REPLY','CONCLUSION')) AS first_reply FROM support.ticket t WHERE t.id=ANY(?)
""",
                (r, i) -> {
                    Instant received = time(r, "received_at");
                    return new Ticket(
                            uuid(r, "id"),
                            uuid(r, "queue_id"),
                            uuid(r, "owner_id"),
                            uuid(r, "incident_id"),
                            r.getLong("version"),
                            r.getLong("scope_version"),
                            r.getString("channel"),
                            received,
                            time(r, "closed_at"),
                            time(r, "first_reply"),
                            SupportSlaCalendar.technicalDue(received));
                });
    }

    public Map<UUID, Change> changes(Set<UUID> ids) {
        return exact(
                ids,
                "SELECT * FROM support.workflow_change WHERE id=ANY(?)",
                (r, i) ->
                        new Change(
                                uuid(r, "id"),
                                uuid(r, "ticket_id"),
                                r.getLong("ticket_version"),
                                r.getLong("scope_version"),
                                Action.valueOf(r.getString("action")),
                                uuid(r, "queue_id"),
                                uuid(r, "incident_id"),
                                time(r, "occurred_at")));
    }

    public Map<UUID, Incident> incidents(Set<UUID> ids) {
        return exact(
                ids,
                "SELECT id,queue_id,created_at FROM support.incident WHERE id=ANY(?)",
                (r, i) -> new Incident(uuid(r, "id"), uuid(r, "queue_id"), time(r, "created_at")));
    }

    private <T> Map<UUID, T> exact(Set<UUID> ids, String sql, RowMapper<T> row) {
        if (ids.isEmpty()) return Map.of();
        return db.sql(sql)
                .param(new SqlArrayValue("uuid", ids.toArray()))
                .query(
                        r -> {
                            Map<UUID, T> result = new HashMap<>();
                            while (r.next())
                                result.put(uuid(r, "id"), row.mapRow(r, result.size()));
                            return Map.copyOf(result);
                        });
    }

    static UUID uuid(ResultSet r, String column) throws SQLException {
        return r.getObject(column, UUID.class);
    }

    static Instant time(ResultSet r, String column) throws SQLException {
        var timestamp = r.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
