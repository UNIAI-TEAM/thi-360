package vn.unicom.thi360.commerce.tracefeed;

import java.util.Optional;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.spi.AdminOrderVisibility;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.support.spi.TicketScopeLookup;

@Repository
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class MoneyTraceReader implements MoneyTraceFeed {
    private static final String PAYMENT_KEY = """
            SELECT p.id, o.id AS order_id, k.code FROM commerce.payment_lookup_code k
            JOIN commerce.payment p ON p.id=k.payment_id JOIN commerce.purchase_order o ON o.id=p.order_id
            """;
    private final JdbcClient db;
    private final OperationsAccess access;
    private final TicketScopeLookup tickets;
    private final AdminOrderVisibility orders;

    public MoneyTraceReader(JdbcClient db, OperationsAccess access, TicketScopeLookup tickets, AdminOrderVisibility orders) {
        this.db = db;
        this.access = access;
        this.tickets = tickets;
        this.orders = orders;
    }

    @Override
    public Optional<OrderKey> orderByExactCode(String code) {
        var session = requireOrder();
        return boundOrder(session, "SELECT id FROM commerce.purchase_order WHERE code=?", code)
                .map(id -> new OrderKey(id, code));
    }

    @Override
    public Optional<OrderKey> orderById(UUID orderId) {
        var session = requireOrder();
        if (!visible(session, orderId)) return Optional.empty();
        return db.sql("SELECT id, code FROM commerce.purchase_order WHERE id = ?").param(orderId)
                .query(OrderKey.class).optional();
    }

    @Override
    public Optional<PaymentKey> paymentByExactCode(String code) {
        var session = requireOrder();
        return boundOrder(session, """
                SELECT p.order_id FROM commerce.payment_lookup_code k
                JOIN commerce.payment p ON p.id=k.payment_id WHERE k.code=?
                """, code).flatMap(id -> db.sql(PAYMENT_KEY + " WHERE k.code=? AND o.id=?")
                        .params(code, id).query(PaymentKey.class).optional());
    }

    @Override
    public Optional<PaymentKey> paymentById(UUID paymentId) {
        return orderOfPayment(paymentId).flatMap(id -> db.sql(PAYMENT_KEY + " WHERE k.payment_id=? AND o.id=?")
                .params(paymentId, id).query(PaymentKey.class).optional());
    }

    @Override
    public Optional<UUID> orderOfPayment(UUID paymentId) {
        return boundOrder(requireOrder(), "SELECT order_id FROM commerce.payment WHERE id=?", paymentId);
    }

    @Override
    public Optional<Boolean> awaitingFirstGrant(UUID paymentId) {
        return orderOfPayment(paymentId).flatMap(order -> db.sql("""
                SELECT p.state='CREATED' OR
                       (p.state='SUCCEEDED' AND NOT p.is_duplicate AND o.state='PAID'
                        AND o.fulfilled_at IS NULL AND NOT EXISTS (
                            SELECT 1 FROM commerce.entitlement_grant g
                            WHERE g.order_id=o.id AND g.kind='PURCHASE'))
                FROM commerce.payment p JOIN commerce.purchase_order o ON o.id=p.order_id
                WHERE p.id=? AND o.id=?
                """).params(paymentId, order).query(Boolean.class).optional());
    }

    @Override
    public Optional<Boolean> freeOrder(UUID orderId) {
        if (!visible(requireOrder(), orderId)) throw new ForbiddenException();
        return db.sql("SELECT CASE WHEN EXISTS (SELECT 1 FROM commerce.order_history h WHERE h.order_id=o.id AND h.reason='FREE_ORDER_PAID' AND h.to_state='PAID') THEN true WHEN EXISTS (SELECT 1 FROM commerce.order_history h WHERE h.order_id=o.id AND h.reason='ORDER_CREATED') OR EXISTS (SELECT 1 FROM commerce.payment p WHERE p.order_id=o.id) THEN false END FROM commerce.purchase_order o WHERE id=?")
                .param(orderId).query(Boolean.class).optional();
    }

    @Override
    public List<UUID> paymentsForOrder(UUID orderId, UUID after, int limit) {
        if (!visible(requireOrder(), orderId)) throw new ForbiddenException();
        return page("SELECT id FROM commerce.payment WHERE order_id=:owner", orderId, after, limit);
    }

    @Override
    public List<UUID> grantsForOrder(UUID orderId, UUID after, int limit) {
        if (!visible(requireOrder(), orderId)) throw new ForbiddenException();
        return page("SELECT id FROM commerce.entitlement_grant WHERE kind='PURCHASE' AND order_id=:owner", orderId, after, limit);
    }

    @Override
    public List<UUID> refundsForPayment(UUID paymentId, UUID after, int limit) {
        UUID order = orderOfPayment(paymentId).orElseThrow(ForbiddenException::new);
        return page("SELECT id FROM commerce.refund WHERE payment_id=:owner AND order_id=:order",
                paymentId, after, limit, order);
    }

    private List<UUID> page(String sql, UUID owner, UUID after, int limit, UUID... order) {
        if (limit < 1 || limit > 101) throw new IllegalArgumentException("Invalid page size");
        var q = db.sql(sql + (after == null ? "" : " AND id>:after") + " ORDER BY id LIMIT :limit")
                .param("owner", owner).param("limit", limit);
        if (order.length != 0) q = q.param("order", order[0]);
        if (after != null) q = q.param("after", after);
        return q.query(UUID.class).list();
    }

    @Override
    public List<PurchasedVersion> purchasedVersions(UUID orderId, UUID after, int limit) {
        var session = requireOrder();
        access.requirePermission(session, Permission.EXAM_VIEW);
        if (!visible(session, orderId)) throw new ForbiddenException();
        if (limit < 1 || limit > 101) throw new IllegalArgumentException("Invalid page size");
        return db.sql("SELECT id AS line_id,exam_id,exam_version_no AS version FROM commerce.purchase_order_item WHERE order_id=:id"
                + (after == null ? "" : " AND id>:after") + " ORDER BY id LIMIT :limit")
                .param("id", orderId).param("after", after).param("limit", limit).query(PurchasedVersion.class).list();
    }

    @Override
    public Optional<Refund> refund(UUID refundId) {
        return boundOrder(requireOrder(), "SELECT order_id FROM commerce.refund WHERE id=?", refundId)
                .flatMap(id -> db.sql("SELECT id,payment_id,order_id,decision_id FROM commerce.refund WHERE id=? AND order_id=?")
                        .params(refundId, id).query(Refund.class).optional());
    }

    @Override
    public Optional<Decision> decision(UUID decisionId) {
        return decisionOrder(requireOrder(), decisionId).flatMap(id -> db.sql("""
                SELECT d.id,d.payment_id,d.verified_claim_id,d.previous_id FROM commerce.refund_decision d
                JOIN commerce.payment p ON p.id=d.payment_id WHERE d.id=? AND p.order_id=?
                """).params(decisionId, id).query(Decision.class).optional());
    }

    @Override
    public Optional<Transition> originalRefundMovement(UUID refundId) {
        var refund=refund(refundId).orElseThrow(ForbiddenException::new);
        return db.sql("""
                SELECT id,payment_id,order_id,refund_id,corrects_id FROM commerce.money_transition
                WHERE kind='REFUND' AND refund_id=? AND payment_id=? AND order_id=?
                """).params(refundId,refund.paymentId(),refund.orderId()).query(Transition.class).optional();
    }

    @Override
    public Optional<Transition> transition(UUID transitionId) {
        return boundOrder(requireOrder(), "SELECT order_id FROM commerce.money_transition WHERE id=?", transitionId)
                .flatMap(id -> db.sql("""
                        SELECT id,payment_id,order_id,refund_id,corrects_id FROM commerce.money_transition
                        WHERE id=? AND order_id=?
                        """).params(transitionId, id).query(Transition.class).optional());
    }

    @Override
    public TicketLink decisionTicket(UUID decisionId, UUID ticketId) {
        var session = requireOrder();
        Set<UUID> queues;
        try {
            queues = access.queues(session, OperationsAccess.QueueAction.VIEW);
        } catch (ForbiddenException denied) {
            return TicketLink.RESTRICTED;
        }
        if (queues.isEmpty()) {
            return TicketLink.RESTRICTED;
        }
        var binding = tickets.lookup(Set.of(ticketId)).get(ticketId);
        if (binding == null || binding.queueId() == null || !queues.contains(binding.queueId())) {
            return TicketLink.RESTRICTED;
        }
        if (decisionOrder(session, decisionId).isEmpty()) return TicketLink.RESTRICTED;
        return db.sql("SELECT EXISTS (SELECT 1 FROM commerce.refund_decision_ticket WHERE decision_id=? AND ticket_id=?)")
                .params(decisionId, ticketId).query(Boolean.class).single() ? TicketLink.PRESENT : TicketLink.MISSING_SOURCE;
    }

    private Optional<UUID> decisionOrder(OperationsAccess.Session session, UUID decisionId) {
        return boundOrder(session, """
                SELECT p.order_id FROM commerce.refund_decision d
                JOIN commerce.payment p ON p.id=d.payment_id WHERE d.id=?
                """, decisionId);
    }

    private Optional<UUID> boundOrder(OperationsAccess.Session session, String bindingSql, Object key) {
        return db.sql(bindingSql).param(key).query(UUID.class).optional().filter(id -> visible(session, id));
    }

    private boolean visible(OperationsAccess.Session session, UUID id) {
        return orders.visibleOrderIds(session, Set.of(id)).contains(id);
    }

    private OperationsAccess.Session requireOrder() {
        var session = access.currentSession();
        access.requirePermission(session, Permission.AUDIT_VIEW);
        access.requirePermission(session, Permission.ORDER_VIEW);
        return session;
    }
}
