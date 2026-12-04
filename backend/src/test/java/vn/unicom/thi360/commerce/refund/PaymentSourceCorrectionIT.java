package vn.unicom.thi360.commerce.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.gateway.VnpayGateway;
import vn.unicom.thi360.commerce.payment.vnpay.VnpayTestClockConfig;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.SecurityProperties;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(VnpayTestClockConfig.class)
class PaymentSourceCorrectionIT extends AbstractIntegrationTest {
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired SecurityProperties security;
    @Autowired MutableClock clock;
    @MockitoSpyBean VnpayGateway gateway;

    private record Step(UUID id, String kind, long vnd, Instant at, UUID corrects) {}

    @Test
    void laterRejectionKeepsTheOriginalDayAndAmountAndClosesThePaymentToFurtherSettlement() throws Exception {
        var commerce = new CommerceTestFixtures(db, json, catalog, promotions, testSecuritySupport);
        String origin = security.adminOrigins().getFirst();
        var claims = new VerifiedRefundClaimFixture(db, json, mockMvc, origin);
        var zone = ZoneId.of("Asia/Ho_Chi_Minh");
        Instant firstDay = LocalDate.now(clock.withZone(zone)).plusDays(1).atStartOfDay(zone).toInstant().minusSeconds(1);
        Instant nextDay = firstDay.plusSeconds(2);
        try {
            var buyer = commerce.createLearner(true, "vi");
            var exam = commerce.insertOnSaleProduct("HSA", 120_000, 2);
            var order = commerce.insertStubOrder(buyer, exam, OrderState.PAID, PaymentMethod.VNPAY, 120_000, null, clock.instant());
            var payment = commerce.insertStubPayment(order, 1, 120_000, PaymentState.SUCCEEDED);
            String base = "/api/v1/admin/orders/" + order.code() + "/payments/" + payment.id();
            clock.setAt(firstDay);
            var approver = asUser(UUID.randomUUID(), "refund-a", Permissions.ORDER_REFUND);
            UUID decision = claims.first(order.code(), payment.id(), 50_000, approver);
            var response = mockMvc.perform(post(base + "/refunds").with(approver)
                            .header(HttpHeaders.ORIGIN, origin).header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsBytes(Map.of("decisionId", decision, "amountVnd", 50_000,
                                    "kind", "API", "reason", "Verified partial refund"))))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.state").value("SUCCEEDED"))
                    .andReturn().getResponse();
            UUID refund = UUID.fromString(json.readTree(response.getContentAsByteArray()).required("id").asText());
            var original = steps(refund).getFirst();
            assertThat(original).isEqualTo(new Step(original.id(), "REFUND", 50_000, firstDay, null));
            clock.setAt(nextDay);
            var second = asUser(UUID.randomUUID(), "refund-b", Permissions.ORDER_REFUND);
            doReturn(new VnpayGateway.QueryDrResult(true, "query-id", "00", "Rejected refund", payment.txnRef(), 50_000L,
                    "NCB", DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(zone).format(nextDay),
                    "90000001", "03", "09", "Refund", "", "", Map.of()))
                    .when(gateway).queryDr(any());
            for (int i = 0; i < 2; i++) {
                mockMvc.perform(post("/api/v1/admin/refunds/{id}/query", refund).with(second).header(HttpHeaders.ORIGIN, origin))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.requiresReconciliation").value(true))
                        .andExpect(jsonPath("$.reversal.originalRefundId").value(refund.toString()));
            }
            var corrected = steps(refund);
            assertThat(corrected).hasSize(2);
            assertThat(corrected.getFirst()).isEqualTo(original);
            assertThat(corrected.getLast()).isEqualTo(new Step(corrected.getLast().id(), "REVERSAL", 50_000, nextDay, original.id()));
            mockMvc.perform(get(base + "/refund-decisions").with(asUser(UUID.randomUUID(), "viewer", Permissions.ORDER_VIEW)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.availableAmountVnd").value(0))
                    .andExpect(jsonPath("$.heldAmountVnd").value(0)).andExpect(jsonPath("$.requiresReconciliation").value(true));
            verify(gateway, times(1)).refund(any());
            verify(gateway, times(1)).queryDr(any());
        } finally {
            clock.reset();
            claims.cleanup();
            commerce.cleanup();
        }
    }

    private java.util.List<Step> steps(UUID refund) {
        return db.query("""
                SELECT id,kind,amount_vnd,occurred_at,corrects_id FROM commerce.money_transition
                WHERE refund_id=? ORDER BY source_seq
                """, (rs, i) -> new Step(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3),
                        rs.getTimestamp(4).toInstant(), rs.getObject(5, UUID.class)), refund);
    }
}
