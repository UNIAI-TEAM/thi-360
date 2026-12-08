package vn.unicom.thi360.commerce.spi;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Authoritative service-restoration evidence. A support ticket or customer statement is not a provider. */
public interface PlatformOutageSource {
    record Restoration(UUID incidentId, UUID scope, UUID evidenceId, Instant lostAt, Instant restoredAt,
                       boolean confirmedPlatformFault) {}
    Optional<Restoration> find(UUID incidentId, UUID affectedScope);
}
