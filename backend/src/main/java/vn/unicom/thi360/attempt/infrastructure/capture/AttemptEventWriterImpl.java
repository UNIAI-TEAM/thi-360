package vn.unicom.thi360.attempt.infrastructure.capture;

import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.domain.AttemptEvent;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditOutcome;
import vn.unicom.thi360.audit.spi.AuditRecorder;

public class AttemptEventWriterImpl implements AttemptEventWriter {
    private final EntityManager entities;
    private final AuditRecorder audit;

    public AttemptEventWriterImpl(EntityManager entities, AuditRecorder audit) {
        this.entities = entities;
        this.audit = audit;
    }

    @Override
    @Transactional
    public <S extends AttemptEvent> S save(S event) {
        S saved = entities.merge(event);
        switch (event.getType()) {
            case STARTED, SUBMITTED, TIME_UP, CHOICE_TIMEOUT, GENERATION_FAILED, SAVE_REJECTED, GRADED, GRADING_FAILED -> {
                if (event.getData().containsKey("essayGradeId")) {
                    return saved;
                }
                var attempt = entities.getReference(Attempt.class, event.getAttemptId());
                var fields = new HashMap<>(event.getData());
                fields.put("versionNo", attempt.getExamVersionNo());
                var evidence = AuditEvent.builder("attempt", "ATTEMPT_" + event.getType().name())
                        .target("ATTEMPT", event.getAttemptId().toString(), null)
                        .transition(event.getId()).after(fields);
                if (event.getData().get("reason") instanceof String reason) {
                    evidence.reason(reason);
                }
                switch (event.getType()) {
                    case GENERATION_FAILED, GRADING_FAILED, SAVE_REJECTED ->
                            evidence.outcome(AuditOutcome.FAILURE).errorCode(event.getType().name());
                    default -> { }
                }
                switch (event.getType()) {
                    case GRADED, TIME_UP, CHOICE_TIMEOUT, GRADING_FAILED, GENERATION_FAILED ->
                            evidence.actorType(AuditActorType.SYSTEM);
                    case STARTED, SUBMITTED, SAVE_REJECTED ->
                            evidence.actor(attempt.getUserId(), null, List.of(), AuditActorType.USER);
                    default -> { }
                }
                audit.record(evidence.build());
            }
            default -> { }
        }
        return saved;
    }

    @Override
    @Transactional
    public <S extends AttemptEvent> List<S> saveAll(Iterable<S> events) {
        List<S> saved = new ArrayList<>();
        events.forEach(event -> saved.add(save(event)));
        return saved;
    }
}
