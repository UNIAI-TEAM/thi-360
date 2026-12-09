package vn.unicom.thi360.support.intake;

import static vn.unicom.thi360.support.intake.SupportIntake.*;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.*;

import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;
import vn.unicom.thi360.support.intake.spi.AiSourceReader;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/support/tickets")
class SupportDeskController {
    private final TicketIntake tickets;

    SupportDeskController(TicketIntake tickets) {
        this.tickets = tickets;
    }

    @GetMapping
    @RequirePermission(Permissions.SUPPORT_VIEW)
    public Page<DeskTicket> listSupportQueue(
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "30") int size) {
        return tickets.queue(cursor, size);
    }

    @GetMapping("/{id}")
    @RequirePermission(Permissions.SUPPORT_VIEW)
    public DeskTicket getSupportDeskTicket(@PathVariable UUID id) {
        return tickets.detail(id);
    }

    @GetMapping("/{id}/ai-source")
    @RequirePermission(Permissions.SUPPORT_VIEW)
    public AiSourceReader.AiSource getSupportDeskAiSource(@PathVariable UUID id) {
        return tickets.aiSource(id);
    }

    @GetMapping("/{id}/messages")
    @RequirePermission(Permissions.SUPPORT_VIEW)
    public Page<DeskMessage> listSupportDeskMessages(
            @PathVariable UUID id,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "30") int size) {
        return tickets.deskMessages(id, cursor, size);
    }

    @PostMapping("/{id}/replies")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public MessageReceipt replyToSupportTicket(
            @PathVariable UUID id, @Valid @RequestBody StaffMessage command) {
        return tickets.staffMessage(id, command, MessageKind.REPLY);
    }

    @PostMapping("/{id}/notes")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    public MessageReceipt addInternalSupportNote(
            @PathVariable UUID id, @Valid @RequestBody StaffMessage command) {
        return tickets.staffMessage(id, command, MessageKind.NOTE);
    }
}
