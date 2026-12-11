package vn.unicom.thi360.commerce.entitlement.extension;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.spi.PlatformOutageSource;
import vn.unicom.thi360.support.workflow.spi.ConfirmedPlatformOutageReader;

@Component
class SupportPlatformOutageSource implements PlatformOutageSource {

    private final ConfirmedPlatformOutageReader reader;

    SupportPlatformOutageSource(ConfirmedPlatformOutageReader reader) {
        this.reader = reader;
    }

    @Override
    public Optional<Restoration> find(UUID incidentId, UUID affectedScope) {
        return reader.findConfirmedRestoration(incidentId, affectedScope)
                .map(row -> new Restoration(
                        row.incidentId(),
                        row.scopeId(),
                        row.evidenceId(),
                        row.lostAt(),
                        row.restoredAt(),
                        true));
    }
}
