package vn.unicom.thi360.audit.trace;

import static vn.unicom.thi360.audit.trace.TraceChain.*;
import static vn.unicom.thi360.audit.trace.TraceChain.Kind.*;
import static vn.unicom.thi360.audit.trace.TraceChain.State.*;
import static vn.unicom.thi360.audit.trace.TraceHops.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.audit.trace.DirectAuditStore.PathRow;
import vn.unicom.thi360.audit.trace.DirectAuditStore.PathSource;
import vn.unicom.thi360.classroom.spi.ClassroomLookupPort;
import vn.unicom.thi360.commerce.tracefeed.spi.CommittedUsageFeed;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed;
import vn.unicom.thi360.attempt.tracefeed.spi.IssuedAttemptFeed;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.NotFoundException;

/** Branches proven by recorded audit path receipts (purchase, class, compensation, refund, reversal). */
final class RecordedTracePaths {
    private final DirectAuditReader audit;
    private final DirectAuditStore store;
    private final MoneyTraceFeed money;
    private final CommittedUsageFeed usage;
    private final IssuedAttemptFeed attempts;
    private final ClassroomLookupPort classes;

    RecordedTracePaths(DirectAuditReader audit, DirectAuditStore store, MoneyTraceFeed money,
            CommittedUsageFeed usage, IssuedAttemptFeed attempts, ClassroomLookupPort classes) {
        this.audit = audit;
        this.store = store;
        this.money = money;
        this.usage = usage;
        this.attempts = attempts;
        this.classes = classes;
    }

