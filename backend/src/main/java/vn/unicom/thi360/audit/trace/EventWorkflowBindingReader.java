package vn.unicom.thi360.audit.trace;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Read the EVENT-owned transition identity only after authorizing its exact audit event. */
@Repository
class EventWorkflowBindingReader {
    sealed interface Binding {
        record TicketChange(UUID ticketId, UUID changeId) implements Binding {}
        record IncidentCreation(UUID incidentId) implements Binding {}
    }

    private final JdbcClient db;
    private final DirectAuditReader audit;

    EventWorkflowBindingReader(JdbcClient db, DirectAuditReader audit) {
        this.db = db;
        this.audit = audit;
    }

    Optional<Binding> byEvent(UUID eventId) {
        var row = audit.detail(eventId);
        if (!"support".equals(row.module()) || !("TICKET".equals(row.targetType())
                || ("INCIDENT".equals(row.targetType()) && "INCIDENT_CREATED".equals(row.action())))) {
            return Optional.empty();
        }
        return exactId(row.targetId()).flatMap(id -> db.sql("""
                SELECT transition_key FROM audit.operation_transition
                WHERE event_id=? AND module=? AND target_type=? AND target_id=?
                """).params(eventId, row.module(), row.targetType(), id).query(String.class).optional()
                .flatMap(key -> binding(row.targetType(), id, row.action(), key)));
    }

    static Optional<Binding> binding(String type, UUID target, String action, String key) {
        String prefix = action + ":";
        if (!key.startsWith(prefix)) {
            return Optional.empty();
        }
        return exactId(key.substring(prefix.length())).flatMap(transition -> {
            if ("TICKET".equals(type)) {
                return Optional.of(new Binding.TicketChange(target, transition));
            }
            return "INCIDENT".equals(type) && "INCIDENT_CREATED".equals(action) && target.equals(transition)
                    ? Optional.of(new Binding.IncidentCreation(target)) : Optional.empty();
        });
    }

    private static Optional<UUID> exactId(String value) {
        if (value == null || value.length() != 36) {
            return Optional.empty();
        }
        try {
            var id = UUID.fromString(value);
            return id.toString().equals(value) ? Optional.of(id) : Optional.empty();
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }
}
