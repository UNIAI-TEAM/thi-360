package vn.unicom.thi360.commerce.ledgerfeed;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.commerce.ledgerfeed.spi.CommerceLedgerFeed;
import vn.unicom.thi360.commerce.pricing.Apportion;

@Repository
public class JdbcCommerceLedgerFeed implements CommerceLedgerFeed {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public JdbcCommerceLedgerFeed(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
    }

    private record RawMoney(MoneyCursor cursor, UUID id, String kind, String paymentClass, UUID orderId,
            UUID paymentId, UUID refundId, UUID correctsId, UUID decisionId, long amountVnd,
            Long paymentAmountVnd, Instant occurredAt) {}

    private record LineMeta(UUID lineId, int position, String productType, UUID productId, long amountDueVnd) {}

    private record HeaderProduct(String productType, UUID productId) {}

    private record RawOrder(HistoryCursor cursor, UUID buyerId, String productType, UUID productId, UUID voucherId,
            long voucherDiscountVnd, String toState, String method, String creationChannel, Instant createdAt,
            Instant paidAt, Instant freeConfirmedAt) {}

    @Override
    public List<MoneyRow> moneyAfter(MoneyCursor cursor, int limit) {
        Objects.requireNonNull(cursor);
        List<RawMoney> raw = jdbc.query("""
                SELECT m.source_xid::text AS xid, m.source_seq, m.id, m.kind, m.payment_class, m.order_id,
                       m.payment_id, m.refund_id, m.corrects_id, d.id AS decision_id, m.amount_vnd,
                       p.amount_vnd AS payment_amount_vnd, m.occurred_at
                FROM commerce.money_transition m
                LEFT JOIN commerce.payment p ON p.id=m.payment_id
                LEFT JOIN commerce.refund r ON r.id=m.refund_id AND r.payment_id=m.payment_id
                LEFT JOIN commerce.refund_decision d ON d.id=r.decision_id AND d.payment_id=m.payment_id
                    AND d.amount_vnd=m.amount_vnd AND d.approved_at<=m.occurred_at
                WHERE m.source_xid < pg_snapshot_xmin(pg_current_snapshot())
                  AND (m.source_xid, m.source_seq) > (CAST(? AS xid8), ?)
                ORDER BY m.source_xid, m.source_seq
                LIMIT ?
                """, (rs, index) -> {
            long payAmt = rs.getLong("payment_amount_vnd");
            Long paymentAmount = rs.wasNull() ? null : payAmt;
            return new RawMoney(new MoneyCursor(rs.getString("xid"), rs.getLong("source_seq")),
                    rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("payment_class"),
                    rs.getObject("order_id", UUID.class), rs.getObject("payment_id", UUID.class),
                    rs.getObject("refund_id", UUID.class), rs.getObject("corrects_id", UUID.class),
                    rs.getObject("decision_id", UUID.class),
                    rs.getLong("amount_vnd"), paymentAmount, rs.getTimestamp("occurred_at").toInstant());
        }, cursor.xid(), cursor.sequence(), checked(limit));

        if (raw.isEmpty()) return List.of();

        Set<UUID> orderIds = new HashSet<>();
        Set<UUID> refundIds = new HashSet<>();
        for (var row : raw) {
            orderIds.add(row.orderId());
            if (row.refundId() != null) refundIds.add(row.refundId());
        }
        Map<UUID, List<LineMeta>> linesByOrder = loadOrderLineMeta(orderIds);
        Map<UUID, HeaderProduct> headerFallback = loadHeaderProducts(orderIds);
        Map<UUID, List<LineShare>> refundOriginalAlloc = new HashMap<>();
        Map<UUID, List<LineShare>> refundReversalAlloc = new HashMap<>();
        if (!refundIds.isEmpty()) {
            loadRefundAllocations(refundIds, refundOriginalAlloc, refundReversalAlloc);
        }

        List<MoneyRow> out = new ArrayList<>(raw.size());
        for (var row : raw) {
            List<LineShare> shares = allocateShares(
                    row,
                    linesByOrder.getOrDefault(row.orderId(), List.of()),
                    headerFallback.get(row.orderId()),
                    refundOriginalAlloc,
                    refundReversalAlloc);
            out.add(new MoneyRow(row.cursor(), row.id(), row.kind(), row.paymentClass(), row.orderId(),
                    row.paymentId(), row.refundId(), row.correctsId(), row.decisionId(),
                    row.amountVnd(), row.occurredAt(), shares));
        }
        return out;
    }