    /** Enumerate only committed producer evidence. A caller-supplied cursor must itself
     * resolve to a currently visible edge in this exact branch before we continue. */
    Batch historical(Node n, AuditEventSummary root, Direction d, Kind k, UUID after, int size) {
        Kind from=n.ref().kind();
        if (from==ORDER && k==GRANT && money.orderById(n.id()).isEmpty()) return Batch.empty(RESTRICTED);
        if (from==GRANT && (k==ORDER || k==PAYMENT)) {
            // A class or compensatory issuance has no purchase side, even when reached
            // through an attempt. Require its recorded origin and recheck the destination.
            for (PathSource other:List.of(PathSource.CLASS,PathSource.COMP)) {
                boolean byGrant=other==PathSource.CLASS;
                var rows=store.paths(other,byGrant,n.id(),null,2);
                if(rows.size()!=1) continue;
                var evidence=rows.getFirst();
                audit.detail(evidence.event());
                if(historicalHop(n,byGrant?ASSIGNMENT:COMPENSATION,d,other,byGrant,evidence)!=null)
                    return Batch.empty(NOT_APPLICABLE);
            }
        }
        if (from==COMPENSATION && k==GRANT) {
            if(n.issue()==null || n.attempt()==null) return Batch.empty(MISSING_SOURCE);
            return attempts.adjustment(n.attempt(),n.issue()).filter(n.id()::equals)
                    .filter(id->usage.compensatedAttempt(n.issue()).filter(n.attempt()::equals).isPresent())
                    .map(id->one(hop(n,GRANT,n.issue(),null,"COMPENSATION_GRANT",id))).orElse(Batch.empty(MISSING_SOURCE));
        }
        if (from==REFUND && (k==ORDER || k==PAYMENT || k==DECISION)) {
            audit.requireDestination(Permission.ORDER_VIEW);
            boolean direct="REFUND".equals(root.targetType()) && n.id().toString().equals(root.targetId());
            PathSource receipt=direct ? switch(root.action()) {
                case "REFUND_REVERSED" -> PathSource.REVERSE;
                case "REFUND_REQUESTED" -> PathSource.REQUEST;
                case "REFUND_REJECTED" -> PathSource.REJECT;
                default -> PathSource.CONFIRM;
            } : PathSource.CONFIRM;
            var rows=store.paths(receipt,true,n.id(),null,2);
            if(rows.size()!=1 || direct && !rows.getFirst().event().equals(root.id())) return Batch.empty(MISSING_SOURCE);
            var r=rows.getFirst();
            var witness=audit.detail(r.event());
            var refund=money.refund(n.id()).orElseThrow(ForbiddenException::new);
            if(r.order()==null || r.payment()==null || !r.order().equals(refund.orderId()) || !r.payment().equals(refund.paymentId()))
                return Batch.empty(MISSING_SOURCE);
            if(k==PAYMENT && money.orderOfPayment(r.payment()).filter(r.order()::equals).isEmpty()) return Batch.empty(RESTRICTED);
            if(k==DECISION && r.decision()==null) return Batch.empty(MISSING_SOURCE);
            if(k==DECISION && money.decision(r.decision()).filter(dec->r.payment().equals(dec.paymentId())).isEmpty()) return Batch.empty(RESTRICTED);
            return one(hop(n,k,k==ORDER?r.order():k==PAYMENT?r.payment():r.decision(),null,receipt.action,r.event())
                    .recordedAt(witness.occurredAt()));
        }
        if(from==REFUND && k==LEDGER_ENTRY) audit.requireDestination(Permission.ORDER_VIEW);
        if(from==REFUND && k==LEDGER_ENTRY && d==Direction.FORWARD && !"REFUND_REVERSED".equals(root.action())) {
            var claims=store.paths(PathSource.CONFIRM,true,n.id(),null,2);
            if(claims.size()!=1) return Batch.empty(MISSING_SOURCE);
            var r=claims.getFirst();
            if("REFUND_CONFIRMED".equals(root.action()) && !r.event().equals(root.id())) return Batch.empty(MISSING_SOURCE);
            var witness=audit.detail(r.event());
            var original=money.originalRefundMovement(n.id()).orElse(null);
            if(original==null || !original.orderId().equals(r.order()) || !original.paymentId().equals(r.payment())
                    || !n.id().equals(r.linked())) return Batch.empty(MISSING_SOURCE);
            return one(new Hop(new Node(new Ref(k,original.id(),null),null,null,n.id()),"REFUND_MOVEMENT",r.event())
                    .recordedAt(witness.occurredAt()));
        }
        PathSource source; boolean byTarget;
        if(from==ORDER && k==GRANT && n.payment()==null) {source=PathSource.PURCHASE;byTarget=false;}
        else if(from==GRANT && k==ORDER) {
            source=PathSource.PURCHASE;byTarget=true;
        }
        else if(from==CLASS && k==ASSIGNMENT || from==ASSIGNMENT && k==CLASS) {source=PathSource.ROOM;byTarget=from==ASSIGNMENT;}
        else if(from==GRANT && k==ASSIGNMENT || from==ASSIGNMENT && k==GRANT) {source=PathSource.CLASS;byTarget=from==GRANT;}
        else if((from==ATTEMPT || from==GRANT) && k==COMPENSATION) {source=PathSource.COMP;byTarget=from==ATTEMPT;}
        else if(from==REFUND && k==GRANT || from==GRANT && k==REFUND) {source=PathSource.REVOKE;byTarget=from==GRANT;}
        else if(from==REFUND && k==LEDGER_ENTRY || from==LEDGER_ENTRY && k==LEDGER_ENTRY) {
            source=PathSource.REVERSE;byTarget=true;
            if(from==LEDGER_ENTRY && n.issue()==null) return Batch.empty(MISSING_SOURCE);
        }
        else return null;
        audit.requireDestination(switch (source) {
            case CLASS, ROOM -> Permission.CLASS_VIEW;
            case COMP -> Permission.ATTEMPT_VIEW;
            default -> Permission.ORDER_VIEW;
        });
        UUID lookup=from==LEDGER_ENTRY?n.issue():n.id();
        var found=new ArrayList<Hop>(); UUID scan=null; boolean started=after==null, restricted=false;
        do {
            var rows=store.paths(source,byTarget,lookup,scan,MAX);
            for(var r:rows) {
                if(root.action().equals(source.action) && root.targetId().equals(n.id().toString())
                        && !r.event().equals(root.id())) continue;
                if (source==PathSource.REVERSE && "REFUND_CONFIRMED".equals(root.action())
                        && root.targetId().equals(n.id().toString()) && !root.id().equals(r.corrected())) continue;
                Hop h;
                try {
                    var witness=audit.detail(r.event());
                    h=historicalHop(n,k,d,source,byTarget,r);
                    if(h!=null) h=h.recordedAt(witness.occurredAt());
                } catch(ForbiddenException | NotFoundException denied) {if(started) restricted=true;continue;}
                if(h==null) continue;
                if(!started) {started=h.cursor().equals(after);continue;}
                if(found.size()==size) return new Batch(PRESENT,found,found.getLast().cursor(),restricted);
                found.add(h);
            }
            scan=rows.size()==MAX?rows.getLast().event():null;
        } while(scan!=null);
        if(!started || found.isEmpty() && restricted) return Batch.empty(RESTRICTED);
        return found.isEmpty()?Batch.empty(MISSING_SOURCE):new Batch(PRESENT,found,null,restricted);
    }

