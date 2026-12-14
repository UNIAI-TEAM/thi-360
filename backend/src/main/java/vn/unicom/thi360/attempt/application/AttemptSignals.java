package vn.unicom.thi360.attempt.application;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.security.Realm;

@Component
public class AttemptSignals {

    private static final Logger log = LoggerFactory.getLogger(AttemptSignals.class);
    private static final AttemptSignals NOOP = new AttemptSignals();
    private static final Signal OPS_QUEUES_GRADING = new Signal(
            Topic.OPS_QUEUES,
            null,
            new Audience.Staff(
                    Set.of(
                            StaffPermissionCodes.GRADING_VIEW,
                            StaffPermissionCodes.GRADING_MODIFY,
                            StaffPermissionCodes.GRADING_MANAGE),
                    null));

    private final RealtimePublisher realtimePublisher;

    @Autowired
    public AttemptSignals(RealtimePublisher realtimePublisher) {
        this.realtimePublisher = Objects.requireNonNull(realtimePublisher, "realtimePublisher must not be null");
    }

    private AttemptSignals() {
        this.realtimePublisher = null;
    }

    public static AttemptSignals noop() {
        return NOOP;
    }

    public void attemptChanged(UUID attemptId, UUID ownerId) {
        if (attemptId == null || ownerId == null) {
            return;
        }
        emitSafe(new Signal(
                Topic.ATTEMPT,
                attemptId.toString(),
                new Audience.Owner(ownerId, Realm.APP, null)));
    }

    public void learnerBell(UUID ownerId) {
        if (ownerId == null) {
            return;
        }
        emitSafe(new Signal(
                Topic.LEARNER_BELL,
                null,
                new Audience.Owner(ownerId, Realm.APP, null)));
    }

    public void gradingQueueChanged() {
        emitSafe(OPS_QUEUES_GRADING);
    }

    private void emitSafe(Signal signal) {
        if (realtimePublisher == null) {
            return;
        }
        try {
            realtimePublisher.afterCommit(signal);
        } catch (RuntimeException ex) {
            log.atWarn().setCause(ex).log("Failed to enqueue realtime signal topic={}", signal.topic());
        }
    }
}
