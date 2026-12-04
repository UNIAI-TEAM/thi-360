package vn.unicom.thi360.support.workflow.spi;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Explicitly attested external receipts and human technical responses, distinct from public web/app
 * replies.
 */
public interface SupportResponseClockSource {
    record ClockFact(
            UUID receiptId,
            UUID ticketId,
            String channel,
            String ruleVersion,
            Instant receivedAt,
            Instant recordedAt,
            Instant dueAt,
            UUID responseChangeId,
            Instant respondedAt,
            Instant responseRecordedAt) {}

    /** Keyed by the exact receipt or response change requested. Unrelated changes are absent. */
    Map<UUID, ClockFact> externalClocks(Set<UUID> exactChangeIds);
}
