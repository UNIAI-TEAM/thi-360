package vn.unicom.thi360.support.workflow;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.support.spi.SupportReportSource;

@Service
@Transactional(readOnly = true)
class SupportReportSourceAdapter implements SupportReportSource {
    private final JdbcClient db;

    SupportReportSourceAdapter(JdbcClient db) {
        this.db = Objects.requireNonNull(db);
    }

    @Override
    public Summary summarize(Instant from, Instant until, Instant asOf, boolean allQueues, Set<UUID> queueIds) {
        Objects.requireNonNull(from, "from must not be null");
        Objects.requireNonNull(until, "until must not be null");
        Objects.requireNonNull(asOf, "asOf must not be null");
        Objects.requireNonNull(queueIds, "queueIds must not be null");
        if (!from.isBefore(until)) {
            throw new IllegalArgumentException("Invalid support report period");
        }
        if ((!allQueues && queueIds.isEmpty()) || asOf.isBefore(from)) {
            return new Summary(0, 0, 0, 0);
        }
        var queues = new SqlArrayValue("uuid", queueIds.toArray());
        var fromTs = Timestamp.from(from);
        var untilTs = Timestamp.from(until);
        var asOfTs = Timestamp.from(asOf);

        long received = db.sql("""
                SELECT COUNT(*)
                FROM support.ticket t
                WHERE t.received_at >= :from
                  AND t.received_at < :until
                  AND t.received_at <= :asOf
                  AND (:allQueues OR t.queue_id = ANY(:queues))
                """)
                .param("from", fromTs)
                .param("until", untilTs)
                .param("asOf", asOfTs)
                .param("allQueues", allQueues)
                .param("queues", queues)
                .query(Long.class)
                .single();

        long resolved = db.sql("""
                SELECT COUNT(*)
                FROM support.ticket t
                WHERE t.state = 'RESOLVED'
                  AND t.closed_at >= :from
                  AND t.closed_at < :until
                  AND t.closed_at <= :asOf
                  AND (:allQueues OR t.queue_id = ANY(:queues))
                """)
                .param("from", fromTs)
                .param("until", untilTs)
                .param("asOf", asOfTs)
                .param("allQueues", allQueues)
                .param("queues", queues)
                .query(Long.class)
                .single();

        long incidents = db.sql("""
                SELECT COUNT(DISTINCT i.id)
                FROM support.incident i
                WHERE i.created_at >= :from
                  AND i.created_at < :until
                  AND i.created_at <= :asOf
                  AND EXISTS (
                      SELECT 1
                      FROM support.ticket t
                      WHERE t.incident_id = i.id
                        AND (:allQueues OR t.queue_id = ANY(:queues))
                  )
                """)
                .param("from", fromTs)
                .param("until", untilTs)
                .param("asOf", asOfTs)
                .param("allQueues", allQueues)
                .param("queues", queues)
                .query(Long.class)
                .single();

        long firstResponseOverdue = db.sql("""
                SELECT COUNT(DISTINCT t.id)
                FROM support.ticket t
                WHERE (:allQueues OR t.queue_id = ANY(:queues))
                  AND (
                      EXISTS (
                          SELECT 1
                          FROM support.channel_receipt r
                          WHERE r.ticket_id = t.id
                            AND r.due_at >= :from
                            AND r.due_at < :until
                            AND r.due_at <= :asOf
                            AND (r.responded_at IS NULL OR r.responded_at > r.due_at)
                      )
                      OR EXISTS (
                          SELECT 1
                          FROM (
                              SELECT e.change_id, e.due_at
                              FROM support.refund_clock_evidence e
                              JOIN support.workflow_change w ON w.id = e.change_id
                              WHERE e.ticket_id = t.id
                                AND e.kind = 'EMAIL'
                                AND e.email_fields = 7
                                AND e.due_at IS NOT NULL
                              ORDER BY e.effective_at ASC, w.ticket_version ASC
                              LIMIT 1
                          ) valid_email
                          WHERE valid_email.due_at >= :from
                            AND valid_email.due_at < :until
                            AND valid_email.due_at <= :asOf
                            AND COALESCE(
                                (SELECT MIN(resp.effective_at)
                                 FROM support.refund_clock_evidence resp
                                 WHERE resp.ticket_id = t.id
                                   AND resp.kind = 'HUMAN_RESPONSE'
                                   AND resp.related_email = valid_email.change_id),
                                'infinity'::timestamptz
                            ) > valid_email.due_at
                      )
                  )
                """)
                .param("from", fromTs)
                .param("until", untilTs)
                .param("asOf", asOfTs)
                .param("allQueues", allQueues)
                .param("queues", queues)
                .query(Long.class)
                .single();

        return new Summary(received, resolved, incidents, firstResponseOverdue);
    }

    @Override
    public List<TicketRow> ticketRows(
            TicketMetric metric,
            Instant from,
            Instant until,
            Instant asOf,
            boolean allQueues,
            Set<UUID> queueIds,
            int limit) {
        Objects.requireNonNull(metric, "metric must not be null");
        Objects.requireNonNull(from, "from must not be null");
        Objects.requireNonNull(until, "until must not be null");
        Objects.requireNonNull(asOf, "asOf must not be null");
        Objects.requireNonNull(queueIds, "queueIds must not be null");
        if (!from.isBefore(until) || limit < 1 || limit > 501) {
            throw new IllegalArgumentException("Invalid ticket rows query");
        }
        if ((!allQueues && queueIds.isEmpty()) || asOf.isBefore(from)) {
            return List.of();
        }
        String sql = metric == TicketMetric.RECEIVED
                ? """
                  SELECT t.id, t.received_at AS occurred_at
                  FROM support.ticket t
                  WHERE t.received_at >= :from
                    AND t.received_at < :until
                    AND t.received_at <= :asOf
                    AND (:allQueues OR t.queue_id = ANY(:queues))
                  ORDER BY t.id ASC
                  LIMIT :limit
                  """
                : """
                  SELECT t.id, t.closed_at AS occurred_at
                  FROM support.ticket t
                  WHERE t.state = 'RESOLVED'
                    AND t.closed_at >= :from
                    AND t.closed_at < :until
                    AND t.closed_at <= :asOf
                    AND (:allQueues OR t.queue_id = ANY(:queues))
                  ORDER BY t.id ASC
                  LIMIT :limit
                  """;
        return db.sql(sql)
                .param("from", Timestamp.from(from))
                .param("until", Timestamp.from(until))
                .param("asOf", Timestamp.from(asOf))
                .param("allQueues", allQueues)
                .param("queues", new SqlArrayValue("uuid", queueIds.toArray()))
                .param("limit", limit)
                .query((rs, rowNum) -> new TicketRow(
                        rs.getObject("id", UUID.class),
                        rs.getTimestamp("occurred_at").toInstant()))
                .list();
    }
}
