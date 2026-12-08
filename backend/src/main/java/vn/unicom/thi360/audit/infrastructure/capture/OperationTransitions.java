package vn.unicom.thi360.audit.infrastructure.capture;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.application.capture.OperationsEvidence;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.ConfirmedRefundEventLookup;
import vn.unicom.thi360.audit.spi.RefundReversalReceiptLookup;

@Repository
public class OperationTransitions implements ConfirmedRefundEventLookup, RefundReversalReceiptLookup {
    private final JdbcTemplate jdbc;

    public OperationTransitions(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findEventId(UUID refundId, UUID confirmationTransitionId) {
        var confirmation = AuditEvent.Operation.REFUND_CONFIRMED.on(refundId, confirmationTransitionId).build();
        return jdbc.queryForList("""
                SELECT event_id FROM audit.operation_transition
                WHERE module = ? AND target_type = ? AND target_id = ? AND transition_key = ?
                """, UUID.class, confirmation.module(), confirmation.targetType(), refundId,
                OperationsEvidence.transition(confirmation)).stream().findFirst();
    }

    @Override
    @Transactional(readOnly = true)
    public Receipt lookup(UUID refundId, UUID confirmationTransitionId, UUID reversalTransitionId) {
        var confirmed = AuditEvent.Operation.REFUND_CONFIRMED.on(refundId, confirmationTransitionId).build();
        var reversed = AuditEvent.Operation.REFUND_REVERSED.on(refundId, reversalTransitionId).build();
        return jdbc.query("""
                SELECT CASE WHEN c.event_id IS NOT NULL THEN r.event_id END AS linked_id
                FROM audit.operation_transition r
                LEFT JOIN audit.operation_transition c ON c.event_id = r.corrects_event_id
                    AND c.module = r.module AND c.target_type = r.target_type AND c.target_id = r.target_id
                    AND c.transition_key = ?
                WHERE r.module = ? AND r.target_type = ? AND r.target_id = ? AND r.transition_key = ?
                """, rs -> {
                    if (!rs.next()) return new NotCaptured();
                    UUID linked = rs.getObject("linked_id", UUID.class);
                    return linked == null ? new Incompatible() : new Linked(linked);
                }, OperationsEvidence.transition(confirmed), reversed.module(), reversed.targetType(),
                refundId, OperationsEvidence.transition(reversed));
    }

    public boolean archived(UUID eventId, Instant occurredAt) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM audit.audit_event_archive WHERE id=? AND occurred_at=?)
                """, Boolean.class, eventId, Timestamp.from(occurredAt)));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean claim(AuditEvent event, String transition, UUID eventId, Instant occurredAt) {
        return jdbc.update("""
                INSERT INTO audit.operation_transition
                    (module, target_type, target_id, transition_key, event_id, occurred_at, corrects_event_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (module, target_type, target_id, transition_key) DO NOTHING
                """, event.module(), event.targetType(), UUID.fromString(event.targetId()), transition,
                eventId, Timestamp.from(occurredAt), event.correctsEventId()) == 1;
    }
}
