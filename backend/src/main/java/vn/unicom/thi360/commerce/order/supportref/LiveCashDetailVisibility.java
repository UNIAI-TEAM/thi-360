package vn.unicom.thi360.commerce.order.supportref;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.spi.AdminOrderVisibility;
import vn.unicom.thi360.commerce.spi.CashDetailVisibility;
import vn.unicom.thi360.identity.spi.OperationsAccess;

@Component
class LiveCashDetailVisibility implements CashDetailVisibility {
    private final AdminOrderVisibility orders;
    private final JdbcClient db;

    LiveCashDetailVisibility(AdminOrderVisibility orders, JdbcClient db) {
        this.orders = orders;
        this.db = db;
    }

    @Override
    @Transactional(readOnly = true)
    public Visible visible(OperationsAccess.Session owner, Set<PaymentKey> payments, Set<RefundKey> refunds) {
        var none = new Visible(Set.of(), Set.of());
        if (owner == null) return none;
        var pay = Set.copyOf(payments);
        var refund = Set.copyOf(refunds);
        Set<UUID> candidates = new HashSet<>();
        pay.forEach(k -> candidates.add(k.orderId()));
        refund.forEach(k -> candidates.add(k.orderId()));
        if (candidates.isEmpty()) return none;
        var allowed = orders.visibleOrderIds(owner, Set.copyOf(candidates));
        if (allowed.isEmpty()) return none;

        var paymentIds = pay.stream().filter(k -> allowed.contains(k.orderId()))
                .map(PaymentKey::paymentId).collect(Collectors.toSet());
        var refundIds = refund.stream().filter(k -> allowed.contains(k.orderId()))
                .map(RefundKey::refundId).collect(Collectors.toSet());
        Set<PaymentKey> p = paymentIds.isEmpty() ? Set.of() : db.sql("""
                SELECT order_id, id FROM commerce.payment WHERE id IN (:ids) AND order_id IN (:orders)
                """).param("ids", paymentIds).param("orders", allowed)
                .query((rs,n) -> new PaymentKey(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)))
                .list().stream().filter(pay::contains).collect(Collectors.toSet());
        Set<RefundKey> r = refundIds.isEmpty() ? Set.of() : db.sql("""
                SELECT p.order_id, p.id, r.id FROM commerce.refund r
                JOIN commerce.payment p ON p.id=r.payment_id AND p.order_id=r.order_id
                WHERE r.id IN (:ids) AND p.order_id IN (:orders)
                """).param("ids", refundIds).param("orders", allowed)
                .query((rs,n) -> new RefundKey(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getObject(3,UUID.class)))
                .list().stream().filter(refund::contains).collect(Collectors.toSet());
        return new Visible(p,r);
    }
}
