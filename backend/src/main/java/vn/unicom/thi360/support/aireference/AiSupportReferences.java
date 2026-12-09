package vn.unicom.thi360.support.aireference;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.support.intake.spi.PublishedAiFeedback;
import vn.unicom.thi360.support.intake.spi.SupportReferenceSource;

@Component
public class AiSupportReferences implements SupportReferenceSource {
    private final Optional<PublishedAiFeedback> feedback;

    public AiSupportReferences(ObjectProvider<PublishedAiFeedback> feedback) {
        this.feedback = Optional.ofNullable(feedback.getIfAvailable());
    }

    @Override public Kind kind() { return Kind.AI; }

    public Optional<PublishedAiFeedback.Reference> open(UUID owner, UUID snapshotId) {
        try {
            return visibleReference(owner, snapshotId);
        } catch (PublishedAiFeedback.Unavailable unavailable) {
            // The ticket can still be read; its optional link requires a current visibility check.
            return Optional.empty();
        }
    }

    private Optional<PublishedAiFeedback.Reference> visibleReference(UUID owner, UUID snapshotId) {
        return feedback.flatMap(source -> source.openForSupport(owner, snapshotId))
                .filter(ref -> owner.equals(ref.ownerId()) && snapshotId.equals(ref.snapshotId()));
    }

    @Override public boolean visibleTo(UUID owner, UUID snapshotId) {
        return open(owner, snapshotId).isPresent();
    }

    @Override public Optional<String> deskKey(UUID owner, UUID snapshotId) {
        if (owner == null || snapshotId == null) return Optional.empty();
        return open(owner, snapshotId).map(ref -> ref.snapshotId().toString());
    }

    @Override public List<UUID> suggestions(UUID owner, int limit) {
        if (limit <= 0) return List.of();
        try {
            return feedback.stream().flatMap(source -> source.suggestedSnapshotIds(owner, limit).stream())
                    .distinct().filter(id -> visibleReference(owner, id).isPresent()).limit(limit).toList();
        } catch (PublishedAiFeedback.Unavailable unavailable) {
            return List.of();
        }
    }
}
