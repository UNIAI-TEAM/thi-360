package vn.unicom.thi360.commerce.promotion;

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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.Promotion;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudience;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScopeItem;
import vn.unicom.thi360.commerce.promotion.domain.PromotionStatus;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionAudienceRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionScopeItemRepository;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.ids.Ids;

class PromotionCartPreviewIT extends PromotionIntegrationTest {

    private static final String BASE = "/api/v1/admin/promotions";
    private static final String CART_PREVIEW = BASE + "/cart-preview";

    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionScopeItemRepository scopeItemRepository;
    @Autowired private PromotionAudienceRepository audienceRepository;

    private final List<UUID> examIds = new ArrayList<>();
    private final List<UUID> bundleIds = new ArrayList<>();
    private final List<UUID> userIds = new ArrayList<>();
    private final Set<UUID> actorIds = ConcurrentHashMap.newKeySet();

    @AfterEach
    void cleanupPreviewFixtures() {
        for (UUID examId : examIds) {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE exam_id = ?", examId);
        }
        examIds.clear();
        for (UUID bundleId : bundleIds) {
            jdbc.update("DELETE FROM commerce.promotion_scope_item WHERE bundle_id = ?", bundleId);
            jdbc.update("DELETE FROM commerce.storefront_product WHERE bundle_id = ?", bundleId);
            jdbc.update("DELETE FROM commerce.bundle WHERE id = ?", bundleId);
        }
        bundleIds.clear();
        for (UUID userId : userIds) {
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
        }
        userIds.clear();
        for (UUID actorId : actorIds) {
            jdbc.update("DELETE FROM shared.idempotency_key WHERE scope LIKE ?", actorId + ":%");
            jdbc.update("DELETE FROM shared.outbox_event WHERE topic = 'audit' AND payload ->> 'actorId' = ?",
                    actorId.toString());
        }
        actorIds.clear();
    }

