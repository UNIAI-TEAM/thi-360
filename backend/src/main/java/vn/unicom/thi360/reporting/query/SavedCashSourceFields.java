package vn.unicom.thi360.reporting.query;
import java.util.*;
import com.fasterxml.jackson.annotation.JsonInclude;
import vn.unicom.thi360.identity.spi.OperationsAccess.ExportGrant;
import io.swagger.v3.oas.annotations.media.Schema;

/** Server-issued binding only. No HTTP input accepts it. EXPORT must recheck under its release lock. */
public interface SavedCashSourceFields {
    record Binding(UUID snapshotId,UUID proofId,ExportGrant grant) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name="ReportCashFieldRow")
    record Row(Long paymentAmountVnd,Long refundAmountVnd,Long reversalAmountVnd) {}
    @Schema(name="ReportCashFieldPage")
    record Page(UUID snapshotId,List<Row> sourceFields,int total,UUID nextCursor) {
        public Page {sourceFields=List.copyOf(sourceFields);}
    }
    Page apply(ReportFilter filter,int size);
    Page read(UUID snapshotId,UUID cursor,int size);
    Binding prepare(UUID snapshotId);
    Page materialize(Binding binding,UUID cursor,int size);
    ExportCut requireReady(Binding binding);
    void requireStatus(Binding binding);
    void requireDownload(Binding binding);
}
