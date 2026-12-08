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
        TECHNICAL_RESPONSE,
        REFUND_CLOCK
    }

    record Change(
            UUID changeId,
            UUID ticketId,
            long ticketVersion,
            long scopeVersion,
            Action action,
            UUID queueId,
            UUID incidentId,
            Instant occurredAt) {}

    Map<UUID, Change> changes(Set<UUID> exactTransitionIds);
}
