package vn.unicom.thi360.reporting.export;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import vn.unicom.thi360.identity.spi.OperationsAccess.ReportDetail;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.security.RequirePermission;
import vn.unicom.thi360.reporting.query.ReportSnapshotExpiredException;

@RestController
@RequestMapping("/api/v1/admin/reports/exports")
public class ReportExportController {
    private final ReportExports jobs;
    ReportExportController(ReportExports jobs) {this.jobs=jobs;}
    @Schema(name = "ReportExportCreateRequest")
    public record Create(UUID snapshotId,ReportDetail detail,String metric) {
        @JsonAnySetter public void unknown(String name,Object value) {throw new ValidationException("Invalid export request");}
    }
    @Operation(operationId = "createReportExportJob")
    @ApiResponse(responseCode = "202", description = "Export job accepted", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportExports.Status.class)))
    @PostMapping @RequirePermission(Permissions.REPORT_EXPORT)
    public ResponseEntity<?> create(@RequestHeader("Idempotency-Key") UUID key,@RequestBody Create request) {
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).body(
                jobs.create(key,request.snapshotId(),request.detail(),request.metric()));
    }
    @ApiResponse(responseCode = "200", description = "Export job status", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportExports.Status.class)))
    @GetMapping("/{id}") @RequirePermission(Permissions.REPORT_EXPORT)
    public ResponseEntity<?> status(@PathVariable UUID id,HttpServletRequest request) {
        var read=jobs.read(id,ReportExports.Part.STATUS,false);
        if (read.reapply()) throw new ReportSnapshotExpiredException();
        return ResponseEntity.status(read.http()).cacheControl(CacheControl.noStore())
                .body("HEAD".equals(request.getMethod())?null:read.status());
    }
    @Operation(operationId = "downloadReportExportFile")
    @ApiResponse(responseCode = "200", description = "CSV file or JSON description", content = {
            @Content(mediaType = "text/csv", schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = "application/json", schema = @Schema(type = "object"))})
    @GetMapping("/{id}/download") @RequirePermission(Permissions.REPORT_EXPORT)
    public ResponseEntity<?> download(@PathVariable UUID id,@RequestParam(defaultValue="csv") String format,HttpServletRequest request) {
        var part=switch(format) {case "csv" -> ReportExports.Part.CSV; case "description" -> ReportExports.Part.DESCRIPTION;
            default -> throw new ValidationException("Invalid export format");};
        var r=jobs.read(id,part,"HEAD".equals(request.getMethod()));
        if (r.reapply()) throw new ReportSnapshotExpiredException();
        var response=ResponseEntity.status(r.http()).cacheControl(CacheControl.noStore());
        if (r.http()!=200) return response.build();
        boolean csv=part==ReportExports.Part.CSV;
        return response.header(HttpHeaders.CONTENT_DISPOSITION,csv?"attachment; filename=report.csv":"attachment; filename=report.json")
                .contentType(csv?MediaType.parseMediaType("text/csv;charset=UTF-8"):MediaType.APPLICATION_JSON)
                .contentLength(r.length()).body(r.bytes());
    }
    @ExceptionHandler(ReportExports.Gone.class)
    ResponseEntity<Void> gone() {return ResponseEntity.status(410).cacheControl(CacheControl.noStore()).build();}
}
