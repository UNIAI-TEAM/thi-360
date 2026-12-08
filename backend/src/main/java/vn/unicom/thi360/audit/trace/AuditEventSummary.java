package vn.unicom.thi360.audit.trace;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.audit.api.AuditEventResponse;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditOutcome;

/** Direct event projection. Related objects and contact fields are deliberately absent. */
public record AuditEventSummary(UUID id, Instant occurredAt, UUID actorId, AuditActorType actorType,
        String module, String action, String targetType, String targetId, AuditOutcome outcome, String traceId) implements AuditSubject {
    AuditEventResponse asListItem() {
        return asListItem(null);
    }
    AuditEventResponse asListItem(java.util.Map<String,Object> after) {
        return new AuditEventResponse(id, occurredAt, actorId, null, List.of(), actorType, module, action,
                targetType, targetId, null, null, after, null, outcome, null, traceId, null);
    }
}
