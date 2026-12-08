package vn.unicom.thi360.reporting.ledger;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Reporting facts, after interpreting a source transition; these are not producer event types. */
public record LedgerMovement(UUID orderId, UUID paymentId, UUID refundId, UUID decisionId,
        Kind kind, long vnd, Instant confirmedAt, Source source) {
    /** Display codes are optional first-observation evidence, never permission to open a source record. */
    public record Source(UUID transitionId, UUID correctsId, boolean excess, String paymentLookupCode,
            String refundLookupCode) {
        public Source(UUID transitionId, UUID correctsId, boolean excess) {
            this(transitionId, correctsId, excess, null, null);
        }
        public Source { Objects.requireNonNull(transitionId); }
    }
    public LedgerMovement(UUID orderId, UUID paymentId, UUID refundId, UUID decisionId,
            Kind kind, long vnd, Instant confirmedAt) {
        this(orderId, paymentId, refundId, decisionId, kind, vnd, confirmedAt, null);
    }
    public enum Kind { PRIMARY, EXCESS, REFUND_PRIMARY, REFUND_EXCESS, REVERSAL }
    public enum Transition { COLLECTION, REFUND_SUCCESS, REFUND_REVERSAL_09 }
    public record Key(UUID sourceId, Transition transition) {}

    public LedgerMovement {
        Objects.requireNonNull(orderId);
        Objects.requireNonNull(paymentId);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(confirmedAt);
        if (source != null && ((kind == Kind.REVERSAL) != (source.correctsId != null))) {
            throw new IllegalArgumentException("A source reversal must identify the original transition");
        }
        if (vnd <= 0 || ((kind == Kind.PRIMARY || kind == Kind.EXCESS) != (refundId == null))
                || (decisionId != null && refundId == null)) {
            throw new IllegalArgumentException("Expected a positive amount and the matching source identity");
        }
    }

    public Key key() {
        return switch (kind) {
            case PRIMARY, EXCESS -> new Key(paymentId, Transition.COLLECTION);
            case REFUND_PRIMARY, REFUND_EXCESS -> new Key(refundId, Transition.REFUND_SUCCESS);
            case REVERSAL -> new Key(refundId, Transition.REFUND_REVERSAL_09);
        };
    }

}
