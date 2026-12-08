package vn.unicom.thi360.commerce.spi;

import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.identity.spi.OperationsAccess;

/** Server-selected concrete order IDs only. Pass the authenticated or server-retained originating session.
 * Absence and lack of destination access both omit the ID. A result is not a reusable grant. */
public interface AdminOrderVisibility {
    Set<UUID> visibleOrderIds(OperationsAccess.Session session, Set<UUID> candidates);
}
