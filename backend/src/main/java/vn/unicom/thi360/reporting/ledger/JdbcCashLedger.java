package vn.unicom.thi360.reporting.ledger;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.LineAllocation;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

@Repository
public class JdbcCashLedger implements CashLedger, CashOrderRelations {
    private record Candidate(UUID id, UUID historyId, long observed, OrderVersion order) {}
    private record RawMovement(long observed, UUID orderId, UUID paymentId, UUID refundId, UUID decisionId,
            LedgerMovement.Kind kind, long amountVnd, Instant confirmedAt, LedgerMovement.Source source) {}

    private final JdbcTemplate db;
    private final NamedParameterJdbcTemplate named;

    public JdbcCashLedger(JdbcTemplate db) {
        this.db = db;
        this.named = new NamedParameterJdbcTemplate(db);
    }

    @Override
    public Cut pin() {
        var rows = db.query("SELECT synced_at, watermark FROM reporting.cash_checkpoint WHERE singleton",
                (rs, n) -> {
                    Timestamp synced = rs.getTimestamp(1);
                    return new Cut(synced == null ? null : synced.toInstant(), rs.getLong(2));
                });
        return rows.isEmpty() ? new Cut(null, 0) : rows.getFirst();
    }

    @Override
    public Result read(Cut cut, Window window) {
        requirePublished(cut);
        if (cut.asOf() == null) {
            return new Result(Set.of(), Set.of(), Set.of(), Set.of(), 0L, List.of(), new Totals(0, 0, 0, 0));
        }
        ZoneId zone = ZoneId.of("Asia/Ho_Chi_Minh");
        var args = Map.of("start", Timestamp.from(window.from().atStartOfDay(zone).toInstant()),
                "end", Timestamp.from(window.to().plusDays(1).atStartOfDay(zone).toInstant()),
                "wm", cut.commerceWatermark(), "at", Timestamp.from(cut.asOf()));
        // Include orders by each independent numerator/calendar, then select their actual version at this cut.
        var candidates = named.query("""
                WITH candidates AS (
                    SELECT order_id FROM reporting.cash_movement WHERE confirmed_at>=:start AND confirmed_at<:end
                        AND confirmed_at<=:at AND observed<=:wm
                    UNION SELECT order_id FROM reporting.cash_order_history WHERE paid_at>=:start AND paid_at<:end
                    UNION SELECT order_id FROM reporting.cash_order_history WHERE free_confirmed_at>=:start AND free_confirmed_at<:end
                    UNION SELECT order_id FROM reporting.cash_order_history WHERE bucket='PENDING' AND created_at>=:start AND created_at<:end
                )
                SELECT c.order_id AS candidate_id, h.* FROM candidates c LEFT JOIN LATERAL (
                    SELECT * FROM reporting.cash_order_history
                    WHERE order_id=c.order_id AND observed<=:wm AND effective_at<=:at
                    ORDER BY effective_at DESC,observed DESC LIMIT 1
                ) h ON true
                """, args, (rs, n) -> {
            UUID historyId = uuid(rs, "history_id");
            return new Candidate(uuid(rs, "candidate_id"), historyId,
                    historyId == null ? 0L : rs.getLong("observed"),
                    historyId == null ? null : orderVersion(rs, List.of()));
        });

        List<UUID> historyIds = new ArrayList<>();
        for (var c : candidates) {
            if (c.historyId != null) historyIds.add(c.historyId);
        }
        Map<UUID, List<OrderLine>> linesByHistory = loadOrderLines(historyIds);

        var history = new ArrayList<Observation<OrderVersion>>();
        var ids = new ArrayList<UUID>();
        for (var c : candidates) {
            OrderVersion version = null;
            if (c.order != null) {
                var lines = linesByHistory.getOrDefault(c.historyId, List.of());
                version = lines.isEmpty() ? c.order : withLines(c.order, lines);
                history.add(new Observation<>(c.observed, version));
            }
            if (window.matches(version)) ids.add(c.id);
        }

        var rawMovements = new ArrayList<RawMovement>();
        // Include the principal and linked refund/reversal outside the day range, but never beyond the source cut.
        for (int i = 0; i < ids.size(); i += 500) {
            rawMovements.addAll(named.query("""
                    SELECT * FROM reporting.cash_movement WHERE order_id IN (:ids) AND observed<=:wm AND confirmed_at<=:at
                    """, Map.of("ids", ids.subList(i, Math.min(i + 500, ids.size())), "wm", cut.commerceWatermark(),
                    "at", Timestamp.from(cut.asOf())), (rs, n) -> new RawMovement(
                    rs.getLong("observed"),
                    uuid(rs, "order_id"), uuid(rs, "payment_id"), uuid(rs, "refund_id"), uuid(rs, "decision_id"),
                    LedgerMovement.Kind.valueOf(rs.getString("kind")), rs.getLong("amount_vnd"),
                    time(rs, "confirmed_at"),
                    new LedgerMovement.Source(uuid(rs, "transition_id"), uuid(rs, "corrects_id"),
                            rs.getBoolean("excess"), rs.getString("payment_lookup_code"),
                            rs.getString("refund_lookup_code")))));
        }

        List<UUID> transitionIds = rawMovements.stream().map(m -> m.source.transitionId()).toList();
        Map<UUID, List<LineAllocation>> allocationsByTransition = loadLineAllocations(transitionIds);

        var cash = new ArrayList<Observation<LedgerMovement>>(rawMovements.size());
        for (var m : rawMovements) {
            var allocations = allocationsByTransition.getOrDefault(m.source.transitionId(), List.of());
            cash.add(new Observation<>(m.observed, new LedgerMovement(
                    m.orderId, m.paymentId, m.refundId, m.decisionId, m.kind, m.amountVnd, m.confirmedAt,
                    m.source, allocations)));
        }
        return LedgerProjection.read(cut, window, history, cash);
    }

