package vn.unicom.thi360.commerce.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.CartPricingResult;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.CartQuoteCommand;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.DiscountApplied;
import vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest;
import vn.unicom.thi360.commerce.pricing.cart.api.CartQuoteVoucher.VoucherState;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.Promotion;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudience;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.domain.PromotionStatus;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionAudienceRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.shared.ids.Ids;

/**
 * Verifies {@link PriceCalculator#quoteCart} excludes the learner's own pending order reservation from both
 * {@code total_limit} and {@code per_user_limit} (for both vouchers and automatic promotions).
 */
class PriceCalculatorIT extends AbstractIntegrationTest {

    @Autowired
    private PriceCalculator priceCalculator;

    @Autowired
    private PromotionRepository promotionRepository;

    @Autowired
    private PromotionAudienceRepository audienceRepository;

    @Autowired
    private PromotionRedemptionService redemptionService;

    @Autowired
    private JdbcTemplate jdbc;

    private final Set<UUID> createdPromotionIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdOrderIds = ConcurrentHashMap.newKeySet();
    private final Set<UUID> createdExamIds = ConcurrentHashMap.newKeySet();

    @AfterEach
    void cleanup() {
        for (UUID id : createdPromotionIds) {
            jdbc.update("DELETE FROM commerce.promotion_redemption WHERE promotion_id = ?", id);
            jdbc.update("DELETE FROM commerce.promotion WHERE id = ?", id);
        }
        createdPromotionIds.clear();
        for (UUID orderId : createdOrderIds) {
            CommerceTestFixtures.deleteStubOrder(jdbc, orderId);
        }
        createdOrderIds.clear();
        for (UUID examId : createdExamIds) {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE exam_id = ?", examId);
        }
        createdExamIds.clear();
    }

    @Test
    void ownPendingReservationIsExcluded() {
        Instant now = Instant.now();
        TestProduct product = insertOnSaleProduct(200_000L);
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        UUID orderA = stubOrder(userA, product.examId(), "DH-A-" + shortToken());

        // 1. Voucher with total_limit = 1, per_user_limit = 1, reserved by orderA of userA
        UUID voucherId = track(Ids.newId());
        String voucherCode = "OWN" + voucherId.toString().substring(0, 6).toUpperCase();
        promotionRepository.saveAndFlush(Promotion.voucher(
                voucherId, "Own Pending Voucher", null, voucherCode, DiscountType.AMOUNT, 40_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                1, 1, false, PromotionScope.ALL, PromotionAudienceType.ALL, PromotionStatus.ACTIVE,
                now, null, null));
        redemptionService.reserve(voucherId, userA, orderA, "DH-A", 40_000L);

        CartPricingResult ownQuote = quoteSingle(product.code(), userA, voucherCode, orderA, now);
        assertThat(ownQuote.discountApplied()).isEqualTo(DiscountApplied.VOUCHER_ONLY);
        assertThat(ownQuote.pricing().amountDueVnd()).isEqualTo(160_000L);
        assertThat(ownQuote.voucherState()).isEqualTo(VoucherState.APPLIED);
        assertThat(ownQuote.appliedVoucher()).isNotNull();
        assertThat(ownQuote.appliedVoucher().id()).isEqualTo(voucherId);

        assertThat(quoteSingle(product.code(), userA, voucherCode, null, now).voucherState())
                .isEqualTo(VoucherState.EXHAUSTED);
        assertThat(quoteSingle(product.code(), userB, voucherCode, null, now).voucherState())
                .isEqualTo(VoucherState.EXHAUSTED);

        // 2. Voucher with total_limit = 10, per_user_limit = 1, reserved by orderA of userA
        UUID perUserVoucherId = track(Ids.newId());
        String perUserCode = "USR" + perUserVoucherId.toString().substring(0, 6).toUpperCase();
        promotionRepository.saveAndFlush(Promotion.voucher(
                perUserVoucherId, "Per User Voucher", null, perUserCode, DiscountType.AMOUNT, 30_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                10, 1, false, PromotionScope.ALL, PromotionAudienceType.ALL, PromotionStatus.ACTIVE,
                now, null, null));
        redemptionService.reserve(perUserVoucherId, userA, orderA, "DH-A", 30_000L);

        CartPricingResult excludedUserLimit = quoteSingle(product.code(), userA, perUserCode, orderA, now);
        assertThat(excludedUserLimit.voucherState()).isEqualTo(VoucherState.APPLIED);
        assertThat(excludedUserLimit.pricing().amountDueVnd()).isEqualTo(170_000L);

        assertThat(quoteSingle(product.code(), userA, perUserCode, UUID.randomUUID(), now).voucherState())
                .isEqualTo(VoucherState.USER_LIMIT);

        // 3. Auto-promotion with total_limit = 1, reserved by orderA of userA
        UUID autoId = track(Ids.newId());
        promotionRepository.saveAndFlush(Promotion.auto(
                autoId, "Limited Auto", null, DiscountType.AMOUNT, 50_000L, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                1, null, PromotionScope.ALL, PromotionStatus.ACTIVE, now, null, null));
        redemptionService.reserve(autoId, userA, orderA, "DH-A", 50_000L);

        CartPricingResult autoWithOwnPending = quoteSingle(product.code(), userA, null, orderA, now);
        assertThat(autoWithOwnPending.singleAppliedAuto()).isNotNull();
        assertThat(autoWithOwnPending.singleAppliedAuto().id()).isEqualTo(autoId);
        assertThat(autoWithOwnPending.pricing().amountDueVnd()).isEqualTo(150_000L);

        CartPricingResult autoWithoutExcluded = quoteSingle(product.code(), userA, null, null, now);
        assertThat(autoWithoutExcluded.singleAppliedAuto()).isNull();
        assertThat(autoWithoutExcluded.pricing().amountDueVnd()).isEqualTo(200_000L);

        CartPricingResult autoForOtherUser = quoteSingle(product.code(), userB, null, null, now);
        assertThat(autoForOtherUser.singleAppliedAuto()).isNull();
        assertThat(autoForOtherUser.pricing().amountDueVnd()).isEqualTo(200_000L);

        // 4. Passing userA's pending orderA on a quote for userB (or anonymous user) does NOT unlock voucher or auto
        assertThat(quoteSingle(product.code(), userB, voucherCode, orderA, now).voucherState())
                .isEqualTo(VoucherState.EXHAUSTED);

        CartPricingResult autoOtherUserWithOrderA = quoteSingle(product.code(), userB, null, orderA, now);
        assertThat(autoOtherUserWithOrderA.singleAppliedAuto()).isNull();
        assertThat(autoOtherUserWithOrderA.pricing().amountDueVnd()).isEqualTo(200_000L);

        CartPricingResult autoAnonymousWithOrderA = quoteSingle(product.code(), null, null, orderA, now);
        assertThat(autoAnonymousWithOrderA.singleAppliedAuto()).isNull();
        assertThat(autoAnonymousWithOrderA.pricing().amountDueVnd()).isEqualTo(200_000L);
    }