    @Override
    public List<OrderRow> historyAfter(HistoryCursor cursor, int limit) {
        final String after = cursor == null ? "" : "WHERE (h.order_id, h.at, h.id) > (?, ?, ?) ";
        var args = cursor == null ? new Object[]{checked(limit)}
                : new Object[]{cursor.orderId(), Timestamp.from(cursor.at()), cursor.historyId(), checked(limit)};
        List<RawOrder> raw = jdbc.query("""
                SELECT h.id, h.order_id, h.at, h.to_state, o.user_id, o.product_type,
                       coalesce(o.bundle_id, o.exam_id) AS product_id, o.voucher_id, o.voucher_discount_vnd,
                       o.payment_method, o.creation_channel,
                       o.created_at, CASE WHEN o.paid_at <= h.at THEN o.paid_at END AS paid_at,
                       CASE WHEN o.payment_method = 'FREE' THEN
                           (SELECT min(f.at) FROM commerce.order_history f WHERE f.order_id = h.order_id
                            AND f.reason = 'FREE_ORDER_PAID' AND f.to_state = 'PAID' AND f.at <= h.at)
                       END AS free_at
                FROM commerce.order_history h JOIN commerce.purchase_order o ON o.id = h.order_id
                """ + after + " ORDER BY h.order_id, h.at, h.id LIMIT ?", (rs, index) ->
                new RawOrder(new HistoryCursor(rs.getObject("order_id", UUID.class),
                        rs.getTimestamp("at").toInstant(), rs.getObject("id", UUID.class)),
                        rs.getObject("user_id", UUID.class), rs.getString("product_type"),
                        rs.getObject("product_id", UUID.class), rs.getObject("voucher_id", UUID.class),
                        rs.getLong("voucher_discount_vnd"),
                        rs.getString("to_state"), rs.getString("payment_method"), rs.getString("creation_channel"),
                        rs.getTimestamp("created_at").toInstant(),
                        instant(rs.getTimestamp("paid_at")), instant(rs.getTimestamp("free_at"))), args);

        if (raw.isEmpty()) return List.of();

        Set<UUID> orderIds = new HashSet<>();
        for (var row : raw) orderIds.add(row.cursor().orderId());
        Map<UUID, List<OrderLineFact>> linesByOrder = loadOrderLineFacts(orderIds);

        List<OrderRow> out = new ArrayList<>(raw.size());
        for (var row : raw) {
            UUID orderId = row.cursor().orderId();
            List<OrderLineFact> lines = linesByOrder.getOrDefault(orderId, List.of());
            String productType = row.productType();
            UUID productId = row.productId();
            if (lines.isEmpty() && productType != null && productId != null) {
                lines = List.of(new OrderLineFact(orderId, 1, productType, productId, 1, row.voucherDiscountVnd()));
            } else if (!lines.isEmpty() && (productType == null || productId == null)) {
                productType = lines.getFirst().productType();
                productId = lines.getFirst().productId();
            }
            out.add(new OrderRow(row.cursor(), row.buyerId(), productType, productId, row.voucherId(),
                    row.voucherDiscountVnd(), row.toState(), row.method(), row.creationChannel(),
                    row.createdAt(), row.paidAt(), row.freeConfirmedAt(), lines));
        }
        return out;
    }

