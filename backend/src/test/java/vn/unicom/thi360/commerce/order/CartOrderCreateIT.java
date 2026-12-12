package vn.unicom.thi360.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScopeItem;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionScopeItemRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderUnitSnapshot;
import vn.unicom.thi360.commerce.support.OrderRequestBodies;
import vn.unicom.thi360.shared.ids.Ids;

/**
 * T5 AC-1..AC-4, AC-9..AC-11: tạo đơn giỏ nhiều dòng, kiểm hợp lệ giỏ hàng, đổi giá trả {@code CartQuote},
 * sản phẩm {@code UNAVAILABLE} (409) / {@code DISCONTINUED} (410), giữ voucher 1 lượt/đơn,
 * idempotency/account guard, và đơn 0 đồng nhiều dòng cấp quyền ngay.
 */
class CartOrderCreateIT extends AbstractIntegrationTest {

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
    void createsOneOrderForCart() throws Exception {
        var buyer = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var prodB = fixtures.insertOnSaleProduct("QDA", 300_000L, 3);

        Instant now = Instant.now();
        var autoA = fixtures.createAutoPromotion(
                "AUTO20A " + UUID.randomUUID(), DiscountType.PERCENT, 20L, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS), null, PromotionScope.EXAM);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), autoA.getId(), prodA.examId()));

        List<CartLineRequest> cart = List.of(
                new CartLineRequest(prodA.code(), 2),
                new CartLineRequest(prodB.code(), 1));
        Map<String, Object> req = OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), cart, null);
        assertThat(req.get("expectedAmountDue")).isEqualTo(460_000L);

        String raw = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-ac1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.next").value("REDIRECT"))
                .andExpect(jsonPath("$.order.state").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.order.amountDueVnd").value(460_000L))
                .andExpect(jsonPath("$.order.lines.length()").value(2))
                .andExpect(jsonPath("$.order.lines[0].quantity").value(2))
                .andExpect(jsonPath("$.order.lines[0].lineTotalVnd").value(160_000L))
                .andExpect(jsonPath("$.order.lines[1].quantity").value(1))
                .andExpect(jsonPath("$.order.lines[1].lineTotalVnd").value(300_000L))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode root = mapper.readTree(raw);
        UUID orderId = UUID.fromString(root.path("order").path("id").asText());
        String paymentUrl = root.path("paymentUrl").asText();
        assertThat(parseQueryParams(paymentUrl).get("vnp_Amount")).isEqualTo("46000000");

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.purchase_order WHERE user_id = ? AND state = 'PENDING_PAYMENT'",
                Integer.class, buyer.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.purchase_order_line WHERE order_id = ?",
                Integer.class, orderId)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.purchase_order_unit WHERE line_id IN (SELECT id FROM commerce.purchase_order_line WHERE order_id = ?)",
                Integer.class, orderId)).isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.purchase_order_item WHERE order_id = ? AND order_line_id IS NOT NULL",
                Integer.class, orderId)).isEqualTo(2);
    }

    @Test
    void rejectsInvalidCart() throws Exception {
        var buyer = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        String dummyFp = "fp-dummy-invalid-cart";

        List<CartLineRequest> twentyOne = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            twentyOne.add(new CartLineRequest("CODE-" + i, 1));
        }

        List<Map<String, Object>> badBodies = List.of(
                OrderRequestBodies.cart(List.of(), null, dummyFp, 0L, buyer.id()),
                OrderRequestBodies.cart(twentyOne, null, dummyFp, 100_000L, buyer.id()),
                OrderRequestBodies.cart(
                        List.of(new CartLineRequest(prodA.code(), 1),
                                new CartLineRequest(prodA.code().toLowerCase(), 2)),
                        null, dummyFp, 300_000L, buyer.id()),
                OrderRequestBodies.cart(
                        List.of(new CartLineRequest(prodA.code(), 0)),
                        null, dummyFp, 0L, buyer.id()),
                OrderRequestBodies.cart(
                        List.of(new CartLineRequest(prodA.code(), 11)),
                        null, dummyFp, 1_100_000L, buyer.id()));

        for (Map<String, Object> bad : badBodies) {
            mockMvc.perform(post("/api/v1/me/orders")
                            .with(fixtures.asLearner(buyer))
                            .header("Idempotency-Key", "t5-ac2-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(OrderRequestBodies.toJson(mapper, bad)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("CART_INVALID"));
        }

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.purchase_order WHERE user_id = ?", Integer.class, buyer.id())).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.promotion_redemption WHERE user_id = ?", Integer.class, buyer.id()))
                .isZero();
    }

    @Test
    void priceChangedReturnsCartQuote() throws Exception {
        var buyer = fixtures.createLearner();
        var prod = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        var voucher = fixtures.createVoucher(
                "T5AC3V", DiscountType.AMOUNT, 20_000L, null,
                10, 5, true, PromotionScope.ALL, PromotionAudienceType.ALL);

        List<CartLineRequest> cart = List.of(new CartLineRequest(prod.code(), 1));
        JsonNode initialQuote = OrderRequestBodies.fetchCartQuote(
                mockMvc, mapper, fixtures.asLearner(buyer), cart, voucher.getCode());
        assertThat(initialQuote.path("totals").path("amountDueVnd").asLong()).isEqualTo(180_000L);

        // 1. Fingerprint lệch dù expectedAmountDue vẫn đúng 180_000 -> 409 PRICE_CHANGED trả CartQuote mới.
        mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-ac3-fp-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, OrderRequestBodies.cart(
                                cart, voucher.getCode(), "stale-fingerprint-same-total", 180_000L, buyer.id()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRICE_CHANGED"))
                .andExpect(jsonPath("$.quote.quoteFingerprint").value(initialQuote.path("quoteFingerprint").asText()))
                .andExpect(jsonPath("$.quote.totals.amountDueVnd").value(180_000L))
                .andExpect(jsonPath("$.quote.lines[0].code").value(prod.code()));

        assertThat(jdbc.queryForObject(
                "SELECT used_count FROM commerce.promotion WHERE id = ?", Integer.class, voucher.getId())).isZero();

        // 2. Giá niêm yết đổi 200k -> 250k sau khi báo giá -> gửi fingerprint cũ + số tiền cũ -> 409 PRICE_CHANGED với CartQuote mới 230k.
        fixtures.updateStorefrontPriceAndVersion(prod.examId(), 250_000L, 2, "ON_SALE");
        mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-ac3-pr-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, OrderRequestBodies.cart(
                                cart, voucher.getCode(), initialQuote.path("quoteFingerprint").asText(), 180_000L, buyer.id()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRICE_CHANGED"))
                .andExpect(jsonPath("$.quote.totals.amountDueVnd").value(230_000L))
                .andExpect(jsonPath("$.quote.lines[0].versionNo").value(2));

        assertThat(jdbc.queryForObject(
                "SELECT used_count FROM commerce.promotion WHERE id = ?", Integer.class, voucher.getId())).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.purchase_order WHERE user_id = ?", Integer.class, buyer.id())).isZero();
    }

    @Test
    void unavailableLine() throws Exception {
        var buyer = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var prodC = fixtures.insertOnSaleProduct("VACT", 120_000L, 2);
        var voucher = fixtures.createVoucher(
                "T5AC4V", DiscountType.AMOUNT, 20_000L, null,
                10, 5, true, PromotionScope.ALL, PromotionAudienceType.ALL);

        // Chèn sản phẩm BUNDLE có sale_state = UNAVAILABLE (tuân ràng buộc ck_storefront_product_unavailable_bundle).
        UUID unavailableBundleId = Ids.newId();
        String unavailableBundleCode = "T5UNAV-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        UUID hsaKindId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE code_normalized = 'hsa' LIMIT 1", UUID.class);
        jdbc.update("""
                INSERT INTO commerce.storefront_product
                    (id, bundle_id, code, code_normalized, version_no, sale_state, name, search_text,
                     exam_item_id, kind_code, scope, product_type, build_mode, list_price_vnd,
                     attempts_granted, card, detail, projection_hash, published_at, updated_at)
                VALUES (?, ?, ?, ?, 1, 'UNAVAILABLE', 'Unavailable Bundle', 'unavailable bundle',
                        ?, 'HSA', 'BUNDLE', 'BUNDLE', 'STANDARD', 150000,
                        2, '{}'::jsonb, '{}'::jsonb, 'hash-unav', now(), now())
                """, Ids.newId(), unavailableBundleId, unavailableBundleCode, unavailableBundleCode.toLowerCase(), hsaKindId);

        fixtures.updateStorefrontPriceAndVersion(prodC.examId(), 120_000L, 1, "DISCONTINUED");

        try {
            // 1. Dòng 2 UNAVAILABLE -> 409 PRODUCT_UNAVAILABLE { productCode = unavailableBundleCode }.
            mockMvc.perform(post("/api/v1/me/orders")
                            .with(fixtures.asLearner(buyer))
                            .header("Idempotency-Key", "t5-ac4-unav-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(OrderRequestBodies.toJson(mapper, OrderRequestBodies.cart(
                                    List.of(new CartLineRequest(prodA.code(), 1),
                                            new CartLineRequest(unavailableBundleCode, 1)),
                                    voucher.getCode(), "fp-unav", 230_000L, buyer.id()))))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PRODUCT_UNAVAILABLE"))
                    .andExpect(jsonPath("$.productCode").value(unavailableBundleCode));

            // 2. Dòng 2 không tồn tại -> 409 PRODUCT_UNAVAILABLE { productCode = "MISSING-PROD-X" }.
            mockMvc.perform(post("/api/v1/me/orders")
                            .with(fixtures.asLearner(buyer))
                            .header("Idempotency-Key", "t5-ac4-miss-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(OrderRequestBodies.toJson(mapper, OrderRequestBodies.cart(
                                    List.of(new CartLineRequest(prodA.code(), 1),
                                            new CartLineRequest("MISSING-PROD-X", 1)),
                                    voucher.getCode(), "fp-miss", 100_000L, buyer.id()))))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PRODUCT_UNAVAILABLE"))
                    .andExpect(jsonPath("$.productCode").value("MISSING-PROD-X"));

            // 3. Dòng 2 DISCONTINUED -> 410 PRODUCT_DISCONTINUED { product.code = prodC.code() } (ANS-T5-1 #3).
            mockMvc.perform(post("/api/v1/me/orders")
                            .with(fixtures.asLearner(buyer))
                            .header("Idempotency-Key", "t5-ac4-disc-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(OrderRequestBodies.toJson(mapper, OrderRequestBodies.cart(
                                    List.of(new CartLineRequest(prodA.code(), 1), new CartLineRequest(prodC.code(), 1)),
                                    voucher.getCode(), "fp-disc", 200_000L, buyer.id()))))
                    .andExpect(status().isGone())
                    .andExpect(jsonPath("$.code").value("PRODUCT_DISCONTINUED"))
                    .andExpect(jsonPath("$.product.code").value(prodC.code()));

            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM commerce.purchase_order WHERE user_id = ?", Integer.class, buyer.id()))
                    .isZero();
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM commerce.promotion_redemption WHERE user_id = ?", Integer.class, buyer.id()))
                    .isZero();
            assertThat(jdbc.queryForObject(
                    "SELECT used_count FROM commerce.promotion WHERE id = ?", Integer.class, voucher.getId()))
                    .isZero();
        } finally {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE bundle_id = ?", unavailableBundleId);
        }
    }

    @Test
    void voucherHeldOncePerOrder() throws Exception {
        var buyer = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        var prodB = fixtures.insertOnSaleProduct("QDA", 120_000L, 1);
        var prodC = fixtures.insertOnSaleProduct("VACT", 80_000L, 1);
        var voucher = fixtures.createVoucher(
                "T5ONCE1", DiscountType.AMOUNT, 30_000L, null,
                10, 1, false, PromotionScope.ALL, PromotionAudienceType.ALL);

        List<CartLineRequest> threeLines = List.of(
                new CartLineRequest(prodA.code(), 1),
                new CartLineRequest(prodB.code(), 1),
                new CartLineRequest(prodC.code(), 1));
        Map<String, Object> req = OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), threeLines, voucher.getCode());
        assertThat(req.get("expectedAmountDue")).isEqualTo(270_000L);

        String raw = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-ac9-1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, req)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        UUID orderId = UUID.fromString(mapper.readTree(raw).path("order").path("id").asText());

        // 3 dòng nhưng voucher chỉ trừ 1 lượt (used_count = 1, units = 1).
        assertThat(jdbc.queryForObject(
                "SELECT used_count FROM commerce.promotion WHERE id = ?", Integer.class, voucher.getId())).isEqualTo(1);
        Map<String, Object> red = jdbc.queryForMap(
                "SELECT state, units FROM commerce.promotion_redemption WHERE order_id = ? AND promotion_id = ?",
                orderId, voucher.getId());
        assertThat(red.get("state")).isEqualTo("RESERVED");
        assertThat(((Number) red.get("units")).intValue()).isEqualTo(1);

        // Hoàn tất đơn 1 (CONFIRMED) -> đơn 2 của cùng học viên dùng lại voucher -> 422 VOUCHER_USER_LIMIT.
        jdbc.update("UPDATE commerce.purchase_order SET state = 'FULFILLED', paid_at = now(), fulfilled_at = now() WHERE id = ?",
                orderId);
        jdbc.update("UPDATE commerce.promotion_redemption SET state = 'CONFIRMED' WHERE order_id = ?", orderId);

        mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-ac9-2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, OrderRequestBodies.single(
                                prodA.code(), voucher.getCode(), "fp-after-limit", 70_000L, buyer.id()))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VOUCHER_USER_LIMIT"));
    }

    @Test
    void idempotentReplay() throws Exception {
        var buyer = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var prodB = fixtures.insertOnSaleProduct("QDA", 150_000L, 2);

        List<CartLineRequest> cart = List.of(
                new CartLineRequest(prodA.code(), 1),
                new CartLineRequest(prodB.code(), 1));
        Map<String, Object> body = OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), cart, null);
        String jsonBody = OrderRequestBodies.toJson(mapper, body);
        String idemKey = "t5-ac10-" + UUID.randomUUID();

        String firstRaw = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonBody))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        String replayRaw = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonBody))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode first = mapper.readTree(firstRaw);
        JsonNode replay = mapper.readTree(replayRaw);
        assertThat(replay.path("order").path("id").asText()).isEqualTo(first.path("order").path("id").asText());
        assertThat(replay.path("paymentUrl").asText()).isEqualTo(first.path("paymentUrl").asText());

        // Cùng key nhưng khác body -> 409 IDEMPOTENCY_KEY_REUSED.
        Map<String, Object> diffBody = OrderRequestBodies.cart(
                List.of(new CartLineRequest(prodA.code(), 2)),
                null, (String) body.get("quoteFingerprint"), 200_000L, buyer.id());
        mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, diffBody)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void accountChanged() throws Exception {
        var buyer = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);

        Map<String, Object> body = OrderRequestBodies.plainSingle(prodA.code(), 1, 100_000L, buyer.id());
        Map<String, Object> wrongAccount = new LinkedHashMap<>(body);
        wrongAccount.put("expectedAccountId", UUID.randomUUID());
        mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-ac10-acc-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, wrongAccount)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_CHANGED"));

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.purchase_order WHERE user_id = ?", Integer.class, buyer.id()))
                .isZero();
    }

    @Test
    void fullVoucherFreeOrder() throws Exception {
        var buyer = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var prodB = fixtures.insertOnSaleProduct("QDA", 150_000L, 3);
        var fullVoucher = fixtures.createVoucher(
                "T5FREE100", DiscountType.PERCENT, 100L, null,
                10, 1, false, PromotionScope.ALL, PromotionAudienceType.ALL);

        List<CartLineRequest> cart = List.of(
                new CartLineRequest(prodA.code(), 1),
                new CartLineRequest(prodB.code(), 1));
        Map<String, Object> body = OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), cart, fullVoucher.getCode());
        assertThat(body.get("expectedAmountDue")).isEqualTo(0L);

        String raw = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-ac11-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.next").value("FULFILLED"))
                .andExpect(jsonPath("$.paymentUrl").doesNotExist())
                .andExpect(jsonPath("$.order.paymentMethod").value("FREE"))
                .andExpect(jsonPath("$.order.state").value("FULFILLED"))
                .andExpect(jsonPath("$.order.lines.length()").value(2))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        UUID orderId = UUID.fromString(mapper.readTree(raw).path("order").path("id").asText());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.payment WHERE order_id = ?", Integer.class, orderId)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.entitlement_grant WHERE order_id = ?", Integer.class, orderId))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT attempts_total FROM commerce.entitlement WHERE user_id = ? AND exam_id = ?",
                Integer.class, buyer.id(), prodA.examId())).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT attempts_total FROM commerce.entitlement WHERE user_id = ? AND exam_id = ?",
                Integer.class, buyer.id(), prodB.examId())).isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.promotion_redemption WHERE order_id = ? AND promotion_id = ?",
                String.class, orderId, fullVoucher.getId())).isEqualTo("CONFIRMED");
    }

    @Test
    void payRejectsDiscontinuedOrUnavailableSecondLine() throws Exception {
        var buyer1 = fixtures.createLearner();
        var buyer2 = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var prodB = fixtures.insertOnSaleProduct("QDA", 150_000L, 2);

        // 1. Đơn hai dòng PENDING_PAYMENT; đổi dòng 2 sang DISCONTINUED -> /pay trả 410 kèm product.code dòng 2, không tạo payment mới.
        List<CartLineRequest> cart = List.of(
                new CartLineRequest(prodA.code(), 1),
                new CartLineRequest(prodB.code(), 1));
        Map<String, Object> req = OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyer1), buyer1.id(), cart, null);
        String createdRaw = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer1))
                        .header("Idempotency-Key", "t5-pay2-cr-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, req)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode createdOrder = mapper.readTree(createdRaw).path("order");
        UUID order1Id = UUID.fromString(createdOrder.path("id").asText());
        String order1Code = createdOrder.path("code").asText();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.payment WHERE order_id = ?", Integer.class, order1Id)).isEqualTo(1);

        fixtures.updateStorefrontPriceAndVersion(prodB.examId(), 150_000L, 1, "DISCONTINUED");
        mockMvc.perform(post("/api/v1/me/orders/" + order1Code + "/pay")
                        .with(fixtures.asLearner(buyer1))
                        .header("Idempotency-Key", "t5-pay2-disc-" + UUID.randomUUID()))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("PRODUCT_DISCONTINUED"))
                .andExpect(jsonPath("$.product.code").value(prodB.code()));
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.payment WHERE order_id = ?", Integer.class, order1Id)).isEqualTo(1);

        // 2. Đơn hai dòng PENDING_PAYMENT có dòng 2 là bộ đề UNAVAILABLE -> /pay trả 409 PRODUCT_UNAVAILABLE { productCode }, không tạo payment mới.
        UUID unavBundleId = Ids.newId();
        String unavBundleCode = "T5PAYU-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        UUID hsaKindId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE code_normalized = 'hsa' LIMIT 1", UUID.class);
        UUID order2Id = null;
        try {
            jdbc.update("""
                    INSERT INTO commerce.bundle (id, code, code_normalized, name, exam_kind_item_id, created_at, updated_at)
                    VALUES (?, ?, ?, 'Unavailable Pay Bundle', ?, now(), now())
                    """, unavBundleId, unavBundleCode, unavBundleCode.toLowerCase(), hsaKindId);
            jdbc.update("""
                    INSERT INTO commerce.storefront_product
                        (id, bundle_id, code, code_normalized, version_no, sale_state, name, search_text,
                         exam_item_id, kind_code, scope, product_type, build_mode, list_price_vnd,
                         attempts_granted, card, detail, projection_hash, published_at, updated_at)
                    VALUES (?, ?, ?, ?, 1, 'UNAVAILABLE', 'Unavailable Pay Bundle', 'unavailable pay bundle',
                            ?, 'HSA', 'BUNDLE', 'BUNDLE', 'STANDARD', 150000,
                            2, '{}'::jsonb, '{}'::jsonb, 'hash-pay-unav', now(), now())
                    """, Ids.newId(), unavBundleId, unavBundleCode, unavBundleCode.toLowerCase(), hsaKindId);

            OrderLineSnapshot bundleLine = OrderLineSnapshot.bundle(
                    unavBundleId, 1, unavBundleCode, "Unavailable Pay Bundle",
                    1, 2, List.of(OrderUnitSnapshot.fullPrice(150_000L)), List.of(), Map.of());
            var order2 = fixtures.insertCartOrder(
                    buyer2, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY, null,
                    List.of(OrderLineSnapshot.exam(prodA), bundleLine));
            order2Id = order2.id();
            fixtures.insertStubPayment(order2, 1, 250_000L, PaymentState.CREATED);

            mockMvc.perform(post("/api/v1/me/orders/" + order2.code() + "/pay")
                            .with(fixtures.asLearner(buyer2))
                            .header("Idempotency-Key", "t5-pay2-unav-" + UUID.randomUUID()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PRODUCT_UNAVAILABLE"))
                    .andExpect(jsonPath("$.productCode").value(unavBundleCode));
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM commerce.payment WHERE order_id = ?", Integer.class, order2Id)).isEqualTo(1);
        } finally {
            if (order2Id != null) {
                jdbc.update("DELETE FROM commerce.payment WHERE order_id = ?", order2Id);
                jdbc.update("DELETE FROM commerce.purchase_order WHERE id = ?", order2Id);
            }
            jdbc.update("DELETE FROM commerce.storefront_product WHERE bundle_id = ?", unavBundleId);
            jdbc.update("DELETE FROM commerce.bundle WHERE id = ?", unavBundleId);
        }
    }

    private static Map<String, String> parseQueryParams(String url) {
        String query = URI.create(url).getRawQuery();
        Map<String, String> map = new LinkedHashMap<>();
        for (String pair : query.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                map.put(URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8));
            }
        }
        return map;
    }
}
