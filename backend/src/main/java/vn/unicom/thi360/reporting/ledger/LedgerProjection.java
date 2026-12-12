package vn.unicom.thi360.reporting.ledger;

import io.swagger.v3.oas.annotations.media.Schema;

import static java.lang.Math.addExact;
import static java.lang.Math.subtractExact;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.Key;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.Kind;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.Transition;

/** Read-only replay of order history and confirmed movements at a pinned commerce source cut. */
public final class LedgerProjection {
    private LedgerProjection() {}
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public record Observation<T>(long watermark, T fact) {
        public Observation {
            if (watermark < 0) throw new IllegalArgumentException("Negative source watermark");
            Objects.requireNonNull(fact);
        }
    }

    public enum Channel { WEB, APP, UNKNOWN }
    public enum ProductType { EXAM, BUNDLE }
    @Schema(name = "LedgerReportProductFilter")
    public record Product(ProductType type, UUID id) {
        public Product { Objects.requireNonNull(type); Objects.requireNonNull(id); }
    }
    public enum OrderBucket { PENDING, FREE, OTHER }

    public record OrderLine(UUID lineId, int position, Product product, int quantity, long voucherDiscountVnd) {
        public OrderLine {
            Objects.requireNonNull(lineId);
            Objects.requireNonNull(product);
            if (position < 1) throw new IllegalArgumentException("Line position must be >= 1");
            if (quantity < 1) throw new IllegalArgumentException("Line quantity must be >= 1");
            if (voucherDiscountVnd < 0) throw new IllegalArgumentException("Negative line voucher discount");
        }
    }

    /**
     * One historical order version, including its original selling dimensions. paidAt remains the original
     * purchase instant after fulfillment/refund. FREE uses its own confirmation history; a paidAt
     * on a zero-due order never confers a purchase. Product is the sold product, never a bundle child.
     */
    public record OrderVersion(UUID orderId, UUID buyerId, Product product, UUID voucherId, long voucherDiscountVnd,
            Channel channel, OrderBucket bucket, Instant createdAt, Instant effectiveAt, Instant paidAt,
            Instant freeConfirmedAt, List<OrderLine> lines) {
        public OrderVersion {
            Objects.requireNonNull(orderId);
            Objects.requireNonNull(buyerId);
            Objects.requireNonNull(product);
            if (voucherDiscountVnd < 0) throw new IllegalArgumentException("Negative voucher discount");
            Objects.requireNonNull(bucket);
            Objects.requireNonNull(createdAt);
            Objects.requireNonNull(effectiveAt);
            if (channel == null) channel = Channel.UNKNOWN;
            lines = lines == null ? List.of() : List.copyOf(lines);
        }

        public OrderVersion(UUID orderId, UUID buyerId, Product product, UUID voucherId, long voucherDiscountVnd,
                Channel channel, OrderBucket bucket, Instant createdAt, Instant effectiveAt, Instant paidAt,
                Instant freeConfirmedAt) {
            this(orderId, buyerId, product, voucherId, voucherDiscountVnd, channel, bucket, createdAt, effectiveAt,
                    paidAt, freeConfirmedAt, List.of());
        }

        public OrderVersion(UUID orderId, UUID buyerId, Product product, UUID voucherId, Channel channel,
                OrderBucket bucket, Instant createdAt, Instant effectiveAt, Instant paidAt, Instant freeConfirmedAt) {
            this(orderId, buyerId, product, voucherId, 0, channel, bucket, createdAt, effectiveAt, paidAt,
                    freeConfirmedAt, List.of());
        }

        boolean matchesProduct(Product filter) {
            if (filter == null) return true;
            if (lines.isEmpty()) return filter.equals(product);
            for (var line : lines) {
                if (filter.equals(line.product())) return true;
            }
            return false;
        }

        long quantityFor(Product filter) {
            if (lines.isEmpty()) return (filter == null || filter.equals(product)) ? 1L : 0L;
            long sum = 0;
            for (var line : lines) {
                if (filter == null || filter.equals(line.product())) {
                    sum = addExact(sum, line.quantity());
                }
            }
            return sum;
        }

        long voucherDiscountFor(Product filter) {
            if (filter == null) return voucherDiscountVnd;
            if (lines.isEmpty()) return filter.equals(product) ? voucherDiscountVnd : 0L;
            long sum = 0;
            for (var line : lines) {
                if (filter.equals(line.product())) {
                    sum = addExact(sum, line.voucherDiscountVnd());
                }
            }
            return sum;
        }
    }

