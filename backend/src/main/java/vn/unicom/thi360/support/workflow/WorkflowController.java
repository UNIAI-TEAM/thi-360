package vn.unicom.thi360.support.workflow;

import static vn.unicom.thi360.support.workflow.WorkflowCommands.*;
import static vn.unicom.thi360.support.workflow.WorkflowQueries.*;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.*;

import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.RequirePermission;
import vn.unicom.thi360.support.intake.SupportIntake.DeskCategory;
import vn.unicom.thi360.support.intake.SupportIntake.State;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/support")
class WorkflowController {
    private final TicketWorkflow workflow;
    private final WorkflowQueries queries;
    private final RefundCorrespondence correspondence;

    WorkflowController(
            TicketWorkflow workflow, WorkflowQueries queries, RefundCorrespondence correspondence) {
        this.workflow = workflow;
        this.queries = queries;
        this.correspondence = correspondence;
    }

    @PostMapping("/tickets/{id}/refund-clock/evidence")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public Applied attestRefundCorrespondence(
            @PathVariable UUID id, @Valid @RequestBody RefundClockStamp command) {
        return workflow.apply(id, command);
    }

    @GetMapping("/tickets/{id}/refund-clock")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public RefundCorrespondence.Summary getRefundCorrespondenceClock(@PathVariable UUID id) {
        return correspondence.read(id);
    }

    @PostMapping("/tickets/{id}/assignments")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public Applied assignSupportTicket(@PathVariable UUID id, @Valid @RequestBody Assign command) {
        return workflow.apply(id, command);
    }

    @PostMapping("/tickets/{id}/transfers")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public Applied transferSupportTicket(
            @PathVariable UUID id, @Valid @RequestBody Transfer command) {
        return workflow.apply(id, command);
    }

    @PostMapping("/tickets/{id}/closure")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public Applied closeSupportTicket(@PathVariable UUID id, @Valid @RequestBody Close command) {
        return workflow.apply(id, command);
    }

    @PostMapping("/tickets/{id}/incident-links")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public Applied linkSupportTicket(@PathVariable UUID id, @Valid @RequestBody Link command) {
        return workflow.apply(id, command);
    }

    @PostMapping("/tickets/{id}/investigations")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public Applied investigateSupportTicket(
            @PathVariable UUID id, @Valid @RequestBody Investigation command) {
        return workflow.apply(id, command);
    }

    @PostMapping("/tickets/{id}/channel-receipts")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public Applied recordChannelReceiptSupportTicket(
            @PathVariable UUID id, @Valid @RequestBody ChannelReceipt command) {
        return workflow.apply(id, command);
    }

    @PostMapping("/tickets/{id}/technical-responses")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public Applied recordSupportTechnicalResponse(
            @PathVariable UUID id, @Valid @RequestBody TechnicalResponse command) {
        return workflow.apply(id, command);
    }

    @io.swagger.v3.oas.annotations.Operation(operationId = "searchSupportQueue")
    @GetMapping("/tickets/search")
    @RequirePermission(Permissions.SUPPORT_VIEW)
    public QueuePage searchSupportQueue(
            @RequestParam int filterVersion,
            @RequestParam(required = false) DeskCategory category,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant until,
            @RequestParam(required = false) UUID accountId,
            @RequestParam(required = false) UUID assigneeId,
            @RequestParam(required = false) Realm assigneeRealm,
            @RequestParam(defaultValue = "false") boolean unassigned,
            @RequestParam(required = false) State state,
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "false") boolean oldestFirst,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "30") int size) {
        return queries.queue(
                filterVersion,
                new Filter(
                        category,
                        from,
                        until,
                        accountId,
                        assigneeId,
                        assigneeRealm,
                        unassigned,
                        state,
                        code,
                        q,
                        oldestFirst),
                cursor,
                size);
    }

    @GetMapping("/tickets/{id}/history")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public Page<History> getSupportTicketHistory(
            @PathVariable UUID id,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "30") int size) {
        return queries.history(id, cursor, size);
    }

    @io.swagger.v3.oas.annotations.Operation(operationId = "listSupportTicketAssignees")
    @GetMapping("/tickets/{id}/assignees")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public List<AssigneeOption> listSupportTicketAssignees(
            @PathVariable UUID id,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "50") int size) {
        return queries.assignees(id, q, size);
    }

    @io.swagger.v3.oas.annotations.Operation(operationId = "listSupportTransferQueues")
    @GetMapping("/tickets/{id}/transfer-queues")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public List<QueueOption> listSupportTransferQueues(@PathVariable UUID id) {
        return queries.transferQueues(id);
    }

    @PostMapping("/incidents")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public IncidentCreated createSupportIncident(@Valid @RequestBody NewIncident command) {
        return new IncidentCreated(workflow.createIncident(command));
    }

    record IncidentCreated(UUID incidentId) {}

    @GetMapping("/incidents")
    @RequirePermission(Permissions.SUPPORT_VIEW)
    public Page<Incident> listSupportIncidents(
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "30") int size) {
        return queries.incidents(cursor, size);
    }

    @GetMapping("/incidents/{id}")
    @RequirePermission(Permissions.SUPPORT_VIEW)
    public IncidentDetail getSupportIncident(@PathVariable UUID id) {
        return queries.incident(id);
    }
}