    Hop historicalHop(Node n, Kind k, Direction direction, PathSource source, boolean byTarget, PathRow r) {
        if(r.target()==null || r.linked()==null) return null;
        UUID dst=byTarget?r.linked():r.target();
        switch(source) {
            case REQUEST, REJECT, CONFIRM -> throw new IllegalStateException();
            case PURCHASE -> {
                var visible=usage.purchaseOrder(r.target()).orElseThrow(ForbiddenException::new);
                if(!visible.equals(r.linked())) return null;
            }
            case ROOM, CLASS -> {
                UUID assignment=source==PathSource.CLASS?r.linked():r.target();
                if(r.room()==null) return null;
                var room=usage.assignedClass(assignment).orElseThrow(ForbiddenException::new);
                if(!room.equals(r.room())) return null;
                if(classes.findById(room).filter(c->!c.deleted()).isEmpty()) throw new ForbiddenException();
                if(source==PathSource.CLASS && !usage.classAssignment(r.target()).filter(assignment::equals).isPresent()) return null;
            }
            case COMP -> {
                var grant=usage.compensatedAttempt(r.linked());
                if(grant.filter(r.target()::equals).isEmpty()) return null;
                var id=attempts.adjustment(r.target(),r.linked()).orElse(null);
                return id==null?null:new Hop(new Node(new Ref(COMPENSATION,id,null),r.target(),null,r.linked()),
                        "COMPENSATED_ATTEMPT",r.event());
            }
            case REVOKE -> {
                if(r.order()==null) return null;
                var refund=money.refund(r.linked()).orElseThrow(ForbiddenException::new);
                var order=usage.purchaseOrder(r.target()).orElseThrow(ForbiddenException::new);
                if(!order.equals(r.order()) || !order.equals(refund.orderId())) return null;
            }
            case REVERSE -> {
                if(r.original()==null || r.corrected()==null || r.order()==null || r.payment()==null) return null;
                var confirmed=audit.detail(r.corrected());
                if(!"commerce".equals(confirmed.module()) || !"REFUND_CONFIRMED".equals(confirmed.action())
                        || !"REFUND".equals(confirmed.targetType()) || !r.target().toString().equals(confirmed.targetId())) return null;
                var refund=money.refund(r.target()).orElseThrow(ForbiddenException::new);
                var reversal=money.transition(r.linked()).orElseThrow(ForbiddenException::new);
                var original=money.transition(r.original()).orElseThrow(ForbiddenException::new);
                if(!r.order().equals(refund.orderId()) || !r.payment().equals(refund.paymentId())
                        || !r.original().equals(reversal.correctsId())) return null;
                for(var leg:List.of(original,reversal))
                    if(!r.target().equals(leg.refundId()) || !r.order().equals(leg.orderId()) || !r.payment().equals(leg.paymentId())) return null;
                boolean previous=n.ref().kind()==LEDGER_ENTRY && direction==Direction.REVERSE;
                if(n.ref().kind()==LEDGER_ENTRY && !n.id().equals(previous?r.linked():r.original())) return null;
                return new Hop(new Node(new Ref(k,previous?r.original():r.linked(),null),null,null,r.target()),
                        previous?"ORIGINAL_REFUND_MOVEMENT":"REFUND_REVERSAL",r.event());
            }
        }
        return hop(n,k,dst,null,source.action,r.event());
    }
}
