package vn.unicom.thi360.reporting.query;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

@RestController
@RequestMapping("/api/v1/admin/reports/snapshots")
class TicketReportController {
    private final SavedTicketReports tickets;

    TicketReportController(SavedTicketReports tickets) {
        this.tickets = tickets;
    }

    @Schema(name = "ApplyTicketReport")
    record Apply(Integer filterVersion, ReportFilter filter, SavedTicketReports.Cell cell) {
        @JsonAnySetter
        public void unknown(String key, Object value) {
            throw ReportFilter.invalid();
        }
    }

    @PostMapping("/tickets")
    @RequirePermission(Permissions.REPORT_VIEW)
    @Operation(operationId = "applySupportTicketReport")
    public ReportSnapshotReader.Summary apply(@RequestBody Apply request) {
        if (!Integer.valueOf(1).equals(request.filterVersion())) throw ReportFilter.invalid();
        return tickets.apply(request.filter(), request.cell());
    }

    @GetMapping("/{id}/tickets")
    @RequirePermission(Permissions.REPORT_VIEW)
    @Operation(operationId = "readSavedSupportTicketPage")
    public SavedTicketReports.Page read(@PathVariable UUID id, @RequestParam(required = false) UUID cursor,
            @ReportPageSize @RequestParam(defaultValue = "50") int size) {
        return tickets.read(id, cursor, size);
    }
}
