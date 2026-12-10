package vn.unicom.thi360.support.intake;

import static vn.unicom.thi360.support.intake.SupportIntake.*;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.security.Realm;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;

@Repository
class SupportRecords {
    private final JdbcClient db;

    SupportRecords(JdbcClient db) {
        this.db = db;
    }

    record Ticket(
            UUID id,
            String code,
            UUID owner,
            UUID queue,
            String key,
            byte[] fingerprint,
            DeskCategory category,
            DeskChannel channel,
            UUID source,
            UUID related,
            State state,
            long version,
            Instant received,
            UUID assigneeId,
            Realm assigneeRealm,
            UUID incidentId) {
        TicketReceipt receipt() {
            return new TicketReceipt(Lookup.RECORDED, key, id, received, code);
        }
    }

    record Message(
            UUID id,
            UUID ticket,
            UUID author,
            String key,
            byte[] fingerprint,
            MessageKind kind,
            String text,
            Instant received,
            boolean visible) {}

    record LearnerTicket(Ticket ticket, Instant latestVisibleAt, String shortTitle) {}

    private static final String VISIBLE =
            """
            (NOT m.hidden AND m.body IS NOT NULL AND :now <
                (CASE WHEN t.closed_at < m.received_at + interval '90 days' THEN t.closed_at
                      ELSE m.received_at END) + interval '90 days')
            """;
    private static final String MESSAGE = "SELECT m.*, " + VISIBLE
            + " AS visible FROM support.message m JOIN support.ticket t ON m.ticket_id=t.id";

    private static final String LEARNER_TICKETS =
            "SELECT t.*, greatest(t.received_at, (SELECT max(m.received_at) FROM support.message m"
                    + " WHERE m.ticket_id=t.id AND m.kind <> 'NOTE' AND " + VISIBLE
                    + ")) AS latest_visible_at, (SELECT left(btrim(regexp_replace(m.body, '[[:space:]]+', ' ', 'g')),81)"
                    + " FROM support.message m WHERE m.ticket_id=t.id AND m.author_id=t.owner_id AND m.kind='INITIAL' AND "
                    + VISIBLE + ") AS short_title FROM support.ticket t WHERE t.owner_id=:owner";

    LearnerTicket learnerTicket(UUID owner, UUID id, Instant now) {
        return db.sql(LEARNER_TICKETS + " AND t.id=:id")
                .param("owner", owner).param("id", id).param("now", java.sql.Timestamp.from(now))
                .query(SupportRecords::learnerTicketRow).optional().orElseThrow(SupportRecords::missing);
    }

    List<LearnerTicket> learnerTickets(UUID owner, SupportPage page, Instant now, State state) {
        String after = page.cursor() == null ? "" : "WHERE (latest_visible_at,id) < (:at,:id)";
        String filtered = LEARNER_TICKETS + (state == null ? "" : " AND t.state=:state");
        var q = db.sql("SELECT * FROM (" + filtered + ") visible " + after
                        + " ORDER BY latest_visible_at DESC,id DESC LIMIT :limit")
                .param("owner", owner).param("now", java.sql.Timestamp.from(now)).param("limit", page.size()+1);
        if (state != null) q = q.param("state", state.name());
        if (page.cursor() != null)
            q = q.param("at", java.sql.Timestamp.from(page.at())).param("id", page.cursor());
        return q.query(SupportRecords::learnerTicketRow).list();
    }

    private static LearnerTicket learnerTicketRow(ResultSet r, int i) throws SQLException {
        String title = r.getString("short_title");
        if (title != null && title.codePointCount(0, title.length()) > 80) {
            title = title.substring(0, title.offsetByCodePoints(0, 79)) + "…";
        }
        return new LearnerTicket(ticketRow(r, i), r.getTimestamp("latest_visible_at").toInstant(),
                title == null || title.isBlank() ? null : title);
    }

    static NotFoundException missing() {
        return new NotFoundException(null);
    }

    Ticket ticket(UUID id, UUID owner, boolean lock) {
        var q =
                db.sql(
                                "SELECT * FROM support.ticket WHERE id=:id"
                                        + (owner == null ? "" : " AND owner_id=:owner")
                                        + (lock ? " FOR UPDATE" : " FOR SHARE"))
                        .param("id", id);
        if (owner != null) q = q.param("owner", owner);
        return q.query(SupportRecords::ticketRow).optional().orElseThrow(SupportRecords::missing);
    }

    Optional<Ticket> byKey(UUID owner, String key) {
        return db.sql("SELECT * FROM support.ticket WHERE owner_id=:owner AND request_key=:key")
                .param("owner", owner)
                .param("key", key)
                .query(SupportRecords::ticketRow)
                .optional();
    }

    Optional<Message> sent(UUID ticket, UUID author, String key, Instant now) {
        return db.sql(
                        MESSAGE
                                + " WHERE m.ticket_id=:ticket AND m.author_id=:author AND"
                                + " m.message_key=:key")
                .param("ticket", ticket)
                .param("author", author)
                .param("key", key)
                .param("now", java.sql.Timestamp.from(now))
                .query(SupportRecords::messageRow)
                .optional();
    }

