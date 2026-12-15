package vn.unicom.thi360.audit.trace;

import java.util.Collection;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.support.spi.TicketScopeLookup;
import vn.unicom.thi360.support.spi.TicketScopeLookup.TicketBinding;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowGraph;

@Component
class AuditEventScope {
    enum Kind { LEGACY, CLASS, ORDER, ATTEMPT, GRADING, TICKET, INCIDENT, UNRESOLVED }
    private static final Map<String, AuditEvent.Operation> OPERATIONS = Arrays.stream(AuditEvent.Operation.values())
            .collect(Collectors.toUnmodifiableMap(Enum::name, Function.identity()));
    private static final Set<String> LEGACY_MODULES = Set.of("identity", "audit", "catalog", "classroom", "commerce",
            "attempt", "exam", "question", "shared", "ai");

    private final OperationsAccess access;
    record Bindings(Map<UUID, TicketBinding> tickets, Set<UUID> incidents) {}

    private final TicketScopeLookup tickets;
    private final SupportWorkflowGraph graph;
    private final CurrentUserProvider current;

    AuditEventScope(OperationsAccess access, TicketScopeLookup tickets, CurrentUserProvider current, SupportWorkflowGraph graph) {
        this.access = access;
        this.tickets = tickets;
        this.graph = graph;
        this.current = current;
    }

    static Kind kind(AuditSubject row) {
        if ("INCIDENT".equals(row.targetType())) {
            return "support".equals(row.module()) && "INCIDENT_CREATED".equals(row.action()) ? Kind.INCIDENT : Kind.UNRESOLVED;
        }
        if ("support".equalsIgnoreCase(row.module()) && "BUSINESS_CALENDAR".equals(row.targetType())) {
            return Kind.LEGACY;
        }
        if ("support".equalsIgnoreCase(row.module()) || "TICKET".equals(row.targetType())
                || "FILE".equals(row.targetType())) {
            return "support".equalsIgnoreCase(row.module()) && "TICKET".equals(row.targetType())
                    ? Kind.TICKET : Kind.UNRESOLVED;
        }
        if ("reporting".equalsIgnoreCase(row.module()) || "EXPORT".equals(row.targetType())) {
            return Kind.UNRESOLVED;
        }
        if ("CLASS_GRANT_CREATED".equals(row.action())) return matches(row, "commerce", "GRANT", Kind.CLASS);
        var op = OPERATIONS.get(row.action());
        if (op == null) {
            if (row.targetType() != null && Set.of("PAYMENT", "REFUND", "GRANT", "ORDER", "RESULT")
                    .contains(row.targetType())) {
                return Kind.UNRESOLVED;
            }
            return LEGACY_MODULES.contains(row.module().toLowerCase(Locale.ROOT)) ? Kind.LEGACY : Kind.UNRESOLVED;
        }
        return switch (op) {
            case PAYMENT_CONFIRMED, EXCESS_PAYMENT_CONFIRMED, LATE_PAYMENT_DECIDED ->
                    matches(row, "commerce", "PAYMENT", Kind.ORDER);
            case ORDER_PAID -> matches(row, "commerce", "ORDER", Kind.ORDER);
            case GRANT_CREATED, GRANT_RESTORED, GRANT_REVOKED -> matches(row, "commerce", "GRANT", Kind.ORDER);
            case REFUND_REQUESTED, REFUND_CONFIRMED, REFUND_REJECTED, REFUND_REVERSED ->
                    matches(row, "commerce", "REFUND", Kind.ORDER);
            case ATTEMPT_FAULT_MARKED, ATTEMPT_COMPENSATED -> matches(row, "attempt", "ATTEMPT", Kind.ATTEMPT);
            case ESSAY_GRADED, ATTEMPT_REGRADED -> matches(row, "attempt", "ATTEMPT", Kind.GRADING);
            case SCORE_CORRECTED -> matches(row, "attempt", "RESULT", Kind.GRADING);
            default -> Kind.UNRESOLVED;
        };
    }

    private static Kind matches(AuditSubject row, String module, String target, Kind allowed) {
        return module.equals(row.module()) && target.equals(row.targetType()) && row.targetId() != null
                ? allowed : Kind.UNRESOLVED;
    }

