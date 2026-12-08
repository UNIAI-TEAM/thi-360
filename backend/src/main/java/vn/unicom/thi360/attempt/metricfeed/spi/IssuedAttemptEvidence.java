package vn.unicom.thi360.attempt.metricfeed.spi;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Issued identities only. No opening, submission, eligibility or score is implied by a key. */
public interface IssuedAttemptEvidence {
    record Issued(UUID attemptId, UUID grantId, UUID examId, int examVersion, List<Item> items) {
        public Issued { items = List.copyOf(items); }
    }
    /** The persisted issued branch in this exam version, not a witness for a matrix rule or MAPID match. */
    record Placement(UUID partId, String partCode, String sectionId, String blockId) {}
    record Item(UUID attemptItemId, UUID questionId, int questionVersion, Optional<Placement> placement, Optional<java.util.Set<UUID>> issuedMapids) {
        public Item { issuedMapids = issuedMapids.map(java.util.Set::copyOf); }
    }

    Optional<Issued> issued(UUID attemptId);
}
