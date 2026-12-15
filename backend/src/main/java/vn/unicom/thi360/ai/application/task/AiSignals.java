package vn.unicom.thi360.ai.application.task;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.security.Realm;

@Component
public class AiSignals {

    private static final Logger log = LoggerFactory.getLogger(AiSignals.class);
    private static final AiSignals NOOP = new AiSignals();

    private final RealtimePublisher realtimePublisher;

    @Autowired
    public AiSignals(RealtimePublisher realtimePublisher) {
        this.realtimePublisher = Objects.requireNonNull(realtimePublisher, "realtimePublisher must not be null");
    }

    private AiSignals() {
        this.realtimePublisher = null;
    }

    public static AiSignals noop() {
        return NOOP;
    }

    public void taskChanged(TaskFeature feature, UUID ownerId, Map<String, Object> subject) {
        if (feature == null || ownerId == null) {
            return;
        }
        switch (feature) {
            case EXPLANATION -> {
                UUID attemptId = parseUuid(subject == null ? null : subject.get("attemptId"));
                if (attemptId != null) {
                    emitSafe(new Signal(
                            Topic.ATTEMPT,
                            attemptId.toString(),
                            new Audience.Owner(ownerId, Realm.APP, null)));
                }
            }
            case STRENGTH_WEAKNESS -> emitSafe(new Signal(
                    Topic.PRACTICE_COMMENTARY,
                    null,
                    new Audience.Owner(ownerId, Realm.APP, null)));
            case ESSAY_DRAFT, IMAGE_DESCRIPTION, AUDIO_TRANSCRIPT -> {}
        }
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

    private static UUID parseUuid(Object raw) {
        if (raw instanceof UUID id) {
            return id;
        }
        if (raw instanceof String text && !text.isBlank()) {
            try {
                return UUID.fromString(text.trim());
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }
}
