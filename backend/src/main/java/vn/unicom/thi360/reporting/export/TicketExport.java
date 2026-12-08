package vn.unicom.thi360.reporting.export;

import java.util.*;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader;
import vn.unicom.thi360.reporting.query.SavedTicketReports;
import vn.unicom.thi360.shared.api.ForbiddenException;

/** Lossless storage of the REPORT-issued ticket binding in the existing private job record.
 * The snapshot owns the immutable whole-selection receipt. The client supplies neither cell nor proof. */
final class TicketExport {
    static final List<String> COLUMNS=List.of("metric","businessDate");
    static boolean isTicket(ReportSnapshotReader.Binding b){return b.grant().detail()==ReportDetail.TICKET_DETAILS;}
    static ReportSnapshotReader.Binding store(SavedTicketReports.Binding issued){
        if(issued==null || issued.cell()==null || issued.grant().detail()!=ReportDetail.TICKET_DETAILS ||
                !issued.grant().groups().equals(Set.of(MetricGroup.SUPPORT)))throw new ForbiddenException();
        return new ReportSnapshotReader.Binding(issued.snapshotId(),ReportSnapshotReader.Dataset.OFFICIAL,issued.grant(),issued.cell().name());
    }
    static SavedTicketReports.Binding original(ReportSnapshotReader.Binding b){
        if(!isTicket(b) || b.dataset()!=ReportSnapshotReader.Dataset.OFFICIAL || !b.grant().groups().equals(Set.of(MetricGroup.SUPPORT)))
            throw new ForbiddenException();
        for(var cell:SavedTicketReports.Cell.values())if(cell.name().equals(b.metric()))return new SavedTicketReports.Binding(b.snapshotId(),cell,b.grant());
        throw new ForbiddenException();
    }
    static ExportDocument render(SavedTicketReports reports,ReportSnapshotReader.Binding b,List<String> columns){
        if(!COLUMNS.equals(columns))throw new ForbiddenException();
        var original=original(b);var csv=new CsvCells(500);csv.row(COLUMNS.toArray());
        UUID cursor=null;int total=-1;
        do {
            var page=reports.page(original,cursor,100);
            if(!original.snapshotId().equals(page.snapshotId()) || page.total()<0 || page.total()>500 ||
                    (total>=0 && total!=page.total()))throw new ForbiddenException();
            total=page.total();
            for(var row:page.items()){
                if(row.metric()!=original.cell() || row.businessDate()==null)throw new ForbiddenException();
                csv.row(row.metric().name(),row.businessDate().toString());
            }
            cursor=page.nextCursor();
            if(cursor!=null && (page.items().isEmpty() || csv.rows()>=total))throw new ForbiddenException();
        }while(cursor!=null);
        if(csv.rows()!=total)throw new ForbiddenException();
        return new ExportDocument(csv.bytes(),csv.rows(),null);
    }
}
