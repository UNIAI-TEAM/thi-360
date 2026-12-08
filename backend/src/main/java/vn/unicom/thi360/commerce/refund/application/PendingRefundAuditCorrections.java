package vn.unicom.thi360.commerce.refund.application;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.audit.spi.ConfirmedRefundEventLookup;
import vn.unicom.thi360.audit.spi.RefundReversalReceiptLookup;

@Service
public class PendingRefundAuditCorrections {
    public enum Result { NOT_PENDING, CONFIRMATION_MISSING, CAPTURE_MISSING, CAPTURE_CONFLICT, CAPTURED }

    private record Correction(UUID id, UUID refund, UUID order, UUID payment, UUID decision, UUID originalMoney,
                              long amount, Instant occurredAt) {}
    private final JdbcClient db;
    private final ConfirmedRefundEventLookup originals;
    private final RefundReversalReceiptLookup receipts;
    private final AuditRecorder audit;
    PendingRefundAuditCorrections(JdbcClient db, ConfirmedRefundEventLookup originals,
                                  RefundReversalReceiptLookup receipts, AuditRecorder audit) {
        this.db = db; this.originals = originals; this.receipts = receipts; this.audit = audit;
    }

    List<UUID> due() {
        return db.sql("""
                SELECT reversal_id FROM commerce.pending_refund_audit_correction
                WHERE next_attempt_at<=now() ORDER BY next_attempt_at,reversal_id LIMIT 32
                """).query(UUID.class).list();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Result capture(UUID id) {
        var item = db.sql("""
                SELECT m.id,m.refund_id,m.order_id,m.payment_id,r.decision_id,m.corrects_id,m.amount_vnd,m.occurred_at
                  FROM commerce.pending_refund_audit_correction q
                  JOIN commerce.money_transition m ON m.id=q.reversal_id AND m.kind='REVERSAL'
                  LEFT JOIN commerce.refund r ON r.id=m.refund_id AND r.payment_id=m.payment_id
                 WHERE q.reversal_id=? FOR UPDATE OF q SKIP LOCKED
                """).param(id).query((rs,n) -> new Correction(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),
                        rs.getObject(3,UUID.class),rs.getObject(4,UUID.class),rs.getObject(5,UUID.class),
                        rs.getObject(6,UUID.class),rs.getLong(7),rs.getTimestamp(8).toInstant())).optional();
        if (item.isEmpty()) return Result.NOT_PENDING;
        Correction c = item.get();
        var receipt = receipts.lookup(c.refund(), c.refund(), id);
        if (receipt instanceof RefundReversalReceiptLookup.NotCaptured) {
            var original = originals.findEventId(c.refund(), c.refund());
            if (original.isEmpty()) return defer(id,Result.CONFIRMATION_MISSING);
            Map<String,Object> fields = new LinkedHashMap<>();
            fields.put("orderId",c.order()); fields.put("paymentId",c.payment());
            fields.put("amountVnd",c.amount()); fields.put("sourceResultId",id);
            fields.put("originalMoneyTransitionId",c.originalMoney()); fields.put("sourceOccurredAt",c.occurredAt().toString());
            if (c.decision()!=null) fields.put("decisionId",c.decision());
            audit.record(AuditEvent.Operation.REFUND_REVERSED.on(c.refund(),id).corrects(original.get()).after(fields).build());
            receipt = receipts.lookup(c.refund(), c.refund(), id);
        }
        if (!(receipt instanceof RefundReversalReceiptLookup.Linked)) {
            return defer(id, receipt instanceof RefundReversalReceiptLookup.Incompatible ? Result.CAPTURE_CONFLICT : Result.CAPTURE_MISSING);
        }
        db.sql("DELETE FROM commerce.pending_refund_audit_correction WHERE reversal_id=?").param(id).update();
        return Result.CAPTURED;
    }

    private Result defer(UUID id, Result reason) {
        db.sql("""
                UPDATE commerce.pending_refund_audit_correction SET pending_reason=?,
                       next_attempt_at=now()+interval '5 minutes' WHERE reversal_id=?
                """).params(reason.name(),id).update();
        return reason;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void delayAfterRollback(UUID id) {
        db.sql("UPDATE commerce.pending_refund_audit_correction SET next_attempt_at=now()+interval '5 minutes' WHERE reversal_id=?")
                .param(id).update();
    }
}
