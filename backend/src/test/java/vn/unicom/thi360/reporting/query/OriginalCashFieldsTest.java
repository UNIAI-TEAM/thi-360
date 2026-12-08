package vn.unicom.thi360.reporting.query;

import java.util.*;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.commerce.spi.CashDestinationFields;
import vn.unicom.thi360.commerce.spi.CashDestinationFields.*;
import vn.unicom.thi360.commerce.spi.CashDetailVisibility.*;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.Kind;
import vn.unicom.thi360.shared.api.ForbiddenException;
import static org.junit.jupiter.api.Assertions.*;
import static vn.unicom.thi360.reporting.query.OriginalCashFields.*;

class OriginalCashFieldsTest {
    final RetainedCashDrillTest fixture=new RetainedCashDrillTest();
    final RetainedCashDrill.Selection s=fixture.selection(70000,10);
    final PaymentKey payment=new PaymentKey(UUID.randomUUID(),UUID.randomUUID());
    final RefundKey refund=new RefundKey(payment.orderId(),payment.paymentId(),UUID.randomUUID());
    final Binding binding=new Binding(CashDestinationFields.V1,s.owner(),s.scopeRevision());
    final Original sale=new Original(fixture.origin(payment,null,1),Kind.PRIMARY,null,120000,null,null,"TT-old");
    final Original back=new Original(fixture.origin(payment,refund,2),Kind.REFUND_PRIMARY,null,50000,
            Instant.EPOCH,"O-old",null);
    final Original correction=new Original(fixture.origin(payment,refund,3),Kind.REVERSAL,back.origin().transition(),50000,
            null,null,null);
    @Test void valuesComeOnlyFromOriginalObservationsAndEachExactMask() {
        CashDestinationFields policy=(b,pins)->{
            assertEquals(binding,b);
            var p=pins.stream().filter(x->x.transitionId().equals(sale.origin().transition())).findFirst().orElseThrow();
            assertNull(p.destinationDate());assertEquals("TT-old",p.paymentLookupCode());
            return Optional.of(Map.of(sale.origin().transition(),Set.of(Field.PAYMENT_AMOUNT_VND),
                    back.origin().transition(),Set.of(Field.REFUND_AMOUNT_VND,Field.REFUND_REQUESTED_AT,Field.ORDER_CODE),
                    correction.origin().transition(),Set.of(Field.REVERSAL_AMOUNT_VND)));
        };
        var actual=new OriginalCashFields(fixture.access,policy).eligible(s,binding,List.of(sale,back,correction));
        assertEquals(new Values(Field.PAYMENT_AMOUNT_VND,120000,null,null,null),actual.get(sale.origin().transition()));
        assertEquals(new Values(Field.REFUND_AMOUNT_VND,50000,Instant.EPOCH,"O-old",null),actual.get(back.origin().transition()));
        assertEquals(new Values(Field.REVERSAL_AMOUNT_VND,50000,null,null,null),actual.get(correction.origin().transition()));
    }
    @Test void invalidOriginalOrMissingMandatoryMaskRefusesWholeRead() {
        var f=new OriginalCashFields(fixture.access,(b,p)->Optional.of(Map.of(sale.origin().transition(),Set.of(Field.PAYMENT_AMOUNT_VND),
                back.origin().transition(),Set.of(Field.PAYMENT_AMOUNT_VND))));
        assertThrows(ForbiddenException.class,()->f.eligible(s,binding,List.of(sale,back)));
        assertThrows(ReportSnapshotExpiredException.class,()->f.eligible(s,binding,List.of(correction)));
        assertThrows(ReportSnapshotExpiredException.class,()->f.eligible(s,binding,List.of(sale,sale)));
        assertThrows(ReportSnapshotExpiredException.class,()->f.eligible(s,binding,List.of()));
        assertThrows(ForbiddenException.class,()->f.eligible(s,null,List.of(sale)));
    }
    @Test void failedFinalBatchDiscardsFirstFiveHundred() {
        var list=new ArrayList<Original>();
        for(int i=0;i<501;i++)list.add(new Original(fixture.origin(payment,null,1),Kind.PRIMARY,null,1,null,null,null));
        var sizes=new ArrayList<Integer>();
        var f=new OriginalCashFields(fixture.access,(b,pins)->{
            sizes.add(pins.size());if(pins.size()==1)return Optional.empty();
            var ok=new HashMap<UUID,Set<Field>>();pins.forEach(p->ok.put(p.transitionId(),Set.of(Field.PAYMENT_AMOUNT_VND)));
            return Optional.of(ok);
        });
        assertThrows(ForbiddenException.class,()->f.eligible(s,binding,list));assertEquals(List.of(500,1),sizes);
    }
}
