package vn.unicom.thi360.support.workflow;

import static vn.unicom.thi360.support.workflow.TicketWorkflow.invalid;
import static vn.unicom.thi360.support.workflow.WorkflowBindings.*;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.intake.SupportIntake.DeskCategory;
import vn.unicom.thi360.support.intake.SupportIntake.DeskChannel;
import vn.unicom.thi360.support.intake.SupportIntake.State;
import vn.unicom.thi360.support.workflow.WorkflowCommands.Recipient;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource.Action;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class WorkflowQueries {
    record Filter(
            DeskCategory category,
            Instant from,
            Instant until,
            UUID accountId,
            UUID assigneeId,
            Realm assigneeRealm,
            boolean unassigned,
            State state,
            String code,
            boolean oldestFirst) {}

    record Entry(
            UUID ticketId,
            DeskCategory category,
            DeskChannel channel,
            UUID queueId,
            UUID accountId,
            Recipient assignee,
            State state,
            Instant receivedAt,
            long version,
            long scopeVersion,
            UUID incidentId) {}

    record Page<T>(List<T> items, long total, String nextCursor) {}

    private record QueueRow(Entry entry, Instant sortTime) {}

    private static final String LAST_ACTIVITY = """
            greatest(t.received_at, t.closed_at,
                (SELECT max(m.received_at) FROM support.message m WHERE m.ticket_id=t.id),
                (SELECT max(w.occurred_at) FROM support.workflow_change w WHERE w.ticket_id=t.id))
            """;

    record Incident(UUID incidentId, String title, Instant createdAt) {}

    record IncidentDetail(Incident incident, List<UUID> ticketIds) {}

    record History(
            UUID transitionId,
            long version,
            long scopeVersion,
            Action action,
            Recipient actor,
            UUID queueId,
            UUID incidentId,
            String reason,
            Instant occurredAt,
            String receiptChannel,
            String sourceReference,
            Instant originalReceipt,
            Instant technicalDueAt,
            String ruleVersion,
            Instant humanResponseAt,
            String responseReference) {}

    private final JdbcClient db;
    private final OperationsAccess access;

    WorkflowQueries(JdbcClient db, OperationsAccess access) {
        this.db = db;
        this.access = access;
    }

    Page<Entry> queue(int filterVersion, Filter f, String token, int size) {
        if (filterVersion != 1
                || size < 1
                || size > 100
                || (f.from() != null && f.until() != null && !f.from().isBefore(f.until()))
                || f.unassigned() && f.assigneeId() != null
                || (f.assigneeId() == null) != (f.assigneeRealm() == null)
                || f.code() != null && !f.code().matches("[a-fA-F0-9-]{1,36}")) throw invalid();
        var session = access.currentSession();
        var groups = access.queues(session, QueueAction.VIEW);
        boolean allQueues = session.realm() == Realm.MASTER;
        String scope = session + "|" + (allQueues ? "*" : new TreeSet<>(groups)) + "|" + f;
        UUID cursor = token == null ? null : cursorId(token);
        if (!allQueues && groups.isEmpty()) {
            if (cursor != null) throw invalid();
            return new Page<>(List.of(), 0, null);
        }
        var p = new HashMap<String, Object>();
        var where = new StringBuilder(" WHERE 1=1");
        if (!allQueues) {
            p.put("groups", groups);
            where.append(" AND queue_id IN (:groups)");
        }
        filter(
                where,
                p,
                "category=:category",
                "category",
                f.category() == null ? null : f.category().name());
        filter(where, p, "owner_id=:owner", "owner", f.accountId());
        filter(where, p, "assignee_id=:assignee", "assignee", f.assigneeId());
        filter(
                where,
                p,
                "assignee_realm=:realm",
                "realm",
                f.assigneeRealm() == null ? null : f.assigneeRealm().name());
        filter(
                where,
                p,
                "received_at>=:start",
                "start",
                f.from() == null ? null : Timestamp.from(f.from()));
        filter(
                where,
                p,
                "received_at<:end",
                "end",
                f.until() == null ? null : Timestamp.from(f.until()));
        filter(where, p, "state=:state", "state", f.state() == null ? null : f.state().name());
        filter(
                where,
                p,
                "id::text LIKE :code",
                "code",
                f.code() == null ? null : f.code().toLowerCase(Locale.ROOT) + "%");
        if (f.unassigned()) where.append(" AND assignee_id IS NULL");
        long total =
                db.sql("SELECT count(*) FROM support.ticket" + where)
                        .params(p)
                        .query(Long.class)
                        .single();
        String order = f.oldestFirst() ? " ASC" : " DESC";
        String sortTime = f.oldestFirst() ? "t.received_at" : LAST_ACTIVITY;
        String source = " FROM support.ticket t" + where;
        String after = "";
        if (cursor != null) {
            p.put("cursor", cursor);
            var boundary =
                    db.sql("SELECT " + sortTime + source + " AND t.id=:cursor")
                            .params(p)
                            .query(Timestamp.class)
                            .optional()
                            .orElseThrow(TicketWorkflow::invalid);
            if (!encode(scope + "|" + boundary.toInstant(), cursor).equals(token)) throw invalid();
            p.put("boundary", boundary);
            after =
                    " WHERE (sort_time,id) "
                            + (f.oldestFirst() ? ">" : "<")
                            + " (:boundary,:cursor)";
        }
        p.put("limit", size + 1);
        var rows =
                db.sql(
                                "SELECT * FROM (SELECT t.*, " + sortTime + " AS sort_time" + source + ") ranked"
                                        + after
                                        + " ORDER BY sort_time"
                                        + order
                                        + ",id"
                                        + order
                                        + " LIMIT :limit")
                        .params(p)
                        .query(WorkflowQueries::queueRow)
                        .list();
        var last = rows.size() > size ? rows.get(size - 1) : null;
        return new Page<>(
                rows.stream().limit(size).map(QueueRow::entry).toList(),
                total,
                last == null ? null : encode(scope + "|" + last.sortTime(), last.entry().ticketId()));
    }

    private static QueueRow queueRow(ResultSet r, int i) throws SQLException {
        UUID assignee = uuid(r, "assignee_id");
        var entry = new Entry(
                uuid(r, "id"), DeskCategory.valueOf(r.getString("category")),
                DeskChannel.valueOf(r.getString("channel")), uuid(r, "queue_id"),
                uuid(r, "owner_id"), assignee == null ? null : new Recipient(
                        Realm.valueOf(r.getString("assignee_realm")), assignee),
                State.valueOf(r.getString("state")), time(r, "received_at"),
                r.getLong("version"), r.getLong("scope_version"), uuid(r, "incident_id"));
        return new QueueRow(entry, time(r, "sort_time"));
    }

    private static void filter(
            StringBuilder sql, Map<String, Object> p, String predicate, String name, Object value) {
        if (value != null) {
            sql.append(" AND ").append(predicate);
            p.put(name, value);
        }
    }

    Page<Incident> incidents(String token, int size) {
        if (size < 1 || size > 100) throw invalid();
        var session = access.currentSession();
        var groups = access.queues(session, QueueAction.VIEW);
        String scope = "incidents|" + session + "|" + new TreeSet<>(groups);
        var cursor = decode(scope, token);
        if (groups.isEmpty()) return new Page<>(List.of(), 0, null);
        var where = " FROM support.incident i WHERE " + TicketWorkflow.VISIBLE_INCIDENT;
        var scopeParams = TicketWorkflow.visibility(session, groups);
        Timestamp boundary =
                cursor == null
                        ? null
                        : db.sql("SELECT i.created_at" + where + " AND i.id=:cursor")
                                .params(scopeParams)
                                .param("cursor", cursor)
                                .query(Timestamp.class)
                                .optional()
                                .orElseThrow(TicketWorkflow::invalid);
        long total =
                db.sql("SELECT count(*)" + where).params(scopeParams).query(Long.class).single();
        var q =
                db.sql(
                                "SELECT i.id,i.title,i.created_at"
                                        + where
                                        + (cursor == null
                                                ? ""
                                                : " AND (i.created_at,i.id)<(:boundary,:cursor)")
                                        + " ORDER BY i.created_at DESC,i.id DESC LIMIT :n")
                        .params(scopeParams)
                        .param("n", size + 1);
        if (cursor != null) q = q.param("cursor", cursor).param("boundary", boundary);
        var rows =
                q.query(
                                (r, i) ->
                                        new Incident(
                                                uuid(r, "id"),
                                                r.getString("title"),
                                                time(r, "created_at")))
                        .list();
        return new Page<>(
                rows.stream().limit(size).toList(),
                total,
                rows.size() > size ? encode(scope, rows.get(size - 1).incidentId()) : null);
    }

    IncidentDetail incident(UUID id) {
        var session = access.currentSession();
        var groups = access.queues(session, QueueAction.VIEW);
        if (groups.isEmpty()) throw new NotFoundException(null);
        var row =
                db.sql(
                                "SELECT id,title,created_at FROM support.incident i WHERE i.id=:id"
                                        + " AND "
                                        + TicketWorkflow.VISIBLE_INCIDENT)
                        .param("id", id)
                        .params(TicketWorkflow.visibility(session, groups))
                        .query(
                                (r, i) ->
                                        new Incident(
                                                uuid(r, "id"),
                                                r.getString("title"),
                                                time(r, "created_at")))
                        .optional()
                        .orElseThrow(() -> new NotFoundException(null));
        var tickets =
                db.sql(
                                "SELECT id FROM support.ticket WHERE incident_id=:id AND queue_id"
                                        + " IN (:groups) ORDER BY received_at DESC,id DESC")
                        .param("id", id)
                        .param("groups", groups)
                        .query(UUID.class)
                        .list();
        return new IncidentDetail(row, tickets);
    }

    Page<History> history(UUID ticket, String token, int size) {
        if (size < 1 || size > 100) throw invalid();
        var session = access.currentSession();
        var groups = access.queues(session, QueueAction.MODIFY);
        boolean allQueues = session.realm() == Realm.MASTER;
        boolean exists = allQueues
                ? db.sql("SELECT id FROM support.ticket WHERE id=:id")
                        .param("id", ticket)
                        .query(UUID.class)
                        .optional()
                        .isPresent()
                : (!groups.isEmpty()
                        && db.sql("SELECT id FROM support.ticket WHERE id=:id AND queue_id IN (:groups)")
                                .param("id", ticket)
                                .param("groups", groups)
                                .query(UUID.class)
                                .optional()
                                .isPresent());
        if (!exists) throw new NotFoundException(null);
        String scope = "history|" + ticket + "|" + session + "|" + (allQueues ? "*" : new TreeSet<>(groups));
        var cursor = decode(scope, token);
        long total =
                db.sql("SELECT count(*) FROM support.workflow_change WHERE ticket_id=?")
                        .param(ticket)
                        .query(Long.class)
                        .single();
        String incidentJoin =
                allQueues
                        ? "LEFT JOIN support.incident i ON i.id=w.incident_id"
                        : "LEFT JOIN support.incident i ON i.id=w.incident_id AND "
                                + TicketWorkflow.VISIBLE_INCIDENT;
        var q =
                db.sql(
                                """
SELECT w.*,i.id AS visible_incident,r.channel,r.source_reference,r.received_at,r.due_at,r.rule_version,
       r.responded_at,r.response_reference FROM support.workflow_change w
LEFT JOIN support.channel_receipt r ON r.id=w.id OR r.response_change_id=w.id
"""
                                        + incidentJoin
                                        + " WHERE w.ticket_id=:ticket"
                                        + (cursor == null
                                                ? ""
                                                : " AND w.ticket_version<(SELECT ticket_version"
                                                        + " FROM support.workflow_change WHERE"
                                                        + " id=:cursor AND ticket_id=:ticket)")
                                        + " ORDER BY w.ticket_version DESC LIMIT :n")
                        .param("ticket", ticket)
                        .param("n", size + 1);
        if (!allQueues) q = q.params(TicketWorkflow.visibility(session, groups));
        if (cursor != null) q = q.param("cursor", cursor);
        var rows =
                q.query(
                                (r, i) -> {
                                    Instant receipt = time(r, "received_at");
                                    return new History(
                                            uuid(r, "id"),
                                            r.getLong("ticket_version"),
                                            r.getLong("scope_version"),
                                            Action.valueOf(r.getString("action")),
                                            new Recipient(
                                                    Realm.valueOf(r.getString("actor_realm")),
                                                    uuid(r, "actor_id")),
                                            uuid(r, "queue_id"),
                                            uuid(r, "visible_incident"),
                                            r.getString("reason"),
                                            time(r, "occurred_at"),
                                            r.getString("channel"),
                                            r.getString("source_reference"),
                                            receipt,
                                            time(r, "due_at"),
                                            r.getString("rule_version"),
                                            time(r, "responded_at"),
                                            r.getString("response_reference"));
                                })
                        .list();
        return new Page<>(
                rows.stream().limit(size).toList(),
                total,
                rows.size() > size ? encode(scope, rows.get(size - 1).transitionId()) : null);
    }

    private static String encode(String scope, UUID id) {
        UUID tag = UUID.nameUUIDFromBytes((scope + "|" + id).getBytes(StandardCharsets.UTF_8));
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        ByteBuffer.allocate(32)
                                .putLong(id.getMostSignificantBits())
                                .putLong(id.getLeastSignificantBits())
                                .putLong(tag.getMostSignificantBits())
                                .putLong(tag.getLeastSignificantBits())
                                .array());
    }

    private static UUID decode(String scope, String token) {
        if (token == null) return null;
        var id = cursorId(token);
        if (!encode(scope, id).equals(token)) throw invalid();
        return id;
    }

    private static UUID cursorId(String token) {
        try {
            var raw = Base64.getUrlDecoder().decode(token);
            if (raw.length != 32) throw invalid();
            var buf = ByteBuffer.wrap(raw);
            return new UUID(buf.getLong(), buf.getLong());
        } catch (IllegalArgumentException ex) {
            throw invalid();
        }
    }
}
