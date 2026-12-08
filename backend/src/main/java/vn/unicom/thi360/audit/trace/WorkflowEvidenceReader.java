package vn.unicom.thi360.audit.trace;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.support.spi.TicketScopeLookup;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowGraph;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowGraph.Origin;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource;

/** Internal reader; the FLOW graph resolves each edge against current source ownership. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class WorkflowEvidenceReader {
    sealed interface Read<T> {
        record Present<T>(T value) implements Read<T> {}
        record Restricted<T>() implements Read<T> {}
        record MissingSource<T>() implements Read<T> {}
        record NotApplicable<T>() implements Read<T> {}
    }

    record IncidentLink(UUID changeId, long ticketVersion, SupportWorkflowSource.Action action, UUID incidentId, Instant occurredAt) {}

    record Edges(List<SupportWorkflowGraph.Edge> visible, boolean restricted, UUID nextAfterVisibleChangeId) {
        Edges {
            visible = List.copyOf(visible);
        }
    }

    private final OperationsAccess access;
    private final TicketScopeLookup ticketScopes;
    private final SupportWorkflowSource source;
    private final SupportWorkflowGraph graph;

    WorkflowEvidenceReader(OperationsAccess access, TicketScopeLookup ticketScopes, SupportWorkflowSource source,
            SupportWorkflowGraph graph) {
        this.access = access;
        this.ticketScopes = ticketScopes;
        this.source = source;
        this.graph = graph;
    }

    public Read<IncidentLink> incidentAtChange(UUID ticketId, UUID changeId) {
        var session = auditSession();
        var scope = ticketScope(session, ticketId);
        if (scope.isEmpty()) {
            return new Read.Restricted<>();
        }
        var edge = graph.visibleChanges(Set.of(changeId)).get(changeId);
        if (edge == null || !ticketId.equals(edge.ticketId()) || !changeId.equals(edge.changeId())) {
            return new Read.Restricted<>();
        }
        if (!isLink(edge)) {
            return new Read.NotApplicable<>();
        }
        UUID affected = edge.visibleIncidentId();
        if (affected == null || !mayReadIncident(affected)) {
            return new Read.Restricted<>();
        }
        var change = source.changes(Set.of(changeId)).get(changeId);
        if (change == null || !changeId.equals(change.changeId()) || !ticketId.equals(change.ticketId())
                || !affected.equals(change.incidentId()) || change.action() != edge.action()) {
            return new Read.MissingSource<>();
        }
        return new Read.Present<>(new IncidentLink(changeId, change.ticketVersion(), change.action(), affected, change.occurredAt()));
    }

    /** Hide destination-restricted changes before paging; never return their ID as a continuation. */
    public Read<Edges> edges(Origin origin, UUID sourceId, UUID afterVisibleChange, int limit) {
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Invalid change page size");
        }
        var session = auditSession();
        if (origin == Origin.TICKET ? ticketScope(session, sourceId).isEmpty()
                : !mayReadIncident(sourceId)) {
            return new Read.Restricted<>();
        }
        var visible = new ArrayList<SupportWorkflowGraph.Edge>(limit);
        var visited = new HashSet<UUID>();
        if (afterVisibleChange != null) {
            var anchor = graph.visibleChanges(Set.of(afterVisibleChange)).get(afterVisibleChange);
            if (anchor == null || (origin == Origin.TICKET && !sourceId.equals(anchor.ticketId()))
                    || (origin == Origin.INCIDENT && !sourceId.equals(anchor.visibleIncidentId()))
                    || (isLink(anchor) && anchor.visibleIncidentId() == null)) {
                return new Read.Restricted<>();
            }
            visited.add(afterVisibleChange);
        }
        boolean restricted = false;
        UUID cursor = afterVisibleChange;
        do {
            var page = graph.page(origin, sourceId, cursor, limit);
            for (var edge : page.items()) {
                if ((origin == Origin.TICKET && !sourceId.equals(edge.ticketId()))
                        || (origin == Origin.INCIDENT && !sourceId.equals(edge.visibleIncidentId()))) {
                    restricted = true;
                    continue;
                }
                if (isLink(edge) && edge.visibleIncidentId() == null) {
                    restricted = true;
                    continue;
                }
                if (visible.size() == limit) {
                    return new Read.Present<>(new Edges(visible, restricted, visible.getLast().changeId()));
                }
                visible.add(edge);
            }
            UUID next = page.nextAfterChangeId();
            if (next != null && (page.items().isEmpty() || !visited.add(next)
                    || !next.equals(page.items().getLast().changeId()))) {
                throw new IllegalStateException("Invalid workflow source continuation");
            }
            cursor = next;
        } while (cursor != null);
        return new Read.Present<>(new Edges(visible, restricted, null));
    }

    private boolean mayReadIncident(UUID incidentId) {
        try {
            return graph.visibleIncidents(Set.of(incidentId)).contains(incidentId);
        } catch (ForbiddenException denied) {
            return false;
        }
    }

    private static boolean isLink(SupportWorkflowGraph.Edge edge) {
        return edge.action() == SupportWorkflowSource.Action.LINK || edge.action() == SupportWorkflowSource.Action.UNLINK;
    }

    private OperationsAccess.Session auditSession() {
        var session = access.currentSession();
        access.requirePermission(session, Permission.AUDIT_VIEW);
        return session;
    }

    private Optional<TicketScopeLookup.TicketBinding> ticketScope(OperationsAccess.Session session, UUID ticketId) {
        Set<UUID> queues;
        try {
            queues = access.queues(session, OperationsAccess.QueueAction.VIEW);
        } catch (ForbiddenException denied) {
            return Optional.empty();
        }
        if (queues.isEmpty()) {
            return Optional.empty();
        }
        var binding = ticketScopes.lookup(Set.of(ticketId)).get(ticketId);
        return binding != null && binding.queueId() != null && queues.contains(binding.queueId())
                ? Optional.of(binding) : Optional.empty();
    }
}
