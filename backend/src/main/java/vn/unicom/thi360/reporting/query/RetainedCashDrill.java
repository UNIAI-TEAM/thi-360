package vn.unicom.thi360.reporting.query;

import java.time.Instant;
import java.util.*;
import vn.unicom.thi360.commerce.spi.CashDetailVisibility;
import vn.unicom.thi360.commerce.spi.CashDetailVisibility.*;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.Kind;
import vn.unicom.thi360.shared.api.ForbiddenException;
import static vn.unicom.thi360.reporting.query.ReportSnapshotReader.*;
import java.util.stream.Collectors;

/** Private foreground follow-up. No Spring bean, endpoint, job adapter or legacy receipt conversion. */
final class RetainedCashDrill {
    record Selection(UUID snapshot, Session owner, long scopeRevision, Dataset dataset, ReportFilter filter,
                     Cut cut, String metric, Long net) {
        Selection {
            Objects.requireNonNull(snapshot);Objects.requireNonNull(owner);
            if (dataset!=Dataset.OFFICIAL || filter.group()!=MetricGroup.COMMERCE || !"net".equals(metric)
                    || cut.watermark()==null || cut.watermark()<0
                    || (cut.asOf()==null && cut.watermark()>0)) throw new IllegalArgumentException();
        }
    }
    record Origin(UUID transition, long observed, PaymentKey payment, RefundKey refund) {}
    record Contribution(Origin origin, Kind kind, Origin correctedRefund, Instant confirmedAt, long signedVnd) {}
    /** Present only for complete original selection, even when the list is empty. */
    interface Ledger {
        Optional<List<Contribution>> original(Selection selection);
    }
    /** MONEY-owned adapter required. Epoch must change on every relevant loss/relationship mutation,
     * including A-B-A. Map membership must explicitly permit signed contribution AND order net display. */
    interface Fields {
        OptionalLong epoch(Session owner);
        Map<Origin,Long> netDisplayRevisions(Session owner, Selection selection, Set<Origin> originalTuples);
    }
    record FieldStamp(Origin tuple,long revision) {}
    record Authority(long epoch, Set<FieldStamp> fields, Map<UUID,SnapshotOrderEvidence.Pin> history) {}
    /** Constructed on new apply only; store privately with that snapshot. Never accept this from a request. */
    record Receipt(Selection selection,List<Contribution> rows,Authority authority,Map<UUID,UUID> cursors) {}
    record NetOrder(UUID orderId,long netVnd) {}
    record NetPage(List<NetOrder> items,int total,UUID nextCursor) {}
    private final OperationsAccess access;
    private final ReportSourceBindings.OrderVisibility orders;
    private final SnapshotOrderEvidence history;
    private final CashDetailVisibility tuples;
    private final Fields fields;
    private final Ledger ledger;
    RetainedCashDrill(OperationsAccess access,ReportSourceBindings.OrderVisibility orders,SnapshotOrderEvidence history,
                      CashDetailVisibility tuples,Fields fields,Ledger ledger) {
        this.access=access;this.orders=orders;this.history=history;this.tuples=tuples;this.fields=fields;this.ledger=ledger;
    }

    Receipt capture(Selection s) {
        checkOwner(s);
        long epoch=epoch(s);
        var rows=read(s);
        var auth=authorize(s,rows,epoch);
        Map<UUID,UUID> cursors=new HashMap<>();
        for(var row:rows)cursors.computeIfAbsent(row.origin.payment.orderId(),id->UUID.randomUUID());
        return new Receipt(s,rows,auth,Map.copyOf(cursors));
    }

    NetPage page(Selection original,Receipt receipt,UUID cursor,int size) {
        checkOwner(original);
        if(receipt==null || !original.equals(receipt.selection) || size<1 || size>200)throw new ForbiddenException();
        var epoch=epoch(original);
        if(epoch!=receipt.authority.epoch)throw new ForbiddenException();
        var rows=read(original);
        if(!rows.equals(receipt.rows))throw new ReportSnapshotExpiredException();
        if(!authorize(original,rows,epoch).equals(receipt.authority))throw new ForbiddenException();
        var byOrder=new TreeMap<UUID,Long>();
        for(var row:rows)byOrder.merge(row.origin.payment.orderId(),row.signedVnd,Math::addExact);
        if(!byOrder.keySet().equals(receipt.cursors.keySet()) || new HashSet<>(receipt.cursors.values()).size()!=byOrder.size())
            throw new ReportSnapshotExpiredException();
        var ids=List.copyOf(byOrder.keySet());
        int start=0;
        if(cursor!=null) {
            while(start<ids.size()&&!cursor.equals(receipt.cursors.get(ids.get(start))))start++;
            if(start==ids.size())throw new ForbiddenException();
            start++;
        }
        int end=start+Math.min(size,ids.size()-start);
        var items=ids.subList(start,end).stream().map(id->new NetOrder(id,byOrder.get(id))).toList();
        checkOwner(original);
        if(epoch(original)!=epoch)throw new ForbiddenException();
        return new NetPage(items,ids.size(),end<ids.size()?receipt.cursors.get(ids.get(end-1)):null);
    }

