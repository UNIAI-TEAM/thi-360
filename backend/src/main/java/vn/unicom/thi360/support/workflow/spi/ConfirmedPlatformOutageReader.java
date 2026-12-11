package vn.unicom.thi360.support.workflow.spi;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Read-only SPI exposing confirmed platform outage records owned by the support module. */
public interface ConfirmedPlatformOutageReader {

    record ConfirmedRestoration(
            UUID incidentId,
            UUID scopeId,
            UUID evidenceId,
            Instant lostAt,
            Instant restoredAt) {}

    Optional<ConfirmedRestoration> findConfirmedRestoration(UUID incidentId, UUID affectedScope);
}
