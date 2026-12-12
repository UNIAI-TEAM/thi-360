package vn.unicom.thi360.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.pricing.PriceCalculator;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.OrderRequestBodies;

/**
 * AC-38 đồng thời (20 tài khoản tranh 1 lượt voucher cuối), cộng kiểm thử race khuyến mãi tự động (R1-15):
 * 1 đơn thành công, 19 đơn còn lại nhận 422 {@code VOUCHER_EXHAUSTED}, và {@code used_count == total_limit};
 * khuyến mãi tự động hết lượt giữa bước tính giá và giữ chỗ trả 409 {@code PRICE_CHANGED}.
 */
class OrderVoucherConcurrencyIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    @MockitoSpyBean
    private PriceCalculator priceCalculator;

    private CommerceTestFixtures fixtures;

    @BeforeEach
    void setUp() {
        reset(priceCalculator);
        fixtures = new CommerceTestFixtures(jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);
    }

    @AfterEach
    void tearDown() {
        reset(priceCalculator);
        fixtures.cleanup();
    }

    @Test
    void onlyOneLearnerClaimsLastVoucherSlotUnderConcurrentOrderCreation() throws Exception {
        int threads = 20;
        List<CommerceTestFixtures.LearnerAccount> buyers = new ArrayList<>(threads);
        for (int i = 0; i < threads; i++) {
            buyers.add(fixtures.createLearner());
        }
        var product = fixtures.insertOnSaleProduct("HSA", 200_000L, 3);
        var lastSlotVoucher = fixtures.createVoucher(
                "RACE1", DiscountType.AMOUNT, 50_000L, null,
                1, 1, false, PromotionScope.ALL, PromotionAudienceType.ALL);

        String sharedFp = OrderRequestBodies.fetchCartQuote(
                mockMvc, mapper, fixtures.asLearner(buyers.getFirst()),
                List.of(new vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest(product.code(), 1)),
                lastSlotVoucher.getCode()).path("quoteFingerprint").asText();

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<OrderAttemptResult> results = new ArrayList<>(threads);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<OrderAttemptResult>> futures = new ArrayList<>(threads);
            for (CommerceTestFixtures.LearnerAccount buyer : buyers) {
                futures.add(pool.submit(() -> submitOrder(
                        buyer, product.code(), lastSlotVoucher.getCode(), sharedFp, 150_000L, ready, start)));
            }
            assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<OrderAttemptResult> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
        }

        List<OrderAttemptResult> winners = results.stream().filter(r -> r.status() == 201).toList();
        List<OrderAttemptResult> losers = results.stream().filter(r -> r.status() != 201).toList();
        assertThat(winners).hasSize(1);
        assertThat(losers).hasSize(19).allSatisfy(r -> {
            assertThat(r.status()).isEqualTo(422);
            assertThat(r.code()).isEqualTo("VOUCHER_EXHAUSTED");
        });

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.purchase_order WHERE voucher_id = ?",
                Integer.class, lastSlotVoucher.getId())).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.promotion_redemption WHERE promotion_id = ? AND state = 'RESERVED'",
                Integer.class, lastSlotVoucher.getId())).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT used_count FROM commerce.promotion WHERE id = ?",
                Integer.class, lastSlotVoucher.getId())).isEqualTo(1);
    }

    @Test
    void concurrentSingleSlotAutoPromotionAcrossProductsReturns409PriceChangedToLosers() throws Exception {
        var buyer1 = fixtures.createLearner();
        var buyer2 = fixtures.createLearner();
        var product1 = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        var product2 = fixtures.insertOnSaleProduct("QDA", 200_000L, 2);
        var autoPromo = fixtures.createAutoPromotion(
                "Auto Race 1 Slot", DiscountType.AMOUNT, 50_000L, null,
                Instant.now().minusSeconds(600), Instant.now().plusSeconds(3600),
                1, PromotionScope.ALL);

        String fp1 = OrderRequestBodies.fetchCartQuote(
                mockMvc, mapper, fixtures.asLearner(buyer1),
                List.of(new vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest(product1.code(), 1)), null)
                .path("quoteFingerprint").asText();
        String fp2 = OrderRequestBodies.fetchCartQuote(
                mockMvc, mapper, fixtures.asLearner(buyer2),
                List.of(new vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest(product2.code(), 1)), null)
                .path("quoteFingerprint").asText();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<OrderAttemptResult> results = new ArrayList<>(2);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<OrderAttemptResult> f1 = pool.submit(() ->
                    submitOrder(buyer1, product1.code(), null, fp1, 150_000L, ready, start));
            Future<OrderAttemptResult> f2 = pool.submit(() ->
                    submitOrder(buyer2, product2.code(), null, fp2, 150_000L, ready, start));
            assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            results.add(f1.get(30, TimeUnit.SECONDS));
            results.add(f2.get(30, TimeUnit.SECONDS));
        }

        OrderAttemptResult winner = results.stream().filter(r -> r.status() == 201).findFirst().orElseThrow();
        OrderAttemptResult loser = results.stream().filter(r -> r.status() != 201).findFirst().orElseThrow();
        assertThat(winner.status()).isEqualTo(201);
        assertThat(loser.status()).isEqualTo(409);
        assertThat(loser.code()).isEqualTo("PRICE_CHANGED");
        assertThat(loser.quoteFinalPrice()).isEqualTo(200_000L);
        assertThat(jdbc.queryForObject(
                "SELECT used_count FROM commerce.promotion WHERE id = ?", Integer.class, autoPromo.getId()))
                .isEqualTo(1);
    }

    @Test
    void exhaustedAutoPromotionBetweenQuoteAndReserveReturns409PriceChangedWithFreshQuote() throws Exception {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 200_000L, 3);
        var autoPromo = fixtures.createAutoPromotion(
                "Auto TOCTOU", DiscountType.AMOUNT, 50_000L, null,
                Instant.now().minusSeconds(600), Instant.now().plusSeconds(3600),
                1, PromotionScope.ALL);

        String body = OrderRequestBodies.toJson(mapper, OrderRequestBodies.quotedSingle(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), product.code(), 150_000L));

        TransactionTemplate requiresNew = new TransactionTemplate(transactionManager);
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        AtomicBoolean exhaustedOnce = new AtomicBoolean(false);
        doAnswer(inv -> {
            Object calc = inv.callRealMethod();
            if (exhaustedOnce.compareAndSet(false, true)) {
                requiresNew.executeWithoutResult(st -> jdbc.update(
                        "UPDATE commerce.promotion SET used_count = 1 WHERE id = ?", autoPromo.getId()));
            }
            return calc;
        }).when(priceCalculator).quoteCart(any());

        mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "toctou-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRICE_CHANGED"))
                .andExpect(jsonPath("$.quote.totals.amountDueVnd").value(200_000L));

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.purchase_order WHERE user_id = ?", Integer.class, buyer.id()))
                .isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.promotion_redemption WHERE promotion_id = ?",
                Integer.class, autoPromo.getId())).isZero();
    }

    @Test
    void promotionDiscountReducedBetweenQuoteAndLockReturns409PriceChangedAndDoesNotCreateFreeOrder()
            throws Exception {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 200_000L, 3);
        var autoPromo = fixtures.createAutoPromotion(
                "Auto 100% Race", DiscountType.AMOUNT, 200_000L, null,
                Instant.now().minusSeconds(600), Instant.now().plusSeconds(3600),
                10, PromotionScope.ALL);

        String body = OrderRequestBodies.toJson(mapper, OrderRequestBodies.quotedSingle(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), product.code(), 0L));

        TransactionTemplate requiresNew = new TransactionTemplate(transactionManager);
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        CountDownLatch quoteCalculated = new CountDownLatch(1);
        CountDownLatch adminUpdated = new CountDownLatch(1);
        AtomicBoolean pausedOnce = new AtomicBoolean(false);

        doAnswer(inv -> {
            Object calc = inv.callRealMethod();
            if (pausedOnce.compareAndSet(false, true)) {
                quoteCalculated.countDown();
                assertThat(adminUpdated.await(15, TimeUnit.SECONDS)).isTrue();
            }
            return calc;
        }).when(priceCalculator).quoteCart(any());

        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<?> adminFuture = pool.submit(() -> {
                try {
                    assertThat(quoteCalculated.await(15, TimeUnit.SECONDS)).isTrue();
                    requiresNew.executeWithoutResult(st -> jdbc.update(
                            "UPDATE commerce.promotion SET discount_value = 50000, revision = revision + 1 WHERE id = ?",
                            autoPromo.getId()));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                } finally {
                    adminUpdated.countDown();
                }
            });

            mockMvc.perform(post("/api/v1/me/orders")
                            .with(fixtures.asLearner(buyer))
                            .header("Idempotency-Key", "race-free-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PRICE_CHANGED"))
                    .andExpect(jsonPath("$.quote.totals.amountDueVnd").value(150_000L));

            adminFuture.get(15, TimeUnit.SECONDS);
        }

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.purchase_order WHERE user_id = ?", Integer.class, buyer.id()))
                .isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.promotion_redemption WHERE promotion_id = ?",
                Integer.class, autoPromo.getId())).isZero();
    }

    @Test
    void pendingOrderReuseChecksLockedQuoteWhenPromotionChangesBetweenQuoteAndLock() throws Exception {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 200_000L, 3);
        var autoPromo = fixtures.createAutoPromotion(
                "Auto Reuse Race", DiscountType.AMOUNT, 50_000L, null,
                Instant.now().minusSeconds(600), Instant.now().plusSeconds(3600),
                10, PromotionScope.ALL);

        String initBody = OrderRequestBodies.toJson(mapper, OrderRequestBodies.quotedSingle(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), product.code(), 150_000L));
        String firstRaw = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "reuse-init-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(initBody))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID existingOrderId = UUID.fromString(mapper.readTree(firstRaw).path("order").path("id").asText());

        TransactionTemplate requiresNew = new TransactionTemplate(transactionManager);
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        CountDownLatch quoteCalculated = new CountDownLatch(1);
        CountDownLatch adminUpdated = new CountDownLatch(1);
        AtomicBoolean pausedOnce = new AtomicBoolean(false);

        doAnswer(inv -> {
            Object calc = inv.callRealMethod();
            if (pausedOnce.compareAndSet(false, true)) {
                quoteCalculated.countDown();
                assertThat(adminUpdated.await(15, TimeUnit.SECONDS)).isTrue();
            }
            return calc;
        }).when(priceCalculator).quoteCart(any());

        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<?> adminFuture = pool.submit(() -> {
                try {
                    assertThat(quoteCalculated.await(15, TimeUnit.SECONDS)).isTrue();
                    requiresNew.executeWithoutResult(st -> jdbc.update(
                            "UPDATE commerce.promotion SET discount_value = 20000, revision = revision + 1 WHERE id = ?",
                            autoPromo.getId()));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                } finally {
                    adminUpdated.countDown();
                }
            });

            mockMvc.perform(post("/api/v1/me/orders")
                            .with(fixtures.asLearner(buyer))
                            .header("Idempotency-Key", "reuse-race-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(initBody))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PRICE_CHANGED"))
                    .andExpect(jsonPath("$.quote.totals.amountDueVnd").value(180_000L));

            adminFuture.get(15, TimeUnit.SECONDS);
        }

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.payment WHERE order_id = ?", Integer.class, existingOrderId))
                .isEqualTo(1);
    }

    private OrderAttemptResult submitOrder(
            CommerceTestFixtures.LearnerAccount buyer,
            String productCode,
            String voucherCode,
            String quoteFingerprint,
            long expectedAmountDue,
            CountDownLatch ready,
            CountDownLatch start) throws Exception {
        String body = OrderRequestBodies.toJson(mapper, OrderRequestBodies.single(
                productCode, voucherCode, quoteFingerprint, expectedAmountDue, buyer.id()));
        ready.countDown();
        assertThat(start.await(15, TimeUnit.SECONDS)).isTrue();
        MockHttpServletResponse response = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "race-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn().getResponse();
        JsonNode root = mapper.readTree(response.getContentAsString());
        Long quoteFinalPrice = root.has("quote") ? root.path("quote").path("totals").path("amountDueVnd").asLong() : null;
        return new OrderAttemptResult(response.getStatus(), root.path("code").asText(null), quoteFinalPrice);
    }

    private record OrderAttemptResult(int status, String code, Long quoteFinalPrice) {
    }
}
