package vn.unicom.thi360.support.workflow.spi;

import vn.unicom.thi360.identity.spi.OperationsAccess.Session;

import java.util.Set;
import java.util.UUID;

/**
 * Internal disclosure check on a bounded page of a server-stored selection. Callers retain the
 * original session, access revision, membership epoch, selected teams and exact candidate IDs. Do
 * not expose the arguments or the internal comparison receipt through an endpoint. Deduplicate the
 * candidates before paging and recheck each exact page before READY and download. A changed receipt
 * invalidates an already rendered result, even if the count is unchanged. The caller owns export
 * authority, authenticated download ownership, historical eligibility and deduplication.
 */
public interface BackgroundIncidentDisclosure {
    int MAX_CANDIDATES = 500;

    record Outcome(int visibleCount, String comparisonDigest) {}

    /** The saved source epoch cannot be verified. The original result must not be served. */
    final class SavedEpochUnavailable extends RuntimeException {
        public SavedEpochUnavailable() {
            super("Saved incident epoch unavailable");
        }
    }

    Outcome evaluate(
            Session savedSession,
            long savedScopeVersion,
            UUID savedMembershipEpoch,
            Set<UUID> savedTeams,
            Set<UUID> candidateIds);
}
