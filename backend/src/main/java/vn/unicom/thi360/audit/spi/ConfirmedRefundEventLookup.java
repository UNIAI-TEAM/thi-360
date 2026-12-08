package vn.unicom.thi360.audit.spi;

import java.util.Optional;
import java.util.UUID;

/** Identity of the source confirmation's captured audit event, including before relay and after archive. */
public interface ConfirmedRefundEventLookup {

    /** Empty until the exact confirmation has been captured; a missing binding cannot support a correction. */
    Optional<UUID> findEventId(UUID refundId, UUID confirmationTransitionId);
}
