package vn.unicom.thi360.reporting.query;

import java.time.Instant;
import java.util.Map;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader.Cut;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader.Summary;

/** Public description of the applied period and the sources used by this file. */
public record ExportCut(ReportFilter filter, Instant asOf, Map<String,Cut> watermarks,
                        int filterVersion, String definitionVersion) {
    static ExportCut from(Summary summary, Map<String,Cut> sources) {
        if (summary.filter() == null || summary.asOf() == null || summary.filter().teamId() != null ||
                !summary.watermarks().entrySet().containsAll(sources.entrySet()))
            throw new ReportSnapshotExpiredException();
        return new ExportCut(summary.filter(),summary.asOf(),Map.copyOf(sources),
                summary.filterVersion(),summary.definitionVersion());
    }
    public static ExportCut totals(Summary summary) {
        return from(summary,summary.watermarks());
    }
}
