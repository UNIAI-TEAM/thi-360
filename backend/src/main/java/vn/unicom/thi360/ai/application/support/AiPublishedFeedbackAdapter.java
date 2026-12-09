package vn.unicom.thi360.ai.application.support;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.ai.infrastructure.AiOutputRepository;
import vn.unicom.thi360.ai.infrastructure.AiOutputViewRepository;
import vn.unicom.thi360.support.intake.spi.PublishedAiFeedback;

public class AiPublishedFeedbackAdapter implements PublishedAiFeedback {

    private final AiOutputRepository outputRepository;
    private final AiOutputViewRepository viewRepository;

    public AiPublishedFeedbackAdapter(
            AiOutputRepository outputRepository,
            AiOutputViewRepository viewRepository) {
        this.outputRepository = Objects.requireNonNull(outputRepository);
        this.viewRepository = Objects.requireNonNull(viewRepository);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Reference> openForSupport(UUID owner, UUID snapshotId) {
        if (owner == null || snapshotId == null) {
            return Optional.empty();
        }
        return outputRepository.findPublishedByIdAndOwner(snapshotId, owner)
                .filter(output -> output.ownerId() != null)
                .map(output -> new Reference(output.ownerId(), output.taskId(), output.id()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> suggestedSnapshotIds(UUID owner, int limit) {
        if (owner == null || limit <= 0) {
            return List.of();
        }
        return viewRepository.findRecentlyViewedPublishedOutputIds(owner, limit);
    }
}
