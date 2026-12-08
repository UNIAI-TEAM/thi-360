package vn.unicom.thi360.audit.spi;

import java.util.Objects;
import java.util.UUID;

public interface RefundReversalReceiptLookup {

    /** Only Linked acknowledges the reversal against this refund's specified confirmation. */
    Receipt lookup(UUID refundId, UUID confirmationTransitionId, UUID reversalTransitionId);

    sealed interface Receipt permits Linked, NotCaptured, Incompatible {}

    record Linked(UUID eventId) implements Receipt {
        public Linked { Objects.requireNonNull(eventId); }
    }

    /** The exact reversal key has no visible claim. */
    record NotCaptured() implements Receipt {}

    /** The reversal key is occupied, but its edge does not identify the expected confirmation. */
    record Incompatible() implements Receipt {}
}