    @Test
    void specExample() throws Exception {
        UUID actor = trackActor();
        Instant now = Instant.now();

        TestProduct examA = insertOnSaleExam("HSA", 100_000L, 2);
        TestProduct bundleB = insertOnSaleBundle("HSA", 300_000L, 1);

        UUID autoAId = trackPromotion(Ids.newId());
        promotionRepository.saveAndFlush(Promotion.auto(
                autoAId, "Auto 20% A", null, DiscountType.PERCENT, 20, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(2, ChronoUnit.DAYS), null, null,
                PromotionScope.EXAM, PromotionStatus.ACTIVE, now, actor, "preview.admin"));
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), autoAId, examA.id()));

        Map<String, Object> voucherReq = new LinkedHashMap<>();
        voucherReq.put("kind", "VOUCHER");
        voucherReq.put("name", "Voucher 20% Max 100k Min 200k");
        voucherReq.put("code", "DT53" + shortToken());
        voucherReq.put("discountType", "PERCENT");
        voucherReq.put("discountValue", 20);
        voucherReq.put("maxDiscountVnd", 100_000L);
        voucherReq.put("minEligibleSubtotalVnd", 200_000L);
        voucherReq.put("startsAt", now.minus(1, ChronoUnit.HOURS).toString());
        voucherReq.put("endsAt", now.plus(2, ChronoUnit.DAYS).toString());
        voucherReq.put("scope", "ALL");
        voucherReq.put("audience", "ALL");
        voucherReq.put("combinable", true);

        JsonNode created = createPromo(voucherReq, adminAs(actor));
        UUID voucherId = UUID.fromString(created.path("id").asText());
        assertThat(created.path("minEligibleSubtotalVnd").asLong()).isEqualTo(200_000L);

        Map<String, Object> previewReq = Map.of(
                "promotionId", voucherId,
                "lines", List.of(
                        Map.of("productType", "EXAM", "productId", examA.id(), "quantity", 2),
                        Map.of("productType", "BUNDLE", "productId", bundleB.id(), "quantity", 1)));

        JsonNode quote = mapper.readTree(mockMvc.perform(post(CART_PREVIEW)
                        .with(adminAs(actor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(previewReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purchasable").value(true))
                .andExpect(jsonPath("$.totals.listVnd").value(500_000L))
                .andExpect(jsonPath("$.totals.promotionVnd").value(40_000L))
                .andExpect(jsonPath("$.totals.voucherVnd").value(92_000L))
                .andExpect(jsonPath("$.totals.amountDueVnd").value(368_000L))
                .andExpect(jsonPath("$.voucher.state").value("APPLIED"))
                .andExpect(jsonPath("$.voucher.discountVnd").value(92_000L))
                .andExpect(jsonPath("$.voucher.shortfallVnd").isEmpty())
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.lines[0].productType").value("EXAM"))
                .andExpect(jsonPath("$.lines[0].code").value(examA.code()))
                .andExpect(jsonPath("$.lines[0].quantity").value(2))
                .andExpect(jsonPath("$.lines[0].units.length()").value(2))
                .andExpect(jsonPath("$.lines[1].productType").value("BUNDLE"))
                .andExpect(jsonPath("$.lines[1].code").value(bundleB.code()))
                .andExpect(jsonPath("$.lines[1].quantity").value(1))
                .andExpect(jsonPath("$.lines[1].units.length()").value(1))
                .andReturn().getResponse().getContentAsString());

        long unitVoucherSum = 0L;
        long lineTotalSum = 0L;
        for (JsonNode line : quote.path("lines")) {
            lineTotalSum += line.path("lineTotalVnd").asLong();
            for (JsonNode unit : line.path("units")) {
                unitVoucherSum += unit.path("voucherShareVnd").asLong();
            }
        }
        assertThat(unitVoucherSum).isEqualTo(92_000L);
        assertThat(lineTotalSum).isEqualTo(368_000L);

        UUID bundleVoucherId = trackPromotion(Ids.newId());
        promotionRepository.saveAndFlush(Promotion.voucher(
                bundleVoucherId, "Bundle Only 50k", null, "BND50" + shortToken(),
                DiscountType.AMOUNT, 50_000L, null, 250_000L,
                now.minus(1, ChronoUnit.HOURS), now.plus(2, ChronoUnit.DAYS), null, null, true,
                PromotionScope.BUNDLE, PromotionAudienceType.ALL, PromotionStatus.ACTIVE,
                now, actor, "preview.admin"));
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forBundle(Ids.newId(), bundleVoucherId, bundleB.id()));

        mockMvc.perform(post(CART_PREVIEW)
                        .with(adminAs(actor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "promotionId", bundleVoucherId,
                                "lines", List.of(
                                        Map.of("productType", "EXAM", "productId", examA.id(), "quantity", 1),
                                        Map.of("productType", "BUNDLE", "productId", bundleB.id(), "quantity", 1))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.voucher.state").value("APPLIED"))
                .andExpect(jsonPath("$.voucher.discountVnd").value(50_000L))
                .andExpect(jsonPath("$.lines[0].units[0].voucherShareVnd").value(0L))
                .andExpect(jsonPath("$.lines[1].units[0].voucherShareVnd").value(50_000L))
                .andExpect(jsonPath("$.totals.amountDueVnd").value(330_000L));
    }

    @Test
    void previewContext() throws Exception {
        UUID actor = trackActor();
        UUID restrictedLearner = createActiveLearner();
        Instant now = Instant.now();

        TestProduct exam = insertOnSaleExam("HSA", 200_000L, 2);

        UUID competingAuto30Id = trackPromotion(Ids.newId());
        promotionRepository.saveAndFlush(Promotion.auto(
                competingAuto30Id, "Competing Auto 30%", null, DiscountType.PERCENT, 30, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(2, ChronoUnit.DAYS), null, null,
                PromotionScope.EXAM, PromotionStatus.ACTIVE, now, actor, "preview.admin"));
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), competingAuto30Id, exam.id()));

        UUID targetAuto10Id = trackPromotion(Ids.newId());
        promotionRepository.saveAndFlush(Promotion.auto(
                targetAuto10Id, "Target Auto 10%", null, DiscountType.PERCENT, 10, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(2, ChronoUnit.DAYS), null, null,
                PromotionScope.EXAM, PromotionStatus.ACTIVE, now, actor, "preview.admin"));
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), targetAuto10Id, exam.id()));

        mockMvc.perform(post(CART_PREVIEW)
                        .with(adminAs(actor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "promotionId", targetAuto10Id,
                                "lines", List.of(Map.of("productType", "EXAM", "productId", exam.id(), "quantity", 1))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.listVnd").value(200_000L))
                .andExpect(jsonPath("$.totals.promotionVnd").value(20_000L))
                .andExpect(jsonPath("$.totals.amountDueVnd").value(180_000L))
                .andExpect(jsonPath("$.lines[0].units[0].promotion.id").value(targetAuto10Id.toString()));

        UUID upcomingAutoId = trackPromotion(Ids.newId());
        promotionRepository.saveAndFlush(Promotion.auto(
                upcomingAutoId, "Upcoming Auto 15%", null, DiscountType.PERCENT, 15, null,
                now.plus(3, ChronoUnit.DAYS), now.plus(5, ChronoUnit.DAYS), null, null,
                PromotionScope.EXAM, PromotionStatus.ACTIVE, now, actor, "preview.admin"));
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), upcomingAutoId, exam.id()));

        mockMvc.perform(post(CART_PREVIEW)
                        .with(adminAs(actor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "promotionId", upcomingAutoId,
                                "lines", List.of(Map.of("productType", "EXAM", "productId", exam.id(), "quantity", 1))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.promotionVnd").value(30_000L))
                .andExpect(jsonPath("$.totals.amountDueVnd").value(170_000L));

        UUID stoppedAutoId = trackPromotion(Ids.newId());
        promotionRepository.saveAndFlush(Promotion.auto(
                stoppedAutoId, "Stopped Auto 25k", null, DiscountType.AMOUNT, 25_000L, null,
                now.minus(2, ChronoUnit.DAYS), now.minus(1, ChronoUnit.DAYS), null, null,
                PromotionScope.EXAM, PromotionStatus.STOPPED, now, actor, "preview.admin"));
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), stoppedAutoId, exam.id()));

        mockMvc.perform(post(CART_PREVIEW)
                        .with(adminAs(actor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "promotionId", stoppedAutoId,
                                "lines", List.of(Map.of("productType", "EXAM", "productId", exam.id(), "quantity", 1))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.promotionVnd").value(25_000L))
                .andExpect(jsonPath("$.totals.amountDueVnd").value(175_000L));

        UUID selectedVoucherId = trackPromotion(Ids.newId());
        promotionRepository.saveAndFlush(Promotion.voucher(
                selectedVoucherId, "Selected Audience Voucher", null, "SEL" + shortToken(),
                DiscountType.AMOUNT, 20_000L, null, null,
                now.plus(1, ChronoUnit.DAYS), now.plus(3, ChronoUnit.DAYS), 1, 1, true,
                PromotionScope.EXAM, PromotionAudienceType.SELECTED, PromotionStatus.STOPPED,
                now, actor, "preview.admin"));
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), selectedVoucherId, exam.id()));
        audienceRepository.saveAndFlush(PromotionAudience.forUser(Ids.newId(), selectedVoucherId, restrictedLearner));

        mockMvc.perform(post(CART_PREVIEW)
                        .with(adminAs(actor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "promotionId", selectedVoucherId,
                                "lines", List.of(Map.of("productType", "EXAM", "productId", exam.id(), "quantity", 1))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.voucher.state").value("APPLIED"))
                .andExpect(jsonPath("$.voucher.discountVnd").value(20_000L))
                .andExpect(jsonPath("$.totals.promotionVnd").value(60_000L))
                .andExpect(jsonPath("$.totals.amountDueVnd").value(120_000L));

        UUID minSubtotalVoucherId = trackPromotion(Ids.newId());
        promotionRepository.saveAndFlush(Promotion.voucher(
                minSubtotalVoucherId, "Min Subtotal 200k", null, "MSUB" + shortToken(),
                DiscountType.PERCENT, 20, 100_000L, 200_000L,
                now.minus(1, ChronoUnit.HOURS), now.plus(2, ChronoUnit.DAYS), null, null, true,
                PromotionScope.EXAM, PromotionAudienceType.ALL, PromotionStatus.ACTIVE,
                now, actor, "preview.admin"));
        scopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), minSubtotalVoucherId, exam.id()));

        // Competing 30% AUTO reduces exam 200,000 -> 140,000; shortfall to 200,000 is 60,000
        mockMvc.perform(post(CART_PREVIEW)
                        .with(adminAs(actor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "promotionId", minSubtotalVoucherId,
                                "lines", List.of(Map.of("productType", "EXAM", "productId", exam.id(), "quantity", 1))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.voucher.state").value("MIN_SUBTOTAL"))
                .andExpect(jsonPath("$.voucher.discountVnd").value(0L))
                .andExpect(jsonPath("$.voucher.shortfallVnd").value(60_000L))
                .andExpect(jsonPath("$.totals.promotionVnd").value(60_000L))
                .andExpect(jsonPath("$.totals.voucherVnd").value(0L))
                .andExpect(jsonPath("$.totals.amountDueVnd").value(140_000L));

        for (UUID promoId : List.of(
                competingAuto30Id, targetAuto10Id, upcomingAutoId, stoppedAutoId,
                selectedVoucherId, minSubtotalVoucherId)) {
            assertThat(count(promotionRow(promoId), "used_count")).isZero();
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM commerce.promotion_redemption WHERE promotion_id = ?",
                    Long.class, promoId)).isZero();
        }
    }

    @Test
    void boundsAndPermissions() throws Exception {
        UUID actor = trackActor();
        Promotion promo = saveVoucher(null, null);
        TestProduct exam = insertOnSaleExam("HSA", 100_000L, 1);
        TestProduct discontinuedExam = insertExam("HSA", "DISCONTINUED", 100_000L, 1);

        RequestPostProcessor viewOnly = asUser(actor, "promo.viewer", Permissions.PROMOTION_VIEW);
        RequestPostProcessor noPromoPerm = asUser(actor, "no.promo", Permissions.USER_VIEW);

        mockMvc.perform(post(CART_PREVIEW)
                        .with(viewOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "promotionId", promo.getId(),
                                "lines", List.of()))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        List<Map<String, Object>> sixLines = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            TestProduct extra = insertOnSaleExam("HSA", 50_000L, 1);
            sixLines.add(Map.of("productType", "EXAM", "productId", extra.id(), "quantity", 1));
        }
        mockMvc.perform(post(CART_PREVIEW)
                        .with(viewOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "promotionId", promo.getId(),
                                "lines", sixLines))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mockMvc.perform(post(CART_PREVIEW)
                        .with(viewOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "promotionId", promo.getId(),
                                "lines", List.of(
                                        Map.of("productType", "EXAM", "productId", exam.id(), "quantity", 1),
                                        Map.of("productType", "EXAM", "productId", exam.id(), "quantity", 2))))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CART_INVALID"));

        mockMvc.perform(post(CART_PREVIEW)
                        .with(viewOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "promotionId", promo.getId(),
                                "lines", List.of(
                                        Map.of("productType", "EXAM", "productId", exam.id(), "quantity", 1),
                                        Map.of("productType", "EXAM", "productId", discontinuedExam.id(), "quantity", 1),
                                        Map.of("productType", "EXAM", "productId", UUID.randomUUID(), "quantity", 1))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purchasable").value(false))
                .andExpect(jsonPath("$.lines[0].status").value("AVAILABLE"))
                .andExpect(jsonPath("$.lines[1].status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.lines[2].status").value("UNAVAILABLE"));

        mockMvc.perform(post(CART_PREVIEW)
                        .with(viewOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "promotionId", UUID.randomUUID(),
                                "lines", List.of(Map.of("productType", "EXAM", "productId", exam.id(), "quantity", 1))))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PROMOTION_NOT_FOUND"));

        String validBody = mapper.writeValueAsString(Map.of(
                "promotionId", promo.getId(),
                "lines", List.of(Map.of("productType", "EXAM", "productId", exam.id(), "quantity", 1))));

        mockMvc.perform(post(CART_PREVIEW)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post(CART_PREVIEW)
                        .with(noPromoPerm)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isForbidden());

        mockMvc.perform(post(CART_PREVIEW)
                        .with(viewOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.amountDueVnd").value(80_000L));

        mockMvc.perform(post(CART_PREVIEW)
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.amountDueVnd").value(80_000L));
    }

    private JsonNode createPromo(Map<String, Object> body, RequestPostProcessor auth) throws Exception {
        MvcResult res = mockMvc.perform(post(BASE)
                        .with(auth)
                        .header("Idempotency-Key", "k-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = mapper.readTree(res.getResponse().getContentAsString());
        trackPromotion(UUID.fromString(json.path("id").asText()));
        return json;
    }

    private RequestPostProcessor adminAs(UUID actorId) {
        return asUser(actorId, "preview.admin." + actorId.toString().substring(0, 6),
                Permissions.PROMOTION_VIEW, Permissions.PROMOTION_MODIFY);
    }

    private UUID trackActor() {
        UUID actor = UUID.randomUUID();
        actorIds.add(actor);
        return actor;
    }

    private TestProduct insertOnSaleExam(String kindCode, long listPriceVnd, int attemptsGranted) {
        return insertExam(kindCode, "ON_SALE", listPriceVnd, attemptsGranted);
    }

    private TestProduct insertExam(String kindCode, String saleState, long listPriceVnd, int attemptsGranted) {
        UUID examId = UUID.randomUUID();
        UUID examKindItemId = catalogLookup.findActiveItem("EXAM", kindCode).orElseThrow().id();
        String code = "PPE" + shortToken();
        String name = "Exam " + code;
        jdbc.update("""
                INSERT INTO commerce.storefront_product
                    (id, exam_id, product_type, code, code_normalized, version_no, sale_state, name, search_text,
                     exam_item_id, kind_code, scope, question_count, question_count_max, duration_minutes,
                     duration_minutes_max, build_mode, list_price_vnd, attempts_granted, card, detail,
                     projection_hash, published_at, updated_at)
                VALUES (?, ?, 'EXAM', ?, ?, 1, ?, ?, ?, ?, ?, 'FULL', 50, 50, 75, 75, 'STANDARD', ?, ?,
                        '{}'::jsonb, '{}'::jsonb, 'test', now(), now())
                """, UUID.randomUUID(), examId, code, code.toLowerCase(), saleState, name, name.toLowerCase(),
                examKindItemId, kindCode, listPriceVnd, attemptsGranted);
        examIds.add(examId);
        return new TestProduct(examId, code);
    }

    private TestProduct insertOnSaleBundle(String kindCode, long listPriceVnd, int attemptsPerExam) {
        UUID bundleId = UUID.randomUUID();
        UUID examKindItemId = catalogLookup.findActiveItem("EXAM", kindCode).orElseThrow().id();
        String code = "PPB" + shortToken();
        String name = "Bundle " + code;
        jdbc.update("""
                INSERT INTO commerce.bundle
                    (id, code, code_normalized, name, exam_kind_item_id, list_price_vnd, attempts_per_exam,
                     status, serving_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'PUBLISHED', 1, now(), now())
                """, bundleId, code, code.toLowerCase(), name, examKindItemId, listPriceVnd, attemptsPerExam);
        jdbc.update("""
                INSERT INTO commerce.storefront_product
                    (id, exam_id, bundle_id, product_type, code, code_normalized, version_no, sale_state, name,
                     search_text, exam_item_id, kind_code, scope, question_count, question_count_max,
                     duration_minutes, duration_minutes_max, build_mode, list_price_vnd, attempts_granted,
                     card, detail, projection_hash, published_at, updated_at)
                VALUES (?, NULL, ?, 'BUNDLE', ?, ?, 1, 'ON_SALE', ?, ?, ?, ?, 'BUNDLE', 50, 50, 75, 75, 'STANDARD',
                        ?, ?, '{}'::jsonb, '{}'::jsonb, 'test', now(), now())
                """, UUID.randomUUID(), bundleId, code, code.toLowerCase(), name, name.toLowerCase(),
                examKindItemId, kindCode, listPriceVnd, attemptsPerExam);
        bundleIds.add(bundleId);
        return new TestProduct(bundleId, code);
    }

    private UUID createActiveLearner() {
        UUID userId = UUID.randomUUID();
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        Timestamp now = Timestamp.from(Instant.now());
        String username = "ppu." + shortToken().toLowerCase();
        jdbc.update("""
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     source, status, must_change_password, created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, 2, false, ?, ?, ?, ?, 0)
                """, userId, String.format("U%06d", seq), username, username, "Preview Learner " + username,
                userId + "@test.local", userId + "@test.local", now, userId, now, userId);
        userIds.add(userId);
        return userId;
    }

    private static String shortToken() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }

    private record TestProduct(UUID id, String code) {
    }
}
