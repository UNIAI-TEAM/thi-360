package vn.unicom.thi360.reporting.query;

import java.time.Instant;
import java.util.*;
import vn.unicom.thi360.commerce.spi.CashDestinationFields;
import vn.unicom.thi360.commerce.spi.CashDestinationFields.*;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.Kind;
import vn.unicom.thi360.shared.api.ForbiddenException;
import org.springframework.stereotype.Component;

/** Private field verifier for the retained owner. Never an endpoint DTO, net permission or job receipt.
 * The caller must first verify the complete original LEDGER selection/history. No pin may be renewed. */
@Component
final class OriginalCashFields {
    record Original(RetainedCashDrill.Origin origin, Kind kind, UUID corrects,
                    long originalMagnitude, Instant destinationDate, String orderCode, String paymentLookupCode) {}
    record Values(Field amountField,long originalUnsignedVnd,Instant destinationDate,String orderCode,String paymentLookupCode) {}
    private final OperationsAccess access;
    private final CashDestinationFields money;
    OriginalCashFields(OperationsAccess access,CashDestinationFields money){this.access=access;this.money=money;}

    /** Input includes the pinned original refund even when it is outside the selected period.
     * Results are internal, keyed by transition; these IDs and supporting rows are never public fields. */
    Map<UUID,Values> eligible(RetainedCashDrill.Selection s, Binding retained,List<Original> evidence) {
        check(s,retained);
        var originals=List.copyOf(evidence);
        var keyed=new LinkedHashMap<UUID,Original>();
        for(var r:originals) {
            var o=r.origin();
            if(o==null || o.transition()==null || o.payment()==null || o.payment().orderId()==null || o.payment().paymentId()==null
                    || o.observed()<1 || o.observed()>s.cut().watermark() || r.kind()==null || r.originalMagnitude()<=0
                    || keyed.put(o.transition(),r)!=null)throw new ReportSnapshotExpiredException();
            boolean pay=r.kind()==Kind.PRIMARY || r.kind()==Kind.EXCESS;
            if(pay!=(o.refund()==null) || (r.kind()==Kind.REVERSAL)!=(r.corrects()!=null)
                    || !pay && (o.refund().refundId()==null || !o.payment().orderId().equals(o.refund().orderId())
                    || !o.payment().paymentId().equals(o.refund().paymentId())))throw new ReportSnapshotExpiredException();
        }
        for(var r:originals) if(r.corrects()!=null){
            var old=keyed.get(r.corrects());
            if(old==null || (old.kind()!=Kind.REFUND_PRIMARY && old.kind()!=Kind.REFUND_EXCESS)
                    || !old.origin().refund().equals(r.origin().refund()))throw new ReportSnapshotExpiredException();
        }
        if(originals.isEmpty())throw new ReportSnapshotExpiredException(); // No positive universe proof from V1.
        var result=new HashMap<UUID,Values>();
        for(int start=0;start<originals.size();start+=500){
            var batch=originals.subList(start,Math.min(start+500,originals.size()));
            Set<Pin> pins=new HashSet<>();Set<UUID> expected=new HashSet<>();
            for(var r:batch){
                var o=r.origin();expected.add(o.transition());
                pins.add(new Pin(o.transition(),o.payment().orderId(),o.payment().paymentId(),
                         o.refund()==null?null:o.refund().refundId(),r.corrects(),r.originalMagnitude(),
                         r.kind()==Kind.REVERSAL?null:r.destinationDate(),r.orderCode(),o.refund()==null?r.paymentLookupCode():null));
            }
            var masks=money.fields(retained,Set.copyOf(pins)).orElseThrow(ForbiddenException::new);
            if(!masks.keySet().equals(expected))throw new ForbiddenException();
            for(var r:batch){
                var id=r.origin().transition();var mask=masks.get(id);
                var required=switch(r.kind()){
                    case PRIMARY,EXCESS->Field.PAYMENT_AMOUNT_VND;
                    case REFUND_PRIMARY,REFUND_EXCESS->Field.REFUND_AMOUNT_VND;
                    case REVERSAL->Field.REVERSAL_AMOUNT_VND;
                };
                if(mask==null || !mask.contains(required))throw new ForbiddenException();
                var date=switch(required){
                    case PAYMENT_AMOUNT_VND->mask.contains(Field.PAYMENT_CREATED_AT)?r.destinationDate():null;
                    case REFUND_AMOUNT_VND->mask.contains(Field.REFUND_REQUESTED_AT)?r.destinationDate():null;
                    default->null;
                };
                result.put(id,new Values(required,r.originalMagnitude(),date,mask.contains(Field.ORDER_CODE)?r.orderCode():null,
                        required==Field.PAYMENT_AMOUNT_VND && mask.contains(Field.PAYMENT_LOOKUP_CODE)?r.paymentLookupCode():null));
            }
        }
        check(s,retained);
        return Map.copyOf(result);
    }
    private void check(RetainedCashDrill.Selection s,Binding b) {
        if(b==null || !CashDestinationFields.V1.equals(b.policy()) || !s.owner().equals(b.owner())
                || !access.reportGroups(s.owner()).contains(OperationsAccess.MetricGroup.COMMERCE)
                || b.scopeVersion()!=s.scopeRevision() || b.scopeVersion()!=access.scopeVersion(s.owner()))throw new ForbiddenException();
        access.requirePermission(s.owner(),Permission.REPORT_VIEW);
        access.requirePermission(s.owner(),Permission.ORDER_VIEW);
    }
}
