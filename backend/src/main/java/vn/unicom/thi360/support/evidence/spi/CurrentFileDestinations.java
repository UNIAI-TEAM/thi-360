package vn.unicom.thi360.support.evidence.spi;

import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.identity.spi.OperationsAccess;

/** In-process destination authority only. Intersect these bindings with the caller's independently
 * authorized source events and ticket/message destinations. Never cache or treat them as receipts. */
public interface CurrentFileDestinations {
    int MAX_FILES = 100;

    enum Surface { DESK, LEARNER }

    record Binding(UUID ticketId, UUID messageId, UUID fileId) {}

    Set<Binding> resolve(OperationsAccess.Session caller, Surface surface, Set<UUID> fileIds);
}
