package vn.unicom.thi360.commerce.order.supportref;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.support.intake.port.SupportReferenceSource;

@Component
public class OrderSupportReferences implements SupportReferenceSource {
    private final JdbcClient db;

    public OrderSupportReferences(JdbcClient db) {
        this.db = db;
    }

    @Override
    public Kind kind() {
        return Kind.ORDER;
    }

    @Override
    public boolean visibleTo(UUID owner, UUID sourceId) {
        return db.sql("SELECT EXISTS (SELECT FROM commerce.purchase_order WHERE user_id=? AND id=?)")
                .params(owner, sourceId).query(Boolean.class).single();
    }

    @Override
    public List<UUID> suggestions(UUID owner, int limit) {
        return db.sql("SELECT id FROM commerce.purchase_order WHERE user_id=? ORDER BY created_at DESC,id DESC LIMIT ?")
                .params(owner, Math.clamp(limit, 0, 50)).query(UUID.class).list();
    }
}
