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
