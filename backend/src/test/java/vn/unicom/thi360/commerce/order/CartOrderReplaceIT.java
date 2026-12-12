package vn.unicom.thi360.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScopeItem;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionScopeItemRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.OrderRequestBodies;
import vn.unicom.thi360.shared.ids.Ids;

/**
 * T5 AC-5 & AC-6: thay thế đơn chờ cũ (kể cả khi đổi giỏ khác sản phẩm hoặc đổi voucher cùng tổng tiền)
 * giải phóng toàn bộ lượt giữ chỗ (voucher + deal AUTO), và tái sử dụng đơn chờ khi giỏ/báo giá không đổi
 * (kể cả đơn có deal giới hạn và đơn cũ backfill từ T1).
 */
class CartOrderReplaceIT extends AbstractIntegrationTest {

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

    @Test
    void replaceReleasesAllHolds() throws Exception {
        var buyer = fixtures.createLearner();
        var prodX = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        var prodA = fixtures.insertOnSaleProduct("QDA", 120_000L, 2);
        var prodB = fixtures.insertOnSaleProduct("VACT", 180_000L, 2);

        Instant now = Instant.now();
        var autoDeal = fixtures.createAutoPromotion(
                "T5REPDEAL " + UUID.randomUUID(), DiscountType.AMOUNT, 40_000L, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS), 10, PromotionScope.EXAM);
        jdbc.update("UPDATE commerce.promotion SET per_user_limit = 1 WHERE id = ?", autoDeal.getId());
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), autoDeal.getId(), prodX.examId()));

        var voucher = fixtures.createVoucher(
                "T5REPV1", DiscountType.AMOUNT, 20_000L, null,
                10, 1, true, PromotionScope.ALL, PromotionAudienceType.ALL);

        // Đơn X dùng cả AUTO deal (40k) + combinable voucher (20k) = 140k.
        Map<String, Object> reqX = OrderRequestBodies.quotedSingle(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), prodX.code(), voucher.getCode());
        assertThat(reqX.get("expectedAmountDue")).isEqualTo(140_000L);
        String rawX = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-rep-x-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, reqX)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        UUID orderXId = UUID.fromString(mapper.readTree(rawX).path("order").path("id").asText());

        assertThat(usedCount(autoDeal.getId())).isEqualTo(1);
        assertThat(usedCount(voucher.getId())).isEqualTo(1);

        // Đặt giỏ mới [A, B] -> X bị REPLACED, CẢ autoDeal lẫn voucher trên X đều RELEASED & used_count về 0.
        List<CartLineRequest> cartY = List.of(
                new CartLineRequest(prodA.code(), 1),
                new CartLineRequest(prodB.code(), 1));
        Map<String, Object> reqY = OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), cartY, null);
        String rawY = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-rep-y-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, reqY)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.order.lines.length()").value(2))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        UUID orderYId = UUID.fromString(mapper.readTree(rawY).path("order").path("id").asText());

        assertThat(orderYId).isNotEqualTo(orderXId);
        Map<String, Object> rowX = jdbc.queryForMap(
                "SELECT state, replaced_by_order_id FROM commerce.purchase_order WHERE id = ?", orderXId);
        assertThat(rowX.get("state")).isEqualTo("REPLACED");
        assertThat(rowX.get("replaced_by_order_id")).isEqualTo(orderYId);

        assertThat(redemptionState(orderXId, autoDeal.getId())).isEqualTo("RELEASED");
        assertThat(redemptionState(orderXId, voucher.getId())).isEqualTo("RELEASED");
        assertThat(usedCount(autoDeal.getId())).isZero();
        assertThat(usedCount(voucher.getId())).isZero();
    }

    @Test
    void switchVoucherReplaces() throws Exception {
        var buyer = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        var v1 = fixtures.createVoucher(
                "T5SWV1", DiscountType.AMOUNT, 10_000L, null,
                10, 5, false, PromotionScope.ALL, PromotionAudienceType.ALL);
        var v2 = fixtures.createVoucher(
                "T5SWV2", DiscountType.AMOUNT, 10_000L, null,
                10, 5, false, PromotionScope.ALL, PromotionAudienceType.ALL);

        Map<String, Object> req1 = OrderRequestBodies.quotedSingle(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), prodA.code(), v1.getCode());
        String raw1 = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-sw-1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, req1)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        UUID order1Id = UUID.fromString(mapper.readTree(raw1).path("order").path("id").asText());

        // Đổi sang V2 cùng giảm 10k (cùng amountDueVnd = 190k, khác quoteFingerprint) -> thay đơn, trả V1, giữ V2.
        Map<String, Object> req2 = OrderRequestBodies.quotedSingle(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), prodA.code(), v2.getCode());
        assertThat(req2.get("expectedAmountDue")).isEqualTo(190_000L);
        assertThat(req2.get("quoteFingerprint")).isNotEqualTo(req1.get("quoteFingerprint"));

        String raw2 = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-sw-2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, req2)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        UUID order2Id = UUID.fromString(mapper.readTree(raw2).path("order").path("id").asText());

        assertThat(order2Id).isNotEqualTo(order1Id);
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, order1Id))
                .isEqualTo("REPLACED");
        assertThat(redemptionState(order1Id, v1.getId())).isEqualTo("RELEASED");
        assertThat(usedCount(v1.getId())).isZero();
        assertThat(redemptionState(order2Id, v2.getId())).isEqualTo("RESERVED");
        assertThat(usedCount(v2.getId())).isEqualTo(1);
    }

    @Test
    void reusesPendingOrder() throws Exception {
        var buyer = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var prodB = fixtures.insertOnSaleProduct("QDA", 150_000L, 2);

        List<CartLineRequest> cart = List.of(
                new CartLineRequest(prodA.code(), 2),
                new CartLineRequest(prodB.code(), 1));
        Map<String, Object> req = OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), cart, null);

        String raw1 = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-re-1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, req)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        UUID order1Id = UUID.fromString(mapper.readTree(raw1).path("order").path("id").asText());

        String raw2 = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-re-2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.order.id").value(order1Id.toString()))
                .andExpect(jsonPath("$.order.payments.length()").value(2))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode payments = mapper.readTree(raw2).path("order").path("payments");
        assertThat(payments.get(0).path("attemptSeq").asInt()).isEqualTo(2);
    }

    @Test
    void reuseKeepsDealSlot() throws Exception {
        var buyer = fixtures.createLearner();
        var prodG = fixtures.insertOnSaleProduct("HSA", 50_000L, 1);

        Instant now = Instant.now();
        var dealG = fixtures.createAutoPromotion(
                "T5DEALG " + UUID.randomUUID(), DiscountType.PERCENT, 100L, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS), 10, PromotionScope.EXAM);
        jdbc.update("UPDATE commerce.promotion SET per_user_limit = 1 WHERE id = ?", dealG.getId());
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), dealG.getId(), prodG.examId()));

        List<CartLineRequest> cart = List.of(new CartLineRequest(prodG.code(), 3));
        Map<String, Object> req1 = OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), cart, null);
        // 1 chiếc miễn phí (deal per_user_limit = 1) + 2 chiếc nguyên giá = 100_000.
        assertThat(req1.get("expectedAmountDue")).isEqualTo(100_000L);

        String raw1 = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-deal-1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, req1)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        UUID order1Id = UUID.fromString(mapper.readTree(raw1).path("order").path("id").asText());
        assertThat(usedCount(dealG.getId())).isEqualTo(1);

        // Trong khi đơn X đang PENDING_PAYMENT, báo giá lại [G x 3] vẫn thấy suất deal (100k) và tái sử dụng đơn X.
        Map<String, Object> req2 = OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), cart, null);
        assertThat(req2.get("expectedAmountDue")).isEqualTo(100_000L);
        assertThat(req2.get("quoteFingerprint")).isEqualTo(req1.get("quoteFingerprint"));

        mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-deal-2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, req2)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.order.id").value(order1Id.toString()))
                .andExpect(jsonPath("$.order.payments.length()").value(2));
        assertThat(usedCount(dealG.getId())).isEqualTo(1);
    }

    @Test
    void reusesBackfilledPendingOrder() throws Exception {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 200_000L, 3);
        // Đơn cũ 1 dòng có purchase_order_line/unit như dữ liệu backfill từ T1.
        var legacy = fixtures.insertStubOrder(
                buyer, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY,
                200_000L, Instant.now().plusSeconds(900), null);

        Map<String, Object> req = OrderRequestBodies.plainSingle(product.code(), 1, 200_000L, buyer.id());
        mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-backfill-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.order.id").value(legacy.id().toString()))
                .andExpect(jsonPath("$.order.code").value(legacy.code()));
    }

    private int usedCount(UUID promoId) {
        Integer v = jdbc.queryForObject("SELECT used_count FROM commerce.promotion WHERE id = ?", Integer.class, promoId);
        return v == null ? 0 : v;
    }

    private String redemptionState(UUID orderId, UUID promoId) {
        return jdbc.queryForObject(
                "SELECT state FROM commerce.promotion_redemption WHERE order_id = ? AND promotion_id = ?",
                String.class, orderId, promoId);
    }
}
