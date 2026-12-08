package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.refund.VerifiedRefundClaimFixture;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;

class CrossTicketRefundDecisionIT extends SupportHttpFixture {
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;

    @Test
    void independentStaffSessionsJoinTwoTicketsBeforeEitherHasADecision() throws Exception {
        var learner = login(false, ANDROID);
        var commerce = new CommerceTestFixtures(jdbc, mapper, catalog, promotions, testSecuritySupport);
        var claims = new VerifiedRefundClaimFixture(jdbc, mapper, mockMvc, adminOrigin);
        var buyer = new CommerceTestFixtures.LearnerAccount(account.getId(), account.getUsername(), "Buyer", null);
        var product = commerce.insertOnSaleProduct("HSA", 120_000, 2);
        var order = commerce.insertStubOrder(buyer, product, OrderState.PAID, PaymentMethod.VNPAY, 120_000, null, Instant.now());
        var payment = commerce.insertStubPayment(order, 1, 120_000, PaymentState.SUCCEEDED);
        String base = "/api/v1/admin/orders/" + order.code() + "/payments/" + payment.id();
        try {
            var ticketA = create(learner, ANDROID);
            var ticketB = create(learner, ANDROID);
            var first = refundOperator();
            var second = refundOperator();
            var cause = UUID.randomUUID();
            var proofA = claims.finding(payment.id(), cause, 30_000);
            var proofB = claims.finding(payment.id(), cause, 30_000);
            var start = new CyclicBarrier(2);
            UUID decision;
            try (var pool = Executors.newFixedThreadPool(2)) {
                var a = pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return approve(first, base, ticketA, proofA);
                });
                var b = pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return approve(second, base, ticketB, proofB);
                });
                decision = a.get(30, TimeUnit.SECONDS);
                assertThat(b.get(30, TimeUnit.SECONDS)).isEqualTo(decision);
            }
            String command = command(first, base, decision);
            String lookup = jdbc.queryForObject("SELECT code FROM commerce.refund_lookup_code WHERE refund_id=?",
                    String.class, UUID.fromString(command));
            assertThat(lookup).matches("RF-[0-9A-F]{16}");
            assertThat(approve(second, base, ticketB, proofB)).isEqualTo(decision);
            assertThat(command(second, base, decision)).isEqualTo(command);
            assertThat(jdbc.queryForList("SELECT code FROM commerce.refund_lookup_code WHERE payment_id=?",
                    String.class, payment.id())).containsExactly(lookup);
            assertThat(jdbc.queryForList("SELECT ticket_id FROM commerce.refund_decision_ticket WHERE decision_id=?",
                    UUID.class, decision)).containsExactlyInAnyOrder(ticketA, ticketB);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.refund WHERE payment_id=?",
                    Long.class, payment.id())).isEqualTo(1L);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.payment_event WHERE payment_id=? AND source='REFUND_API'",
                    Long.class, payment.id())).isEqualTo(1L);
            var view = ok(read(second, base + "/refund-decisions"));
            assertThat(view.required("availableAmountVnd").asLong()).isEqualTo(90_000);
            assertThat(view.required("heldAmountVnd").asLong()).isZero();
            assertThat(view.required("decisions").size()).isOne();
        } finally {
            claims.cleanup();
            jdbc.update("DELETE FROM commerce.payment_event WHERE payment_id=?", payment.id());
            jdbc.update("DELETE FROM commerce.payment WHERE id=?", payment.id());
            jdbc.update("DELETE FROM commerce.order_history WHERE order_id=?", order.id());
            jdbc.update("DELETE FROM commerce.purchase_order_item WHERE order_id=?", order.id());
            jdbc.update("DELETE FROM commerce.purchase_order WHERE id=?", order.id());
            commerce.cleanup();
        }
    }

    private Session refundOperator() throws Exception {
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY", "ORDER.VIEW", "ORDER.REFUND");
        return login(true, null);
    }

    private UUID approve(Session actor, String base, UUID ticket, UUID document) throws Exception {
        var reply = ok(send(actor, null, base + "/refund-decisions", Map.of("sourceCaseId", document,
                "amountVnd", 30_000, "ticketId", ticket, "reason", "Verified finding")));
        return UUID.fromString(reply.required("id").asText());
    }

    private String command(Session actor, String base, UUID decision) throws Exception {
        var reply = mockMvc.perform(actor.authorize(post(base + "/refunds"))
                        .header(HttpHeaders.ORIGIN, adminOrigin).header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("decisionId", decision, "amountVnd", 30_000,
                                "reason", "Verified finding", "kind", "API"))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var result = mapper.readTree(reply.getContentAsByteArray());
        assertThat(result.required("state").asText()).isEqualTo("SUCCEEDED");
        return result.required("id").asText();
    }
}
