package vn.unicom.thi360.commerce.order.supportref;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.support.intake.spi.SupportReferenceSource;

@Component
public class OrderSupportReferences implements SupportReferenceSource {
    private final JdbcClient db;

    private final PurchaseGrantClocks clocks;

    public OrderSupportReferences(JdbcClient db, PurchaseGrantClocks clocks) {
        this.db = db;
        this.clocks = clocks;
    }

    @Override
    public java.util.Optional<vn.unicom.thi360.support.intake.spi.PurchaseGrantClock> purchaseGrantClock(UUID owner, UUID sourceId) {
        return clocks.forOwner(owner,sourceId);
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
    public java.util.Optional<String> deskKey(UUID owner, UUID sourceId) {
        return db.sql("SELECT code FROM commerce.purchase_order WHERE user_id=? AND id=?")
                .params(owner, sourceId).query(String.class).optional();
    }

    @Override
    public java.util.Optional<String> deskLabel(UUID owner, UUID sourceId) {
        return deskKey(owner, sourceId);
    }

    @Override
    public List<UUID> suggestions(UUID owner, int limit) {
        return db.sql("SELECT id FROM commerce.purchase_order WHERE user_id=? ORDER BY created_at DESC,id DESC LIMIT ?")
                .params(owner, Math.clamp(limit, 0, 50)).query(UUID.class).list();
    }
}
