package vn.unicom.thi360.commerce.order.supportref;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Only read operands of the destination policy; never return these values to REPORT. */
@Repository
class CashDestinationRows {
    record Row(UUID transition, String kind, UUID order, UUID payment, UUID refund, UUID corrects,
               long sourceAmount, long paymentAmount, Long refundAmount, Long correctedAmount,
               Instant created, Instant requested, String orderCode, String paymentCode) {}
    private final JdbcClient db;
    CashDestinationRows(JdbcClient db) { this.db = db; }

    List<Row> rows(Set<UUID> transitions) {
        return db.sql("""
                SELECT m.id, m.kind, m.order_id, m.payment_id, m.refund_id, m.corrects_id,
                       m.amount_vnd, p.amount_vnd, r.amount_vnd, original.amount_vnd,
                       p.created_at, r.requested_at, o.code, tt.code
                  FROM commerce.money_transition m
                  JOIN commerce.purchase_order o ON o.id=m.order_id
                  JOIN commerce.payment p ON p.id=m.payment_id AND p.order_id=o.id
                  LEFT JOIN commerce.refund r ON r.id=m.refund_id AND r.order_id=o.id AND r.payment_id=p.id
                  LEFT JOIN commerce.money_transition original ON m.kind='REVERSAL' AND original.kind='REFUND'
                       AND original.id=m.corrects_id AND original.refund_id=r.id
                       AND original.order_id=o.id AND original.payment_id=p.id
                  LEFT JOIN commerce.payment_lookup_code tt ON tt.payment_id=p.id
                 WHERE m.id IN (:ids)
                """).param("ids",transitions).query((s,n) -> {
                    Timestamp requested=s.getTimestamp(12);
                    return new Row(s.getObject(1,UUID.class),s.getString(2),s.getObject(3,UUID.class),
                            s.getObject(4,UUID.class),s.getObject(5,UUID.class),s.getObject(6,UUID.class),
                            s.getLong(7),s.getLong(8),s.getObject(9,Long.class),s.getObject(10,Long.class),
                            s.getTimestamp(11).toInstant(),requested==null?null:requested.toInstant(),
                            s.getString(13),s.getString(14));
                }).list();
    }
}
