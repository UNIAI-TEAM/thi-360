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
    record MoneyRow(MoneyCursor cursor, UUID id, String kind, String paymentClass, UUID orderId, UUID paymentId,
            UUID refundId, UUID correctsId, UUID decisionId, long amountVnd, Instant occurredAt) {}

    /** Persist the last delivered tuple only after importing the whole page atomically. */
    List<MoneyRow> moneyAfter(MoneyCursor cursor, int limit);

    record HistoryCursor(UUID orderId, Instant at, UUID historyId) {
        public HistoryCursor {
            Objects.requireNonNull(orderId);
            Objects.requireNonNull(at);
            Objects.requireNonNull(historyId);
        }
    }
    record OrderRow(HistoryCursor cursor, UUID buyerId, String productType, UUID productId, UUID voucherId,
            long voucherDiscountVnd, String toState, String method, String creationChannel, Instant createdAt,
            Instant paidAt, Instant freeConfirmedAt) {
        public OrderRow {
            if (voucherDiscountVnd < 0) throw new IllegalArgumentException("Negative voucher discount");
        }
    }

    /**
     * Reconcile history in one repeatable-read snapshot, starting with null. A later reconciliation must
     * rescan from the start: an old order can receive another history row behind the scan position.
     */
    List<OrderRow> historyAfter(HistoryCursor cursor, int limit);
}
