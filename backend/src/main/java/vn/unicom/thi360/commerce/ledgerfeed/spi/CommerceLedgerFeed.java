package vn.unicom.thi360.commerce.ledgerfeed.spi;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Source evidence only. Neither cursor is the reporting projection's observation watermark. */
public interface CommerceLedgerFeed {
    record MoneyCursor(String xid, long sequence) {
        public static final MoneyCursor START = new MoneyCursor("0", 0);
        public MoneyCursor {
            xid = Long.toUnsignedString(Long.parseUnsignedLong(xid));
            if (sequence < 0) throw new IllegalArgumentException("Negative source sequence");
        }
    }

    record LineShare(UUID lineId, String productType, UUID productId, long amountVnd) {
        public LineShare {
            Objects.requireNonNull(lineId);
            Objects.requireNonNull(productType);
            Objects.requireNonNull(productId);
            if (amountVnd <= 0) throw new IllegalArgumentException("Line share must be positive");
        }
    }

    record MoneyRow(MoneyCursor cursor, UUID id, String kind, String paymentClass, UUID orderId, UUID paymentId,
            UUID refundId, UUID correctsId, UUID decisionId, long amountVnd, Instant occurredAt,
            List<LineShare> lines) {
        public MoneyRow {
            lines = lines == null ? List.of() : List.copyOf(lines);
            if (!lines.isEmpty()) {
                long sum = lines.stream().mapToLong(LineShare::amountVnd).sum();
                if (sum != amountVnd) {
                    throw new IllegalArgumentException("Line shares sum (" + sum + ") does not match amount (" + amountVnd + ")");
                }
            }
        }

        public MoneyRow(MoneyCursor cursor, UUID id, String kind, String paymentClass, UUID orderId, UUID paymentId,
                UUID refundId, UUID correctsId, UUID decisionId, long amountVnd, Instant occurredAt) {
            this(cursor, id, kind, paymentClass, orderId, paymentId, refundId, correctsId, decisionId,
                    amountVnd, occurredAt, List.of());
        }
    }

    /** Persist the last delivered tuple only after importing the whole page atomically. */
    List<MoneyRow> moneyAfter(MoneyCursor cursor, int limit);

    record HistoryCursor(UUID orderId, Instant at, UUID historyId) {
        public HistoryCursor {
            Objects.requireNonNull(orderId);
            Objects.requireNonNull(at);
            Objects.requireNonNull(historyId);
        }
    }

    record OrderLineFact(UUID lineId, int position, String productType, UUID productId, int quantity,
            long voucherDiscountVnd) {
        public OrderLineFact {
            Objects.requireNonNull(lineId);
            Objects.requireNonNull(productType);
            Objects.requireNonNull(productId);
            if (position < 1) throw new IllegalArgumentException("Line position must be >= 1");
            if (quantity < 1) throw new IllegalArgumentException("Line quantity must be >= 1");
            if (voucherDiscountVnd < 0) throw new IllegalArgumentException("Negative line voucher discount");
        }
    }

    record OrderRow(HistoryCursor cursor, UUID buyerId, String productType, UUID productId, UUID voucherId,
            long voucherDiscountVnd, String toState, String method, String creationChannel, Instant createdAt,
            Instant paidAt, Instant freeConfirmedAt, List<OrderLineFact> lines) {
        public OrderRow {
            if (voucherDiscountVnd < 0) throw new IllegalArgumentException("Negative voucher discount");
            lines = lines == null ? List.of() : List.copyOf(lines);
        }

        public OrderRow(HistoryCursor cursor, UUID buyerId, String productType, UUID productId, UUID voucherId,
                long voucherDiscountVnd, String toState, String method, String creationChannel, Instant createdAt,
                Instant paidAt, Instant freeConfirmedAt) {
            this(cursor, buyerId, productType, productId, voucherId, voucherDiscountVnd, toState, method,
                    creationChannel, createdAt, paidAt, freeConfirmedAt, List.of());
        }
    }

    /**
     * Reconcile history in one repeatable-read snapshot, starting with null. A later reconciliation must
     * rescan from the start: an old order can receive another history row behind the scan position.
     */
    List<OrderRow> historyAfter(HistoryCursor cursor, int limit);
}
