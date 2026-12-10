package vn.unicom.thi360.support.intake.spi;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Source modules return only currently visible stable IDs. No answer, asset, URL or grant enters
 * support.
 */
public interface SupportReferenceSource {
    enum Kind {
        ORDER,
        ATTEMPT,
        RESULT,
        AI
    }

    Kind kind();

    boolean visibleTo(UUID owner, UUID sourceId);

    /** After the desk checks destination permission, resolve the stored reference under its learner. */
    default Optional<String> deskKey(UUID owner, UUID sourceId) { return Optional.empty(); }

    /** Optional human-readable label (e.g. order code DH..., exam name) resolved under its learner. */
    default Optional<String> deskLabel(UUID owner, UUID sourceId) { return Optional.empty(); }

    default Optional<PurchaseGrantClock> purchaseGrantClock(UUID owner, UUID sourceId) { return Optional.empty(); }

    List<UUID> suggestions(UUID owner, int limit);
}
