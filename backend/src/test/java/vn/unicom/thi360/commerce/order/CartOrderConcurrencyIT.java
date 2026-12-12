package vn.unicom.thi360.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.expiry.OrderExpiryService;
import vn.unicom.thi360.commerce.order.infrastructure.StorefrontProductLockRepository;
import vn.unicom.thi360.commerce.payment.gateway.MockVnpayGateway;
import vn.unicom.thi360.commerce.payment.gateway.VnpaySigner;
import vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.OrderRequestBodies;

/**
 * T5 AC-7 & AC-8: kiểm thử cạnh tranh song song — hai giỏ cùng học viên chỉ còn tối đa 1 đơn
 * {@code PENDING_PAYMENT}, tranh suất voucher cuối, thứ tự khóa sản phẩm ngược nhau không deadlock,
 * và tạo/thay đơn song song với worker hết hạn hoặc VNPAY IPN không deadlock.
 */
class CartOrderConcurrencyIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private OrderExpiryService orderExpiryService;

    @MockitoSpyBean
    private StorefrontProductLockRepository productLockRepository;

    private CommerceTestFixtures fixtures;

    @BeforeEach
    void setUp() {
        reset(productLockRepository);
        fixtures = new CommerceTestFixtures(jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);
    }

    @AfterEach
    void tearDown() {
        reset(productLockRepository);
        fixtures.cleanup();
    }

    @Test
    void twoCartsOnePending() throws Exception {
        var buyer = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 120_000L, 2);
        var prodB = fixtures.insertOnSaleProduct("QDA", 180_000L, 2);

        String bodyA = OrderRequestBodies.toJson(mapper, OrderRequestBodies.plainSingle(
                prodA.code(), 1, 120_000L, buyer.id()));
        String bodyB = OrderRequestBodies.toJson(mapper, OrderRequestBodies.plainSingle(
                prodB.code(), 1, 180_000L, buyer.id()));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> f1 = pool.submit(() -> {
                ready.countDown();
                start.await(15, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/v1/me/orders")
                                .with(fixtures.asLearner(buyer))
                                .header("Idempotency-Key", "t5-c1-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bodyA))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> f2 = pool.submit(() -> {
                ready.countDown();
                start.await(15, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/v1/me/orders")
                                .with(fixtures.asLearner(buyer))
                                .header("Idempotency-Key", "t5-c2-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bodyB))
                        .andReturn().getResponse().getStatus();
            });

            assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            int s1 = f1.get(30, TimeUnit.SECONDS);
            int s2 = f2.get(30, TimeUnit.SECONDS);
            assertThat(s1).isEqualTo(201);
            assertThat(s2).isEqualTo(201);
        }

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.purchase_order WHERE user_id = ? AND state = 'PENDING_PAYMENT'",
                Integer.class, buyer.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.purchase_order WHERE user_id = ? AND state = 'REPLACED'",
                Integer.class, buyer.id())).isEqualTo(1);
    }

    @Test
    void lastVoucherSlot() throws Exception {
        var buyer1 = fixtures.createLearner();
        var buyer2 = fixtures.createLearner();
        var prod = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        var lastVoucher = fixtures.createVoucher(
                "T5LAST1", DiscountType.AMOUNT, 50_000L, null,
                1, 1, false, PromotionScope.ALL, PromotionAudienceType.ALL);

        String body1 = OrderRequestBodies.toJson(mapper, OrderRequestBodies.quotedSingle(
                mockMvc, mapper, fixtures.asLearner(buyer1), buyer1.id(), prod.code(), lastVoucher.getCode()));
        String body2 = OrderRequestBodies.toJson(mapper, OrderRequestBodies.quotedSingle(
                mockMvc, mapper, fixtures.asLearner(buyer2), buyer2.id(), prod.code(), lastVoucher.getCode()));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<MvcResult> f1 = pool.submit(() -> {
                ready.countDown();
                start.await(15, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/v1/me/orders")
                                .with(fixtures.asLearner(buyer1))
                                .header("Idempotency-Key", "t5-lv1-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body1))
                        .andReturn();
            });
            Future<MvcResult> f2 = pool.submit(() -> {
                ready.countDown();
                start.await(15, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/v1/me/orders")
                                .with(fixtures.asLearner(buyer2))
                                .header("Idempotency-Key", "t5-lv2-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body2))
                        .andReturn();
            });
            assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            MvcResult r1 = f1.get(30, TimeUnit.SECONDS);
            MvcResult r2 = f2.get(30, TimeUnit.SECONDS);
            assertThat(List.of(r1.getResponse().getStatus(), r2.getResponse().getStatus()))
                    .containsExactlyInAnyOrder(201, 422);
            MvcResult loser = r1.getResponse().getStatus() == 422 ? r1 : r2;
            assertThat(mapper.readTree(loser.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("code").asText()).isEqualTo("VOUCHER_EXHAUSTED");
        }

        assertThat(jdbc.queryForObject(
                "SELECT used_count FROM commerce.promotion WHERE id = ?", Integer.class, lastVoucher.getId()))
                .isEqualTo(1);
    }

    @Test
    void reversedLineOrderNoDeadlock() throws Exception {
        var buyer1 = fixtures.createLearner();
        var buyer2 = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var prodB = fixtures.insertOnSaleProduct("QDA", 150_000L, 2);

        String bodyAB = OrderRequestBodies.toJson(mapper, OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyer1), buyer1.id(),
                List.of(new CartLineRequest(prodA.code(), 1), new CartLineRequest(prodB.code(), 1)), null));
        String bodyBA = OrderRequestBodies.toJson(mapper, OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyer2), buyer2.id(),
                List.of(new CartLineRequest(prodB.code(), 1), new CartLineRequest(prodA.code(), 1)), null));

        // Chặn cả 2 luồng tại đúng điểm vào lockByNormalizedCodesInOrder (concrete bean) để ép tranh khóa sản phẩm ngược chiều.
        CountDownLatch enteredLock = new CountDownLatch(2);
        doAnswer(inv -> {
            enteredLock.countDown();
            enteredLock.await(10, TimeUnit.SECONDS);
            return inv.callRealMethod();
        }).when(productLockRepository).lockByNormalizedCodesInOrder(anyCollection());

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> f1 = pool.submit(() -> mockMvc.perform(post("/api/v1/me/orders")
                            .with(fixtures.asLearner(buyer1))
                            .header("Idempotency-Key", "t5-rev1-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(bodyAB))
                    .andReturn().getResponse().getStatus());
            Future<Integer> f2 = pool.submit(() -> mockMvc.perform(post("/api/v1/me/orders")
                            .with(fixtures.asLearner(buyer2))
                            .header("Idempotency-Key", "t5-rev2-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(bodyBA))
                    .andReturn().getResponse().getStatus());

            assertThat(f1.get(30, TimeUnit.SECONDS)).isEqualTo(201);
            assertThat(f2.get(30, TimeUnit.SECONDS)).isEqualTo(201);
        }
    }

    @Test
    void createVersusExpiry() throws Exception {
        var buyer = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        var prodB = fixtures.insertOnSaleProduct("QDA", 150_000L, 2);
        var voucher = fixtures.createVoucher(
                "T5CVEX", DiscountType.AMOUNT, 50_000L, null,
                10, 5, false, PromotionScope.ALL, PromotionAudienceType.ALL);

        String rawOld = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-old-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, OrderRequestBodies.quotedSingle(
                                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), prodA.code(), voucher.getCode()))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        UUID oldOrderId = UUID.fromString(mapper.readTree(rawOld).path("order").path("id").asText());

        // Đánh dấu đơn cũ quá hạn với payment FAILED để OrderExpiryService có thể đóng ngay sang EXPIRED.
        jdbc.update("UPDATE commerce.purchase_order SET expires_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(1800)), oldOrderId);
        jdbc.update("UPDATE commerce.payment SET state = 'FAILED' WHERE order_id = ?", oldOrderId);

        String bodyNew = OrderRequestBodies.toJson(mapper, OrderRequestBodies.plainSingle(
                prodB.code(), 1, 150_000L, buyer.id()));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> createFuture = pool.submit(() -> {
                ready.countDown();
                start.await(15, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/v1/me/orders")
                                .with(fixtures.asLearner(buyer))
                                .header("Idempotency-Key", "t5-new-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bodyNew))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> expiryFuture = pool.submit(() -> {
                ready.countDown();
                start.await(15, TimeUnit.SECONDS);
                return orderExpiryService.expirePendingOrders();
            });

            assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(createFuture.get(30, TimeUnit.SECONDS)).isEqualTo(201);
            assertThat(expiryFuture.get(30, TimeUnit.SECONDS)).isGreaterThanOrEqualTo(0);
        }

        // Không deadlock, voucher chỉ được trả đúng 1 lần (used_count == 0), đơn cũ EXPIRED hoặc REPLACED, đúng 1 PENDING_PAYMENT.
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, oldOrderId))
                .isIn("EXPIRED", "REPLACED");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.purchase_order WHERE user_id = ? AND state = 'PENDING_PAYMENT'",
                Integer.class, buyer.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.promotion_redemption WHERE order_id = ? AND promotion_id = ?",
                String.class, oldOrderId, voucher.getId())).isEqualTo("RELEASED");
        assertThat(jdbc.queryForObject(
                "SELECT used_count FROM commerce.promotion WHERE id = ?", Integer.class, voucher.getId())).isZero();
    }

    @Test
    void replaceVersusIpn() throws Exception {
        var buyer = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        var prodB = fixtures.insertOnSaleProduct("QDA", 150_000L, 2);

        String rawOld = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-rip-old-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, OrderRequestBodies.plainSingle(
                                prodA.code(), 1, 200_000L, buyer.id()))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode oldOrder = mapper.readTree(rawOld).path("order");
        UUID oldOrderId = UUID.fromString(oldOrder.path("id").asText());
        String oldTxnRef = oldOrder.path("payments").get(0).path("txnRef").asText();

        String bodyNew = OrderRequestBodies.toJson(mapper, OrderRequestBodies.plainSingle(
                prodB.code(), 1, 150_000L, buyer.id()));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger createStatus = new AtomicInteger();
        UUID newOrderId;
        String newTxnRef;
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<MvcResult> replaceFuture = pool.submit(() -> {
                ready.countDown();
                start.await(15, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/v1/me/orders")
                                .with(fixtures.asLearner(buyer))
                                .header("Idempotency-Key", "t5-rip-new-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bodyNew))
                        .andReturn();
            });
            Future<String> ipnFuture = pool.submit(() -> {
                ready.countDown();
                start.await(15, TimeUnit.SECONDS);
                return callSignedIpn(oldTxnRef, 200_000L, "97001001");
            });

            assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            MvcResult createRes = replaceFuture.get(30, TimeUnit.SECONDS);
            createStatus.set(createRes.getResponse().getStatus());
            assertThat(createStatus.get()).isEqualTo(201);
            assertThat(ipnFuture.get(30, TimeUnit.SECONDS)).isEqualTo("00");

            JsonNode newOrder = mapper.readTree(createRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("order");
            newOrderId = UUID.fromString(newOrder.path("id").asText());
            newTxnRef = newOrder.path("payments").get(0).path("txnRef").asText();
        }

        // Không deadlock: đơn cũ thành FULFILLED, đơn mới đang PENDING_PAYMENT.
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, oldOrderId))
                .isEqualTo("FULFILLED");
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, newOrderId))
                .isEqualTo("PENDING_PAYMENT");

        // Nếu đơn cũ từng bị replaced_by_order_id = newOrderId, thanh toán tiếp đơn mới phải gắn DOUBLE_CHARGE_REPLACED_ORDER.
        UUID replacedBy = jdbc.queryForObject(
                "SELECT replaced_by_order_id FROM commerce.purchase_order WHERE id = ?", UUID.class, oldOrderId);
        if (newOrderId.equals(replacedBy)) {
            assertThat(callSignedIpn(newTxnRef, 150_000L, "97001002")).isEqualTo("00");
            assertThat(jdbc.queryForObject(
                    "SELECT review_reason FROM commerce.purchase_order WHERE id = ?", String.class, oldOrderId))
                    .isEqualTo("DOUBLE_CHARGE_REPLACED_ORDER");
        }
    }

    private String callSignedIpn(String txnRef, long amountVnd, String txnNo) throws Exception {
        Map<String, String> params = new TreeMap<>();
        params.put("vnp_Amount", Long.toString(amountVnd * 100L));
        params.put("vnp_BankCode", "NCB");
        params.put("vnp_CardType", "ATM");
        params.put("vnp_OrderInfo", "Thanh toan test");
        params.put("vnp_PayDate", "20261212100000");
        params.put("vnp_ResponseCode", "00");
        params.put("vnp_TmnCode", MockVnpayGateway.DEFAULT_MOCK_TMN_CODE);
        params.put("vnp_TransactionNo", txnNo);
        params.put("vnp_TransactionStatus", "00");
        params.put("vnp_TxnRef", txnRef);
        params.put("vnp_SecureHash", VnpaySigner.signPayParams(params, MockVnpayGateway.DEFAULT_MOCK_SECRET));
        MockHttpServletRequestBuilder req = get("/api/v1/public/payments/vnpay/ipn");
        params.forEach(req::param);
        String body = mockMvc.perform(req).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body).path("RspCode").asText();
    }
}
