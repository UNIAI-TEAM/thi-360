package vn.unicom.thi360.commerce.pricing;

import java.util.Optional;
import java.util.UUID;

/**
 * Looks up a learner's active {@code PENDING_PAYMENT} order so price quotes exclude that order's own reserved
 * promotion/voucher slots from {@code total_limit} and {@code per_user_limit}.
 */
public interface PendingPaymentOrderLookup {

    Optional<UUID> findPendingPaymentOrderId(UUID userId);

    static PendingPaymentOrderLookup empty() {
        return userId -> Optional.empty();
    }
}
