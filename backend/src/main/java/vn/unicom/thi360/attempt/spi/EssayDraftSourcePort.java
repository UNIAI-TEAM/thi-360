package vn.unicom.thi360.attempt.spi;

import java.util.Optional;
import java.util.UUID;

public interface EssayDraftSourcePort {

    Optional<EssayDraftSource> load(UUID itemId);

    ManualRunGate manualRunGate(UUID itemId);

    boolean acceptsResult(UUID itemId, String resultKey);
}
