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
class CashSourceReportController {
    private final SavedCashSourceFields fields;

    CashSourceReportController(SavedCashSourceFields fields) {
        this.fields = fields;
    }

    @Schema(name = "ApplyCashSourceReport")
    record Apply(Integer filterVersion, ReportFilter filter) {
        @JsonAnySetter
        public void unknown(String key, Object value) {
            throw ReportFilter.invalid();
        }
    }

    @PostMapping("/cash-source-fields")
    @RequirePermission(Permissions.REPORT_VIEW)
    @Operation(operationId = "applyCommerceSourceFieldReport")
    public SavedCashSourceFields.Page apply(@RequestBody Apply request,
            @ReportPageSize @RequestParam(defaultValue = "50") int size) {
        if (!Integer.valueOf(1).equals(request.filterVersion())) throw ReportFilter.invalid();
        return fields.apply(request.filter(), size);
    }

    @GetMapping("/{id}/cash-source-fields")
    @RequirePermission(Permissions.REPORT_VIEW)
    @Operation(operationId = "readSavedCommerceSourceFields")
    public SavedCashSourceFields.Page read(@PathVariable UUID id, @RequestParam(required = false) UUID cursor,
            @ReportPageSize @RequestParam(defaultValue = "50") int size) {
        return fields.read(id, cursor, size);
    }
}
