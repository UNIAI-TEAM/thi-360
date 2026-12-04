package vn.unicom.thi360.reporting.ledger;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.Cut;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.OrderVersion;

/** Historical evidence for REPORT's server-selected order IDs. This is not a live authorization lookup. */
public interface CashOrderRelations {
    /** historyId identifies the commerce history row; observationRevision is its first local publication,
     * not an order entity version or an authorization epoch. Schema 1111 does not record sold product version
     * or owning scope; both remain null. OrderVersion contains the recorded buyer/product/voucher/channel and dates. */
    record Recorded(UUID historyId, long observationRevision, OrderVersion order,
            Integer soldProductVersion, UUID owningScopeId) {}

    record Batch(Map<UUID, Recorded> present, Set<UUID> missingOrderHistory) {
        public Batch {
            present = Map.copyOf(present);
            missingOrderHistory = Set.copyOf(missingOrderHistory);
        }
    }

    /** Up to 500 distinct order IDs from the authorized snapshot. Recheck destination access before disclosure. */
    Batch at(Cut cut, Set<UUID> serverOrderIds);
}
