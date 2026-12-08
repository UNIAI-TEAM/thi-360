package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static vn.unicom.thi360.commerce.spi.CashDestinationFields.Field.*;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.spi.CashDestinationFields;
import vn.unicom.thi360.commerce.spi.CashDestinationFields.*;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.shared.security.Realm;

class CashDestinationFieldsIT extends SupportHttpFixture {
    @Autowired CashDestinationFields policy;
    @Autowired OperationsAccess access;
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired vn.unicom.thi360.identity.application.AuthzSnapshotService authz;
    @Autowired vn.unicom.thi360.shared.security.SessionStore sessions;

    UUID movement(UUID payment,String kind) {
        return jdbc.queryForObject("SELECT id FROM commerce.money_transition WHERE payment_id=? AND kind=?",UUID.class,payment,kind);
    }
    @Test void actualOrderAndRefundGetsMatchFieldsIncludingRecordedReversal() throws Exception {
        var fixture=new CommerceTestFixtures(jdbc,mapper,catalog,promotions,testSecuritySupport);
        var buyer=fixture.createLearner();var exam=fixture.insertOnSaleProduct("HSA",120000,2);
        var order=fixture.insertStubOrder(buyer,exam,OrderState.PAID,PaymentMethod.VNPAY,120000,null,Instant.now());
        var payment=fixture.insertStubPayment(order,1,120000,PaymentState.SUCCEEDED);
        UUID id=UUID.randomUUID();
        try {
            staff(QUEUE,"ORDER.VIEW");var web=login(true,null);
            var owner=new OperationsAccess.Session(account.getId(),Realm.APP,web.sid());
            var binding=new Binding(CashDestinationFields.V1,owner,access.scopeVersion(owner));
            jdbc.update("""
                    INSERT INTO commerce.refund(id,order_id,payment_id,amount_vnd,kind,state,vnp_request_id,
                        reason,requested_by,idempotency_key,requested_at,finished_at,created_at,updated_at)
                    VALUES(?,?,?,50000,'API','SUCCEEDED',?,'test evidence','synthetic',?,now(),now(),now(),now())
                    """,id,order.id(),payment.id(),UUID.randomUUID().toString().replace("-",""),id.toString());
            var orderJson=mapper.readTree(read(web,"/api/v1/admin/orders/"+order.code()).andExpect(status().isOk())
                    .andExpect(jsonPath("$.auditEvents.length()").value(0)).andReturn().getResponse().getContentAsByteArray());
            var pay=orderJson.required("payments").get(0);assertThat(pay.required("id").asText()).isEqualTo(payment.id().toString());
            String path="/api/v1/admin/refunds/"+id;
            var refund=mapper.readTree(read(web,path).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
            assertThat(refund.path("reversal").isNull() || refund.path("reversal").isMissingNode()).isTrue();
            UUID collection=movement(payment.id(),"COLLECTION"), returned=movement(payment.id(),"REFUND");
            var p=new Pin(collection,order.id(),payment.id(),null,null,pay.required("amountVnd").asLong(),
                    Instant.parse(pay.required("createdAt").asText()),orderJson.required("code").asText(),pay.required("lookupCode").asText());
            var r=new Pin(returned,order.id(),payment.id(),id,null,refund.required("amountVnd").asLong(),
                    Instant.parse(refund.required("requestedAt").asText()),refund.required("orderCode").asText(),null);
            var positive=policy.fields(binding,Set.of(p,r)).orElseThrow();
            assertThat(positive.get(collection)).containsExactlyInAnyOrder(PAYMENT_AMOUNT_VND,PAYMENT_CREATED_AT,ORDER_CODE,PAYMENT_LOOKUP_CODE);
            assertThat(positive.get(returned)).containsExactlyInAnyOrder(REFUND_AMOUNT_VND,REFUND_REQUESTED_AT,ORDER_CODE);
            jdbc.update("UPDATE commerce.refund SET state='FAILED',vnp_transaction_status='09',updated_at=now() WHERE id=?",id);
            var correction=mapper.readTree(read(web,path).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).required("reversal");
            assertThat(correction.required("correctsId").asText()).isEqualTo(returned.toString());
            assertThat(correction.required("originalRefundId").asText()).isEqualTo(id.toString());
            var c=new Pin(UUID.fromString(correction.required("id").asText()),order.id(),payment.id(),id,returned,
                    correction.required("amountVnd").asLong(),null,order.code(),null);
            assertThat(policy.fields(binding,Set.of(p,r,c)).orElseThrow().get(c.transitionId()))
                    .containsExactlyInAnyOrder(REVERSAL_AMOUNT_VND,ORDER_CODE);
            var other=fixture.insertStubOrder(buyer,exam,OrderState.PAID,PaymentMethod.VNPAY,120000,null,Instant.now());
            var otherPay=fixture.insertStubPayment(other,1,120000,PaymentState.SUCCEEDED);
            for(var bad:java.util.List.of(
                    new Pin(returned,other.id(),payment.id(),id,null,50000,null,null,null),
                    new Pin(returned,other.id(),otherPay.id(),id,null,50000,null,null,null),
                    new Pin(c.transitionId(),order.id(),payment.id(),id,collection,50000,null,null,null))) {
                assertThat(policy.fields(binding,Set.of(p,bad))).isEmpty();
            }
            newAccount(); staff(QUEUE,"REPORT.VIEW");
            var aggregateWeb=login(true,null);
            var aggregateOwner=new OperationsAccess.Session(account.getId(),Realm.APP,aggregateWeb.sid());
            read(aggregateWeb,path).andExpect(status().isForbidden());
            read(aggregateWeb,"/api/v1/admin/orders/"+order.code()).andExpect(status().isForbidden());
            assertThat(policy.fields(new Binding(CashDestinationFields.V1,aggregateOwner,access.scopeVersion(aggregateOwner)),
                    Set.of(p,r,c))).isEmpty();
        } finally { jdbc.update("DELETE FROM commerce.refund WHERE id=?",id);fixture.cleanup(); }
    }

    @Test void noDetailForAggregateOnlyRevokedSessionOrRestoredOldJob() throws Exception {
        var fixture=new CommerceTestFixtures(jdbc,mapper,catalog,promotions,testSecuritySupport);
        var buyer=fixture.createLearner();var exam=fixture.insertOnSaleProduct("HSA",120000,2);
        var order=fixture.insertStubOrder(buyer,exam,OrderState.PAID,PaymentMethod.VNPAY,120000,null,Instant.now());
        var pay=fixture.insertStubPayment(order,1,120000,PaymentState.SUCCEEDED);
        try {
            var pins=Set.of(new Pin(movement(pay.id(),"COLLECTION"),order.id(),pay.id(),null,null,120000,null,null,null));
            staff(QUEUE,"REPORT.VIEW","ORDER.VIEW");var web=login(true,null);
            var owner=new OperationsAccess.Session(account.getId(),Realm.APP,web.sid());
            var old=new Binding(CashDestinationFields.V1,owner,access.scopeVersion(owner));
            assertThat(policy.fields(old,pins)).isPresent();
            UUID role=jdbc.queryForObject("""
                    DELETE FROM identity.role_permission rp USING identity.user_role ur,identity.permission p
                     WHERE rp.role_id=ur.role_id AND rp.permission_id=p.id AND ur.user_id=? AND p.code='ORDER.VIEW'
                     RETURNING rp.role_id
                    """,UUID.class,account.getId());authz.evict(account.getId());
            String path="/api/v1/admin/orders/"+order.code();
            read(web,path).andExpect(status().isForbidden());
            assertThat(policy.fields(old,pins)).isEmpty();
            assertThat(policy.fields(new Binding(CashDestinationFields.V1,owner,access.scopeVersion(owner)),pins)).isEmpty();
            jdbc.update("INSERT INTO identity.role_permission(role_id,permission_id) SELECT ?,id FROM identity.permission WHERE code='ORDER.VIEW'",role);
            authz.evict(account.getId());read(web,path).andExpect(status().isOk());
            assertThat(policy.fields(old,pins)).isEmpty();
            var fresh=new Binding(CashDestinationFields.V1,owner,access.scopeVersion(owner));
            assertThat(policy.fields(fresh,pins)).isPresent();
            sessions.deleteAllSessions(account.getId());read(web,path).andExpect(status().isUnauthorized());
            assertThat(policy.fields(fresh,pins)).isEmpty();
        } finally { fixture.cleanup(); }
    }
}
