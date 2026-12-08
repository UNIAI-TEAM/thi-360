package vn.unicom.thi360.commerce.spi;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;

/** Internal server-selected destination fields, never a source of amounts, signs or historical data. */
public interface CashDestinationFields {
    String V1 = "commerce.cash.destination-fields.v1";

    /** Stored with a NEW snapshot/job. Never synthesize for an old job or refresh its version. */
    record Binding(String policy, Session owner, long scopeVersion) {}

    /** From the original cut only. Optional fields are observations, not lookup hints.
     * destinationDate is payment.createdAt or refund.requestedAt, never movement.occurredAt. */
    record Pin(UUID transitionId, UUID orderId, UUID paymentId, UUID refundId, UUID correctsId,
               long unsignedAmountVnd, Instant destinationDate, String orderCode, String paymentLookupCode) {}

    enum Field {
        PAYMENT_AMOUNT_VND, REFUND_AMOUNT_VND, REVERSAL_AMOUNT_VND,
        PAYMENT_CREATED_AT, REFUND_REQUESTED_AT, ORDER_CODE, PAYMENT_LOOKUP_CODE
    }

    /** Absent means deny the entire batch (no counts). A missing optional field is never readable.
     * The caller must check every batch and required field before exposing any metadata or values. */
    Optional<Map<UUID, Set<Field>>> fields(Binding retained, Set<Pin> originals);
}
