package vn.unicom.thi360.commerce.refund.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class UnitBalances {

    private final JdbcClient db;

    public UnitBalances(JdbcClient db) {
        this.db = Objects.requireNonNull(db);
    }

    /**
     * Returns remaining refundable balance per unit of {@code orderId}, ordered by
     * {@code (line.position ASC, unit.ordinal ASC)} to match R-9.1 tie-breaking.
     */
    public Map<UUID, Long> of(UUID orderId) {
        Objects.requireNonNull(orderId, "orderId must not be null");
        Map<UUID, Long> balances = new LinkedHashMap<>();
        db.sql("""
                SELECT u.id,
                       u.amount_due_vnd - COALESCE(SUM(a.amount_vnd), 0) AS balance_vnd
                FROM commerce.purchase_order_unit u
                JOIN commerce.purchase_order_line l ON l.id = u.line_id
                LEFT JOIN commerce.unit_refund_allocation a ON a.unit_id = u.id
                WHERE u.order_id = ?
                GROUP BY u.id, l.position, u.ordinal, u.amount_due_vnd
                ORDER BY l.position ASC, u.ordinal ASC
                """)
                .param(orderId)
                .query(rs -> {
                    balances.put(rs.getObject("id", UUID.class), rs.getLong("balance_vnd"));
                });
        return balances;
    }
}
