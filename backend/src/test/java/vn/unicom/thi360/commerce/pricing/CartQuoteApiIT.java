package vn.unicom.thi360.commerce.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.Promotion;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudience;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScopeItem;
import vn.unicom.thi360.commerce.promotion.domain.PromotionStatus;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionAudienceRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionScopeItemRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.TestSecurity.SimulatedPrincipal;

/**
 * Integration tests for {@code POST /api/v1/me/cart-quote} covering T4 AC-1 through AC-8.
 */
@TestPropertySource(properties = "thi360.commerce.vnpay-min-amount=10000")
class CartQuoteApiIT extends AbstractIntegrationTest {

    private static final String CART_QUOTE_PATH = "/api/v1/me/cart-quote";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private PromotionScopeItemRepository scopeItemRepository;
    @Autowired private PromotionAudienceRepository audienceRepository;
    @Autowired private PromotionRedemptionService redemptionService;
    @Autowired private StringRedisTemplate redisTemplate;

    private final List<UUID> userIds = new ArrayList<>();
    private final List<UUID> examIds = new ArrayList<>();
    private final List<UUID> bundleIds = new ArrayList<>();
    private final List<UUID> promotionIds = new ArrayList<>();
    private final List<UUID> orderIds = new ArrayList<>();
    private final List<UUID> classIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID userId : userIds) {
            redisTemplate.delete(VoucherQuoteRateLimiter.KEY_PREFIX + userId);
        }
        for (UUID promoId : promotionIds) {
            jdbc.update("DELETE FROM commerce.promotion_redemption WHERE promotion_id = ?", promoId);
            jdbc.update("DELETE FROM commerce.promotion_audience WHERE promotion_id = ?", promoId);
            jdbc.update("DELETE FROM commerce.promotion_scope_item WHERE promotion_id = ?", promoId);
            jdbc.update("DELETE FROM commerce.promotion WHERE id = ?", promoId);
        }
        promotionIds.clear();
        for (UUID orderId : orderIds) {
            CommerceTestFixtures.deleteStubOrder(jdbc, orderId);
        }
        orderIds.clear();
        for (UUID examId : examIds) {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE exam_id = ?", examId);
        }
        examIds.clear();
        for (UUID bundleId : bundleIds) {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE bundle_id = ?", bundleId);
            jdbc.update("DELETE FROM commerce.bundle WHERE id = ?", bundleId);
        }
        bundleIds.clear();
        for (UUID classId : classIds) {
            jdbc.update("DELETE FROM classroom.class_member WHERE class_id = ?", classId);
            jdbc.update("DELETE FROM classroom.class_room WHERE id = ?", classId);
        }
        classIds.clear();
        for (UUID userId : userIds) {
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
        }
        userIds.clear();
    }

    @Test
    void mixedCart() throws Exception {
        UUID userId = createLearner();
        TestProduct examA = insertOnSaleExam("HSA", 100_000L, 2, 1);
        TestProduct bundleB = insertOnSaleBundle("HSA", 300_000L, 1, 1);

        Promotion auto20 = saveAuto("Auto A 20%", DiscountType.PERCENT, 20, null, null,
                Instant.now().minus(1, ChronoUnit.HOURS), Instant.now().plus(1, ChronoUnit.DAYS),
                null, PromotionScope.EXAM, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), auto20.getId(), examA.examId()));

        mockMvc.perform(post(CART_QUOTE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cartBody(List.of(line(examA.code(), 2), line(bundleB.code(), 1)), null)))
                .andExpect(status().isUnauthorized());

        JsonNode res = quoteSuccess(userId, List.of(line(examA.code(), 2), line(bundleB.code(), 1)), null);
        assertThat(res.path("purchasable").asBoolean()).isTrue();
        assertThat(res.path("quoteFingerprint").asText()).isNotBlank();
        assertThat(res.path("voucher").isNull()).isTrue();

        assertThat(res.path("totals").path("listVnd").asLong()).isEqualTo(500_000L);
        assertThat(res.path("totals").path("promotionVnd").asLong()).isEqualTo(40_000L);
        assertThat(res.path("totals").path("voucherVnd").asLong()).isZero();
        assertThat(res.path("totals").path("amountDueVnd").asLong()).isEqualTo(460_000L);

        JsonNode lineA = res.path("lines").get(0);
        assertThat(lineA.path("position").asInt()).isEqualTo(1);
        assertThat(lineA.path("code").asText()).isEqualTo(examA.code());
        assertThat(lineA.path("productType").asText()).isEqualTo("EXAM");
        assertThat(lineA.path("quantity").asInt()).isEqualTo(2);
        assertThat(lineA.path("attemptsPerUnit").asInt()).isEqualTo(2);
        assertThat(lineA.path("status").asText()).isEqualTo("AVAILABLE");
        assertThat(lineA.path("lineTotalVnd").asLong()).isEqualTo(160_000L);
        assertThat(lineA.path("units")).hasSize(2);
        assertThat(lineA.path("units").get(0).path("amountDueVnd").asLong()).isEqualTo(80_000L);
        assertThat(lineA.path("units").get(0).path("promotion").path("id").asText()).isEqualTo(auto20.getId().toString());
        assertThat(lineA.path("units").get(0).path("promotion").path("name").asText()).isEqualTo("Auto A 20%");
        assertThat(lineA.path("units").get(0).path("promotion").path("discountVnd").asLong()).isEqualTo(20_000L);
        assertThat(lineA.path("groups")).hasSize(1);
        assertThat(lineA.path("groups").get(0).path("count").asInt()).isEqualTo(2);
        assertThat(lineA.path("groups").get(0).path("listPriceVnd").asLong()).isEqualTo(100_000L);
        assertThat(lineA.path("groups").get(0).path("promotionId").asText()).isEqualTo(auto20.getId().toString());
        assertThat(lineA.path("groups").get(0).path("priceAfterPromotionVnd").asLong()).isEqualTo(80_000L);

        JsonNode lineB = res.path("lines").get(1);
        assertThat(lineB.path("position").asInt()).isEqualTo(2);
        assertThat(lineB.path("productType").asText()).isEqualTo("BUNDLE");
        assertThat(lineB.path("status").asText()).isEqualTo("AVAILABLE");
        assertThat(lineB.path("lineTotalVnd").asLong()).isEqualTo(300_000L);
    }

    @Test
    void unavailableLine() throws Exception {
        UUID userId = createLearner();
        TestProduct activeExam = insertOnSaleExam("HSA", 100_000L, 2, 1);
        TestProduct discontinuedExam = insertExam("HSA", "DISCONTINUED", 120_000L, 2, 1);

        JsonNode res = quoteSuccess(userId, List.of(
                line(activeExam.code(), 1),
                line(discontinuedExam.code(), 2),
                line("UNKNOWN-CODE", 1)), null);

        assertThat(res.path("purchasable").asBoolean()).isFalse();
        assertThat(res.path("totals").path("listVnd").asLong()).isEqualTo(100_000L);
        assertThat(res.path("totals").path("amountDueVnd").asLong()).isEqualTo(100_000L);

        assertThat(res.path("lines").get(0).path("status").asText()).isEqualTo("AVAILABLE");
        assertThat(res.path("lines").get(0).path("lineTotalVnd").asLong()).isEqualTo(100_000L);

        JsonNode lineDiscontinued = res.path("lines").get(1);
        assertThat(lineDiscontinued.path("status").asText()).isEqualTo("UNAVAILABLE");
        assertThat(lineDiscontinued.path("units")).isEmpty();
        assertThat(lineDiscontinued.path("groups")).isEmpty();
        assertThat(lineDiscontinued.path("lineTotalVnd").asLong()).isZero();

        JsonNode lineUnknown = res.path("lines").get(2);
        assertThat(lineUnknown.path("status").asText()).isEqualTo("UNAVAILABLE");
        assertThat(lineUnknown.path("code").asText()).isEqualTo("UNKNOWN-CODE");
        assertThat(lineUnknown.path("units")).isEmpty();
        assertThat(lineUnknown.path("lineTotalVnd").asLong()).isZero();
    }

    @Test
    void fingerprintChangesWithPromotions() throws Exception {
        UUID userId = createLearner();
        TestProduct examA = insertOnSaleExam("HSA", 100_000L, 2, 1);
        TestProduct bundleB = insertOnSaleBundle("HSA", 300_000L, 1, 1);
        Instant now = Instant.now();

        Promotion autoA = saveAuto("Auto A 20%", DiscountType.PERCENT, 20, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, PromotionScope.EXAM, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), autoA.getId(), examA.examId()));

        List<Map<String, Object>> lines = List.of(line(examA.code(), 2), line(bundleB.code(), 1));
        JsonNode quote1 = quoteSuccess(userId, lines, null);
        assertThat(quote1.path("totals").path("amountDueVnd").asLong()).isEqualTo(460_000L);
        String fp1 = quote1.path("quoteFingerprint").asText();

        // ĐT 9: A drops from 20% to 10% (-20k), B gains -20k -> total stays 460_000 but fingerprint must change.
        jdbc.update("UPDATE commerce.promotion SET discount_value = 10 WHERE id = ?", autoA.getId());
        Promotion autoB = saveAuto("Auto B 20k", DiscountType.AMOUNT, 20_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, PromotionScope.BUNDLE, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forBundle(Ids.newId(), autoB.getId(), bundleB.bundleId()));

        JsonNode quote2 = quoteSuccess(userId, lines, null);
        assertThat(quote2.path("totals").path("amountDueVnd").asLong()).isEqualTo(460_000L);
        String fp2 = quote2.path("quoteFingerprint").asText();
        assertThat(fp2).isNotEqualTo(fp1);

        JsonNode quote3 = quoteSuccess(userId, lines, null);
        assertThat(quote3.path("quoteFingerprint").asText()).isEqualTo(fp2);
    }

    @Test
    void rejectsInvalidCart() throws Exception {
        UUID userId = createLearner();
        TestProduct examA = insertOnSaleExam("HSA", 100_000L, 1, 1);

        assertCartInvalid(userId, List.of());

        List<Map<String, Object>> twentyOneLines = new ArrayList<>();
        for (int i = 1; i <= 21; i++) {
            twentyOneLines.add(line("CODE-" + i, 1));
        }
        assertCartInvalid(userId, twentyOneLines);

        assertCartInvalid(userId, List.of(line(examA.code(), 1), line(" " + examA.code().toLowerCase() + " ", 2)));
        assertCartInvalid(userId, List.of(line(examA.code(), 0)));
        assertCartInvalid(userId, List.of(line(examA.code(), 11)));
    }

    @Test
    void specCases() throws Exception {
        Instant now = Instant.now();
        UUID user1 = createLearner();
        UUID user2 = createLearner();
        UUID user3 = createLearner();

        // Context ĐT 7: A = 100k exam with 20% auto; B = 300k bundle (no auto)
        TestProduct examA = insertOnSaleExam("HSA", 100_000L, 2, 1);
        TestProduct bundleB = insertOnSaleBundle("HSA", 300_000L, 1, 1);
        Promotion autoA = saveAuto("Auto A 20%", DiscountType.PERCENT, 20, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, PromotionScope.EXAM, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), autoA.getId(), examA.examId()));

        List<Map<String, Object>> cartAc7 = List.of(line(examA.code(), 2), line(bundleB.code(), 1));

        // ĐT 19: AMOUNT 50k, scope EXAM = A, combinable (does NOT match bundle B)
        Promotion v19 = saveVoucher("DT19" + shortToken(), DiscountType.AMOUNT, 50_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, true, PromotionScope.EXAM, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), v19.getId(), examA.examId()));
        JsonNode q19 = quoteSuccess(user1, cartAc7, v19.getCode());
        assertThat(q19.path("voucher").path("state").asText()).isEqualTo("APPLIED");
        assertThat(q19.path("voucher").path("discountVnd").asLong()).isEqualTo(50_000L);
        assertThat(q19.path("totals").path("amountDueVnd").asLong()).isEqualTo(410_000L);
        assertThat(q19.path("lines").get(1).path("units").get(0).path("voucherShareVnd").asLong()).isZero();
        JsonNode q19BundleOnly = quoteSuccess(user3, List.of(line(bundleB.code(), 1)), v19.getCode());
        assertThat(q19BundleOnly.path("voucher").path("state").asText()).isEqualTo("NOT_APPLICABLE");
        assertThat(q19BundleOnly.path("totals").path("amountDueVnd").asLong()).isEqualTo(300_000L);

        // ĐT 20: PERCENT 20%, max 100k, minSubtotal 200k, ALL, combinable
        Promotion v20 = saveVoucher("DT20" + shortToken(), DiscountType.PERCENT, 20, 100_000L, 200_000L,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, true, PromotionScope.ALL, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        JsonNode q20Short = quoteSuccess(user1, List.of(line(examA.code(), 1)), v20.getCode());
        assertThat(q20Short.path("voucher").path("state").asText()).isEqualTo("MIN_SUBTOTAL");
        assertThat(q20Short.path("voucher").path("shortfallVnd").asLong()).isEqualTo(120_000L);
        assertThat(q20Short.path("voucher").path("discountVnd").asLong()).isZero();
        assertThat(q20Short.path("totals").path("amountDueVnd").asLong()).isEqualTo(80_000L);

        JsonNode q20Mid = quoteSuccess(user1, cartAc7, v20.getCode());
        assertThat(q20Mid.path("voucher").path("state").asText()).isEqualTo("APPLIED");
        assertThat(q20Mid.path("voucher").path("discountVnd").asLong()).isEqualTo(92_000L);
        assertThat(q20Mid.path("totals").path("amountDueVnd").asLong()).isEqualTo(368_000L);

        JsonNode q20Cap = quoteSuccess(user1, List.of(line(examA.code(), 2), line(bundleB.code(), 2)), v20.getCode());
        assertThat(q20Cap.path("voucher").path("state").asText()).isEqualTo("APPLIED");
        assertThat(q20Cap.path("voucher").path("discountVnd").asLong()).isEqualTo(100_000L);
        assertThat(q20Cap.path("totals").path("amountDueVnd").asLong()).isEqualTo(660_000L);

        // ĐT 21: PERCENT 50%, ALL, non-combinable -> M wins (250k vs K 310k)
        Promotion v21 = saveVoucher("DT21" + shortToken(), DiscountType.PERCENT, 50, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, false, PromotionScope.ALL, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        JsonNode q21 = quoteSuccess(user1, cartAc7, v21.getCode());
        assertThat(q21.path("voucher").path("state").asText()).isEqualTo("APPLIED");
        assertThat(q21.path("totals").path("promotionVnd").asLong()).isZero();
        assertThat(q21.path("totals").path("voucherVnd").asLong()).isEqualTo(250_000L);
        assertThat(q21.path("totals").path("amountDueVnd").asLong()).isEqualTo(250_000L);

        // ĐT 22: PERCENT 10%, scope EXAM = A, non-combinable -> NOT_BETTER (K 460k vs M 480k)
        Promotion v22 = saveVoucher("DT22" + shortToken(), DiscountType.PERCENT, 10, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, false, PromotionScope.EXAM, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), v22.getId(), examA.examId()));
        JsonNode q22 = quoteSuccess(user1, cartAc7, v22.getCode());
        assertThat(q22.path("voucher").path("state").asText()).isEqualTo("NOT_BETTER");
        assertThat(q22.path("voucher").path("discountVnd").asLong()).isZero();
        assertThat(q22.path("totals").path("amountDueVnd").asLong()).isEqualTo(460_000L);

        // ĐT 23: PERCENT 10%, ALL, non-combinable, minSubtotal 400k -> K wins (430k vs M 450k), APPLIED
        Promotion v23 = saveVoucher("DT23" + shortToken(), DiscountType.PERCENT, 10, null, 400_000L,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, false, PromotionScope.ALL, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        JsonNode q23 = quoteSuccess(user1, cartAc7, v23.getCode());
        assertThat(q23.path("voucher").path("state").asText()).isEqualTo("APPLIED");
        assertThat(q23.path("totals").path("promotionVnd").asLong()).isEqualTo(40_000L);
        assertThat(q23.path("totals").path("voucherVnd").asLong()).isEqualTo(30_000L);
        assertThat(q23.path("totals").path("amountDueVnd").asLong()).isEqualTo(430_000L);

        // ĐT 24: Exam E 50k no auto, 20% non-combinable -> tie picks K, APPLIED 40k
        TestProduct examE = insertOnSaleExam("QDA", 50_000L, 1, 1);
        Promotion v24 = saveVoucher("DT24" + shortToken(), DiscountType.PERCENT, 20, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, false, PromotionScope.ALL, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        JsonNode q24 = quoteSuccess(user1, List.of(line(examE.code(), 1)), v24.getCode());
        assertThat(q24.path("voucher").path("state").asText()).isEqualTo("APPLIED");
        assertThat(q24.path("totals").path("voucherVnd").asLong()).isEqualTo(10_000L);
        assertThat(q24.path("totals").path("amountDueVnd").asLong()).isEqualTo(40_000L);

        // ĐT 25: scope BUNDLE = D on cart without D -> NOT_APPLICABLE, totals equal no-voucher quote
        TestProduct bundleD = insertOnSaleBundle("QDA", 200_000L, 1, 1);
        Promotion v25 = saveVoucher("DT25" + shortToken(), DiscountType.AMOUNT, 50_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, true, PromotionScope.BUNDLE, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forBundle(Ids.newId(), v25.getId(), bundleD.bundleId()));
        JsonNode q25 = quoteSuccess(user2, cartAc7, v25.getCode());
        assertThat(q25.path("voucher").path("state").asText()).isEqualTo("NOT_APPLICABLE");
        assertThat(q25.path("voucher").path("discountVnd").asLong()).isZero();
        assertThat(q25.path("totals").path("amountDueVnd").asLong()).isEqualTo(460_000L);

        // ĐT 27: F = 15k (minAmount = 10k)
        TestProduct examF = insertOnSaleExam("BCA", 15_000L, 1, 1);
        Promotion v27a = saveVoucher("DT27A" + shortToken(), DiscountType.AMOUNT, 6_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, false, PromotionScope.EXAM, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), v27a.getId(), examF.examId()));
        JsonNode q27a = quoteSuccess(user2, List.of(line(examF.code(), 1)), v27a.getCode());
        assertThat(q27a.path("voucher").path("state").asText()).isEqualTo("APPLIED");
        assertThat(q27a.path("totals").path("voucherVnd").asLong()).isEqualTo(5_000L);
        assertThat(q27a.path("totals").path("amountDueVnd").asLong()).isEqualTo(10_000L);

        Promotion v27b = saveVoucher("DT27B" + shortToken(), DiscountType.PERCENT, 100, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, false, PromotionScope.EXAM, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), v27b.getId(), examF.examId()));
        JsonNode q27b = quoteSuccess(user2, List.of(line(examF.code(), 1)), v27b.getCode());
        assertThat(q27b.path("voucher").path("state").asText()).isEqualTo("APPLIED");
        assertThat(q27b.path("totals").path("amountDueVnd").asLong()).isZero();

        Promotion v27c = saveVoucher("DT27C" + shortToken(), DiscountType.AMOUNT, 15_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, false, PromotionScope.EXAM, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), v27c.getId(), examF.examId()));
        JsonNode q27c = quoteSuccess(user2, List.of(line(examF.code(), 1)), v27c.getCode());
        assertThat(q27c.path("voucher").path("state").asText()).isEqualTo("APPLIED");
        assertThat(q27c.path("totals").path("amountDueVnd").asLong()).isZero();

        Promotion v27d = saveVoucher("DT27D" + shortToken(), DiscountType.AMOUNT, 14_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, false, PromotionScope.EXAM, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), v27d.getId(), examF.examId()));
        JsonNode q27d = quoteSuccess(user2, List.of(line(examF.code(), 1)), v27d.getCode());
        assertThat(q27d.path("voucher").path("state").asText()).isEqualTo("APPLIED");
        assertThat(q27d.path("totals").path("voucherVnd").asLong()).isEqualTo(5_000L);
        assertThat(q27d.path("totals").path("amountDueVnd").asLong()).isEqualTo(10_000L);

        // ĐT 28: A' 10k no auto + B' 20k with 80% auto (clamped to 10k), voucher 10k only on A' -> total 10k
        TestProduct examA2 = insertOnSaleExam("SPT", 10_000L, 1, 1);
        TestProduct examB2 = insertOnSaleExam("SPT", 20_000L, 1, 1);
        Promotion autoB2 = saveAuto("Auto B' 80%", DiscountType.PERCENT, 80, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, PromotionScope.EXAM, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), autoB2.getId(), examB2.examId()));
        Promotion v28 = saveVoucher("DT28" + shortToken(), DiscountType.AMOUNT, 10_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, true, PromotionScope.EXAM, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), v28.getId(), examA2.examId()));
        JsonNode q28 = quoteSuccess(user2, List.of(line(examA2.code(), 1), line(examB2.code(), 1)), v28.getCode());
        assertThat(q28.path("totals").path("amountDueVnd").asLong()).isEqualTo(10_000L);
        assertThat(q28.path("lines").get(0).path("units").get(0).path("amountDueVnd").asLong()).isZero();
        assertThat(q28.path("lines").get(1).path("units").get(0).path("amountDueVnd").asLong()).isEqualTo(10_000L);

        // ĐT 28a: product H 5k below floor 10k
        TestProduct examH = insertOnSaleExam("SPT", 5_000L, 1, 1);
        assertThat(quoteSuccess(user3, List.of(line(examH.code(), 1)), null)
                .path("totals").path("amountDueVnd").asLong()).isEqualTo(5_000L);
        Promotion v28aSmall = saveVoucher("DT28AS" + shortToken(), DiscountType.AMOUNT, 1_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, false, PromotionScope.EXAM, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), v28aSmall.getId(), examH.examId()));
        JsonNode q28aSmall = quoteSuccess(user3, List.of(line(examH.code(), 1)), v28aSmall.getCode());
        assertThat(q28aSmall.path("voucher").path("state").asText()).isEqualTo("NOT_BETTER");
        assertThat(q28aSmall.path("totals").path("amountDueVnd").asLong()).isEqualTo(5_000L);

        Promotion v28aFull = saveVoucher("DT28AF" + shortToken(), DiscountType.PERCENT, 100, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, false, PromotionScope.EXAM, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), v28aFull.getId(), examH.examId()));
        JsonNode q28aFull = quoteSuccess(user3, List.of(line(examH.code(), 1)), v28aFull.getCode());
        assertThat(q28aFull.path("voucher").path("state").asText()).isEqualTo("APPLIED");
        assertThat(q28aFull.path("totals").path("amountDueVnd").asLong()).isZero();

        // ĐT 28b: Deal 100% ALL per_user_limit = 1 follows line order
        TestProduct examP1 = insertOnSaleExam("HSA", 50_000L, 1, 1);
        TestProduct examP2 = insertOnSaleExam("HSA", 100_000L, 1, 1);
        saveAuto("Deal 100% Limit 1", DiscountType.PERCENT, 100, null, 1,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, PromotionScope.ALL, PromotionStatus.ACTIVE);
        JsonNode order1 = quoteSuccess(user3, List.of(line(examP1.code(), 1), line(examP2.code(), 1)), null);
        assertThat(order1.path("lines").get(0).path("lineTotalVnd").asLong()).isZero();
        assertThat(order1.path("lines").get(1).path("lineTotalVnd").asLong()).isEqualTo(100_000L);
        assertThat(order1.path("totals").path("amountDueVnd").asLong()).isEqualTo(100_000L);

        JsonNode order2 = quoteSuccess(user3, List.of(line(examP2.code(), 1), line(examP1.code(), 1)), null);
        assertThat(order2.path("lines").get(0).path("lineTotalVnd").asLong()).isZero();
        assertThat(order2.path("lines").get(1).path("lineTotalVnd").asLong()).isEqualTo(50_000L);
        assertThat(order2.path("totals").path("amountDueVnd").asLong()).isEqualTo(50_000L);
    }

    @Test
    void voucherStates() throws Exception {
        Instant now = Instant.now();
        UUID user1 = createLearner();
        UUID user2 = createLearner();
        TestProduct examA = insertOnSaleExam("HSA", 100_000L, 1, 1);
        TestProduct examOther = insertOnSaleExam("QDA", 100_000L, 1, 1);

        Promotion auto20 = saveAuto("Auto 20k", DiscountType.AMOUNT, 20_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, PromotionScope.EXAM, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), auto20.getId(), examA.examId()));

        List<Map<String, Object>> cart = List.of(line(examA.code(), 1));
        JsonNode baseline = quoteSuccess(user1, cart, null);
        assertThat(baseline.path("totals").path("amountDueVnd").asLong()).isEqualTo(80_000L);

        // 1. APPLIED
        Promotion appliedV = saveVoucher("STAPP" + shortToken(), DiscountType.AMOUNT, 10_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, true, PromotionScope.ALL, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        JsonNode qApplied = quoteSuccess(user1, cart, appliedV.getCode());
        assertThat(qApplied.path("voucher").path("state").asText()).isEqualTo("APPLIED");
        assertThat(qApplied.path("voucher").path("discountVnd").asLong()).isEqualTo(10_000L);
        assertThat(qApplied.path("totals").path("amountDueVnd").asLong()).isEqualTo(70_000L);

        // 2. NOT_BETTER
        Promotion notBetterV = saveVoucher("STNB" + shortToken(), DiscountType.AMOUNT, 15_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, false, PromotionScope.ALL, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        assertNonAppliedVoucher(user1, cart, notBetterV.getCode(), "NOT_BETTER", baseline, null);

        // 3. INVALID (unknown + stopped)
        assertNonAppliedVoucher(user1, cart, "NO-SUCH-VOUCHER", "INVALID", baseline, null);
        Promotion stoppedV = saveVoucher("STSTP" + shortToken(), DiscountType.AMOUNT, 10_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, true, PromotionScope.ALL, PromotionAudienceType.ALL, PromotionStatus.STOPPED);
        assertNonAppliedVoucher(user1, cart, stoppedV.getCode(), "INVALID", baseline, null);

        // 4. EXPIRED (also below min_eligible_subtotal_vnd -> precedence must return EXPIRED, not MIN_SUBTOTAL)
        Promotion expiredAndMin = saveVoucher("STEXP" + shortToken(), DiscountType.AMOUNT, 10_000L, null, 500_000L,
                now.minus(2, ChronoUnit.DAYS), now.minus(1, ChronoUnit.MINUTES),
                null, null, true, PromotionScope.ALL, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        assertNonAppliedVoucher(user1, cart, expiredAndMin.getCode(), "EXPIRED", baseline, null);

        // 5. EXHAUSTED (also out-of-scope -> precedence must return EXHAUSTED)
        Promotion exhaustedV = saveVoucher("STEXH" + shortToken(), DiscountType.AMOUNT, 10_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                1, null, true, PromotionScope.EXAM, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), exhaustedV.getId(), examOther.examId()));
        UUID otherOrder = stubOrder(user2, examOther.examId(), OrderState.FULFILLED);
        redemptionService.reserve(exhaustedV.getId(), user2, otherOrder, "DH-EXH", 10_000L);
        assertNonAppliedVoucher(user1, cart, exhaustedV.getCode(), "EXHAUSTED", baseline, null);

        // 6. USER_LIMIT
        Promotion userLimitV = saveVoucher("STUSR" + shortToken(), DiscountType.AMOUNT, 10_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                10, 1, true, PromotionScope.ALL, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        UUID user1Order = stubOrder(user1, examA.examId(), OrderState.FULFILLED);
        redemptionService.reserve(userLimitV.getId(), user1, user1Order, "DH-ULIM", 10_000L);
        redemptionService.confirm(userLimitV.getId(), user1Order);
        assertNonAppliedVoucher(user1, cart, userLimitV.getCode(), "USER_LIMIT", baseline, null);

        // 7. NOT_APPLICABLE (also NOT_ELIGIBLE -> precedence must return NOT_APPLICABLE)
        Promotion notApplicableV = saveVoucher("STNAP" + shortToken(), DiscountType.AMOUNT, 10_000L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, true, PromotionScope.EXAM, PromotionAudienceType.SELECTED, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), notApplicableV.getId(), examOther.examId()));
        audienceRepository.saveAndFlush(PromotionAudience.forUser(Ids.newId(), notApplicableV.getId(), user2));
        assertNonAppliedVoucher(user2, cart, notApplicableV.getCode(), "NOT_APPLICABLE", baseline, null);

        // 8. NOT_ELIGIBLE (also below minSubtotal -> precedence must return NOT_ELIGIBLE)
        Promotion notEligibleV = saveVoucher("STNEL" + shortToken(), DiscountType.AMOUNT, 10_000L, null, 500_000L,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, true, PromotionScope.ALL, PromotionAudienceType.SELECTED, PromotionStatus.ACTIVE);
        audienceRepository.saveAndFlush(PromotionAudience.forUser(Ids.newId(), notEligibleV.getId(), user1));
        assertNonAppliedVoucher(user2, cart, notEligibleV.getCode(), "NOT_ELIGIBLE", baseline, null);

        // 9. MIN_SUBTOTAL
        Promotion minSubtotalV = saveVoucher("STMIN" + shortToken(), DiscountType.AMOUNT, 10_000L, null, 200_000L,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, true, PromotionScope.ALL, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        assertNonAppliedVoucher(user2, cart, minSubtotalV.getCode(), "MIN_SUBTOTAL", baseline, 120_000L);
    }

    @Test
    void minimumPaymentFloorRaisesToMinimum() throws Exception {
        UUID userId = createLearner();
        TestProduct product = insertOnSaleExam("HSA", 15_000L, 1, 1);
        Instant now = Instant.now();

        Promotion subMinVoucher = saveVoucher("FLR10K" + shortToken(), DiscountType.AMOUNT, 5_001L, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, null, false, PromotionScope.EXAM, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), subMinVoucher.getId(), product.examId()));

        JsonNode res = quoteSuccess(userId, List.of(line(product.code(), 1)), subMinVoucher.getCode());
        assertThat(res.path("voucher").path("state").asText()).isEqualTo("APPLIED");
        assertThat(res.path("voucher").path("discountVnd").asLong()).isEqualTo(5_000L);
        assertThat(res.path("totals").path("voucherVnd").asLong()).isEqualTo(5_000L);
        assertThat(res.path("totals").path("amountDueVnd").asLong()).isEqualTo(10_000L);
    }

    @Test
    void autoPerUserLimitByUnits() throws Exception {
        Instant now = Instant.now();
        UUID learner1 = createLearner();
        UUID learner2 = createLearner();
        TestProduct examG = insertOnSaleExam("HSA", 50_000L, 1, 1);
        TestProduct examUnlimited = insertOnSaleExam("QDA", 100_000L, 1, 1);

        // ĐT 64: deal 100% per_user_limit = 1 -> G x 3 gives 1 x 0 + 2 x 50k = 100k
        Promotion deal = saveAuto("Deal G 100%", DiscountType.PERCENT, 100, null, 1,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, PromotionScope.EXAM, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), deal.getId(), examG.examId()));

        JsonNode firstQuote = quoteSuccess(learner1, List.of(line(examG.code(), 3)), null);
        assertThat(firstQuote.path("totals").path("listVnd").asLong()).isEqualTo(150_000L);
        assertThat(firstQuote.path("totals").path("promotionVnd").asLong()).isEqualTo(50_000L);
        assertThat(firstQuote.path("totals").path("amountDueVnd").asLong()).isEqualTo(100_000L);
        JsonNode groups = firstQuote.path("lines").get(0).path("groups");
        assertThat(groups).hasSize(2);
        assertThat(groups.get(0).path("count").asInt()).isEqualTo(1);
        assertThat(groups.get(0).path("priceAfterPromotionVnd").asLong()).isZero();
        assertThat(groups.get(1).path("count").asInt()).isEqualTo(2);
        assertThat(groups.get(1).path("priceAfterPromotionVnd").asLong()).isEqualTo(50_000L);

        // Own PENDING_PAYMENT order holding 1 RESERVED unit must be excluded from learner1's budget
        UUID pendingOrder = stubOrder(learner1, examG.examId(), OrderState.PENDING_PAYMENT);
        redemptionService.reserve(deal.getId(), learner1, pendingOrder, "DH-PND", 1, 50_000L, null);
        JsonNode whilePending = quoteSuccess(learner1, List.of(line(examG.code(), 3)), null);
        assertThat(whilePending.path("totals").path("amountDueVnd").asLong()).isEqualTo(100_000L);

        // ĐT 65: once CONFIRMED (1 unit), learner1 pays full 50k; learner2 still gets 0
        redemptionService.confirm(deal.getId(), pendingOrder);
        jdbc.update("UPDATE commerce.purchase_order SET state = 'FULFILLED' WHERE id = ?", pendingOrder);

        JsonNode afterConfirmed = quoteSuccess(learner1, List.of(line(examG.code(), 1)), null);
        assertThat(afterConfirmed.path("totals").path("promotionVnd").asLong()).isZero();
        assertThat(afterConfirmed.path("totals").path("amountDueVnd").asLong()).isEqualTo(50_000L);

        JsonNode otherLearner = quoteSuccess(learner2, List.of(line(examG.code(), 1)), null);
        assertThat(otherLearner.path("totals").path("promotionVnd").asLong()).isEqualTo(50_000L);
        assertThat(otherLearner.path("totals").path("amountDueVnd").asLong()).isZero();

        // ĐT 67: unlimited auto applies to every unit
        Promotion unlimitedAuto = saveAuto("Unlimited 20%", DiscountType.PERCENT, 20, null, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, PromotionScope.EXAM, PromotionStatus.ACTIVE);
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), unlimitedAuto.getId(), examUnlimited.examId()));
        JsonNode unlimitedQuote = quoteSuccess(learner1, List.of(line(examUnlimited.code(), 3)), null);
        assertThat(unlimitedQuote.path("totals").path("promotionVnd").asLong()).isEqualTo(60_000L);
        assertThat(unlimitedQuote.path("totals").path("amountDueVnd").asLong()).isEqualTo(240_000L);
    }

    @Nested
    @TestPropertySource(properties = "thi360.commerce.vnpay-min-amount=5000", inheritProperties = false)
    class FiveThousandFloor {

        @Autowired private MockMvc fiveThousandMockMvc;

        @Test
        void voucherBelowFiveThousandFloorRaisesToFiveThousand() throws Exception {
            UUID userId = createLearner();
            TestProduct product = insertOnSaleExam("HSA", 10_000L, 1, 1);
            Instant now = Instant.now();
            Promotion subMinVoucher = saveVoucher("FLR5K" + shortToken(), DiscountType.AMOUNT, 5_001L, null, null,
                    now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                    null, null, false, PromotionScope.EXAM, PromotionAudienceType.ALL, PromotionStatus.ACTIVE);
            scopeItemRepository.saveAndFlush(
                    PromotionScopeItem.forExam(Ids.newId(), subMinVoucher.getId(), product.examId()));

            MvcResult mvcRes = fiveThousandMockMvc.perform(post(CART_QUOTE_PATH)
                            .with(learner(userId))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(cartBody(List.of(line(product.code(), 1)), subMinVoucher.getCode())))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode res = mapper.readTree(mvcRes.getResponse().getContentAsString());
            assertThat(res.path("voucher").path("state").asText()).isEqualTo("APPLIED");
            assertThat(res.path("voucher").path("discountVnd").asLong()).isEqualTo(5_000L);
            assertThat(res.path("totals").path("voucherVnd").asLong()).isEqualTo(5_000L);
            assertThat(res.path("totals").path("amountDueVnd").asLong()).isEqualTo(5_000L);
        }
    }

    private void assertNonAppliedVoucher(
            UUID userId,
            List<Map<String, Object>> lines,
            String voucherCode,
            String expectedState,
            JsonNode baseline,
            Long expectedShortfall) throws Exception {
        JsonNode res = quoteSuccess(userId, lines, voucherCode);
        assertThat(res.path("purchasable").asBoolean()).isTrue();
        assertThat(res.path("voucher").path("state").asText()).isEqualTo(expectedState);
        assertThat(res.path("voucher").path("discountVnd").asLong()).isZero();
        if (expectedShortfall == null) {
            assertThat(res.path("voucher").path("shortfallVnd").isNull()).isTrue();
        } else {
            assertThat(res.path("voucher").path("shortfallVnd").asLong()).isEqualTo(expectedShortfall);
        }
        assertThat(res.path("totals")).isEqualTo(baseline.path("totals"));
    }

    private void assertCartInvalid(UUID userId, List<Map<String, Object>> lines) throws Exception {
        mockMvc.perform(post(CART_QUOTE_PATH)
                        .with(learner(userId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cartBody(lines, null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CART_INVALID"));
    }

    private JsonNode quoteSuccess(UUID userId, List<Map<String, Object>> lines, String voucherCode) throws Exception {
        MvcResult res = mockMvc.perform(post(CART_QUOTE_PATH)
                        .with(learner(userId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cartBody(lines, voucherCode)))
                .andExpect(status().isOk())
                .andReturn();
        return mapper.readTree(res.getResponse().getContentAsString());
    }

    private String cartBody(List<Map<String, Object>> lines, String voucherCode) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("lines", lines);
        if (voucherCode != null) {
            payload.put("voucherCode", voucherCode);
        }
        return mapper.writeValueAsString(payload);
    }

    private static Map<String, Object> line(String code, int quantity) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", code);
        map.put("quantity", quantity);
        return map;
    }

    private RequestPostProcessor learner(UUID userId) {
        return testSecuritySupport.apply(new SimulatedPrincipal(userId, "cq." + userId, "STUDENT", false, List.of()));
    }

    private UUID createLearner() {
        UUID userId = UUID.randomUUID();
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        String username = "cq." + userId.toString().substring(0, 8);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("""
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     source, status, must_change_password, created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, 2, false, ?, ?, ?, ?, 0)
                """, userId, String.format("U%06d", seq), username, username, "Cart Learner",
                userId + "@test.local", userId + "@test.local", now, userId, now, userId);
        userIds.add(userId);
        return userId;
    }

    private UUID kindId(String kindCode) {
        return catalogLookup.findActiveItem("EXAM", kindCode).orElseThrow().id();
    }

    private TestProduct insertOnSaleExam(String kindCode, long listPriceVnd, int attemptsGranted, int versionNo) {
        return insertExam(kindCode, "ON_SALE", listPriceVnd, attemptsGranted, versionNo);
    }

    private TestProduct insertExam(
            String kindCode, String saleState, long listPriceVnd, int attemptsGranted, int versionNo) {
        UUID examId = UUID.randomUUID();
        UUID examKindItemId = kindId(kindCode);
        String code = "CQE" + shortToken();
        String name = "Exam " + code;
        jdbc.update("""
                INSERT INTO commerce.storefront_product
                    (id, exam_id, product_type, code, code_normalized, version_no, sale_state, name, search_text,
                     exam_item_id, kind_code, scope, question_count, question_count_max, duration_minutes,
                     duration_minutes_max, build_mode, list_price_vnd, attempts_granted, card, detail,
                     projection_hash, published_at, updated_at)
                VALUES (?, ?, 'EXAM', ?, ?, ?, ?, ?, ?, ?, ?, 'FULL', 50, 50, 75, 75, 'STANDARD', ?, ?,
                        '{}'::jsonb, '{}'::jsonb, 'test', now(), now())
                """, UUID.randomUUID(), examId, code, code.toLowerCase(), versionNo, saleState, name,
                name.toLowerCase(), examKindItemId, kindCode, listPriceVnd, attemptsGranted);
        examIds.add(examId);
        return new TestProduct(examId, null, examKindItemId, code);
    }

    private TestProduct insertOnSaleBundle(String kindCode, long listPriceVnd, int attemptsPerExam, int versionNo) {
        UUID bundleId = UUID.randomUUID();
        UUID examKindItemId = kindId(kindCode);
        String code = "CQB" + shortToken();
        String name = "Bundle " + code;
        jdbc.update("""
                INSERT INTO commerce.bundle
                    (id, code, code_normalized, name, exam_kind_item_id, list_price_vnd, attempts_per_exam,
                     status, serving_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'PUBLISHED', ?, now(), now())
                """, bundleId, code, code.toLowerCase(), name, examKindItemId, listPriceVnd, attemptsPerExam, versionNo);
        jdbc.update("""
                INSERT INTO commerce.storefront_product
                    (id, exam_id, bundle_id, product_type, code, code_normalized, version_no, sale_state, name,
                     search_text, exam_item_id, kind_code, scope, question_count, question_count_max,
                     duration_minutes, duration_minutes_max, build_mode, list_price_vnd, attempts_granted,
                     card, detail, projection_hash, published_at, updated_at)
                VALUES (?, NULL, ?, 'BUNDLE', ?, ?, ?, 'ON_SALE', ?, ?, ?, ?, 'BUNDLE', 50, 50, 75, 75, 'STANDARD',
                        ?, ?, '{}'::jsonb, '{}'::jsonb, 'test', now(), now())
                """, UUID.randomUUID(), bundleId, code, code.toLowerCase(), versionNo, name, name.toLowerCase(),
                examKindItemId, kindCode, listPriceVnd, attemptsPerExam);
        bundleIds.add(bundleId);
        return new TestProduct(null, bundleId, examKindItemId, code);
    }

    private Promotion saveAuto(
            String name,
            DiscountType discountType,
            long discountValue,
            Long maxDiscountVnd,
            Integer perUserLimit,
            Instant startsAt,
            Instant endsAt,
            Integer totalLimit,
            PromotionScope scope,
            PromotionStatus status) {
        UUID id = Ids.newId();
        promotionIds.add(id);
        Promotion saved = promotionRepository.saveAndFlush(Promotion.auto(
                id, name, null, discountType, discountValue, maxDiscountVnd, startsAt, endsAt, totalLimit,
                scope, status, Instant.now(), null, null));
        if (perUserLimit != null) {
            jdbc.update("UPDATE commerce.promotion SET per_user_limit = ? WHERE id = ?", perUserLimit, id);
        }
        return saved;
    }

    private Promotion saveVoucher(
            String code,
            DiscountType discountType,
            long discountValue,
            Long maxDiscountVnd,
            Long minEligibleSubtotalVnd,
            Instant startsAt,
            Instant endsAt,
            Integer totalLimit,
            Integer perUserLimit,
            boolean combinable,
            PromotionScope scope,
            PromotionAudienceType audience,
            PromotionStatus status) {
        UUID id = Ids.newId();
        promotionIds.add(id);
        Promotion saved = promotionRepository.saveAndFlush(Promotion.voucher(
                id, "Voucher " + code, null, code, discountType, discountValue, maxDiscountVnd,
                startsAt, endsAt, totalLimit, perUserLimit, combinable, scope, audience, status,
                Instant.now(), null, null));
        if (minEligibleSubtotalVnd != null) {
            jdbc.update("UPDATE commerce.promotion SET min_eligible_subtotal_vnd = ? WHERE id = ?",
                    minEligibleSubtotalVnd, id);
        }
        return saved;
    }

    private UUID stubOrder(UUID userId, UUID examId, OrderState state) {
        UUID orderId = Ids.newId();
        CommerceTestFixtures.insertMinimalStubOrder(jdbc, orderId, userId, examId, "CQSTUB-" + shortToken(), state);
        orderIds.add(orderId);
        return orderId;
    }

    private static String shortToken() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }

    private record TestProduct(UUID examId, UUID bundleId, UUID examKindItemId, String code) {
    }
}
