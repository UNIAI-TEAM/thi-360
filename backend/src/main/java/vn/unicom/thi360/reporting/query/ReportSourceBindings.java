package vn.unicom.thi360.reporting.query;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;

/** Trusted inputs; neither checkpoint numbers nor ACL versions are HTTP parameters. */
public final class ReportSourceBindings {
    private ReportSourceBindings() {}

    /** Only return permitted order IDs, with their current owning-domain relationship revision.
     * A scope-wide monotonic revision is valid if it changes on every relevant ownership change. */
    public interface OrderVisibility {
        Map<UUID,Long> versions(Session owner, Set<UUID> orderIds);
    }
}