    List<Ticket> tickets(UUID owner, Set<UUID> queues, boolean allQueues, UUID cursor, int limit) {
        if (owner == null && !allQueues && queues.isEmpty()) return List.of();
        String scope = owner != null ? "owner_id=:owner" : (allQueues ? "TRUE" : "queue_id IN (:queues)");
        String sql = "SELECT * FROM support.ticket WHERE " + scope;
        if (cursor != null)
            sql +=
                    " AND (received_at,id) < (SELECT received_at,id FROM support.ticket WHERE"
                        + " id=:cursor AND "
                            + scope
                            + ")";
        var q =
                db.sql(sql + " ORDER BY received_at DESC,id DESC LIMIT :limit")
                        .param("limit", limit);
        if (owner != null) q = q.param("owner", owner);
        else if (!allQueues) q = q.param("queues", queues);
        if (cursor != null) q = q.param("cursor", cursor);
        return q.query(SupportRecords::ticketRow).list();
    }

    Optional<QuestionConflictInfo> questionConflict(UUID ticketId) {
        return db.sql("""
                SELECT qc.question_id, qc.question_version_no, qc.description, qc.report_count, t.source_id
                FROM support.question_conflict qc
                JOIN support.ticket t ON t.id = qc.ticket_id
                WHERE qc.ticket_id = ?
                """)
                .param(ticketId)
                .query((r, i) -> new QuestionConflictInfo(
                        uuid(r, "question_id"),
                        r.getInt("question_version_no"),
                        r.getString("description"),
                        r.getInt("report_count"),
                        uuid(r, "source_id")))
                .optional();
    }

    Map<UUID, QuestionConflictInfo> questionConflicts(Collection<UUID> ticketIds) {
        if (ticketIds.isEmpty()) return Map.of();
        return db.sql("""
                SELECT qc.ticket_id, qc.question_id, qc.question_version_no, qc.description, qc.report_count, t.source_id
                FROM support.question_conflict qc
                JOIN support.ticket t ON t.id = qc.ticket_id
                WHERE qc.ticket_id = ANY (?)
                """)
                .param(new SqlArrayValue("uuid", ticketIds.toArray()))
                .query(rs -> {
                    var result = new HashMap<UUID, QuestionConflictInfo>();
                    while (rs.next()) {
                        result.put(
                                uuid(rs, "ticket_id"),
                                new QuestionConflictInfo(
                                        uuid(rs, "question_id"),
                                        rs.getInt("question_version_no"),
                                        rs.getString("description"),
                                        rs.getInt("report_count"),
                                        uuid(rs, "source_id")));
                    }
                    return Map.copyOf(result);
                });
    }

    static String messageScope(boolean desk) {
        return "m.ticket_id=:ticket" + (desk ? "" : " AND m.kind<>'NOTE'");
    }

    record DestinationRow(UUID queue, UUID file) {}

    /** Scope, retention and candidate links are evaluated in one statement snapshot. */
    List<DestinationRow> destination(UUID ticket, UUID message, UUID owner, Set<UUID> queues, Instant now) {
        boolean desk = owner == null;
        if (desk && queues.isEmpty()) return List.of();
        String sql = "SELECT t.queue_id, " + (message == null ? "NULL::uuid" : "f.file_id")
                + " AS file_id FROM support.ticket t "
                + (message == null ? "" : "JOIN support.message m ON m.ticket_id=t.id "
                        + "LEFT JOIN support.message_file f ON f.message_id=m.id ")
                + "WHERE t.id=:ticket AND "
                + (desk ? "t.queue_id IN (:queues)" : "t.owner_id=:owner");
        if (message != null) sql += " AND " + messageScope(desk) + " AND m.id=:message AND "
                + VISIBLE + " ORDER BY f.file_id";
        var q = db.sql(sql).param("ticket", ticket);
        q = desk ? q.param("queues", queues) : q.param("owner", owner);
        if (message != null) q = q.param("message", message).param("now", java.sql.Timestamp.from(now));
        return q.query((rs, i) -> new DestinationRow(uuid(rs, "queue_id"), uuid(rs, "file_id"))).list();
    }

    List<Message> messages(UUID ticket, boolean desk, UUID cursor, int limit, Instant now) {
        String scope = messageScope(desk);
        String sql = "SELECT * FROM (" + MESSAGE + " WHERE " + scope + ") v WHERE visible";
        if (cursor != null)
            sql +=
                    " AND (received_at,id) < (SELECT m.received_at,m.id FROM support.message m"
                        + " WHERE m.id=:cursor AND "
                            + scope
                            + ")";
        var q =
                db.sql(sql + " ORDER BY received_at DESC,id DESC LIMIT :limit")
                        .param("ticket", ticket)
                        .param("now", java.sql.Timestamp.from(now))
                        .param("limit", limit);
        if (cursor != null) q = q.param("cursor", cursor);
        return q.query(SupportRecords::messageRow).list();
    }

