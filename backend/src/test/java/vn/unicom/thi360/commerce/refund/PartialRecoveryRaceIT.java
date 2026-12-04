package vn.unicom.thi360.commerce.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentRetryWorker;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.SecurityProperties;

@TestPropertySource(properties = "thi360.commerce.scheduling.enabled=true")
class PartialRecoveryRaceIT extends AbstractIntegrationTest {
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired SecurityProperties security;
    @Autowired FulfillmentRetryWorker worker;

    @Test
    void committedPartialRefundBlocksBothRecoveryOperatorsAndTheWorker() throws Exception {
        var commerce = new CommerceTestFixtures(db, json, catalog, promotions, testSecuritySupport);
        String origin = security.adminOrigins().getFirst();
        var claims = new VerifiedRefundClaimFixture(db, json, mockMvc, origin);
        try {
            var buyer = commerce.createLearner(true, "vi");
            var exam = commerce.insertOnSaleProduct("HSA", 120_000L, 3);
            var order = commerce.insertStubOrder(buyer, exam, OrderState.PAID,
                    PaymentMethod.VNPAY, 120_000L, null, Instant.now());
            var payment = commerce.insertStubPayment(order, 1, 120_000L, PaymentState.SUCCEEDED);
            var approver = asUser(UUID.randomUUID(), "approver", Permissions.ORDER_REFUND);
            var decision = claims.first(order.code(), payment.id(), 20_000L, approver);
            mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{id}/refunds", order.code(), payment.id())
                            .with(approver).header(HttpHeaders.ORIGIN, origin)
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsBytes(Map.of("decisionId", decision, "amountVnd", 20_000,
                                    "kind", "API", "reason", "Verified partial refund"))))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.state").value("SUCCEEDED"));

            var start = new CyclicBarrier(3);
            Callable<Void> recover = () -> {
                UUID operator = UUID.randomUUID();
                start.await(10, TimeUnit.SECONDS);
                mockMvc.perform(post("/api/v1/admin/orders/{code}/fulfill", order.code())
                                .with(asUser(operator, "recover-" + operator, Permissions.ORDER_RECOVER))
                                .header(HttpHeaders.ORIGIN, origin).header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsBytes(Map.of("reason", "Recover missing line"))))
                        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ORDER_RECOVERY_NOT_ALLOWED"));
                return null;
            };
            try (var pool = Executors.newFixedThreadPool(3)) {
                var first = pool.submit(recover);
                var second = pool.submit(recover);
                var retry = pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    worker.retryPendingFulfillments();
                    return null;
                });
                for (var result : java.util.List.of(first, second, retry)) result.get(30, TimeUnit.SECONDS);
            }
            assertThat(db.queryForObject("SELECT state FROM commerce.purchase_order WHERE id=?", String.class,
                    order.id())).isEqualTo("PAID");
            assertThat(db.queryForObject("SELECT count(*) FROM commerce.entitlement_grant WHERE order_id=?",
                    Long.class, order.id())).isZero();
        } finally {
            claims.cleanup();
            commerce.cleanup();
        }
    }
}