    private Map<UUID, List<LineMeta>> loadOrderLineMeta(Set<UUID> orderIds) {
        Map<UUID, List<LineMeta>> result = new HashMap<>();
        named.query("""
                SELECT l.order_id, l.id AS line_id, l.position, l.product_type,
                       COALESCE(l.bundle_id, l.exam_id) AS product_id,
                       COALESCE(SUM(u.amount_due_vnd), 0) AS line_amount_due_vnd
                FROM commerce.purchase_order_line l
                LEFT JOIN commerce.purchase_order_unit u ON u.line_id = l.id
                WHERE l.order_id IN (:orderIds)
                GROUP BY l.order_id, l.id, l.position, l.product_type, l.bundle_id, l.exam_id
                ORDER BY l.order_id, l.position
                """, Map.of("orderIds", orderIds), rs -> {
            UUID orderId = rs.getObject("order_id", UUID.class);
            result.computeIfAbsent(orderId, ignored -> new ArrayList<>()).add(new LineMeta(
                    rs.getObject("line_id", UUID.class),
                    rs.getInt("position"),
                    rs.getString("product_type"),
                    rs.getObject("product_id", UUID.class),
                    rs.getLong("line_amount_due_vnd")));
        });
        return result;
    }

    private Map<UUID, HeaderProduct> loadHeaderProducts(Set<UUID> orderIds) {
        Map<UUID, HeaderProduct> result = new HashMap<>();
        named.query("""
                SELECT id, product_type, COALESCE(bundle_id, exam_id) AS product_id
                FROM commerce.purchase_order
                WHERE id IN (:orderIds) AND product_type IS NOT NULL AND COALESCE(bundle_id, exam_id) IS NOT NULL
                """, Map.of("orderIds", orderIds), rs -> {
            result.put(rs.getObject("id", UUID.class),
                    new HeaderProduct(rs.getString("product_type"), rs.getObject("product_id", UUID.class)));
        });
        return result;
    }

    private void loadRefundAllocations(Set<UUID> refundIds,
            Map<UUID, List<LineShare>> originalAlloc,
            Map<UUID, List<LineShare>> reversalAlloc) {
        named.query("""
                SELECT a.refund_id,
                       (a.corrects_id IS NOT NULL) AS is_reversal,
                       l.id AS line_id,
                       l.position,
                       l.product_type,
                       COALESCE(l.bundle_id, l.exam_id) AS product_id,
                       SUM(ABS(a.amount_vnd)) AS allocated_vnd
                FROM commerce.unit_refund_allocation a
                JOIN commerce.purchase_order_unit u ON u.id = a.unit_id
                JOIN commerce.purchase_order_line l ON l.id = u.line_id
                WHERE a.refund_id IN (:refundIds)
                GROUP BY a.refund_id, (a.corrects_id IS NOT NULL), l.id, l.position,
                         l.product_type, l.bundle_id, l.exam_id
                ORDER BY a.refund_id, l.position
                """, Map.of("refundIds", refundIds), rs -> {
            long allocated = rs.getLong("allocated_vnd");
            if (allocated <= 0L) return;
            UUID refundId = rs.getObject("refund_id", UUID.class);
            boolean isReversal = rs.getBoolean("is_reversal");
            LineShare share = new LineShare(
                    rs.getObject("line_id", UUID.class),
                    rs.getString("product_type"),
                    rs.getObject("product_id", UUID.class),
                    allocated);
            (isReversal ? reversalAlloc : originalAlloc)
                    .computeIfAbsent(refundId, ignored -> new ArrayList<>())
                    .add(share);
        });
    }

