package vn.unicom.thi360.reporting.ledger;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Reporting facts, after interpreting a source transition; these are not producer event types. */
public record LedgerMovement(UUID orderId, UUID paymentId, UUID refundId, UUID decisionId,
        Kind kind, long vnd, Instant confirmedAt, Source source, List<LineAllocation> lines) {
    /** Display codes are optional first-observation evidence, never permission to open a source record. */
    public record Source(UUID transitionId, UUID correctsId, boolean excess, String paymentLookupCode,
            String refundLookupCode) {
        public Source(UUID transitionId, UUID correctsId, boolean excess) {
            this(transitionId, correctsId, excess, null, null);
        }
        public Source { Objects.requireNonNull(transitionId); }
    }

    public record LineAllocation(UUID lineId, LedgerProjection.Product product, long amountVnd) {
        public LineAllocation {
            Objects.requireNonNull(lineId);
            Objects.requireNonNull(product);
            if (amountVnd <= 0) throw new IllegalArgumentException("Line allocation must be positive");
        }
    }

    public LedgerMovement(UUID orderId, UUID paymentId, UUID refundId, UUID decisionId,
            Kind kind, long vnd, Instant confirmedAt) {
        this(orderId, paymentId, refundId, decisionId, kind, vnd, confirmedAt, null, List.of());
    }

    public LedgerMovement(UUID orderId, UUID paymentId, UUID refundId, UUID decisionId,
            Kind kind, long vnd, Instant confirmedAt, Source source) {
        this(orderId, paymentId, refundId, decisionId, kind, vnd, confirmedAt, source, List.of());
    }

    public enum Kind { PRIMARY, EXCESS, REFUND_PRIMARY, REFUND_EXCESS, REVERSAL }
    public enum Transition { COLLECTION, REFUND_SUCCESS, REFUND_REVERSAL_09 }
    public record Key(UUID sourceId, Transition transition) {}

    public LedgerMovement {
        Objects.requireNonNull(orderId);
        Objects.requireNonNull(paymentId);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(confirmedAt);
        lines = lines == null ? List.of() : List.copyOf(lines);
        if (source != null && ((kind == Kind.REVERSAL) != (source.correctsId != null))) {
            throw new IllegalArgumentException("A source reversal must identify the original transition");
        }
        if (vnd <= 0 || ((kind == Kind.PRIMARY || kind == Kind.EXCESS) != (refundId == null))
                || (decisionId != null && refundId == null)) {
            throw new IllegalArgumentException("Expected a positive amount and the matching source identity");
        }
        if (!lines.isEmpty()) {
            long sum = 0;
            for (var line : lines) sum = Math.addExact(sum, line.amountVnd());
            if (sum != vnd) {
                throw new IllegalArgumentException("Line allocations must sum to movement amount");
            }
        }
    }

    public long amountFor(LedgerProjection.Product filter) {
        if (filter == null || lines.isEmpty()) return vnd;
        long sum = 0;
        for (var line : lines) {
            if (filter.equals(line.product())) sum = Math.addExact(sum, line.amountVnd());
        }
        return sum;
    }

    public Key key() {
        return switch (kind) {
            case PRIMARY, EXCESS -> new Key(paymentId, Transition.COLLECTION);
            case REFUND_PRIMARY, REFUND_EXCESS -> new Key(refundId, Transition.REFUND_SUCCESS);
            case REVERSAL -> new Key(refundId, Transition.REFUND_REVERSAL_09);
        };
    }
}