    List<UUID> files(UUID message) {
        return db.sql(
                        "SELECT file_id FROM support.message_file WHERE message_id=? ORDER BY"
                            + " file_id")
                .param(message)
                .query(UUID.class)
                .list();
    }

    Optional<String> ticketSummary(UUID ticketId, Instant now) {
        return db.sql("""
                SELECT COALESCE(
                    (SELECT left(btrim(regexp_replace(m.body, '[[:space:]]+', ' ', 'g')), 145)
                     FROM support.message m
                     WHERE m.ticket_id = t.id
                       AND m.kind = 'INITIAL'
                       AND NOT m.hidden
                       AND m.body IS NOT NULL
                       AND :now < (CASE WHEN t.closed_at < m.received_at + interval '90 days' THEN t.closed_at
                                        ELSE m.received_at END) + interval '90 days'
                     ORDER BY m.received_at ASC, m.id ASC
                     LIMIT 1),
                    (SELECT left(btrim(regexp_replace(qc.description, '[[:space:]]+', ' ', 'g')), 145)
                     FROM support.question_conflict qc
                     WHERE qc.ticket_id = t.id
                     LIMIT 1)
                ) AS summary_raw
                FROM support.ticket t
                WHERE t.id = :id
                """)
                .param("id", ticketId)
                .param("now", java.sql.Timestamp.from(now))
                .query((r, i) -> SupportDisplay.truncateSummary(
                        r.getString("summary_raw"), SupportDisplay.QUEUE_SUMMARY_MAX_CHARS))
                .optional()
                .filter(Objects::nonNull);
    }

    Optional<Instant> openResponseDueAt(UUID ticketId) {
        return db.sql("""
                SELECT LEAST(
                    (SELECT MIN(r.due_at)
                     FROM support.channel_receipt r
                     WHERE r.ticket_id = t.id AND r.responded_at IS NULL),
                    (SELECT e.due_at
                     FROM support.refund_clock_evidence e
                     JOIN support.workflow_change w ON w.id = e.change_id
                     WHERE e.ticket_id = t.id
                       AND e.kind = 'EMAIL'
                       AND e.email_fields = 7
                       AND e.due_at IS NOT NULL
                       AND NOT EXISTS (
                           SELECT 1 FROM support.refund_clock_evidence resp
                           WHERE resp.ticket_id = t.id
                             AND resp.kind = 'HUMAN_RESPONSE'
                             AND resp.related_email = e.change_id
                       )
                     ORDER BY e.effective_at ASC, w.ticket_version ASC
                     LIMIT 1)
                ) AS response_due_at
                FROM support.ticket t
                WHERE t.id = :id AND t.state <> 'RESOLVED'
                """)
                .param("id", ticketId)
                .query((r, i) -> {
                    var ts = r.getTimestamp("response_due_at");
                    return ts == null ? null : ts.toInstant();
                })
                .optional()
                .filter(Objects::nonNull);
    }

    Optional<DeskIncidentSummary> incidentSummary(UUID incidentId) {
        if (incidentId == null) return Optional.empty();
        return db.sql("SELECT id, code, title FROM support.incident WHERE id = ?")
                .param(incidentId)
                .query((r, i) -> new DeskIncidentSummary(
                        uuid(r, "id"),
                        r.getString("code"),
                        r.getString("title")))
                .optional();
    }

    private static Ticket ticketRow(ResultSet r, int i) throws SQLException {
        UUID assigneeId = uuid(r, "assignee_id");
        String realmName = r.getString("assignee_realm");
        return new Ticket(
                uuid(r, "id"),
                r.getString("code"),
                uuid(r, "owner_id"),
                uuid(r, "queue_id"),
                r.getString("request_key"),
                r.getBytes("fingerprint"),
                DeskCategory.valueOf(r.getString("category")),
                DeskChannel.valueOf(r.getString("channel")),
                uuid(r, "source_id"),
                uuid(r, "related_id"),
                State.valueOf(r.getString("state")),
                r.getLong("version"),
                r.getTimestamp("received_at").toInstant(),
                assigneeId,
                assigneeId == null || realmName == null ? null : Realm.valueOf(realmName),
                uuid(r, "incident_id"));
    }

    private static Message messageRow(ResultSet r, int i) throws SQLException {
        boolean visible = r.getBoolean("visible");
        return new Message(
                uuid(r, "id"),
                uuid(r, "ticket_id"),
                uuid(r, "author_id"),
                r.getString("message_key"),
                r.getBytes("fingerprint"),
                MessageKind.valueOf(r.getString("kind")),
                visible ? r.getString("body") : null,
                r.getTimestamp("received_at").toInstant(),
                visible);
    }

    private static UUID uuid(ResultSet r, String name) throws SQLException {
        return r.getObject(name, UUID.class);
    }
}