    @Override
    public Batch at(Cut cut, Set<UUID> serverOrderIds) {
        if (serverOrderIds.size() > 500) throw new IllegalArgumentException("Expected at most 500 order IDs");
        var ids = Set.copyOf(serverOrderIds);
        requirePublished(cut);
        if (ids.isEmpty()) return new Batch(Map.of(), Set.of());
        if (cut.asOf() == null) return new Batch(Map.of(), ids);
        var visible = named.query("""
                SELECT DISTINCT ON (order_id) * FROM reporting.cash_order_history
                WHERE order_id IN (:ids) AND effective_at<=:at AND observed<=:wm
                ORDER BY order_id,effective_at DESC,observed DESC
                """, Map.of("ids", ids, "wm", cut.commerceWatermark(), "at", Timestamp.from(cut.asOf())),
                (rs, n) -> new Recorded(uuid(rs, "history_id"), rs.getLong("observed"), orderVersion(rs, List.of()),
                        null, null));
        List<UUID> historyIds = visible.stream().map(Recorded::historyId).toList();
        Map<UUID, List<OrderLine>> linesByHistory = loadOrderLines(historyIds);
        var present = new HashMap<UUID, Recorded>();
        var missing = new HashSet<>(ids);
        for (var relation : visible) {
            var lines = linesByHistory.getOrDefault(relation.historyId(), List.of());
            var enriched = lines.isEmpty() ? relation
                    : new Recorded(relation.historyId(), relation.observationRevision(),
                            withLines(relation.order(), lines), relation.soldProductVersion(), relation.owningScopeId());
            present.put(enriched.order().orderId(), enriched);
            missing.remove(enriched.order().orderId());
        }
        return new Batch(present, missing);
    }

    private Map<UUID, List<OrderLine>> loadOrderLines(List<UUID> historyIds) {
        if (historyIds.isEmpty()) return Map.of();
        Map<UUID, List<OrderLine>> result = new HashMap<>();
        for (int i = 0; i < historyIds.size(); i += 500) {
            var batch = historyIds.subList(i, Math.min(i + 500, historyIds.size()));
            named.query("""
                    SELECT history_id, line_id, position, product_type, product_id, quantity, voucher_discount_vnd
                    FROM reporting.cash_order_line
                    WHERE history_id IN (:ids)
                    ORDER BY history_id, position
                    """, Map.of("ids", batch), rs -> {
                UUID historyId = uuid(rs, "history_id");
                result.computeIfAbsent(historyId, ignored -> new ArrayList<>()).add(new OrderLine(
                        uuid(rs, "line_id"),
                        rs.getInt("position"),
                        new Product(ProductType.valueOf(rs.getString("product_type")), uuid(rs, "product_id")),
                        rs.getInt("quantity"),
                        rs.getLong("voucher_discount_vnd")));
            });
        }
        return result;
    }

    private Map<UUID, List<LineAllocation>> loadLineAllocations(List<UUID> transitionIds) {
        if (transitionIds.isEmpty()) return Map.of();
        Map<UUID, List<LineAllocation>> result = new HashMap<>();
        for (int i = 0; i < transitionIds.size(); i += 500) {
            var batch = transitionIds.subList(i, Math.min(i + 500, transitionIds.size()));
            named.query("""
                    SELECT transition_id, line_id, product_type, product_id, amount_vnd
                    FROM reporting.cash_line_allocation
                    WHERE transition_id IN (:ids)
                    ORDER BY transition_id, line_id
                    """, Map.of("ids", batch), rs -> {
                UUID transitionId = uuid(rs, "transition_id");
                result.computeIfAbsent(transitionId, ignored -> new ArrayList<>()).add(new LineAllocation(
                        uuid(rs, "line_id"),
                        new Product(ProductType.valueOf(rs.getString("product_type")), uuid(rs, "product_id")),
                        rs.getLong("amount_vnd")));
            });
        }
        return result;
    }

    private void requirePublished(Cut cut) {
        if (cut.commerceWatermark() > pin().commerceWatermark()) throw new IllegalArgumentException("Unpublished cash watermark");
    }

    private static OrderVersion orderVersion(ResultSet rs, List<OrderLine> lines) throws SQLException {
        return new OrderVersion(uuid(rs, "order_id"), uuid(rs, "buyer_id"),
                new Product(ProductType.valueOf(rs.getString("product_type")), uuid(rs, "product_id")),
                uuid(rs, "voucher_id"), rs.getLong("voucher_discount_vnd"),
                Channel.valueOf(rs.getString("channel")), OrderBucket.valueOf(rs.getString("bucket")),
                time(rs, "created_at"), time(rs, "effective_at"), time(rs, "paid_at"), time(rs, "free_confirmed_at"),
                lines);
    }

    private static OrderVersion withLines(OrderVersion o, List<OrderLine> lines) {
        return new OrderVersion(o.orderId(), o.buyerId(), o.product(), o.voucherId(), o.voucherDiscountVnd(),
                o.channel(), o.bucket(), o.createdAt(), o.effectiveAt(), o.paidAt(), o.freeConfirmedAt(), lines);
    }

    private static UUID uuid(ResultSet rs, String field) throws SQLException { return rs.getObject(field, UUID.class); }
    private static Instant time(ResultSet rs, String field) throws SQLException {
        Timestamp t = rs.getTimestamp(field);
        return t == null ? null : t.toInstant();
    }
}