    private Map<UUID, List<OrderLineFact>> loadOrderLineFacts(Set<UUID> orderIds) {
        Map<UUID, List<OrderLineFact>> result = new HashMap<>();
        named.query("""
                SELECT l.order_id, l.id AS line_id, l.position, l.product_type,
                       COALESCE(l.bundle_id, l.exam_id) AS product_id,
                       l.quantity,
                       COALESCE(SUM(u.voucher_discount_vnd), 0) AS voucher_discount_vnd
                FROM commerce.purchase_order_line l
                LEFT JOIN commerce.purchase_order_unit u ON u.line_id = l.id
                WHERE l.order_id IN (:orderIds)
                GROUP BY l.order_id, l.id, l.position, l.product_type, l.bundle_id, l.exam_id, l.quantity
                ORDER BY l.order_id, l.position
                """, Map.of("orderIds", orderIds), rs -> {
            UUID orderId = rs.getObject("order_id", UUID.class);
            result.computeIfAbsent(orderId, ignored -> new ArrayList<>()).add(new OrderLineFact(
                    rs.getObject("line_id", UUID.class),
                    rs.getInt("position"),
                    rs.getString("product_type"),
                    rs.getObject("product_id", UUID.class),
                    rs.getInt("quantity"),
                    rs.getLong("voucher_discount_vnd")));
        });
        return result;
    }

    private static List<LineShare> allocateShares(RawMoney row, List<LineMeta> orderLines,
            HeaderProduct fallback,
            Map<UUID, List<LineShare>> refundOriginalAlloc,
            Map<UUID, List<LineShare>> refundReversalAlloc) {
        if (orderLines.isEmpty()) {
            if (fallback == null) return List.of();
            return List.of(new LineShare(row.orderId(), fallback.productType(), fallback.productId(), row.amountVnd()));
        }
        if (orderLines.size() == 1) {
            var only = orderLines.getFirst();
            return List.of(new LineShare(only.lineId(), only.productType(), only.productId(), row.amountVnd()));
        }

        boolean excess = "EXCESS".equals(row.paymentClass());
        if (!excess && ("REFUND".equals(row.kind()) || "REVERSAL".equals(row.kind())) && row.refundId() != null) {
            List<LineShare> explicit = "REVERSAL".equals(row.kind())
                    ? refundReversalAlloc.getOrDefault(row.refundId(), refundOriginalAlloc.get(row.refundId()))
                    : refundOriginalAlloc.get(row.refundId());
            if (explicit != null && !explicit.isEmpty()) {
                long sum = explicit.stream().mapToLong(LineShare::amountVnd).sum();
                if (sum != row.amountVnd()) {
                    throw new IllegalStateException("Unit refund allocation sum (" + sum
                            + ") disagrees with money transition amount (" + row.amountVnd()
                            + ") for refund " + row.refundId());
                }
                return List.copyOf(explicit);
            }
        }

        long[] weights = lineWeights(orderLines);
        if (excess && ("REFUND".equals(row.kind()) || "REVERSAL".equals(row.kind()))
                && row.paymentAmountVnd() != null && row.paymentAmountVnd() > 0L) {
            weights = Apportion.largestRemainder(row.paymentAmountVnd(), weights);
        }
        return toShares(orderLines, Apportion.largestRemainder(row.amountVnd(), weights));
    }

    private static long[] lineWeights(List<LineMeta> orderLines) {
        long[] weights = new long[orderLines.size()];
        long total = 0L;
        for (int i = 0; i < orderLines.size(); i++) {
            weights[i] = orderLines.get(i).amountDueVnd();
            total += weights[i];
        }
        if (total == 0L) {
            Arrays.fill(weights, 1L);
        }
        return weights;
    }

    private static List<LineShare> toShares(List<LineMeta> orderLines, long[] amounts) {
        List<LineShare> shares = new ArrayList<>(orderLines.size());
        for (int i = 0; i < orderLines.size(); i++) {
            if (amounts[i] <= 0L) continue;
            var line = orderLines.get(i);
            shares.add(new LineShare(line.lineId(), line.productType(), line.productId(), amounts[i]));
        }
        return List.copyOf(shares);
    }

    private static Instant instant(Timestamp time) { return time == null ? null : time.toInstant(); }
    private static int checked(int limit) {
        if (limit < 1 || limit > 1000) throw new IllegalArgumentException("Expected 1..1000 source rows");
        return limit;
    }
}
