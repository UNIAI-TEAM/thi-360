package vn.unicom.thi360.support.aireference;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Owner-side permission check for opening a published AI snapshot and referring it to support. */
public interface PublishedAiFeedback {
    /** An adapter could not check the published source (e.g. an upstream timeout).
     * Report only availability failures this way; a normal visibility denial returns empty. */
    final class Unavailable extends RuntimeException {
        public Unavailable(Throwable cause) { super("Published AI feedback unavailable", cause); }
    }

    record Reference(UUID ownerId, UUID taskId, UUID snapshotId) {
        public Reference {
            java.util.Objects.requireNonNull(ownerId);
            java.util.Objects.requireNonNull(taskId);
            java.util.Objects.requireNonNull(snapshotId);
        }
    }

    Optional<Reference> openForSupport(UUID owner, UUID snapshotId);

    List<UUID> suggestedSnapshotIds(UUID owner, int limit);
}
