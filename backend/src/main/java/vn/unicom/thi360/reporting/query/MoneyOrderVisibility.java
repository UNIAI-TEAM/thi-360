package vn.unicom.thi360.reporting.query;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.spi.AdminOrderVisibility;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.shared.api.ForbiddenException;

/** MONEY decides which destination orders exist and are visible to this live session.
 * Its admin read has no per-order buyer/queue grant. The conservative authorization revision
 * is ACCESS's principal scope version, never LEDGER's historical observation revision. */
@Component
final class MoneyOrderVisibility implements ReportSourceBindings.OrderVisibility {
    private final OperationsAccess access;
    private final AdminOrderVisibility orders;

    MoneyOrderVisibility(OperationsAccess access, AdminOrderVisibility orders) {
        this.access = access;
        this.orders = orders;
    }

    @Override
    public Map<UUID,Long> versions(Session owner, Set<UUID> orderIds) {
        long version = access.scopeVersion(owner);
        var allowed = new HashMap<UUID,Long>();
        var ids = List.copyOf(orderIds);
        for (int start = 0; start < ids.size(); start += 500) {
            var batch = Set.copyOf(ids.subList(start, Math.min(start + 500, ids.size())));
            for (UUID id : orders.visibleOrderIds(owner,batch)) {
                if (!batch.contains(id)) throw new ForbiddenException();
                allowed.put(id,version);
            }
        }
        if (version != access.scopeVersion(owner)) throw new ForbiddenException();
        return Map.copyOf(allowed);
    }
}
