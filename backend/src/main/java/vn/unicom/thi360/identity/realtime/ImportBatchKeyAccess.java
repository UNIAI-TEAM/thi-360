package vn.unicom.thi360.identity.realtime;

import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.identity.infrastructure.ImportBatchRepository;
import vn.unicom.thi360.realtime.spi.ResourceAccess;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.shared.security.Realm;

@Component
public class ImportBatchKeyAccess implements ResourceAccess {

    public static final String KIND = "import-batch";

    private final ImportBatchRepository importBatchRepository;
    private final RecipientAccessAdapter recipientAccessAdapter;

    public ImportBatchKeyAccess(
            ImportBatchRepository importBatchRepository,
            RecipientAccessAdapter recipientAccessAdapter) {
        this.importBatchRepository = Objects.requireNonNull(importBatchRepository, "importBatchRepository must not be null");
        this.recipientAccessAdapter =
                Objects.requireNonNull(recipientAccessAdapter, "recipientAccessAdapter must not be null");
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public boolean canRead(UUID principalId, Realm realm, String sessionId, String id) {
        UUID batchId = parseUuid(id);
        if (batchId == null || principalId == null || sessionId == null || sessionId.isBlank()) {
            return false;
        }
        return recipientAccessAdapter.staffHas(principalId, sessionId, StaffPermissionCodes.USER_MODIFY)
                && importBatchRepository.existsById(batchId);
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
