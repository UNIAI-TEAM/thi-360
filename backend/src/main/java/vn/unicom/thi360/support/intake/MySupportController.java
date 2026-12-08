package vn.unicom.thi360.support.intake;

import static vn.unicom.thi360.support.intake.SupportIntake.*;

import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import vn.unicom.thi360.shared.api.ApiError;

import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/me/support")
class MySupportController {
    private final TicketIntake tickets;

    MySupportController(TicketIntake tickets) {
        this.tickets = tickets;
    }

    @ApiResponse(responseCode = "200", description = "Current verified intake decision", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @GetMapping(value = "/intake-state", produces = "application/json")
    ResponseEntity<SupportIntakeState> getMySupportIntakeState() {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(tickets.intakeState());
    }

    @PostMapping("/tickets")
    TicketReceipt createSupportTicket(@Valid @RequestBody CreateTicket command) {
        return tickets.create(command);
    }

    @GetMapping("/tickets")
    Page<TicketView> listMySupportTickets(
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "30") int size,
            @RequestParam(required = false) State state) {
        return tickets.mine(cursor, size, state);
    }

    @GetMapping("/tickets/{id}")
    TicketView getMySupportTicket(@PathVariable UUID id) {
        return tickets.mine(id);
    }

    @GetMapping("/receipts")
    Page<TicketReceipt> listMySupportReceipts(
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "30") int size) {
        return tickets.receipts(cursor, size);
    }

    @GetMapping("/receipts/{requestKey}")
    TicketReceipt getMySupportReceipt(@PathVariable String requestKey) {
        return tickets.receipt(requestKey);
    }

    @PostMapping("/tickets/{id}/messages")
    MessageReceipt addMySupportMessage(
            @PathVariable UUID id, @Valid @RequestBody AddMessage command) {
        return tickets.add(id, command);
    }

    @GetMapping("/tickets/{id}/messages")
    Page<PublicMessage> listMySupportMessages(
            @PathVariable UUID id,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "30") int size) {
        return tickets.messages(id, cursor, size);
    }

    @GetMapping("/tickets/{id}/receipts/{messageKey}")
    MessageReceipt getMySupportMessageReceipt(
            @PathVariable UUID id, @PathVariable String messageKey) {
        return tickets.messageReceipt(id, messageKey);
    }

    @GetMapping("/sources")
    List<SourceRef> listMySupportSources(@RequestParam Category kind) {
        return tickets.suggestions(kind);
    }
}
