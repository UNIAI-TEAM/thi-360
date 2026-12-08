package vn.unicom.thi360.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.audit.application.*;
import vn.unicom.thi360.audit.infrastructure.*;
import vn.unicom.thi360.audit.infrastructure.capture.OperationTransitions;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.order.domain.*;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.shared.outbox.*;

@Import(ProducerGrantTraceIT.HistoricalCapture.class)
class ProducerGrantTraceIT extends AbstractIntegrationTest {
    static final Instant AT = Instant.parse("2014-06-02T12:00:00Z");
    static final String PATH = "/api/v1/admin/audit-events";
    @TestConfiguration
    static class HistoricalCapture {
        @Bean @Primary AuditRecorder historicalRecorder(OutboxPublisher publisher, OperationTransitions transitions) {
            return new AuditRecorderImpl(publisher, Clock.fixed(AT, ZoneOffset.UTC), transitions);
        }
    }
    @Autowired AuditRecorder recorder;
    @Autowired AuditPartitionManager partitions;
    @Autowired AuditProperties properties;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired FulfillmentService fulfillment;
    @Autowired OutboxRelay relay;
    @RegisterExtension final LiveAuditListCaller caller = new LiveAuditListCaller("AUDIT.VIEW","ORDER.VIEW");

    @Test void fulfilledGrantResolvesOnlyCountedPaymentHotAndArchivedUnderCurrentAuthority() throws Exception {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> partitions.ensureQuarterPartitionFor(AT));
        var fixtures = new CommerceTestFixtures(db,json,catalog,promotions,testSecuritySupport);
        try {
            var buyer = fixtures.createLearner();
            var exam = fixtures.insertOnSaleProduct("HSA",120000,2);
            var order = fixtures.insertStubOrder(buyer,exam,OrderState.PAID,PaymentMethod.VNPAY,120000,null,Instant.now());
            var excess = fixtures.insertStubPayment(order,1,120000,PaymentState.CREATED);
            db.update("UPDATE commerce.payment SET state='SUCCEEDED',is_duplicate=true,excess_reason='AFTER_COUNTED' WHERE id=?",excess.id());
            assertThat(fulfillment.fulfill(order.id())).isFalse();
            var principal = fixtures.insertStubPayment(order,2,120000,PaymentState.SUCCEEDED);
            assertThat(fulfillment.fulfill(order.id())).isTrue();
            assertThat(fulfillment.fulfill(order.id())).isTrue();
            while (relay.relayBatch()>0) { /* drain producer's real outbox */ }
            var grant = db.queryForObject("SELECT id FROM commerce.entitlement_grant WHERE order_id=?",UUID.class,order.id());
            var event = db.queryForObject("SELECT event_id FROM audit.operation_transition WHERE module='commerce' AND target_type='GRANT' AND target_id=? AND transition_key=?",UUID.class,grant,"GRANT_CREATED:"+grant);
            assertGrant(grant,event,principal.id());
            var job = new AuditArchiveJob(partitions,properties,recorder,transactions,
                    Clock.fixed(Instant.parse("2018-01-01T00:00:00Z"),ZoneOffset.UTC));
            assertThat(job.run().archivedPartitions()).contains("audit_event_2014q2");
            assertThat(db.queryForObject("SELECT count(*) FROM audit.audit_event WHERE id=?",Integer.class,event)).isZero();
            assertGrant(grant,event,principal.id());
            caller.revokeOrderView();
            assertThat(list(grant).required("totalItems").asInt()).isZero();
            for (var path : new String[]{PATH+"/"+event, PATH+"/"+event+"/chain?direction=REVERSE&requestedKind=PAYMENT"}) {
                var body = mockMvc.perform(get(path).with(caller.request())).andExpect(status().isNotFound())
                        .andReturn().getResponse().getContentAsString();
                assertThat(body).doesNotContain(principal.id().toString(),excess.id().toString(),order.id().toString(),"nextAfter");
            }
        } finally { fixtures.cleanup(); }
    }

    private JsonNode list(UUID grant) throws Exception {
        return json.readTree(mockMvc.perform(get(PATH).with(caller.request()).param("targetType","GRANT")
                .param("targetId",grant.toString()).param("from","2014-06-01T00:00:00Z"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    private void assertGrant(UUID grant, UUID event, UUID principal) throws Exception {
        var page = list(grant);
        assertThat(page.required("totalItems").asInt()).isOne();
        assertThat(page.required("items").get(0).required("id").asText()).isEqualTo(event.toString());
        var detail = json.readTree(mockMvc.perform(get(PATH+"/"+event).with(caller.request()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(detail.required("targetId").asText()).isEqualTo(grant.toString());
        var chain = json.readTree(mockMvc.perform(get(PATH+"/"+event+"/chain").with(caller.request())
                .param("direction","REVERSE").param("requestedKind","PAYMENT")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(chain.required("targets").size()).isOne();
        assertThat(chain.required("targets").get(0).required("id").asText()).isEqualTo(principal.toString());
        assertThat(chain.required("edges").get(0).required("evidenceId").asText()).isEqualTo(event.toString());
    }
}
