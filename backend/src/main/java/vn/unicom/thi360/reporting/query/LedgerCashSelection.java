package vn.unicom.thi360.reporting.query;

import java.util.*;
import vn.unicom.thi360.commerce.spi.CashDestinationFields;
import vn.unicom.thi360.commerce.spi.CashDetailVisibility.*;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.reporting.ledger.*;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;
import vn.unicom.thi360.shared.api.ForbiddenException;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Component;

/** Private retained-session verifier. The service authenticates foreground/worker calls separately. */
@Component
final class LedgerCashSelection {
    record Proof(RetainedCashDrill.Selection selection,CashDestinationFields.Binding fields,CashDrill.Snapshot ledger,
                 Map<UUID,SnapshotOrderEvidence.Pin> orderHistory,Map<UUID,OriginalCashFields.Values> originalFields) {
        Proof {orderHistory=Map.copyOf(orderHistory);originalFields=Map.copyOf(originalFields);}
    }
    private final CashLedger ledger;
    private final OperationsAccess access;
    private final ReportSourceBindings.OrderVisibility orders;
    private final SnapshotOrderEvidence history;
    private final OriginalCashFields money;
    LedgerCashSelection(CashLedger ledger,OperationsAccess access,ReportSourceBindings.OrderVisibility orders,
                        SnapshotOrderEvidence history,OriginalCashFields money) {
        this.ledger=ledger;this.access=access;this.orders=orders;this.history=history;this.money=money;
    }
    private void session(RetainedCashDrill.Selection s) {
        if(!access.reportGroups(s.owner()).contains(OperationsAccess.MetricGroup.COMMERCE)
                || access.scopeVersion(s.owner())!=s.scopeRevision())throw new ForbiddenException();
        access.requirePermission(s.owner(),Permission.REPORT_VIEW);access.requirePermission(s.owner(),Permission.ORDER_VIEW);
    }
    private static Window window(ReportFilter f){
        if(f.dimensions()!=null || f.teamId()!=null || f.feature()!=null)throw new ReportSnapshotExpiredException();
        return new Window(f.fromDate(),f.toDate(),f.platform(),f.product(),f.voucherId());
    }
    private static Cut cut(RetainedCashDrill.Selection s){return new Cut(s.cut().asOf(),s.cut().watermark());}

    /** New foreground apply only. The independent summary already fixed the selection, cut and amount. */
    Proof capture(RetainedCashDrill.Selection s) {
        if(!s.owner().equals(access.currentSession()))throw new ForbiddenException();
        session(s);
        long expectedAmount=s.net()==null?0L:s.net();
        var snapshot=CashDrill.capture(ledger,cut(s),window(s.filter()),CashDrill.Metric.NET,expectedAmount)
                .orElseThrow(ReportSnapshotExpiredException::new);
        if(s.net()==null && !snapshot.entries().isEmpty())throw new ReportSnapshotExpiredException();
        var binding=new CashDestinationFields.Binding(CashDestinationFields.V1,s.owner(),s.scopeRevision());
        var pins=origins(snapshot);
        var historical=orders(s,pins);
        var fields=pins.isEmpty()?Map.<UUID,OriginalCashFields.Values>of():money.eligible(s,binding,pins);
        session(s);return new Proof(s,binding,snapshot,historical,fields);
    }

