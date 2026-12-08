package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThat;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.order.domain.*;
import vn.unicom.thi360.commerce.payment.application.PaymentOutcomeApplier;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;

@TestPropertySource(properties="thi360.commerce.scheduling.enabled=false")
class PendingGrantTraceIT extends TraceGraphHttpFixture {
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired PaymentOutcomeApplier paymentsWriter;
    @Autowired FulfillmentService fulfillment;

    @Test void confirmedPaymentBeforeTheFirstGrantIsPendingNotLostHistory() throws Exception {
        var fixtures=new CommerceTestFixtures(jdbc,json,catalog,promotions,testSecuritySupport);
        try{
            var product=fixtures.insertOnSaleProduct("HSA",120000,2);
            var purchase=fixtures.insertStubOrder(fixtures.createLearner(),product,OrderState.PENDING_PAYMENT,PaymentMethod.VNPAY,120000,Instant.now().plusSeconds(900),null);
            var p=fixtures.insertStubPayment(purchase,1,120000,PaymentState.CREATED);
            var ok=Map.of("vnp_ResponseCode","00","vnp_TransactionStatus","00");
            assertThat(paymentsWriter.applyIpnOutcome(p.id(),purchase.id(),ok,new java.util.HashMap<>(ok)).rspCode()).isEqualTo("00");
            while(outbox.relayBatch()>0){}
            var event=jdbc.queryForObject("SELECT event_id FROM audit.operation_transition WHERE transition_key=?",UUID.class,"PAYMENT_CONFIRMED:"+p.id());
            assertThat(chain(event,"FORWARD","GRANT")).isEqualTo(json.readTree("{\"state\":\"NOT_YET\"}"));
            var excess=fixtures.insertStubPayment(purchase,2,120000,PaymentState.CREATED);
            assertThat(paymentsWriter.applyIpnOutcome(excess.id(),purchase.id(),ok,new java.util.HashMap<>(ok)).rspCode()).isEqualTo("00");
            while(outbox.relayBatch()>0){}
            var excessEvent=jdbc.queryForObject("SELECT id FROM audit.audit_event WHERE target_type='PAYMENT' AND target_id=? AND action='EXCESS_PAYMENT_CONFIRMED'",
                    UUID.class,excess.id().toString());
            assertThat(chain(excessEvent,"FORWARD","GRANT")).isEqualTo(json.readTree("{\"state\":\"MISSING_SOURCE\"}"));
            assertThat(fulfillment.fulfill(purchase.id())).isTrue();while(outbox.relayBatch()>0){}
            var grant=jdbc.queryForObject("SELECT id FROM commerce.entitlement_grant WHERE order_id=?",UUID.class,purchase.id());
            assertThat(chain(event,"FORWARD","GRANT").at("/targets/0/id").asText()).isEqualTo(grant.toString());
        }finally{fixtures.cleanup();}
    }
}
