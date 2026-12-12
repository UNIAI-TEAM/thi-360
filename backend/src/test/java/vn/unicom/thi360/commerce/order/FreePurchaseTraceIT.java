package vn.unicom.thi360.commerce.order;

import vn.unicom.thi360.audit.TracePathHttp;
import org.junit.jupiter.api.extension.RegisterExtension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScopeItem;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionScopeItemRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.OrderRequestBodies;
import vn.unicom.thi360.shared.ids.Ids;

class FreePurchaseTraceIT extends AbstractIntegrationTest {
    @RegisterExtension final TracePathHttp trace = new TracePathHttp("AUDIT.VIEW","ORDER.VIEW","CLASS.VIEW","ATTEMPT.VIEW");
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private PromotionScopeItemRepository scopeItemRepository;

    private CommerceTestFixtures fixtures;

    @BeforeEach
    void setUp() {
        fixtures = new CommerceTestFixtures(jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
    }

    @Autowired vn.unicom.thi360.shared.outbox.OutboxRelay relay;
    @Autowired vn.unicom.thi360.audit.spi.AuditRecorder audit;
    @Autowired org.springframework.transaction.PlatformTransactionManager tx;
    @Test void checkoutPreservesOrderButHasNoPayment() throws Exception {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 49_000L, 3);
        Instant now = Instant.now();
        var auto = fixtures.createAutoPromotion(
                "AUTO100 " + UUID.randomUUID(), DiscountType.PERCENT, 100L, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS), null, PromotionScope.EXAM);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), auto.getId(), product.examId()));

        String quoteRaw = mockMvc.perform(post("/api/v1/me/cart-quote")
                        .with(fixtures.asLearner(buyer))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, OrderRequestBodies.singleQuote(product.code(), null))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.amountDueVnd").value(0))
                .andExpect(jsonPath("$.totals.autoDiscountVnd").value(49_000L))
                .andReturn().getResponse().getContentAsString();
        JsonNode quote = mapper.readTree(quoteRaw);

        String raw = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "auto-free-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, OrderRequestBodies.single(
                                product.code(), null, quote.path("quoteFingerprint").asText(), 0L, buyer.id()))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.next").value("FULFILLED"))
                .andExpect(jsonPath("$.paymentUrl").doesNotExist())
                .andExpect(jsonPath("$.order.paymentMethod").value("FREE"))
                .andExpect(jsonPath("$.order.state").value("FULFILLED"))
                .andReturn().getResponse().getContentAsString();

        UUID orderId = UUID.fromString(mapper.readTree(raw).path("order").path("id").asText());
        while(relay.relayBatch()>0) {}
        UUID grant=jdbc.queryForObject("select id from commerce.entitlement_grant where order_id=?",UUID.class,orderId);
        UUID issued=jdbc.queryForObject("select event_id from audit.operation_transition where transition_key=?",UUID.class,"GRANT_CREATED:"+grant);
        UUID orderEvent=jdbc.queryForObject("select id from audit.audit_event where target_id=? and action='ORDER_CREATED'",UUID.class,orderId.toString());
        assertThat(jdbc.queryForObject("select count(*) from commerce.payment where order_id=?",Integer.class,orderId)).isZero();
        TracePathHttp.edge(trace.chain(mockMvc,orderEvent,"FORWARD","GRANT",null),grant);
        TracePathHttp.edge(trace.chain(mockMvc,issued,"REVERSE","ORDER",null),orderId);
        new org.springframework.transaction.support.TransactionTemplate(tx).executeWithoutResult(status ->
                audit.record(vn.unicom.thi360.audit.spi.AuditEvent.builder("commerce","GRANT_CREATED")
                        .target("GRANT",grant.toString(),null).build()));
        while(relay.relayBatch()>0) {}
        UUID old=jdbc.queryForObject("select id from audit.audit_event where target_id=? and action='GRANT_CREATED' and id<>?",
                UUID.class,grant.toString(),issued);
        for(String dest:java.util.List.of("ORDER","PAYMENT"))
            assertThat(trace.chain(mockMvc,old,"REVERSE",dest,null).toString()).isEqualTo("{\"state\":\"MISSING_SOURCE\"}");
        assertThat(trace.chain(mockMvc,issued,"REVERSE","PAYMENT",null).toString()).isEqualTo("{\"state\":\"NOT_APPLICABLE\"}");
    }
}
