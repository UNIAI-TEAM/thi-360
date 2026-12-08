package vn.unicom.thi360.commerce.spi;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Read the source in the caller's authorized credit-evidence transaction. Never grants a credit. */
public interface RefundCreditSource {
    enum State { PROCESSING, UNKNOWN, FAILED, SUCCEEDED }
    /** The decision is approved once; supplementary approvals have different IDs, never a new
     * version of this approval. Command status and reversal are checked separately on every use. */
    long APPROVAL_REVISION = 1L;
    record Facts(UUID orderId, UUID paymentId, UUID decisionId, UUID refundId, long amountVnd,
                 Instant approvedAt, long approvalRevision,
                 State state, Instant recordedAt, UUID recordedTransitionId, UUID reversalTransitionId,
                 boolean requiresReconciliation, String maskedOriginalMethodRef) {}

    Optional<Facts> lockForCredit(UUID orderId, UUID paymentId, UUID decisionId, UUID refundId);
}
