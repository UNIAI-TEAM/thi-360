package vn.unicom.thi360.audit.application.capture;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.audit.spi.AiTask.Failure;
import vn.unicom.thi360.audit.spi.AiTask.Feature;
import vn.unicom.thi360.audit.spi.AiTask.State;
import vn.unicom.thi360.audit.spi.AiTaskRecorder;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditOutcome;
import vn.unicom.thi360.audit.spi.AuditRecorder;

@Service
public class AiTaskCapture implements AiTaskRecorder {
    private final AuditRecorder audit;

    public AiTaskCapture(AuditRecorder audit) {
        this.audit = audit;
    }

    @Override
    public void record(UUID task, UUID change, Feature feature, State state, int version, Failure failure) {
        Objects.requireNonNull(task);
        Objects.requireNonNull(feature);
        Objects.requireNonNull(state);
        if (version < 1 || (state == State.FAILED) != (failure != null)) {
            throw new IllegalArgumentException("Invalid AI task transition");
        }
        audit.record(AuditEvent.builder("ai", "AI_TASK_" + state.name())
                .target("AI_TASK", task.toString(), null).transition(change)
                .actorType(AuditActorType.SYSTEM)
                .after(Map.of("feature", feature.name(), "version", version))
                .errorCode(failure == null ? null : failure.name())
                .outcome(failure == null ? AuditOutcome.SUCCESS : AuditOutcome.FAILURE).build());
    }
}
