package vn.unicom.thi360.reporting.query;

import java.time.*;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.Channel;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.Product;
import vn.unicom.thi360.audit.spi.AiTask.Feature;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.swagger.v3.oas.annotations.media.Schema;

/** Only applied conditions enter storage. Dataset is OFFICIAL; the HTTP API cannot supply source checkpoints. */
public record ReportFilter(MetricGroup group, LocalDate fromDate, LocalDate toDate, String zone,
        Channel platform, Product product, UUID voucherId, Feature feature, UUID teamId, Dimensions dimensions) {
    public static final String ZONE = "Asia/Ho_Chi_Minh";
    @Schema(name="ReportDimensions")
    public record Dimensions(UUID examId, UUID productVersionId, String form, UUID subjectId, String status) {
        @JsonAnySetter
        public void unknown(String key, Object value) { throw invalid(); }
        public Dimensions {
            if ((form != null && !List.of("FULL","SECTION","SUBJECT","TOPIC").contains(form)) ||
                    (status != null && !status.matches("[A-Z][A-Z0-9_]{0,39}"))) throw invalid();
        }
    }

    public ReportFilter {
        if (zone == null) zone = ZONE;
        if (group == null || !ZONE.equals(zone) || fromDate == null || toDate == null ||
                fromDate.isAfter(toDate) || fromDate.getYear() < 1 || toDate.getYear() > 9999) throw invalid();
        if (feature != null && group != MetricGroup.AI || teamId != null && group != MetricGroup.SUPPORT) throw invalid();
        if (dimensions != null && dimensions.equals(new Dimensions(null,null,null,null,null))) dimensions = null;
    }

    static ValidationException invalid() { return new ValidationException("Invalid report conditions"); }
    @JsonAnySetter
    public void unknown(String key, Object value) { throw invalid(); }
    public Instant start() { return fromDate.atStartOfDay(ZoneId.of(ZONE)).toInstant(); }
    public Instant until() { return toDate.plusDays(1).atStartOfDay(ZoneId.of(ZONE)).toInstant(); }
}
