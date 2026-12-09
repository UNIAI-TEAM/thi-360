package vn.unicom.thi360.commerce.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

public interface IssuedAttemptAccess {
    record Usage(UUID entitlement, UUID grant, UUID exam) {}

    Map<UUID, Usage> visibleUsage(UUID owner, Collection<UUID> attemptIds);
}
