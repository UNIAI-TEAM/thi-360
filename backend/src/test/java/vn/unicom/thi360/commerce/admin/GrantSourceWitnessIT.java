package vn.unicom.thi360.commerce.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderSnapshot;
import vn.unicom.thi360.shared.outbox.OutboxRelay;

class GrantSourceWitnessIT extends AbstractIntegrationTest {
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper mapper;
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired FulfillmentService fulfillment;
    @Autowired EntitlementGrantService grants;
    @Autowired OutboxRelay outbox;
    CommerceTestFixtures fixtures;
    @BeforeEach void setup() {
        fixtures = new CommerceTestFixtures(db,mapper,catalog,promotions,testSecuritySupport);
    }
    @AfterEach void cleanup() { fixtures.cleanup(); }

    @Test void paidGrantCapturesOnlyLockedPrincipalAndReplayDoesNotCreateAnotherEvent() {
        var buyer=fixtures.createLearner(); var exam=fixtures.insertOnSaleProduct("HSA",120_000,2);
        var order=fixtures.insertStubOrder(buyer,exam,OrderState.PAID,PaymentMethod.VNPAY,120_000,null,Instant.now());
        var excess=fixtures.insertStubPayment(order,1,120_000,PaymentState.CREATED);
        db.update("UPDATE commerce.payment SET state='SUCCEEDED',is_duplicate=true,excess_reason='AFTER_COUNTED' WHERE id=?",excess.id());
        assertThat(fulfillment.fulfill(order.id())).isFalse();
        var principal=fixtures.insertStubPayment(order,2,120_000,PaymentState.SUCCEEDED);
        assertThat(fulfillment.fulfill(order.id())).isTrue();
        assertThat(fulfillment.fulfill(order.id())).isTrue();
        relay();
        assertThat(db.queryForList("""
                SELECT after->>'sourcePaymentId' FROM audit.audit_event
                WHERE module='commerce' AND action='GRANT_CREATED' AND after->>'orderId'=?
                """,String.class,order.id().toString())).containsExactly(principal.id().toString());
        assertThat(db.queryForObject("SELECT count(*) FROM commerce.entitlement_grant WHERE order_id=?",Integer.class,order.id())).isOne();
    }

    @Test void freeOmitsSourceAndSynchronizingOlderGrantDoesNotInventHistoricalPayment() {
        var buyer=fixtures.createLearner(); var exam=fixtures.insertOnSaleProduct("HSA",120_000,2);
        var freeVoucher=fixtures.createVoucher("FREE",DiscountType.PERCENT,100L,null,10,2,false,
                PromotionScope.ALL,PromotionAudienceType.ALL);
        var free=fixtures.insertOrder(buyer,OrderSnapshot.freeByVoucher(exam,freeVoucher,OrderState.PAID,Instant.now()));
        assertThat(fulfillment.fulfill(free.id())).isTrue();
        var older=fixtures.insertStubOrder(buyer,exam,OrderState.PAID,PaymentMethod.VNPAY,120_000,null,Instant.now());
        var olderLineId=fixtures.lineIdsOf(older.id()).getFirst();
        grants.grantForOrder(new vn.unicom.thi360.commerce.entitlement.application.GrantOrderCommand(
                older.id(),older.code(),buyer.id(),java.util.List.of(new vn.unicom.thi360.commerce.entitlement.application.GrantLine(
                        olderLineId,exam.examId(),1,2,java.util.List.of("OPT-A"),java.util.Map.of()))));
        fixtures.insertStubPayment(older,1,120_000,PaymentState.SUCCEEDED);
        assertThat(fulfillment.fulfill(older.id())).isTrue();
        relay();
        assertThat(db.queryForList("SELECT jsonb_exists(after,'sourcePaymentId') FROM audit.audit_event WHERE action='GRANT_CREATED' AND after->>'orderId'=?",
                Boolean.class,free.id().toString())).containsExactly(false);
        assertThat(db.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action='GRANT_CREATED' AND after->>'orderId'=?",
                Integer.class,older.id().toString())).isZero();
    }
    private void relay() { while (outbox.relayBatch()>0) { /* drain private outbox */ } }
}
