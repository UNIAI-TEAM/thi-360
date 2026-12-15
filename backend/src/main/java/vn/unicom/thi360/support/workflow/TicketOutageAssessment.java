package vn.unicom.thi360.support.workflow;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.identity.spi.QueueCommandGuard;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.RequirePermission;
import vn.unicom.thi360.support.intake.spi.SupportCaseChanges;
import vn.unicom.thi360.support.realtime.SupportSignals;
import vn.unicom.thi360.support.workflow.WorkflowCommands.IncidentStatus;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementAdjustments;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementAdjustments.Result;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementGrantReader;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementGrantReader.GrantOption;

@RestController
class TicketOutageAssessment {
    @Schema(name = "AssessTicketOutageRequest")
    record Request(@NotNull @PositiveOrZero Long expectedVersion) {}

    @Schema(name = "TicketOutageAssessmentReceipt")
    record Receipt(UUID transitionId, long ticketVersion, Result decision) {}

    @Schema(name = "TicketOutageGrantsResponse")
    record GrantsResponse(
            UUID incidentId,
            String incidentCode,
            String incidentTitle,
            IncidentStatus incidentStatus,
            Instant incidentCreatedAt,
            Instant incidentLostAt,
            Instant incidentRestoredAt,
            boolean incidentPlatformFaultConfirmed,
            Instant incidentPlatformFaultConfirmedAt,
            int incidentScopeCount,
            List<GrantOption> grants) {}

    private record TicketRow(UUID queueId, UUID ownerId, String category, UUID sourceId, UUID incidentId) {}

    private record IncidentRow(
            UUID id,
            String code,
            String title,
            IncidentStatus status,
            Instant createdAt,
            Instant lostAt,
            Instant restoredAt,
            Instant platformFaultConfirmedAt,
            int scopeCount) {}

    private final SupportCaseChanges tickets;
    private final OperationsAccess access;
    private final QueueCommandGuard authority;
    private final OutageEntitlementAdjustments adjustments;
    private final ObjectProvider<OutageEntitlementGrantReader> grantReader;
    private final TicketWorkflow workflow;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final SupportSignals signals;

    TicketOutageAssessment(
            SupportCaseChanges tickets,
            OperationsAccess access,
            QueueCommandGuard authority,
            OutageEntitlementAdjustments adjustments,
            ObjectProvider<OutageEntitlementGrantReader> grantReader,
            TicketWorkflow workflow,
            JdbcTemplate db,
            ObjectMapper json,
            SupportSignals signals) {
        this.tickets = tickets;
        this.access = access;
        this.authority = authority;
        this.adjustments = adjustments;
        this.grantReader = grantReader;
        this.workflow = workflow;
        this.db = db;
        this.json = json;
        this.signals = signals;
    }

    @Transactional(readOnly = true)
    @GetMapping(
            value = "/api/v1/admin/support/tickets/{ticket}/outage-assessment/grants",
            produces = MediaType.APPLICATION_JSON_VALUE)
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    @Operation(operationId = "listTicketOutageGrants")
    public GrantsResponse listGrants(@PathVariable UUID ticket) {
        var session = access.currentSession();
        var queues = access.queues(session, OperationsAccess.QueueAction.MODIFY);
        boolean allQueues = session.realm() == Realm.MASTER;
        var row = db.query(
                        "SELECT queue_id, owner_id, category, source_id, incident_id FROM support.ticket WHERE id = ?",
                        (rs, n) -> new TicketRow(
                                rs.getObject("queue_id", UUID.class),
                                rs.getObject("owner_id", UUID.class),
                                rs.getString("category"),
                                rs.getObject("source_id", UUID.class),
                                rs.getObject("incident_id", UUID.class)),
                        ticket)
                .stream()
                .findFirst()
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        if (!allQueues && !queues.contains(row.queueId())) {
            throw new NotFoundException("NOT_FOUND", null);
        }

        IncidentRow incident = null;
        if (row.incidentId() != null) {
            incident = db.query(
                            """
                            SELECT i.id,
                                   i.code,
                                   i.title,
                                   i.status,
                                   i.created_at,
                                   i.lost_at,
                                   i.restored_at,
                                   i.platform_fault_confirmed_at,
                                   (SELECT count(*) FROM support.incident_scope s WHERE s.incident_id = i.id) AS scope_count
                            FROM support.incident i
                            WHERE i.id = ?
                            """,
                            (rs, n) -> new IncidentRow(
                                    rs.getObject("id", UUID.class),
                                    rs.getString("code"),
                                    rs.getString("title"),
                                    IncidentStatus.valueOf(rs.getString("status")),
                                    rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                                    rs.getObject("lost_at", OffsetDateTime.class) == null
                                            ? null
                                            : rs.getObject("lost_at", OffsetDateTime.class).toInstant(),
                                    rs.getObject("restored_at", OffsetDateTime.class) == null
                                            ? null
                                            : rs.getObject("restored_at", OffsetDateTime.class).toInstant(),
                                    rs.getObject("platform_fault_confirmed_at", OffsetDateTime.class) == null
                                            ? null
                                            : rs.getObject("platform_fault_confirmed_at", OffsetDateTime.class).toInstant(),
                                    rs.getInt("scope_count")),
                            row.incidentId())
                    .stream()
                    .findFirst()
                    .orElse(null);
        }

        OutageEntitlementGrantReader reader = grantReader.getIfAvailable();
        OutageEntitlementGrantReader.Snapshot snapshot = reader == null
                ? new OutageEntitlementGrantReader.Snapshot(List.of(), null)
                : reader.listForTicket(row.ownerId(), row.incidentId(), row.category(), row.sourceId());

        Instant lostAt = snapshot.window() == null ? null : snapshot.window().lostAt();
        Instant restoredAt = snapshot.window() == null ? null : snapshot.window().restoredAt();
        if (lostAt == null && incident != null) {
            lostAt = incident.lostAt();
            restoredAt = incident.restoredAt();
        }
        if (lostAt == null && row.incidentId() != null) {
            var recorded = db.query("""
                    SELECT decision->>'lostAt' AS lost_at, decision->>'restoredAt' AS restored_at
                    FROM support.ticket_outage_assessment
                    WHERE incident_id = ? AND decision->>'lostAt' IS NOT NULL
                    LIMIT 1
                    """, (rs, n) -> new String[] {rs.getString("lost_at"), rs.getString("restored_at")},
                    row.incidentId());
            if (!recorded.isEmpty()) {
                lostAt = parseInstant(recorded.getFirst()[0]);
                restoredAt = parseInstant(recorded.getFirst()[1]);
            }
        }

        return new GrantsResponse(
                incident == null ? null : incident.id(),
                incident == null ? null : incident.code(),
                incident == null ? null : incident.title(),
                incident == null ? null : incident.status(),
                incident == null ? null : incident.createdAt(),
                lostAt,
                restoredAt,
                incident != null && incident.platformFaultConfirmedAt() != null,
                incident == null ? null : incident.platformFaultConfirmedAt(),
                incident == null ? 0 : incident.scopeCount(),
                snapshot.grants());
    }

