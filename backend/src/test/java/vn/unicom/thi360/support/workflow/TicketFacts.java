package vn.unicom.thi360.support.workflow;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Test oracle for the persisted ticket row the support workflow writes. */
public record TicketFacts(UUID ticketId, UUID queueId, UUID ownerId, long ticketVersion, long scopeVersion,
                          Instant receivedAt, Instant firstPublicResponseAt, Instant internalResponseDueAt) {

    public static TicketFacts of(JdbcTemplate jdbc, UUID ticket) {
        return jdbc.queryForObject("""
                SELECT t.id,t.queue_id,t.owner_id,t.version,t.scope_version,t.received_at,
                       (SELECT min(received_at) FROM support.message WHERE ticket_id=t.id
                          AND kind IN ('REPLY','CONCLUSION')) AS first_reply
                FROM support.ticket t WHERE t.id=?
                """, (r, n) -> {
            Instant received = time(r.getTimestamp("received_at"));
            return new TicketFacts(r.getObject("id", UUID.class), r.getObject("queue_id", UUID.class),
                    r.getObject("owner_id", UUID.class), r.getLong("version"), r.getLong("scope_version"),
                    received, time(r.getTimestamp("first_reply")), SupportSlaCalendar.technicalDue(received));
        }, ticket);
    }

    private static Instant time(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
