package vn.unicom.thi360.support.workflow.spi;

import vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource.Action;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.time.Instant;

/**
 * Reads only the current authenticated viewer's visible sources. An absent binding discloses no
 * target.
 */
public interface SupportWorkflowGraph {
    enum Origin {
        TICKET,
        INCIDENT
    }

    record Edge(UUID changeId, Action action, UUID ticketId, UUID visibleIncidentId, Instant occurredAt) {}

    record Page(List<Edge> items, UUID nextAfterChangeId) {}

    Set<UUID> visibleIncidents(Set<UUID> exactIncidentIds);

    Map<UUID, Edge> visibleChanges(Set<UUID> exactChangeIds);

    Page page(Origin origin, UUID exactSourceId, UUID afterChangeId, int limit);
}
