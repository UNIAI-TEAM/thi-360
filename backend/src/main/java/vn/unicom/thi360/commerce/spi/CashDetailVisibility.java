package vn.unicom.thi360.commerce.spi;

import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.identity.spi.OperationsAccess;

/** Current destination rights for server-selected identities from a pinned ledger row.
 * Results apply to this read by the retained owner, never to totals, another session or a later read. */
public interface CashDetailVisibility {
    record PaymentKey(UUID orderId, UUID paymentId) {}
    record RefundKey(UUID orderId, UUID paymentId, UUID refundId) {}
    record Visible(Set<PaymentKey> payments, Set<RefundKey> refunds) {
        public Visible { payments = Set.copyOf(payments); refunds = Set.copyOf(refunds); }
    }
    Visible visible(OperationsAccess.Session owner, Set<PaymentKey> payments, Set<RefundKey> refunds);
}
