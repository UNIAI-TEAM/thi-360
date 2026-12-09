package vn.unicom.thi360.support.intake.spi;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public interface PublishedAiFeedback {
    final class Unavailable extends RuntimeException {
        public Unavailable(Throwable cause) {
            super("Published AI feedback unavailable", cause);
        }
    }

    record Reference(UUID ownerId, UUID taskId, UUID snapshotId) {
        public Reference {
            Objects.requireNonNull(ownerId);
            Objects.requireNonNull(taskId);
            Objects.requireNonNull(snapshotId);
        }
    }

    Optional<Reference> openForSupport(UUID owner, UUID snapshotId);

    List<UUID> suggestedSnapshotIds(UUID owner, int limit);
}