    public record Cut(Instant asOf, long commerceWatermark) {
        public Cut {
            if (commerceWatermark < 0) throw new IllegalArgumentException("Negative source watermark");
            if (asOf == null && commerceWatermark > 0) throw new IllegalArgumentException("Missing cut timestamp");
        }
        boolean sees(long watermark, Instant time) {
            return asOf != null && watermark <= commerceWatermark && !time.isAfter(asOf);
        }
    }

    /** Inclusive local days. Null dimensions select all; UNKNOWN is a selectable order channel. */
    public record Window(LocalDate from, LocalDate to, Channel channel, Product product, UUID voucherId) {
        public Window {
            if (to.isBefore(from)) throw new IllegalArgumentException("Reversed date window");
        }
        boolean includes(Instant time) {
            if (time == null) return false;
            var day = time.atZone(ZONE).toLocalDate();
            return !day.isBefore(from) && !day.isAfter(to);
        }
        boolean matches(OrderVersion order) {
            if (order == null) return (channel == null || channel == Channel.UNKNOWN) && product == null && voucherId == null;
            return (channel == null || channel == order.channel)
                    && order.matchesProduct(product)
                    && (voucherId == null || voucherId.equals(order.voucherId));
        }
    }

    public record Totals(long primary, long excess, long refund, long reversed, long voucherDiscount) {
        public Totals(long primary, long excess, long refund, long reversed) {
            this(primary, excess, refund, reversed, 0);
        }
        public long gross() { return addExact(primary, excess); }
        public long netRefund() { return subtractExact(refund, reversed); }
        public long net() { return subtractExact(gross(), netRefund()); }
    }

    /** Internal source detail. A consumer must authorize source links separately before disclosing them. */
    public record Detail(LedgerMovement movement, LedgerMovement linkedRefundOrReversal, boolean missingOrderHistory,
            long observationRevision, Long linkedObservationRevision, long allocatedVnd) {
        /** Legacy aggregate-only details cannot establish an observation revision for a drill. */
        public Detail(LedgerMovement movement, LedgerMovement linkedRefundOrReversal, boolean missingOrderHistory) {
            this(movement, linkedRefundOrReversal, missingOrderHistory, -1, null, movement.vnd());
        }

        public Detail(LedgerMovement movement, LedgerMovement linkedRefundOrReversal, boolean missingOrderHistory,
                long observationRevision, Long linkedObservationRevision) {
            this(movement, linkedRefundOrReversal, missingOrderHistory, observationRevision, linkedObservationRevision,
                    movement.vnd());
        }
    }

    public record Result(Set<UUID> buyerIds, Set<UUID> paidOrderIds, Set<UUID> freeOrderIds,
            Set<UUID> pendingOrderIds, long quantity, List<Detail> rows, Totals totals) {
        public Result(Set<UUID> buyerIds, Set<UUID> paidOrderIds, Set<UUID> freeOrderIds,
                Set<UUID> pendingOrderIds, List<Detail> rows, Totals totals) {
            this(buyerIds, paidOrderIds, freeOrderIds, pendingOrderIds,
                    (long) paidOrderIds.size() + freeOrderIds.size(), rows, totals);
        }
    }

