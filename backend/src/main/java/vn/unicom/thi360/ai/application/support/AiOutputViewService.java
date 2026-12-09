package vn.unicom.thi360.ai.application.support;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.ai.infrastructure.AiOutputRepository;
import vn.unicom.thi360.ai.infrastructure.AiOutputViewRepository;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.Realm;

@Service
public class AiOutputViewService {

    private final AiOutputRepository outputRepository;
    private final AiOutputViewRepository viewRepository;
    private final CurrentUserProvider currentUserProvider;
    private final Clock clock;

    public AiOutputViewService(
            AiOutputRepository outputRepository,
            AiOutputViewRepository viewRepository,
            CurrentUserProvider currentUserProvider,
            Clock clock) {
        this.outputRepository = Objects.requireNonNull(outputRepository);
        this.viewRepository = Objects.requireNonNull(viewRepository);
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional
    public void recordView(UUID outputId) {
        Objects.requireNonNull(outputId, "outputId must not be null");
        CurrentUser actor = currentUserProvider.requireCurrentUser();
        if (actor.realm() != Realm.APP) {
            throw new ForbiddenException();
        }
        boolean exists = outputRepository.findPublishedByIdAndOwner(outputId, actor.id()).isPresent();
        if (!exists) {
            throw new NotFoundException("AI_OUTPUT_NOT_FOUND", "AI output not found");
        }
        viewRepository.upsertView(actor.id(), outputId, Instant.now(clock));
    }
}
