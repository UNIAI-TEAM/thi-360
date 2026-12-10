package vn.unicom.thi360.support.spi;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Read-only operational support metrics and ticket rows for reporting. Owned by the support module. */
public interface SupportReportSource {
    enum TicketMetric { RECEIVED, RESOLVED }

    record Summary(
            long received,
            long resolved,
            long incidents,
            long firstResponseOverdue) {}

    record TicketRow(UUID ticketId, Instant occurredAt) {}

    /**
     * Counts support metrics for [from, until) capped at asOf.
     * When allQueues is true, includes all queues regardless of queueIds; otherwise restricts to queueIds.
     */
    Summary summarize(Instant from, Instant until, Instant asOf, boolean allQueues, Set<UUID> queueIds);

    /**
     * Reads up to limit ticket rows matching the given metric and period up to asOf, ordered by ticketId ascending.
     * Callers may pass limit = MAX_TICKETS + 1 to detect overflow without silent truncation.
     */
    List<TicketRow> ticketRows(
            TicketMetric metric,
            Instant from,
            Instant until,
            Instant asOf,
            boolean allQueues,
            Set<UUID> queueIds,
            int limit);
}
