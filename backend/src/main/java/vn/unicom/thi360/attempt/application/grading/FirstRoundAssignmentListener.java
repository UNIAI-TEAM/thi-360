package vn.unicom.thi360.attempt.application.grading;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.attempt.application.AttemptSignals;
import vn.unicom.thi360.attempt.application.EssayPendingListener;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.EssayAssignment;
import vn.unicom.thi360.attempt.domain.grading.WorkingDayDeadline;
import vn.unicom.thi360.attempt.infrastructure.EssayAssignmentRepository;

@Component
public class FirstRoundAssignmentListener implements EssayPendingListener {

    private final EssayAssignmentRepository essayAssignmentRepository;
    private final GradingSettingsService gradingSettingsService;
    private final AttemptSignals attemptSignals;

    public FirstRoundAssignmentListener(
            EssayAssignmentRepository essayAssignmentRepository,
            GradingSettingsService gradingSettingsService,
            AttemptSignals attemptSignals) {
        this.essayAssignmentRepository = Objects.requireNonNull(essayAssignmentRepository);
        this.gradingSettingsService = Objects.requireNonNull(gradingSettingsService);
        this.attemptSignals = Objects.requireNonNull(attemptSignals);
    }

    @Override
    public void onPending(Attempt attempt, List<AttemptItem> pendingItems, Instant now) {
        if (pendingItems == null || pendingItems.isEmpty()) {
            return;
        }
        Instant slaStartAt = attempt.getFinishedAt() != null ? attempt.getFinishedAt() : now;
        int workingDays = gradingSettingsService.getDefaultWorkingDays();
        Instant dueAt = WorkingDayDeadline.due(slaStartAt, workingDays, GradingPolicySupport.VN_ZONE);

        List<UUID> itemIds = pendingItems.stream().map(AttemptItem::getId).toList();
        Set<UUID> existingIds = essayAssignmentRepository.findAllByItemIdIn(itemIds).stream()
                .map(EssayAssignment::getItemId)
                .collect(Collectors.toSet());

        List<EssayAssignment> toCreate = new ArrayList<>();
        for (AttemptItem item : pendingItems) {
            if (!existingIds.contains(item.getId())) {
                toCreate.add(EssayAssignment.openFirstRound(item.getId(), slaStartAt, dueAt));
            }
        }
        if (!toCreate.isEmpty()) {
            essayAssignmentRepository.saveAll(toCreate);
            attemptSignals.gradingQueueChanged();
        }
    }
}
