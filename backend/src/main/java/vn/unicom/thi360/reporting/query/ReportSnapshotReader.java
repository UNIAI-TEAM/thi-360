package vn.unicom.thi360.reporting.query;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import vn.unicom.thi360.identity.spi.OperationsAccess.ExportGrant;
import vn.unicom.thi360.identity.spi.OperationsAccess.ReportDetail;

/** Server-to-server EXPORT input. Store the issued Binding with the job; never bind it
 * from HTTP. EXPORT owns job idempotency, stage transitions, file expiry, columns and bytes. */
public interface ReportSnapshotReader {
    enum Availability { DATA, CONFIRMED_ZERO, NO_MATCH, NOT_APPLICABLE, SOURCE_UNAVAILABLE }
    record ScoreBucket(BigDecimal display,long attempts) {}
    /** Each entry is one original compatible scale. Distinct source scales are never pooled. */
    record ScoreBand(String method,BigDecimal rawMax,BigDecimal scaleMax,@JsonInclude(JsonInclude.Include.NON_NULL) String scaleRef,List<ScoreBucket> buckets) {}
    record ObservedSample(long questions,long attempts,long ungraded,Map<String,Long> outcomes) {}
    record Measure(Availability availability, Long value, String reason,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<ScoreBand> distribution,
            @JsonInclude(JsonInclude.Include.NON_NULL) ObservedSample observed) {
        public Measure(Availability availability,Long value,String reason) { this(availability,value,reason,null,null); }
    }
    @Schema(name="ReportSourceCut")
    record Cut(Instant asOf, Long watermark) {}
    @Schema(name="ReportSnapshotSummary")
    record Summary(UUID snapshotId, ReportFilter filter, int filterVersion, String definitionVersion,
            long scopeVersion, Instant asOf, Map<String,Cut> watermarks, List<ReportDictionary.Definition> dictionary,
            Map<String,Measure> totals) {}
    /** Only OFFICIAL is supported. Dataset, dates, definitions, filters and source cuts
     * are bound by the immutable snapshot; callers cannot replace them on later reads. */
    enum Dataset { OFFICIAL }
    record Binding(UUID snapshotId, Dataset dataset, ExportGrant grant, String metric) {}
    /** On the creating request, derive the actor, realm and originating session from ACCESS.
     * An applied summary exports TOTALS only (metric null); order and ticket rows have their own saved readers. */
    Binding prepareExport(UUID snapshotId, ReportDetail detail, String metric);
    /** Worker: recheck the original session and effective grants before returning values.
     * Preserve unavailable states with null amounts; never export an invented zero. */
    Summary exportSummary(Binding binding);
    /** Worker: call immediately before READY. Download handler: call before metadata or bytes
     * on every download, including retries. Neither method reads nor returns file bytes. */
    void requireReady(Binding binding);
    void requireDownload(Binding binding);
}