    @Test
    void overLimitAutoPromotionIsNotQuotedForPendingOrder() {
        Instant now = Instant.now();
        TestProduct product = insertOnSaleProduct(200_000L);
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        UUID orderA = stubOrder(userA, product.examId(), "DH-A-" + shortToken());
        UUID orderB = stubOrder(userB, product.examId(), "DH-B-" + shortToken());

        UUID autoId = track(Ids.newId());
        promotionRepository.saveAndFlush(Promotion.auto(
                autoId, "Over Limit Auto", null, DiscountType.AMOUNT, 50_000L, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                1, null, PromotionScope.ALL, PromotionStatus.ACTIVE, now, null, null));

        redemptionService.reserve(autoId, userB, orderB, "DH-B", 50_000L);
        redemptionService.release(autoId, orderB);
        redemptionService.reserve(autoId, userA, orderA, "DH-A", 50_000L);
        redemptionService.reclaim(autoId, orderB);

        CartPricingResult quote = quoteSingle(product.code(), userA, null, orderA, now);
        assertThat(quote.singleAppliedAuto()).isNull();
        assertThat(quote.pricing().promotionVnd()).isZero();
        assertThat(quote.pricing().amountDueVnd()).isEqualTo(200_000L);
    }

    @Test
    void selectedClassVoucherForUnknownUserReturnsNotEligibleWithoutRollbackPoisoning() {
        Instant now = Instant.now();
        TestProduct product = insertOnSaleProduct(200_000L);
        UUID voucherId = track(Ids.newId());
        String code = "CLS" + voucherId.toString().substring(0, 6).toUpperCase();
        promotionRepository.saveAndFlush(Promotion.voucher(
                voucherId, "Class Only Voucher", null, code, DiscountType.AMOUNT, 25_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, false, PromotionScope.ALL, PromotionAudienceType.SELECTED, PromotionStatus.ACTIVE,
                now, null, null));
        audienceRepository.saveAndFlush(PromotionAudience.forClass(Ids.newId(), voucherId, UUID.randomUUID()));

        UUID unknownUser = UUID.randomUUID();
        CartPricingResult result = quoteSingle(product.code(), unknownUser, code, null, now);
        assertThat(result.voucherState()).isEqualTo(VoucherState.NOT_ELIGIBLE);
        assertThat(result.pricing().amountDueVnd()).isEqualTo(200_000L);
    }

    private CartPricingResult quoteSingle(
            String productCode, UUID userId, String voucherCode, UUID excludedPendingOrderId, Instant now) {
        return priceCalculator.quoteCart(new CartQuoteCommand(
                userId, List.of(new CartLineRequest(productCode, 1)), voucherCode, excludedPendingOrderId, null, now));
    }

    private TestProduct insertOnSaleProduct(long listPriceVnd) {
        UUID examId = UUID.randomUUID();
        String code = "PC" + shortToken();
        jdbc.update("""
                INSERT INTO commerce.storefront_product
                    (id, exam_id, code, code_normalized, version_no, sale_state, name, search_text,
                     kind_code, scope, question_count, question_count_max, duration_minutes, duration_minutes_max,
                     build_mode, list_price_vnd, attempts_granted, card, detail, projection_hash, published_at, updated_at)
                VALUES (?, ?, ?, ?, 1, 'ON_SALE', ?, ?, 'HSA', 'FULL', 50, 50, 75, 75, 'STANDARD', ?, 3,
                        '{}'::jsonb, '{}'::jsonb, 'test', now(), now())
                """, UUID.randomUUID(), examId, code, code.toLowerCase(), "Exam " + code,
                ("exam " + code).toLowerCase(), listPriceVnd);
        createdExamIds.add(examId);
        return new TestProduct(examId, code);
    }

    private UUID track(UUID id) {
        createdPromotionIds.add(id);
        return id;
    }

    private UUID stubOrder(UUID userId, UUID examId, String orderCode) {
        UUID orderId = Ids.newId();
        CommerceTestFixtures.insertMinimalStubOrder(jdbc, orderId, userId, examId, orderCode);
        createdOrderIds.add(orderId);
        return orderId;
    }

    private static String shortToken() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }

    private record TestProduct(UUID examId, String code) {
    }
}
