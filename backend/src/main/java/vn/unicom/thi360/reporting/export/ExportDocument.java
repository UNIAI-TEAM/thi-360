package vn.unicom.thi360.reporting.export;

import java.util.List;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader.*;
import vn.unicom.thi360.shared.api.*;
import java.util.Set;

/** One aggregate record for one applied selection; missing measures have empty numeric cells.
 * Availability and units travel in its private companion file. */
record ExportDocument(byte[] csv, int rows, Summary summary) {
    static final int LIMIT = 10_000;
    private static final List<String> MONEY = List.of("people","paidOrders","quantity","primary","excess","gross",
            "voucherDiscount","refund","net");

    // A destination-order grant does not authorize the historical cash tuple.
    static void requireTotals(Binding b) {
        if (b.grant().detail()!=ReportDetail.TOTALS || b.metric()!=null) throw new ForbiddenException();
    }
    static List<String> columns(Binding b,Summary s) {
        requireTotals(b);
        if (!b.grant().groups().equals(Set.of(s.filter().group()))) throw new ForbiddenException();
        return switch (s.filter().group()) {
            case COMMERCE -> MONEY;
            case EXAM_LEARNING -> List.of("started","completed","technicalFailure","awaitingGrade","scoreDistribution","knowledgeRate");
            case AI -> List.of("tasks","processing","succeeded","failed","aiUsers","chargedUnits");
            case SUPPORT -> List.of("received","resolved","incidents","firstResponseOverdue");
        };
    }
    static Summary snapshot(ReportSnapshotReader reader, Binding b) {
        Summary s = reader.exportSummary(b);
        if (!b.snapshotId().equals(s.snapshotId()) || s.scopeVersion()!=b.grant().scopeVersion())
            throw new ForbiddenException();
        return s;
    }
    static ExportDocument read(ReportSnapshotReader reader, Binding b, List<String> allowed) {
        var s=snapshot(reader,b);
        if (!columns(b,s).equals(allowed)) throw new ForbiddenException();
        var csv=new CsvCells(LIMIT);
        csv.row(allowed.toArray());
        if (!allowed.stream().allMatch(k -> s.totals().get(k).availability()==Availability.NO_MATCH)) {
            csv.row(allowed.stream().map(k -> s.totals().get(k).value()).toArray());
        }
        return new ExportDocument(csv.bytes(),csv.rows(),s);
    }
}
