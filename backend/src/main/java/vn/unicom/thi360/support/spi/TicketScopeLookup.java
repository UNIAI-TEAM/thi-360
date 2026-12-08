package vn.unicom.thi360.support.spi;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Current ticket bindings for scope checks; a binding does not grant access. */
public interface TicketScopeLookup {
    /** Keys are exact ticket IDs. Unknown tickets are absent. */
    Map<UUID, TicketBinding> lookup(Set<UUID> ticketIds);

    record TicketBinding(UUID queueId, UUID relatedAccountId) {}
}
