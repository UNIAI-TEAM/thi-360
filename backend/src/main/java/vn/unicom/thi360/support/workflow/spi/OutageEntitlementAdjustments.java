package vn.unicom.thi360.support.workflow.spi;

import java.time.Instant;
import java.util.UUID;

public interface OutageEntitlementAdjustments {
    enum Status { APPLIED, ALREADY_APPLIED, UNCHANGED }
    @io.swagger.v3.oas.annotations.media.Schema(name = "TicketOutageDecision")
    record Result(Status status, String reason, Instant previousDeadline, Instant effectiveDeadline,
                  UUID originalGrantId, UUID scopeId, Instant lostAt, Instant restoredAt) {}

    /** The caller resolves the ticket owner and linked incident from a locked, authorized ticket. */
    Result adjust(UUID ownerId, UUID grantId, UUID incidentId);
}
