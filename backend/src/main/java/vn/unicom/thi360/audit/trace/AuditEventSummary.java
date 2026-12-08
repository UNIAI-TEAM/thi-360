package vn.unicom.thi360.audit.trace;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import vn.unicom.thi360.audit.api.AuditEventResponse;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditOutcome;

/** Direct event projection. Related objects and contact fields are deliberately absent. */
public record AuditEventSummary(
        UUID id,
        Instant occurredAt,
        UUID actorId,
        @JsonInclude(JsonInclude.Include.NON_NULL) String actorUsername,
        AuditActorType actorType,
        String module,
        String action,
        String targetType,
        String targetId,
        @JsonInclude(JsonInclude.Include.NON_NULL) String targetLabel,
        AuditOutcome outcome,
        String traceId) implements AuditSubject {

    public AuditEventSummary(UUID id, Instant occurredAt, UUID actorId, AuditActorType actorType,
            String module, String action, String targetType, String targetId, AuditOutcome outcome, String traceId) {
        this(id, occurredAt, actorId, null, actorType, module, action, targetType, targetId, null, outcome, traceId);
    }

    AuditEventSummary withDisplay(String resolvedActorUsername, String resolvedTargetLabel) {
        return new AuditEventSummary(id, occurredAt, actorId, resolvedActorUsername, actorType,
                module, action, targetType, targetId, resolvedTargetLabel, outcome, traceId);
    }

    AuditEventResponse asListItem() {
        return asListItem(null);
    }

    AuditEventResponse asListItem(Map<String, Object> after) {
        return new AuditEventResponse(id, occurredAt, actorId, actorUsername, List.of(), actorType, module, action,
                targetType, targetId, targetLabel, null, after, null, outcome, null, traceId, null);
    }
}
