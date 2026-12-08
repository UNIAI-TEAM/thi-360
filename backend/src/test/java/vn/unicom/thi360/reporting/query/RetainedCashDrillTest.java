package vn.unicom.thi360.reporting.query;

import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;
import vn.unicom.thi360.commerce.spi.CashDetailVisibility;
import vn.unicom.thi360.commerce.spi.CashDetailVisibility.*;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.Kind;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Realm;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static vn.unicom.thi360.reporting.query.RetainedCashDrill.*;

class RetainedCashDrillTest {
    final Session owner=new Session(UUID.randomUUID(),Realm.APP,"fixture");
    final OperationsAccess access=mock(OperationsAccess.class);
    final SnapshotOrderEvidence history=mock(SnapshotOrderEvidence.class);
    final UUID historical=UUID.randomUUID();
    final Instant at=Instant.parse("2026-01-01T04:00:00Z");
    final Map<Selection,List<Contribution>> originals=new HashMap<>();
    final AtomicLong epoch=new AtomicLong(3);
    UUID denyRefund;
    boolean denyField, changeDuringRead;
    int largestBatch;
    final RetainedCashDrill drill;
    RetainedCashDrillTest() {
        when(access.currentSession()).thenReturn(owner);
        when(access.scopeVersion(owner)).thenReturn(9L);
        when(access.reportGroups(owner)).thenReturn(Set.of(MetricGroup.COMMERCE));
        when(history.pin(any(),anySet())).thenAnswer(i->((Set<UUID>)i.getArgument(1,Set.class)).stream()
                .collect(Collectors.toMap(x->x,x->new SnapshotOrderEvidence.Pin(historical,1L))));
        CashDetailVisibility money=(o,p,r)->{
            assertEquals(owner,o);
            return new Visible(p,r.stream().filter(x->!x.refundId().equals(denyRefund)).collect(Collectors.toSet()));
        };
        drill=new RetainedCashDrill(access,(o,ids)->ids.stream().collect(Collectors.toMap(x->x,x->9L)),history,
                money,new Fields(){
            public OptionalLong epoch(Session s){return OptionalLong.of(epoch.get());}
            public Map<Origin,Long> netDisplayRevisions(Session s,Selection f,Set<Origin> batch) {
                largestBatch=Math.max(largestBatch,batch.size());
                if(changeDuringRead)epoch.incrementAndGet();
                return denyField?Map.of():batch.stream().collect(Collectors.toMap(x->x,x->2L));
            }
        },s->Optional.ofNullable(originals.get(s)));
    }
    Selection selection(long net,int watermark) {
        var day=LocalDate.of(2026,1,1);
        return new Selection(UUID.randomUUID(),owner,9,ReportSnapshotReader.Dataset.OFFICIAL,
                new ReportFilter(MetricGroup.COMMERCE,day,day,null,null,null,null,null,null,null),
                new ReportSnapshotReader.Cut(at.plusSeconds(5),Long.valueOf(watermark)),"net",net);
    }
    Origin origin(PaymentKey p,RefundKey r,int rev){return new Origin(UUID.randomUUID(),rev,p,r);}
    @Test void twoPagesRetainOriginalContributionsAfterReversal() throws Exception {
        var p=new PaymentKey(UUID.randomUUID(),UUID.randomUUID());var r=new RefundKey(p.orderId(),p.paymentId(),UUID.randomUUID());
        var q=new PaymentKey(UUID.randomUUID(),UUID.randomUUID());
        var sale=new Contribution(origin(p,null,1),Kind.PRIMARY,null,at,120000);
        var back=new Contribution(origin(p,r,2),Kind.REFUND_PRIMARY,null,at,-50000);
        var other=new Contribution(origin(q,null,3),Kind.PRIMARY,null,at,30000);
        var m1=selection(100000,3);originals.put(m1,List.of(sale,back,other));
        var json=new ObjectMapper().findAndRegisterModules();
        var saved=json.readValue(json.writeValueAsBytes(drill.capture(m1)),Receipt.class);
        var m2=selection(150000,4);
        originals.put(m2,List.of(sale,back,other,new Contribution(origin(p,r,4),Kind.REVERSAL,back.origin(),at,50000)));
        var changed=drill.capture(m2);var first=drill.page(m1,saved,null,1);var tail=drill.page(m1,saved,first.nextCursor(),1);
        assertEquals(2,first.total());assertNull(tail.nextCursor());
        assertEquals(Set.of(70000L,30000L),Set.of(first.items().getFirst().netVnd(),tail.items().getFirst().netVnd()));
        assertEquals(150000,drill.page(m2,changed,null,2).items().stream().mapToLong(NetOrder::netVnd).sum());
        assertThrows(ForbiddenException.class,()->drill.page(m2,changed,first.nextCursor(),1));
        var wire=json.writeValueAsString(first)+json.writeValueAsString(tail);
        for(var hidden:List.of(p.paymentId(),r.refundId(),sale.origin().transition(),historical))assertFalse(wire.contains(hidden.toString()));
        denyRefund=r.refundId();assertThrows(ForbiddenException.class,()->drill.page(m1,saved,null,1));
        denyRefund=null;epoch.incrementAndGet();assertThrows(ForbiddenException.class,()->drill.page(m1,saved,null,1));
    }
    @Test void tupleMembershipAloneNeverGrantsAmountsAndMissingHistoryNeverMeansZero() {
        var m=selection(5,2);var p=new PaymentKey(UUID.randomUUID(),UUID.randomUUID());
        var row=new Contribution(origin(p,null,1),Kind.PRIMARY,null,at,5);
        originals.put(m,List.of(row));denyField=true;assertThrows(ForbiddenException.class,()->drill.capture(m));
        denyField=false;var saved=drill.capture(m);
        originals.put(m,List.of(new Contribution(origin(p,null,2),Kind.PRIMARY,null,at,5)));
        assertThrows(ReportSnapshotExpiredException.class,()->drill.page(m,saved,null,1));
        originals.put(m,List.of());assertThrows(ReportSnapshotExpiredException.class,()->drill.capture(m));
        originals.clear();assertThrows(ReportSnapshotExpiredException.class,()->drill.capture(selection(0,2)));
        when(access.currentSession()).thenReturn(new Session(owner.principalId(),owner.realm(),"other"));
        assertThrows(ForbiddenException.class,()->drill.page(m,saved,null,1));
    }
    @Test void lastBatchIsRequiredEvenForFirstPage() {
        var m=selection(501,501);List<Contribution> rows=new ArrayList<>();
        for(int i=1;i<=501;i++)rows.add(new Contribution(origin(new PaymentKey(UUID.randomUUID(),UUID.randomUUID()),null,i),Kind.PRIMARY,null,at,1));
        originals.put(m,rows);var saved=drill.capture(m);assertEquals(500,largestBatch);
        assertEquals(501,drill.page(m,saved,null,1).total());changeDuringRead=true;
        assertThrows(ForbiddenException.class,()->drill.page(m,saved,null,1));
    }
}
