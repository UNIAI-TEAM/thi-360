package vn.unicom.thi360.commerce.reconciliation.credit;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Internal lookup in a controlled source, called after authorization for the locked refund. A
 * submitted document reference is only a lookup key; callers cannot supply matching facts. A
 * provider may return a final credit to the original method only, never a pending instruction, a
 * screenshot or an acknowledgement of a refund command.
 */
public interface OfficialCreditStatements {
    enum Issuer {
        BANK,
        FINAL_PSP
    }

    record Credit(
            UUID documentId,
            Issuer issuer,
            UUID paymentId,
            UUID refundId,
            long amountVnd,
            String maskedOriginalMethodRef,
            Instant effectiveAt) {}

    /** Resolve only an immutable final statement this delegate may use for this exact locked case. */
    record Lookup(UUID orderId, UUID paymentId, UUID decisionId, UUID refundId, long revision,
            vn.unicom.thi360.identity.spi.OperationsDelegationReader.Receipt delegate) {}

    Optional<Credit> findFinalCredit(Lookup scope, UUID documentId);
}