    Viewer viewer() {
        return new Viewer();
    }

    // Request-local: never reuse decisions across sessions, pages, or later detail reads.
    final class Viewer {
        private final Map<Permission, Boolean> decisions = new EnumMap<>(Permission.class);
        private OperationsAccess.Session session;
        private Set<UUID> queues;

        private OperationsAccess.Session session() {
            if (session == null) {
                session = access.currentSession();
                access.requirePermission(session, Permission.AUDIT_VIEW);
            }
            return session;
        }

        void requireLiveAudit() {
            session();
        }

        boolean seesQueue(UUID queue) {
            if (queue == null) {
                return false;
            }
            if (queues == null && has(Permission.SUPPORT_VIEW)) {
                queues = access.queues(session(), OperationsAccess.QueueAction.VIEW);
            }
            return queues != null && queues.contains(queue);
        }

        boolean mayReadOrders() {
            return has(Permission.ORDER_VIEW);
        }
        boolean mayReadExams() { return has(Permission.EXAM_VIEW); }

        boolean has(Permission permission) {
            return decisions.computeIfAbsent(permission, p -> {
                if (!current.requireCurrentUser().permissions().hasCode(p.code())) {
                    return false;
                }
                var viewer = session();
                try {
                    access.requirePermission(viewer, p);
                    return true;
                } catch (ForbiddenException denied) {
                    return false;
                }
            });
        }

        Bindings bindings(Collection<? extends AuditSubject> batch) {
            var ticketIds = new HashSet<UUID>();
            var incidentIds = new HashSet<UUID>();
            for (var row : batch) {
                var kind = kind(row);
                if (kind == Kind.TICKET || kind == Kind.INCIDENT) {
                    var id = exactUuid(row.targetId());
                    if (id != null) {
                        (kind == Kind.TICKET ? ticketIds : incidentIds).add(id);
                    }
                }
            }
            if ((ticketIds.isEmpty() && incidentIds.isEmpty()) || !has(Permission.SUPPORT_VIEW)) {
                return new Bindings(Map.of(), Set.of());
            }
            if (queues == null) {
                queues = access.queues(session(), OperationsAccess.QueueAction.VIEW);
            }
            if (queues.isEmpty()) {
                return new Bindings(Map.of(), Set.of());
            }
            return new Bindings(ticketIds.isEmpty() ? Map.of() : tickets.lookup(Set.copyOf(ticketIds)),
                    incidentIds.isEmpty() ? Set.of() : graph.visibleIncidents(Set.copyOf(incidentIds)));
        }

        boolean visible(AuditSubject row, UUID account, Bindings bindings) {
            var kind = kind(row);
            if (kind == Kind.INCIDENT) {
                var id = exactUuid(row.targetId());
                return account == null && id != null && bindings.incidents().contains(id);
            }
            if (kind == Kind.TICKET) {
                UUID id = exactUuid(row.targetId());
                var binding = id == null ? null : bindings.tickets().get(id);
                return binding != null && binding.queueId() != null && queues.contains(binding.queueId())
                        && (account == null || account.equals(binding.relatedAccountId()));
            }
            if (account != null && !("identity".equalsIgnoreCase(row.module()) && "USER".equals(row.targetType())
                    && account.toString().equals(row.targetId()))) {
                return false;
            }
            return switch (kind) {
                case LEGACY -> true; // Existing admin API already requires AUDIT.VIEW.
                case CLASS -> has(Permission.CLASS_VIEW);
                case ORDER -> has(Permission.ORDER_VIEW);
                case ATTEMPT -> has(Permission.ATTEMPT_VIEW);
                case GRADING -> has(Permission.ATTEMPT_VIEW) && has(Permission.GRADING_VIEW);
                case UNRESOLVED, TICKET, INCIDENT -> false;
            };
        }
    }

    static UUID exactUuid(String value) {
        if (value == null || value.length() != 36) {
            return null;
        }
        try {
            var id = UUID.fromString(value);
            return id.toString().equals(value) ? id : null;
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }
}
