package vn.unicom.thi360.commerce.ledgerfeed;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.commerce.ledgerfeed.spi.CommerceLedgerFeed;

@Repository
public class JdbcCommerceLedgerFeed implements CommerceLedgerFeed {
    private final JdbcTemplate jdbc;

    public JdbcCommerceLedgerFeed(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public List<MoneyRow> moneyAfter(MoneyCursor cursor, int limit) {
        Objects.requireNonNull(cursor);
        return jdbc.query("""
                SELECT m.source_xid::text AS xid, m.source_seq, m.id, m.kind, m.payment_class, m.order_id,
                       m.payment_id, m.refund_id, m.corrects_id, d.id AS decision_id, m.amount_vnd, m.occurred_at
                FROM commerce.money_transition m
                LEFT JOIN commerce.refund r ON r.id=m.refund_id AND r.payment_id=m.payment_id
                LEFT JOIN commerce.refund_decision d ON d.id=r.decision_id AND d.payment_id=m.payment_id
                    AND d.amount_vnd=m.amount_vnd AND d.approved_at<=m.occurred_at
                WHERE m.source_xid < pg_snapshot_xmin(pg_current_snapshot())
                  AND (m.source_xid, m.source_seq) > (CAST(? AS xid8), ?)
                ORDER BY m.source_xid, m.source_seq
                LIMIT ?
                """, (rs, index) -> new MoneyRow(new MoneyCursor(rs.getString("xid"), rs.getLong("source_seq")),
                rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("payment_class"),
                rs.getObject("order_id", UUID.class), rs.getObject("payment_id", UUID.class),
                rs.getObject("refund_id", UUID.class), rs.getObject("corrects_id", UUID.class),
                rs.getObject("decision_id", UUID.class),
                rs.getLong("amount_vnd"), rs.getTimestamp("occurred_at").toInstant()),
                cursor.xid(), cursor.sequence(), checked(limit));
    }

    @Override
    public List<OrderRow> historyAfter(HistoryCursor cursor, int limit) {
        final String after = cursor == null ? "" : "WHERE (h.order_id, h.at, h.id) > (?, ?, ?) ";
        var args = cursor == null ? new Object[]{checked(limit)}
                : new Object[]{cursor.orderId(), Timestamp.from(cursor.at()), cursor.historyId(), checked(limit)};
        return jdbc.query("""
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
                new OrderRow(new HistoryCursor(rs.getObject("order_id", UUID.class),
                        rs.getTimestamp("at").toInstant(), rs.getObject("id", UUID.class)),
                        rs.getObject("user_id", UUID.class), rs.getString("product_type"),
                        rs.getObject("product_id", UUID.class), rs.getObject("voucher_id", UUID.class),
                        rs.getLong("voucher_discount_vnd"),
                        rs.getString("to_state"), rs.getString("payment_method"), rs.getString("creation_channel"),
                        rs.getTimestamp("created_at").toInstant(),
                        instant(rs.getTimestamp("paid_at")), instant(rs.getTimestamp("free_at"))), args);
    }

    private static Instant instant(Timestamp time) { return time == null ? null : time.toInstant(); }
    private static int checked(int limit) {
        if (limit < 1 || limit > 1000) throw new IllegalArgumentException("Expected 1..1000 source rows");
        return limit;
    }
}
