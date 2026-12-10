package vn.unicom.thi360.support.workflow.spi;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OutageEntitlementGrantReader {
    enum DeadlineKind { LIMITED, UNBOUNDED, UNVERIFIED }

    enum SourceKind { PURCHASE, CLASS, COMPENSATION }

    @Schema(name = "OutageGrantOption")
    record GrantOption(
            UUID grantId,
            String examCode,
            String examName,
            SourceKind sourceKind,
            String orderCode,
            DeadlineKind deadlineKind,
            Instant currentDeadline,
            int attemptsTotal,
            int attemptsRemaining,
            boolean revoked,
            boolean suggested,
            boolean alreadyApplied,
            Instant grantedAt) {}

    record IncidentWindow(Instant lostAt, Instant restoredAt) {}

    record Snapshot(List<GrantOption> grants, IncidentWindow window) {}

    Snapshot listForTicket(UUID ownerId, UUID incidentId, String sourceCategory, UUID sourceId);
}
