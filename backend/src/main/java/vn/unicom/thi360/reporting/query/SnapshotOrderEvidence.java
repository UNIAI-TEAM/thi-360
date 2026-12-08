package vn.unicom.thi360.reporting.query;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.reporting.ledger.CashOrderRelations;
import vn.unicom.thi360.reporting.ledger.LedgerProjection;

/** Private data provenance for the cash drill. No field in this record grants authority.
 * Null historyId means the owner explicitly reported no order history at this cut. */
@Component
final class SnapshotOrderEvidence {
    record Pin(UUID historyId, Long observationRevision) {}
    private final CashOrderRelations relations;

    SnapshotOrderEvidence(CashOrderRelations relations) { this.relations = relations; }

    Map<UUID,Pin> pin(ReportSnapshotReader.Cut cash,Set<UUID> permittedIds) {
        if (permittedIds.isEmpty()) return Map.of();
        var cut = new LedgerProjection.Cut(cash.asOf(),cash.watermark());
        var keys = List.copyOf(permittedIds);
        var evidence = new HashMap<UUID,Pin>();
        for (int start=0; start<keys.size(); start+=500) {
            var batch = Set.copyOf(keys.subList(start,Math.min(start+500,keys.size())));
            var result = relations.at(cut,batch);
            for (var id : batch) {
                var found = result.present().get(id);
                boolean missing = result.missingOrderHistory().contains(id);
                if (found == null && missing) evidence.put(id,new Pin(null,null));
                else if (!missing && found != null && id.equals(found.order().orderId()))
                    evidence.put(id,new Pin(found.historyId(),found.observationRevision()));
                else throw new IllegalStateException("Incomplete or conflicting pinned order evidence");
            }
        }
        return Map.copyOf(evidence);
    }
}