    public static Result read(Cut cut, Window window, Collection<Observation<OrderVersion>> history,
            Collection<Observation<LedgerMovement>> cash) {
        var orders = new HashMap<UUID, Observation<OrderVersion>>();
        for (var observation : history) {
            var order = observation.fact;
            if (cut.sees(observation.watermark, order.effectiveAt)) {
                orders.merge(order.orderId, observation, LedgerProjection::latest);
            }
        }

        var visible = new HashMap<Key, LedgerMovement>();
        var revisions = new HashMap<Key, Long>();
        for (var observation : cash) {
            var row = observation.fact;
            if (cut.sees(observation.watermark, row.confirmedAt())) {
                revisions.merge(row.key(), observation.watermark, Math::min);
                var previous = visible.putIfAbsent(row.key(), row);
                if (previous != null && !previous.equals(row)) {
                    throw new IllegalArgumentException("Conflicting facts for one source transition");
                }
            }
        }

        var principalOrders = new HashSet<UUID>();
        var details = new ArrayList<Detail>();
        long primary = 0, excess = 0, refund = 0, reversed = 0;
        for (var row : visible.values()) {
            var version = orders.get(row.orderId());
            if (!window.matches(version == null ? null : version.fact)) continue;
            if (row.kind() == Kind.PRIMARY && !principalOrders.add(row.orderId())) {
                throw new IllegalArgumentException("Multiple principal attempts for one order");
            }
            if (!window.includes(row.confirmedAt())) continue;
            var linked = linkedMovement(row, visible);
            if (row.kind() == Kind.REVERSAL && linked == null) continue;
            long allocated = row.amountFor(window.product());
            if (allocated == 0L) continue;
            details.add(new Detail(row, linked, version == null, revisions.get(row.key()),
                    linked == null ? null : revisions.get(linked.key()), allocated));
            switch (row.kind()) {
                case PRIMARY -> primary = addExact(primary, allocated);
                case EXCESS -> excess = addExact(excess, allocated);
                case REFUND_PRIMARY, REFUND_EXCESS -> refund = addExact(refund, allocated);
                case REVERSAL -> reversed = addExact(reversed, allocated);
            }
        }
        details.sort(Comparator.comparing((Detail d) -> d.movement.confirmedAt())
                .thenComparing(d -> d.movement.key().transition()).thenComparing(d -> d.movement.key().sourceId()));

        var buyers = new HashSet<UUID>();
        var paid = new HashSet<UUID>();
        var free = new HashSet<UUID>();
        var pending = new HashSet<UUID>();
        long quantity = 0;
        long voucherDiscount = 0;
        for (var version : orders.values()) {
            var order = version.fact;
            if (!window.matches(order)) continue;
            if (order.bucket == OrderBucket.FREE) {
                if (window.includes(order.freeConfirmedAt) && !order.freeConfirmedAt.isAfter(cut.asOf)) {
                    free.add(order.orderId);
                    quantity = addExact(quantity, order.quantityFor(window.product));
                    voucherDiscount = addExact(voucherDiscount, order.voucherDiscountFor(window.product));
                }
            } else if (order.bucket == OrderBucket.PENDING) {
                if (window.includes(order.createdAt)) pending.add(order.orderId);
            } else if (principalOrders.contains(order.orderId) && window.includes(order.paidAt)
                    && !order.paidAt.isAfter(cut.asOf)) {
                buyers.add(order.buyerId);
                paid.add(order.orderId);
                quantity = addExact(quantity, order.quantityFor(window.product));
                voucherDiscount = addExact(voucherDiscount, order.voucherDiscountFor(window.product));
            }
        }
        return new Result(Set.copyOf(buyers), Set.copyOf(paid), Set.copyOf(free), Set.copyOf(pending),
                quantity, List.copyOf(details), new Totals(primary, excess, refund, reversed, voucherDiscount));
    }

    private static Observation<OrderVersion> latest(Observation<OrderVersion> a, Observation<OrderVersion> b) {
        int cmp = a.fact.effectiveAt.compareTo(b.fact.effectiveAt);
        if (cmp == 0) cmp = Long.compare(a.watermark, b.watermark);
        if (cmp == 0 && !a.equals(b)) throw new IllegalArgumentException("Conflicting order history");
        return cmp >= 0 ? a : b;
    }

    private static LedgerMovement linkedMovement(LedgerMovement row, Map<Key, LedgerMovement> visible) {
        if (row.refundId() == null) return null;
        boolean isReversal = row.kind() == Kind.REVERSAL;
        var other = visible.get(new Key(row.refundId(),
                isReversal ? Transition.REFUND_SUCCESS : Transition.REFUND_REVERSAL_09));
        if (other == null) return null;
        var original = isReversal ? other : row;
        var reversal = isReversal ? row : other;
        if (reversal.source() != null && (original.source() == null
                || !reversal.source().correctsId().equals(original.source().transitionId())
                || reversal.source().excess() != original.source().excess())) {
            throw new IllegalArgumentException("Reversal does not correct this source transition");
        }
        if (!original.orderId().equals(reversal.orderId()) || !original.paymentId().equals(reversal.paymentId())
                || (original.decisionId() != null && reversal.decisionId() != null
                    && !original.decisionId().equals(reversal.decisionId()))
                || original.vnd() != reversal.vnd() || reversal.confirmedAt().isBefore(original.confirmedAt())) {
            throw new IllegalArgumentException("Reversal does not match the original refund");
        }
        return other;
    }
}