    private void checkOwner(Selection s) {
        if(!s.owner.equals(access.currentSession()) || access.scopeVersion(s.owner)!=s.scopeRevision
                || !access.reportGroups(s.owner).contains(MetricGroup.COMMERCE))throw new ForbiddenException();
        access.requirePermission(s.owner,Permission.REPORT_VIEW);
        access.requirePermission(s.owner,Permission.ORDER_VIEW);
    }
    private long epoch(Selection s) {return fields.epoch(s.owner).orElseThrow(ForbiddenException::new);}
    private List<Contribution> read(Selection s) {
        var rows=ledger.original(s).orElseThrow(ReportSnapshotExpiredException::new).stream()
                .sorted(Comparator.comparing(c->c.origin.transition)).toList();
        Set<UUID> seen=new HashSet<>();long sum=0;
        for(var c:rows) {
            validate(s,c.origin);
            if(!seen.add(c.origin.transition) || c.confirmedAt.isBefore(s.filter.start()) || !c.confirmedAt.isBefore(s.filter.until())
                    || s.cut.asOf()==null || c.confirmedAt.isAfter(s.cut.asOf()) || c.kind==null)throw new ReportSnapshotExpiredException();
            boolean collection=c.kind==Kind.PRIMARY || c.kind==Kind.EXCESS;
            if(collection!=(c.origin.refund==null) || (c.kind==Kind.REVERSAL)!=(c.correctedRefund!=null))
                throw new ReportSnapshotExpiredException();
            if(c.correctedRefund!=null) {
                validate(s,c.correctedRefund);
                if(c.origin.transition.equals(c.correctedRefund.transition) || !c.origin.refund.equals(c.correctedRefund.refund))
                    throw new ReportSnapshotExpiredException();
            }
            sum=Math.addExact(sum,c.signedVnd);
        }
        if(s.net==null ? !rows.isEmpty() : sum!=s.net)throw new ReportSnapshotExpiredException();
        return rows;
    }
    private static void validate(Selection s,Origin o) {
        if(o.transition==null || o.observed<1 || o.observed>s.cut.watermark() || o.payment==null
                || o.payment.orderId()==null || o.payment.paymentId()==null || o.refund!=null &&
                (o.refund.refundId()==null || !o.payment.orderId().equals(o.refund.orderId())
                        || !o.payment.paymentId().equals(o.refund.paymentId())))throw new ReportSnapshotExpiredException();
    }
    private Authority authorize(Selection s,List<Contribution> rows,long epoch) {
        var all=new LinkedHashSet<Origin>();
        for(var r:rows){all.add(r.origin);if(r.correctedRefund!=null)all.add(r.correctedRefund);}
        var keys=List.copyOf(all);var revisions=new HashMap<Origin,Long>();
        var pins=new HashMap<UUID,SnapshotOrderEvidence.Pin>();
        for(int i=0;i<keys.size();i+=500) {
            var batch=Set.copyOf(keys.subList(i,Math.min(i+500,keys.size())));
            Set<PaymentKey> pay=new HashSet<>();Set<RefundKey> refund=new HashSet<>();Set<UUID> ids=new HashSet<>();
            for(var key:batch){pay.add(key.payment);ids.add(key.payment.orderId());if(key.refund!=null)refund.add(key.refund);}
            var visible=orders.versions(s.owner,Set.copyOf(ids));
            if(!visible.keySet().equals(ids) || visible.values().stream().anyMatch(v->v!=s.scopeRevision))throw new ForbiddenException();
            var tuplesNow=tuples.visible(s.owner,Set.copyOf(pay),Set.copyOf(refund));
            if(!pay.equals(tuplesNow.payments()) || !refund.equals(tuplesNow.refunds()))throw new ForbiddenException();
            var accepted=fields.netDisplayRevisions(s.owner,s,batch);
            if(!accepted.keySet().equals(batch) || accepted.values().stream().anyMatch(v->v==null || v<0))throw new ForbiddenException();
            revisions.putAll(accepted);
            var batchPins=history.pin(s.cut,ids);
            if(!batchPins.keySet().equals(ids))throw new ReportSnapshotExpiredException();
            for(var e:batchPins.entrySet()){
                var p=e.getValue();
                if(p.historyId()==null || p.observationRevision()==null || p.observationRevision()<1 || p.observationRevision()>s.cut.watermark())
                    throw new ReportSnapshotExpiredException();
                var prior=pins.put(e.getKey(),p);
                if(prior!=null && !prior.equals(p))throw new ReportSnapshotExpiredException();
            }
        }
        checkOwner(s);if(epoch(s)!=epoch)throw new ForbiddenException();
        return new Authority(epoch,revisions.entrySet().stream().map(e->new FieldStamp(e.getKey(),e.getValue())).collect(Collectors.toUnmodifiableSet()),Map.copyOf(pins));
    }
}

