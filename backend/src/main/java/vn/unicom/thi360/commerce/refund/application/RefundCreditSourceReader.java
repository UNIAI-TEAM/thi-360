package vn.unicom.thi360.commerce.refund.application;

import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.spi.RefundCreditSource;

@Component
class RefundCreditSourceReader implements RefundCreditSource {
    private final JdbcClient db;
    RefundCreditSourceReader(JdbcClient db) { this.db = db; }

    @Override
    @Transactional(propagation=Propagation.MANDATORY)
    public Optional<Facts> lockForCredit(UUID order, UUID payment, UUID decision, UUID refund) {
        if (order==null || payment==null || decision==null || refund==null) return Optional.empty();
        if (db.sql("SELECT id FROM commerce.purchase_order WHERE id=? FOR UPDATE").param(order)
                .query(UUID.class).optional().isEmpty()) return Optional.empty();
        if (db.sql("SELECT id FROM commerce.payment WHERE id=? AND order_id=? FOR UPDATE").params(payment,order)
                .query(UUID.class).optional().isEmpty()) return Optional.empty();
        return db.sql("""
                SELECT r.amount_vnd,r.state,d.approved_at,c.occurred_at,c.id AS recorded_id,v.id AS reversal_id,
                       EXISTS(SELECT FROM commerce.money_transition x
                              WHERE x.payment_id=r.payment_id AND x.kind='REVERSAL') AS reconciliation
                FROM commerce.refund r JOIN commerce.refund_decision d
                  ON d.id=r.decision_id AND d.payment_id=r.payment_id AND d.amount_vnd=r.amount_vnd
                LEFT JOIN commerce.money_transition c ON c.refund_id=r.id AND c.kind='REFUND'
                LEFT JOIN commerce.money_transition v ON v.refund_id=r.id AND v.kind='REVERSAL' AND v.corrects_id=c.id
                WHERE r.id=? AND r.decision_id=? AND r.payment_id=? AND r.order_id=? FOR UPDATE OF r
                """).params(refund,decision,payment,order).query((rs,n) -> {
                    Timestamp recorded = rs.getTimestamp("occurred_at");
                    return new Facts(order,payment,decision,refund,rs.getLong("amount_vnd"),
                            rs.getTimestamp("approved_at").toInstant(), APPROVAL_REVISION,
                            State.valueOf(rs.getString("state")),recorded==null?null:recorded.toInstant(),
                            rs.getObject("recorded_id", UUID.class),rs.getObject("reversal_id", UUID.class),
                            rs.getBoolean("reconciliation"),null);
                }).optional();
    }
}
