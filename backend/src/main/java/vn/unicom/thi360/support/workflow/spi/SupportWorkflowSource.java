package vn.unicom.thi360.support.workflow.spi;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Exact persisted bindings for projections. Callers enforce their own live access and watermark.
 */
public interface SupportWorkflowSource {
    enum Action {
        ASSIGN,
        TRANSFER,
        LINK,
        UNLINK,
        INVESTIGATE,
        CLOSE,
        CHANNEL_RECEIPT,
        TECHNICAL_RESPONSE
    }

    record Ticket(
            UUID ticketId,
            UUID queueId,
            UUID ownerId,
            UUID incidentId,
            long ticketVersion,
            long scopeVersion,
            String intakeChannel,
            Instant receivedAt,
            Instant closedAt,
            Instant firstPublicResponseAt,
            Instant internalResponseDueAt) {}

    record Change(
            UUID changeId,
            UUID ticketId,
            long ticketVersion,
            long scopeVersion,
            Action action,
            UUID queueId,
            UUID incidentId,
            Instant occurredAt) {}

    record Incident(UUID incidentId, UUID originQueueId, Instant createdAt) {}

    Map<UUID, Ticket> tickets(Set<UUID> exactTicketIds);

    Map<UUID, Change> changes(Set<UUID> exactTransitionIds);

    Map<UUID, Incident> incidents(Set<UUID> exactIncidentIds);
}
