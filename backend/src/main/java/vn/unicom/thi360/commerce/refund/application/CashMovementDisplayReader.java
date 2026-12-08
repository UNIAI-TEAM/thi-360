package vn.unicom.thi360.commerce.refund.application;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.spi.CashMovementDisplaySource;

@Component
final class CashMovementDisplayReader implements CashMovementDisplaySource {
    private final JdbcClient db;

    CashMovementDisplayReader(JdbcClient db) {
        this.db = db;
    }

    @Override
    public Map<UUID, Binding> forTransitions(Set<UUID> transitionIds) {
        if (transitionIds.isEmpty()) return Map.of();
        return db.sql("""
                SELECT m.id, m.order_id, m.payment_id, m.refund_id, tt.code AS payment_code,
                       rc.code AS refund_code
                FROM commerce.money_transition m
                LEFT JOIN commerce.payment p ON p.id=m.payment_id AND p.order_id=m.order_id
                LEFT JOIN commerce.payment_lookup_code tt ON tt.payment_id=p.id
                LEFT JOIN commerce.refund_lookup_code rc
                    ON rc.refund_id=m.refund_id AND rc.payment_id=m.payment_id AND rc.order_id=m.order_id
                WHERE m.id IN (:ids)
                """).param("ids", Set.copyOf(transitionIds))
                .query((rs, row) -> new Binding(rs.getObject("id", UUID.class), rs.getObject("order_id", UUID.class),
                        rs.getObject("payment_id", UUID.class), rs.getObject("refund_id", UUID.class),
                        rs.getString("payment_code"), rs.getString("refund_code")))
                .list().stream().collect(Collectors.toUnmodifiableMap(Binding::transitionId, Function.identity()));
    }
}
