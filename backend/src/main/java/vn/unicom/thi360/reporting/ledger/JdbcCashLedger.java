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
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

@Repository
public class JdbcCashLedger implements CashLedger, CashOrderRelations {
    private record Candidate(UUID id, Observation<OrderVersion> history) {}
    private final JdbcTemplate db;
    private final NamedParameterJdbcTemplate named;
    public JdbcCashLedger(JdbcTemplate db) {
        this.db = db;
        this.named = new NamedParameterJdbcTemplate(db);
    }

    @Override
    public Cut pin() {
        return db.queryForObject("SELECT synced_at, watermark FROM reporting.cash_checkpoint WHERE singleton",
                (rs, n) -> {
                    Timestamp synced = rs.getTimestamp(1);
                    return new Cut(synced == null ? null : synced.toInstant(), rs.getLong(2));
                });
    }

    @Override
    public Result read(Cut cut, Window window) {
        requirePublished(cut);
        if (cut.asOf() == null) {
            return new Result(Set.of(), Set.of(), Set.of(), Set.of(), List.of(), new Totals(0, 0, 0, 0));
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
                """, args, (rs, n) -> new Candidate(uuid(rs,"candidate_id"),
                uuid(rs,"history_id") == null ? null : new Observation<>(rs.getLong("observed"), orderVersion(rs))));
        var history = new ArrayList<Observation<OrderVersion>>();
        var ids = new ArrayList<UUID>();
        for (var c : candidates) {
            if (c.history != null) history.add(c.history);
            if (window.matches(c.history == null ? null : c.history.fact())) ids.add(c.id);
        }
        var cash = new ArrayList<Observation<LedgerMovement>>();
        // Include the principal and linked refund/reversal outside the day range, but never beyond the source cut.
        for (int i = 0; i < ids.size(); i += 500) {
            cash.addAll(named.query("""
                    SELECT * FROM reporting.cash_movement WHERE order_id IN (:ids) AND observed<=:wm AND confirmed_at<=:at
                    """, Map.of("ids", ids.subList(i, Math.min(i + 500, ids.size())), "wm", cut.commerceWatermark(),
                    "at", Timestamp.from(cut.asOf())), (rs, n) -> new Observation<>(rs.getLong("observed"),
                    new LedgerMovement(uuid(rs,"order_id"), uuid(rs,"payment_id"), uuid(rs,"refund_id"),
                            uuid(rs,"decision_id"), LedgerMovement.Kind.valueOf(rs.getString("kind")), rs.getLong("amount_vnd"),
                            time(rs,"confirmed_at"), new LedgerMovement.Source(uuid(rs,"transition_id"),
                            uuid(rs,"corrects_id"), rs.getBoolean("excess"), rs.getString("payment_lookup_code"),
                            rs.getString("refund_lookup_code"))))));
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
                (rs, n) -> new Recorded(uuid(rs,"history_id"), rs.getLong("observed"), orderVersion(rs), null, null));
        var present = new HashMap<UUID, Recorded>();
        var missing = new HashSet<>(ids);
        for (var relation : visible) {
            present.put(relation.order().orderId(), relation);
            missing.remove(relation.order().orderId());
        }
        return new Batch(present, missing);
    }

    private void requirePublished(Cut cut) {
        if (cut.commerceWatermark() > pin().commerceWatermark()) throw new IllegalArgumentException("Unpublished cash watermark");
    }

    private static OrderVersion orderVersion(ResultSet rs) throws SQLException {
        return new OrderVersion(uuid(rs,"order_id"), uuid(rs,"buyer_id"),
                new Product(ProductType.valueOf(rs.getString("product_type")), uuid(rs,"product_id")),
                uuid(rs,"voucher_id"), rs.getLong("voucher_discount_vnd"),
                Channel.valueOf(rs.getString("channel")), OrderBucket.valueOf(rs.getString("bucket")),
                time(rs,"created_at"), time(rs,"effective_at"), time(rs,"paid_at"), time(rs,"free_confirmed_at"));
    }

    private static UUID uuid(ResultSet rs, String field) throws SQLException { return rs.getObject(field, UUID.class); }
    private static Instant time(ResultSet rs, String field) throws SQLException {
        Timestamp t = rs.getTimestamp(field);
        return t == null ? null : t.toInstant();
    }
}
