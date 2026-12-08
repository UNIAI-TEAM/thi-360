package vn.unicom.thi360.reporting.export;
import java.util.*;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader;
import vn.unicom.thi360.reporting.query.SavedCashSourceFields;
import vn.unicom.thi360.shared.api.ForbiddenException;

final class CashExport {
    static final String REQUEST="cashSourceFields";
    private static final String PREFIX="cash-source-v1:";
    static final List<String> COLUMNS=List.of("paymentAmountVnd","refundAmountVnd","reversalAmountVnd");
    static boolean qualified(ReportSnapshotReader.Binding b){
        return b.grant().detail()==ReportDetail.ORDER_DETAILS && b.metric()!=null && b.metric().startsWith(PREFIX);
    }
    static ReportSnapshotReader.Binding store(SavedCashSourceFields.Binding issued){
        if(issued==null || issued.proofId()==null || issued.grant().detail()!=ReportDetail.ORDER_DETAILS ||
                !issued.grant().groups().equals(Set.of(MetricGroup.COMMERCE)))throw new ForbiddenException();
        return new ReportSnapshotReader.Binding(issued.snapshotId(),ReportSnapshotReader.Dataset.OFFICIAL,issued.grant(),PREFIX+issued.proofId());
    }
    static SavedCashSourceFields.Binding original(ReportSnapshotReader.Binding b){
        if(!qualified(b) || b.dataset()!=ReportSnapshotReader.Dataset.OFFICIAL ||
                !b.grant().groups().equals(Set.of(MetricGroup.COMMERCE)))throw new ForbiddenException();
        try{return new SavedCashSourceFields.Binding(b.snapshotId(),UUID.fromString(b.metric().substring(PREFIX.length())),b.grant());}
        catch(IllegalArgumentException invalid){throw new ForbiddenException();}
    }
    static ExportDocument render(SavedCashSourceFields reader,ReportSnapshotReader.Binding b,List<String> cols){
        if(!COLUMNS.equals(cols))throw new ForbiddenException();
        var saved=original(b);var csv=new CsvCells(ExportDocument.LIMIT);csv.row(COLUMNS.toArray());
        UUID cursor=null;int total=-1;
        do{
            var p=reader.materialize(saved,cursor,100);
            if(!b.snapshotId().equals(p.snapshotId()) || p.total()<0 || (total>=0 && total!=p.total()))throw new ForbiddenException();
            total=p.total();if(total>ExportDocument.LIMIT)throw new CsvCells.Limit();
            for(var row:p.sourceFields()){
                Long[] cells={row.paymentAmountVnd(),row.refundAmountVnd(),row.reversalAmountVnd()};
                if(Arrays.stream(cells).filter(Objects::nonNull).count()!=1 || Arrays.stream(cells).filter(Objects::nonNull).anyMatch(v->v<=0))throw new ForbiddenException();
                csv.row((Object[])cells);
            }
            cursor=p.nextCursor();if(cursor!=null && (p.sourceFields().isEmpty() || csv.rows()>=total))throw new ForbiddenException();
        }while(cursor!=null);
        if(total!=csv.rows())throw new ForbiddenException();return new ExportDocument(csv.bytes(),csv.rows(),null);
    }
}
