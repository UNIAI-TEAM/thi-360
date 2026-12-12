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
import vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScopeItem;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionScopeItemRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.OrderRequestBodies;
import vn.unicom.thi360.shared.ids.Ids;

/**
 * T5 AC-15 (R-13): hủy đơn 2 dòng có deal AUTO giới hạn nằm ở dòng 2 (header {@code promotion_id = null},
 * không voucher) phải gọi {@code releaseByOrder} vô điều kiện, trả hết suất deal, và hủy lần 2 trả
 * {@code 409 ORDER_NOT_PENDING} không giảm lặp {@code used_count}.
 */
class CartOrderCancelIT extends AbstractIntegrationTest {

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
    void cancelReleasesAutoOnLaterLine() throws Exception {
        var buyer = fixtures.createLearner();
        var prodPlain = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var prodDeal = fixtures.insertOnSaleProduct("QDA", 80_000L, 2);

        Instant now = Instant.now();
        var dealG = fixtures.createAutoPromotion(
                "T5CANCELDEAL " + UUID.randomUUID(), DiscountType.AMOUNT, 30_000L, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS), 10, PromotionScope.EXAM);
        jdbc.update("UPDATE commerce.promotion SET per_user_limit = 2 WHERE id = ?", dealG.getId());
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), dealG.getId(), prodDeal.examId()));

        // Dòng 1 không có KM; dòng 2 có deal AUTO (per_user_limit = 2) với số lượng 2 -> 100k + 2*(80k - 30k) = 200k.
        List<CartLineRequest> cart = List.of(
                new CartLineRequest(prodPlain.code(), 1),
                new CartLineRequest(prodDeal.code(), 2));
        Map<String, Object> req = OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), cart, null, 200_000L);

        String createRaw = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-can-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, req)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode order = mapper.readTree(createRaw).path("order");
        UUID orderId = UUID.fromString(order.path("id").asText());
        String orderCode = order.path("code").asText();

        // Xác nhận voucher_id đầu đơn NULL, đơn vị của dòng 1 không có AUTO, còn redemption của dòng 2 đang RESERVED với units=2.
        assertThat(jdbc.queryForObject(
                "SELECT voucher_id FROM commerce.purchase_order WHERE id = ?", UUID.class, orderId))
                .isNull();
        assertThat(jdbc.queryForList(
                """
                SELECT u.promotion_id
                FROM commerce.purchase_order_unit u
                JOIN commerce.purchase_order_line l ON l.id = u.line_id
                WHERE l.order_id = ? AND l.position = 1
                """,
                UUID.class, orderId))
                .containsOnly((UUID) null);
        assertThat(jdbc.queryForObject(
                "SELECT used_count FROM commerce.promotion WHERE id = ?", Integer.class, dealG.getId()))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT units FROM commerce.promotion_redemption WHERE order_id = ? AND promotion_id = ?",
                Integer.class, orderId, dealG.getId())).isEqualTo(2);

        // Hủy đơn -> redemption sang RELEASED, used_count về 0.
        mockMvc.perform(post("/api/v1/me/orders/" + orderCode + "/cancel")
                        .with(fixtures.asLearner(buyer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CANCELLED"));

        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.promotion_redemption WHERE order_id = ? AND promotion_id = ?",
                String.class, orderId, dealG.getId())).isEqualTo("RELEASED");
        assertThat(jdbc.queryForObject(
                "SELECT used_count FROM commerce.promotion WHERE id = ?", Integer.class, dealG.getId()))
                .isZero();

        // Báo giá lại ngay [prodDeal x 2] -> vẫn hưởng đủ 2 suất deal (2 * 50k = 100k).
        JsonNode requote = OrderRequestBodies.fetchCartQuote(
                mockMvc, mapper, fixtures.asLearner(buyer), List.of(new CartLineRequest(prodDeal.code(), 2)), null);
        assertThat(requote.path("totals").path("amountDueVnd").asLong()).isEqualTo(100_000L);
        assertThat(requote.path("totals").path("promotionVnd").asLong()).isEqualTo(60_000L);

        // Hủy lần 2 -> 409 ORDER_NOT_PENDING, used_count giữ 0.
        mockMvc.perform(post("/api/v1/me/orders/" + orderCode + "/cancel")
                        .with(fixtures.asLearner(buyer)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_PENDING"));
        assertThat(jdbc.queryForObject(
                "SELECT used_count FROM commerce.promotion WHERE id = ?", Integer.class, dealG.getId()))
                .isZero();
    }
}