    @Transactional
    @PostMapping(
            value = "/api/v1/admin/support/tickets/{ticket}/incidents/{incident}/grants/{grant}/outage-assessment",
            produces = MediaType.APPLICATION_JSON_VALUE)
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    @Operation(operationId = "assessTicketOutageEntitlement")
    public Receipt assess(
            @PathVariable UUID ticket,
            @PathVariable UUID incident,
            @PathVariable UUID grant,
            @RequestBody @Valid Request request)
            throws JsonProcessingException {
        var session = access.currentSession();
        var current = tickets.lock(ticket);
        var queues = access.queues(session, OperationsAccess.QueueAction.MODIFY);
        if (session.realm() != Realm.MASTER && !queues.contains(current.queueId())) {
            throw new NotFoundException("NOT_FOUND", null);
        }
        authority.requireModify(current.queueId(), new QueueCommandGuard.SourceOnly());
        if (!incident.equals(
                db.queryForObject("SELECT incident_id FROM support.ticket WHERE id=?", UUID.class, ticket))) {
            throw new NotFoundException("NOT_FOUND", null);
        }
        var recorded = db.queryForList(
                """
                SELECT change_id,decision::text AS answer FROM support.ticket_outage_assessment
                WHERE ticket_id=? AND incident_id=? AND requested_grant_id=? AND expected_version=?
                """,
                ticket,
                incident,
                grant,
                request.expectedVersion());
        if (!recorded.isEmpty()) {
            var row = recorded.getFirst();
            return new Receipt(
                    (UUID) row.get("change_id"),
                    request.expectedVersion() + 1,
                    json.readValue((String) row.get("answer"), Result.class));
        }
        if (current.resolved() || current.version() != request.expectedVersion()) {
            throw new ConflictException("SUPPORT_VERSION_CONFLICT");
        }
        return executeAssessment(ticket, incident, grant, current.ownerId(), current.version());
    }

    /**
     * Reuses the exact single-ticket assessment pipeline for incident batch execution.
     * Caller must hold the incident lock and have verified incident-level modify authority.
     */
    Receipt assessGrantForLinkedTicket(UUID ticket, UUID incident, UUID grant)
            throws JsonProcessingException {
        var session = access.currentSession();
        var current = tickets.lock(ticket);
        var queues = access.queues(session, OperationsAccess.QueueAction.MODIFY);
        if (session.realm() != Realm.MASTER && !queues.contains(current.queueId())) {
            throw new NotFoundException("NOT_FOUND", null);
        }
        authority.requireModify(current.queueId(), new QueueCommandGuard.SourceOnly());
        if (current.resolved()) {
            throw new ConflictException("SUPPORT_TICKET_RESOLVED");
        }
        return executeAssessment(ticket, incident, grant, current.ownerId(), current.version());
    }

    private Receipt executeAssessment(
            UUID ticket, UUID incident, UUID grant, UUID ownerId, long expectedVersion)
            throws JsonProcessingException {
        var decision = adjustments.adjust(ownerId, grant, incident);
        var change = workflow.apply(ticket, new WorkflowCommands.Investigation(expectedVersion, decision.reason()));
        if (db.update(
                        """
                        INSERT INTO support.ticket_outage_assessment(change_id,ticket_id,incident_id,requested_grant_id,expected_version,decision)
                        VALUES(?,?,?,?,?,?::jsonb)
                        """,
                        change.transitionId(),
                        ticket,
                        incident,
                        grant,
                        expectedVersion,
                        json.writeValueAsString(decision))
                > 0) {
            signals.deskTickets();
        }
        return new Receipt(change.transitionId(), change.version(), decision);
    }

    private static Instant parseInstant(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw);
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}
