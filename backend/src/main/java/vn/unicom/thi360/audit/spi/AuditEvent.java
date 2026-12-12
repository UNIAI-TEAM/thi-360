package vn.unicom.thi360.audit.spi;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record AuditEvent(
        String module,
        String action,
        String targetType,
        String targetId,
        String targetLabel,
        Map<String, Object> before,
        Map<String, Object> after,
        String reason,
        AuditOutcome outcome,
        String errorCode,
        UUID actorId,
        String actorUsername,
        List<String> actorRoles,
        AuditActorType actorType,
        String transitionId,
        UUID correctsEventId
) {
    public AuditEvent {
        if (module == null || module.isBlank()) {
            throw new IllegalArgumentException("module must not be blank");
        }
        if (action == null || action.isBlank()) {
            throw new IllegalArgumentException("action must not be blank");
        }
        before = before == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(before));
        after = after == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(after));
        outcome = outcome == null ? AuditOutcome.SUCCESS : outcome;
        actorRoles = actorRoles == null ? null : List.copyOf(actorRoles);
        if (transitionId != null && !transitionId.matches("[0-9]{1,19}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
            throw new IllegalArgumentException("Invalid source transition ID");
        }
        if (correctsEventId != null && transitionId == null) {
            throw new IllegalArgumentException("A correction requires its own transition ID");
        }
    }

    public static AuditEvent of(
            String module,
            String action,
            String targetType,
            String targetId,
            String targetLabel,
            Map<String, Object> before,
            Map<String, Object> after,
            String reason,
            AuditOutcome outcome,
            String errorCode) {
        return new AuditEvent(
                module,
                action,
                targetType,
                targetId,
                targetLabel,
                before,
                after,
                reason,
                outcome,
                errorCode,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    public static AuditEvent success(
            String module,
            String action,
            String targetType,
            String targetId,
            String targetLabel) {
        return of(module, action, targetType, targetId, targetLabel, null, null, null, AuditOutcome.SUCCESS, null);
    }

    public static AuditEvent success(
            String module,
            String action,
            String targetType,
            String targetId,
            String targetLabel,
            Map<String, Object> after) {
        return of(module, action, targetType, targetId, targetLabel, null, after, null, AuditOutcome.SUCCESS, null);
    }

    public static AuditEvent failure(
            String module,
            String action,
            String targetType,
            String targetId,
            String targetLabel,
            String errorCode) {
        return of(module, action, targetType, targetId, targetLabel, null, null, null, AuditOutcome.FAILURE, errorCode);
    }

    public static final String ACTION_LINE_RETURN_CREATED = "LINE_RETURN_CREATED";
    public static final String ACTION_LINE_RETURN_CANCELLED = "LINE_RETURN_CANCELLED";
    public static final String ACTION_REFUND_DECISION_CLOSED = "REFUND_DECISION_CLOSED";

    public static Builder builder(String module, String action) {
        return new Builder(module, action);
    }

    public enum Operation {
        PAYMENT_CONFIRMED("commerce", "PAYMENT"), EXCESS_PAYMENT_CONFIRMED("commerce", "PAYMENT"),
        LATE_PAYMENT_DECIDED("commerce", "PAYMENT"), ORDER_PAID("commerce", "ORDER"),
        GRANT_CREATED("commerce", "GRANT"), GRANT_RESTORED("commerce", "GRANT"), GRANT_REVOKED("commerce", "GRANT"),
        REFUND_REQUESTED("commerce", "REFUND"), REFUND_CONFIRMED("commerce", "REFUND"),
        REFUND_REJECTED("commerce", "REFUND"), REFUND_REVERSED("commerce", "REFUND"),
        ATTEMPT_FAULT_MARKED("attempt", "ATTEMPT"), ATTEMPT_COMPENSATED("attempt", "ATTEMPT"),
        ESSAY_GRADED("attempt", "ATTEMPT"), ATTEMPT_REGRADED("attempt", "ATTEMPT"),
        SCORE_CORRECTED("attempt", "RESULT"),
        TICKET_RECEIVED("support", "TICKET"), TICKET_SUPPLEMENTED("support", "TICKET"),
        FILE_PROCESSED("support", "FILE"), FILE_QUARANTINED("support", "FILE"), FILE_REVOKED("support", "FILE"),
        TICKET_ASSIGNED("support", "TICKET"), TICKET_TRANSFERRED("support", "TICKET"),
        TICKET_LINKED("support", "TICKET"), TICKET_RESOLVED("support", "TICKET"),
        EXPORT_COMPLETED("reporting", "EXPORT"), EXPORT_REVOKED("reporting", "EXPORT");

        private final String module;
        private final String targetType;

        Operation(String module, String targetType) {
            this.module = module;
            this.targetType = targetType;
        }

        public Builder on(UUID source, UUID transition) {
            return builder(module, name()).target(targetType, source.toString(), null).transition(transition);
        }
    }

    public static final class Builder {
        private final String module;
        private final String action;
        private String targetType;
        private String targetId;
        private String targetLabel;
        private Map<String, Object> before;
        private Map<String, Object> after;
        private String reason;
        private AuditOutcome outcome = AuditOutcome.SUCCESS;
        private String errorCode;
        private UUID actorId;
        private String actorUsername;
        private List<String> actorRoles;
        private AuditActorType actorType;
        private String transitionId;
        private UUID correctsEventId;

        private Builder(String module, String action) {
            this.module = module;
            this.action = action;
        }

        public Builder target(String targetType, String targetId, String targetLabel) {
            this.targetType = targetType;
            this.targetId = targetId;
            this.targetLabel = targetLabel;
            return this;
        }

        public Builder targetType(String targetType) {
            this.targetType = targetType;
            return this;
        }

        public Builder targetId(String targetId) {
            this.targetId = targetId;
            return this;
        }

        public Builder targetLabel(String targetLabel) {
            this.targetLabel = targetLabel;
            return this;
        }

        public Builder before(Map<String, Object> before) {
            this.before = before;
            return this;
        }

        public Builder after(Map<String, Object> after) {
            this.after = after;
            return this;
        }

        public Builder reason(String reason) {
            this.reason = reason;
            return this;
        }

        public Builder outcome(AuditOutcome outcome) {
            this.outcome = outcome;
            return this;
        }

        public Builder errorCode(String errorCode) {
            this.errorCode = errorCode;
            return this;
        }

        public Builder actor(UUID actorId, String actorUsername, List<String> actorRoles, AuditActorType actorType) {
            this.actorId = actorId;
            this.actorUsername = actorUsername;
            this.actorRoles = actorRoles;
            this.actorType = actorType;
            return this;
        }

        public Builder actorType(AuditActorType actorType) {
            this.actorType = actorType;
            return this;
        }

        public AuditEvent build() {
            return new AuditEvent(
                    module,
                    action,
                    targetType,
                    targetId,
                    targetLabel,
                    before,
                    after,
                    reason,
                    outcome,
                    errorCode,
                    actorId,
                    actorUsername,
                    actorRoles,
                    actorType,
                    transitionId,
                    correctsEventId);
        }

        public Builder transition(UUID sourceTransitionId) {
            transitionId = java.util.Objects.requireNonNull(sourceTransitionId).toString();
            return this;
        }

        public Builder transition(long sourceRevision) {
            if (sourceRevision < 0) {
                throw new IllegalArgumentException("Negative source revision");
            }
            transitionId = Long.toString(sourceRevision);
            return this;
        }

        public Builder corrects(UUID originalEventId) {
            correctsEventId = java.util.Objects.requireNonNull(originalEventId);
            return this;
        }
    }
}
