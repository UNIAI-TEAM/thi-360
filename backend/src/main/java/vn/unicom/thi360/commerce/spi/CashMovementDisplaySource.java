package vn.unicom.thi360.commerce.spi;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Internal finance projection input. Capture once in the importing transaction, along with
 * the movement's observation revision. This does not grant access to any destination. */
public interface CashMovementDisplaySource {
    /** Server-selected source transition IDs only. A missing ID has no source row.
     * A null code on a returned row is an observed absence, including historical absence. */
    Map<UUID, Binding> forTransitions(Set<UUID> transitionIds);

    record Binding(UUID transitionId, UUID orderId, UUID paymentId, UUID refundId,
                   String paymentLookupCode, String refundLookupCode) {}
}
