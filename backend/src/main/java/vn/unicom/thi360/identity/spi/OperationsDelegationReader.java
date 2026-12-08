package vn.unicom.thi360.identity.spi;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.shared.security.Realm;

/**
 * Supply scope from the authoritative source. Source access and channel policy are separate gates.
 * Call in the consuming operation's read/write transaction: the matching grant stays locked until commit.
 */
public interface OperationsDelegationReader {
    enum Action { VERIFY_REFUND_CREDIT, APPROVE_SCORE_CORRECTION, MANAGE_EVIDENCE_HOLD, READ_HELD_EVIDENCE }

    record Principal(Realm realm, UUID id) {
        public Principal {
            Objects.requireNonNull(realm);
            Objects.requireNonNull(id);
        }
    }

    record Scope(Action action, UUID caseId, UUID sourceId, long revision, Set<UUID> itemIds, Principal maker) {
        public Scope {
            Objects.requireNonNull(action);
            Objects.requireNonNull(caseId);
            Objects.requireNonNull(sourceId);
            itemIds = Set.copyOf(itemIds);
            if (revision < 0 || itemIds.isEmpty()) {
                throw new IllegalArgumentException("A delegation needs a source revision and an exact item set");
            }
            if ((action == Action.APPROVE_SCORE_CORRECTION) != (maker != null)) {
                throw new IllegalArgumentException("Only a score correction requires its original maker");
            }
            if ((action == Action.MANAGE_EVIDENCE_HOLD || action == Action.READ_HELD_EVIDENCE)
                    && itemIds.size() != 1) {
                throw new IllegalArgumentException("A preservation delegation covers exactly one item");
            }
        }
    }

    record Receipt(UUID delegationId, long version, Session owner) {}

    /** Call inside the source command transaction; the ledger row stays locked through the command commit. */
    Receipt requireCurrent(Scope currentScope);

    /** Revalidate a server-stored receipt before its decision takes effect; never accept it from a client. */
    void recheck(Receipt receipt, Scope currentScope);
}