    /** Internal eligibility only: no endpoint or job can receive Entry, Proof, Values or a net projection. */
    void verify(RetainedCashDrill.Selection s,Proof p) { verifiedFields(s,p); }
    private Map<UUID,OriginalCashFields.Values> verifiedFields(RetainedCashDrill.Selection s,Proof p) {
        session(s);
        if(p==null || !s.equals(p.selection()) || p.fields()==null || !CashDestinationFields.V1.equals(p.fields().policy())
                || !s.owner().equals(p.fields().owner()) || s.scopeRevision()!=p.fields().scopeVersion())throw new ForbiddenException();
        var original=p.ledger();
        long expectedAmount=s.net()==null?0L:s.net();
        if(original==null || !cut(s).equals(original.cut()) || !window(s.filter()).equals(original.window())
                || original.metric()!=CashDrill.Metric.NET || original.amount()!=expectedAmount
                || (s.net()==null && !original.entries().isEmpty()))throw new ReportSnapshotExpiredException();
        // The owner replays and compares the entire original Snapshot before it slices even one entry.
        CashDrill.page(ledger,original,0,1).orElseThrow(ReportSnapshotExpiredException::new);
        var pins=origins(original);
        if(!orders(s,pins).equals(p.orderHistory()))throw new ReportSnapshotExpiredException();
        var current=pins.isEmpty()?Map.<UUID,OriginalCashFields.Values>of():money.eligible(s,p.fields(),pins);
        if(!current.keySet().equals(p.originalFields().keySet()))throw new ReportSnapshotExpiredException();
        for(var entry:p.originalFields().entrySet()){
            var old=entry.getValue();var now=current.get(entry.getKey());
            if(old.amountField()!=now.amountField() || old.originalUnsignedVnd()!=now.originalUnsignedVnd()
                    || old.destinationDate()!=null && !old.destinationDate().equals(now.destinationDate())
                    || old.orderCode()!=null && !old.orderCode().equals(now.orderCode())
                    || old.paymentLookupCode()!=null && !old.paymentLookupCode().equals(now.paymentLookupCode()))throw new ForbiddenException();
        }
        session(s);return p.originalFields();
    }
    /** Each amount is the named destination field, never a contribution to sum. */
    List<SourceFields> originalSourceFields(RetainedCashDrill.Selection selection,Proof proof){
        var fields=verifiedFields(selection,proof);
        var projected=proof.ledger().entries().stream().map(entry->
                SourceFields.from(fields.get(entry.evidence().movement().source().transitionId()))).toList();
        session(selection);return projected;
    }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SourceFields(Long paymentAmountVnd,Long refundAmountVnd,Long reversalAmountVnd){
        static SourceFields from(OriginalCashFields.Values v){
            return switch(v.amountField()){
                case PAYMENT_AMOUNT_VND -> new SourceFields(v.originalUnsignedVnd(),null,null);
                case REFUND_AMOUNT_VND -> new SourceFields(null,v.originalUnsignedVnd(),null);
                case REVERSAL_AMOUNT_VND -> new SourceFields(null,null,v.originalUnsignedVnd());
                default -> throw new ForbiddenException();
            };
        }
    }

    private Map<UUID,SnapshotOrderEvidence.Pin> orders(RetainedCashDrill.Selection s,List<OriginalCashFields.Original> pins){
        var ids=pins.stream().map(r->r.origin().payment().orderId()).distinct().toList();
        var manifest=new HashMap<UUID,SnapshotOrderEvidence.Pin>();
        for(int i=0;i<ids.size();i+=500){
            var batch=Set.copyOf(ids.subList(i,Math.min(ids.size(),i+500)));
            var rights=orders.versions(s.owner(),batch);
            if(!batch.equals(rights.keySet()) || rights.values().stream().anyMatch(v->v!=s.scopeRevision()))throw new ForbiddenException();
            var pinned=history.pin(s.cut(),batch);
            if(!batch.equals(pinned.keySet()) || pinned.values().stream().anyMatch(v->v.historyId()==null
                    || v.observationRevision()==null || v.observationRevision()<1 || v.observationRevision()>s.cut().watermark()))
                throw new ReportSnapshotExpiredException();
            manifest.putAll(pinned);
        }
        return Map.copyOf(manifest);
    }
    private static List<OriginalCashFields.Original> origins(CashDrill.Snapshot snap){
        var all=new LinkedHashMap<UUID,OriginalCashFields.Original>();
        var selected=new HashSet<UUID>();
        for(var entry:snap.entries()){
            var d=entry.evidence();
            if(!selected.add(d.movement().source().transitionId()))throw new ReportSnapshotExpiredException();
            put(all,d.movement(),d.observationRevision());
            if(d.linkedRefundOrReversal()!=null)put(all,d.linkedRefundOrReversal(),d.linkedObservationRevision());
        }
        return List.copyOf(all.values());
    }
    private static void put(Map<UUID,OriginalCashFields.Original> all,LedgerMovement m,long revision){
        var pay=new PaymentKey(m.orderId(),m.paymentId());
        var ref=m.refundId()==null?null:new RefundKey(m.orderId(),m.paymentId(),m.refundId());
        var src=m.source();
        var orig=new RetainedCashDrill.Origin(src.transitionId(),revision,pay,ref);
        var r=new OriginalCashFields.Original(orig,m.kind(),src.correctsId(),m.vnd(),null,null,ref==null?src.paymentLookupCode():null);
        var prior=all.putIfAbsent(src.transitionId(),r);
        if(prior!=null&&!prior.equals(r))throw new ReportSnapshotExpiredException();
    }
}
