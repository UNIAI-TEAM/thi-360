package vn.unicom.thi360.commerce.order.supportref;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static vn.unicom.thi360.commerce.spi.CashDestinationFields.Field.*;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.commerce.spi.CashDestinationFields;
import vn.unicom.thi360.commerce.spi.CashDestinationFields.*;
import vn.unicom.thi360.commerce.spi.CashDetailVisibility;
import vn.unicom.thi360.commerce.spi.CashDetailVisibility.*;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Realm;

class CashDestinationFieldsTest {
    final OperationsAccess access=mock(OperationsAccess.class);
    final CashDetailVisibility visibility=mock(CashDetailVisibility.class);
    final CashDestinationRows rows=mock(CashDestinationRows.class);
    final LiveCashDestinationFields policy=new LiveCashDestinationFields(access,visibility,rows);
    final Binding binding=new Binding(CashDestinationFields.V1,
            new OperationsAccess.Session(UUID.randomUUID(),Realm.APP,"original-session"),17);
    final UUID order=UUID.randomUUID(), payment=UUID.randomUUID(), refund=UUID.randomUUID();
    final UUID charge=UUID.randomUUID(), returned=UUID.randomUUID(), correction=UUID.randomUUID();
    final Instant at=Instant.parse("2026-12-03T01:02:03.123456Z");
    final PaymentKey pk=new PaymentKey(order,payment);
    final RefundKey rk=new RefundKey(order,payment,refund);
    final Pin p=new Pin(charge,order,payment,null,null,120000,at,"O1","TT1");
    final Pin r=new Pin(returned,order,payment,refund,null,50000,at,"O1",null);
    final Pin c=new Pin(correction,order,payment,refund,returned,50000,at,"O1","TT1");
    final CashDestinationRows.Row cr=row(p,"COLLECTION",120000,null,null);
    final CashDestinationRows.Row rf=row(r,"REFUND",120000,50000L,null);
    final CashDestinationRows.Row rv=row(c,"REVERSAL",120000,50000L,50000L);
    CashDestinationRows.Row row(Pin k,String kind,long pay,Long ref,Long original) {
        return new CashDestinationRows.Row(k.transitionId(),kind,k.orderId(),k.paymentId(),k.refundId(),k.correctsId(),
                k.unsignedAmountVnd(),pay,ref,original,at,at,"O1","TT1");
    }
    void allow(boolean refunds){
        when(access.scopeVersion(binding.owner())).thenReturn(17L);
        var refundKeys=refunds?Set.of(rk):Set.<RefundKey>of();
        when(visibility.visible(binding.owner(),Set.of(pk),refundKeys)).thenReturn(new Visible(Set.of(pk),refundKeys));
    }

    @Test void actualFieldMaskSeparatesChargeRefundAndConditionalCorrection() {
        allow(true);when(rows.rows(Set.of(charge,returned,correction))).thenReturn(List.of(cr,rf,rv));
        var mask=policy.fields(binding,Set.of(p,r,c)).orElseThrow();
        assertThat(mask.get(charge)).containsExactlyInAnyOrder(PAYMENT_AMOUNT_VND,PAYMENT_CREATED_AT,ORDER_CODE,PAYMENT_LOOKUP_CODE);
        assertThat(mask.get(returned)).containsExactlyInAnyOrder(REFUND_AMOUNT_VND,REFUND_REQUESTED_AT,ORDER_CODE);
        assertThat(mask.get(correction)).containsExactlyInAnyOrder(REVERSAL_AMOUNT_VND,ORDER_CODE);
    }
    @Test void absentOrDifferentHistoricalOptionalFieldIsNotBackfilled() {
        allow(false);when(rows.rows(Set.of(charge))).thenReturn(List.of(cr));
        for(var pin:List.of(new Pin(charge,order,payment,null,null,120000,null,null,null),
                new Pin(charge,order,payment,null,null,120000,at.plusSeconds(1),"NEW","TT2"))) {
            assertThat(policy.fields(binding,Set.of(pin)).orElseThrow().get(charge)).containsExactly(PAYMENT_AMOUNT_VND);
        }
    }
    @Test void missingCorrectionOrChangedAmountInvalidatesEvenOtherwiseAllowedBatch() {
        allow(true);when(rows.rows(Set.of(charge,correction))).thenReturn(
                List.of(cr),List.of(cr,row(c,"REVERSAL",120000,50000L,null)),List.of(cr,row(c,"REVERSAL",120000,50000L,40000L)));
        for(int i=0;i<3;i++) assertThat(policy.fields(binding,Set.of(p,c))).isEmpty();
        when(rows.rows(Set.of(returned))).thenReturn(List.of(row(r,"REFUND",120000,40000L,null)));
        assertThat(policy.fields(binding,Set.of(r))).isEmpty();
    }
    @Test void currentPermissionCannotUpgradeOldPolicyOrUndoScopeChange() {
        allow(false);
        assertThat(policy.fields(new Binding(null,binding.owner(),17),Set.of(p))).isEmpty();
        assertThat(policy.fields(new Binding("v2",binding.owner(),17),Set.of(p))).isEmpty();
        when(access.scopeVersion(binding.owner())).thenReturn(19L);
        assertThat(policy.fields(binding,Set.of(p))).isEmpty();
        verifyNoInteractions(visibility,rows);
    }
    @Test void revokedOrChangedScopeAtSecondReadDiscardsCompletePreliminaryAnswer() {
        allow(false);when(rows.rows(Set.of(charge))).thenReturn(List.of(cr));
        when(access.scopeVersion(binding.owner())).thenReturn(17L,18L,17L).thenThrow(new ForbiddenException());
        assertThat(policy.fields(binding,Set.of(p))).isEmpty();
        assertThat(policy.fields(binding,Set.of(p))).isEmpty();
        verify(rows,times(2)).rows(Set.of(charge));
    }
    @Test void permissionAndActualSourceTupleAreIndependent() {
        allow(true);
        when(visibility.visible(binding.owner(),Set.of(pk),Set.of(rk))).thenReturn(new Visible(Set.of(pk),Set.of()));
        assertThat(policy.fields(binding,Set.of(r))).isEmpty();verifyNoInteractions(rows);
        when(visibility.visible(binding.owner(),Set.of(pk),Set.of(rk))).thenReturn(new Visible(Set.of(pk),Set.of(rk)));
        for(var swapped:List.of(new Pin(returned,UUID.randomUUID(),payment,refund,null,50000,null,null,null),
                new Pin(returned,order,UUID.randomUUID(),refund,null,50000,null,null,null),
                new Pin(returned,order,payment,UUID.randomUUID(),null,50000,null,null,null))) {
            when(rows.rows(Set.of(returned))).thenReturn(List.of(row(swapped,"REFUND",120000,50000L,null)));
            assertThat(policy.fields(binding,Set.of(r))).isEmpty();
        }
    }
}
