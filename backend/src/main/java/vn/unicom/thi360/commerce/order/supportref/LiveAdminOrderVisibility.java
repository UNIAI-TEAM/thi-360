package vn.unicom.thi360.commerce.order.supportref;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.spi.AdminOrderVisibility;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.api.ForbiddenException;

@Component
final class LiveAdminOrderVisibility implements AdminOrderVisibility {
    private final OperationsAccess access;
    private final NamedParameterJdbcTemplate db;

    LiveAdminOrderVisibility(OperationsAccess access, NamedParameterJdbcTemplate db) {
        this.access = access;
        this.db = db;
    }

    @Override
    public Set<UUID> visibleOrderIds(OperationsAccess.Session session, Set<UUID> candidates) {
        if (session == null || candidates == null || candidates.isEmpty()) return Set.of();
        var selected = Set.copyOf(candidates);
        try {
            access.requirePermission(session, Permission.ORDER_VIEW);
        } catch (ForbiddenException denied) {
            return Set.of();
        }
        return Set.copyOf(db.queryForList("SELECT id FROM commerce.purchase_order WHERE id IN (:selected)",
                Map.of("selected", selected), UUID.class));
    }
}
