package vn.unicom.thi360.reporting.query;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

@RestController
@RequestMapping("/api/v1/admin/reports")
public class ReportController {
    private final AppliedReports reports;

    ReportController(AppliedReports reports) {
        this.reports = reports;
    }

    @Schema(name = "ApplyReportSnapshot")
    public record Apply(Integer filterVersion, ReportFilter filter) {
        @JsonAnySetter
        public void unknown(String key, Object value) {
            throw ReportFilter.invalid();
        }
    }

    @GetMapping("/dictionary")
    @RequirePermission(Permissions.REPORT_VIEW)
    @Operation(operationId = "getReportMetricDictionary")
    public List<ReportDictionary.Definition> dictionary() {
        return reports.dictionary();
    }

    @GetMapping("/support-teams")
    @RequirePermission(Permissions.REPORT_VIEW)
    @Operation(operationId = "listReportSupportTeams")
    public List<AppliedReports.SupportTeamOption> supportTeams() {
        return reports.supportTeams();
    }

    @PostMapping("/snapshots")
    @RequirePermission(Permissions.REPORT_VIEW)
    @Operation(operationId = "applyReportSnapshot")
    public ReportSnapshotReader.Summary apply(@RequestBody Apply request) {
        if (!Integer.valueOf(1).equals(request.filterVersion())) throw ReportFilter.invalid();
        return reports.apply(request.filter());
    }

    @GetMapping("/snapshots/{id}")
    @RequirePermission(Permissions.REPORT_VIEW)
    @Operation(operationId = "getReportSnapshot")
    public ReportSnapshotReader.Summary summary(@PathVariable UUID id) {
        return reports.summary(id);
    }
}
