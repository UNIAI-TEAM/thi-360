package vn.unicom.thi360.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.bundle.devdata.BundleDevDataBuilder;
import vn.unicom.thi360.commerce.entitlement.domain.GrantBenefits;
import vn.unicom.thi360.commerce.order.application.OrderService.OrderHistoryView;
import vn.unicom.thi360.commerce.order.application.OrderService.OrderItemView;
import vn.unicom.thi360.commerce.order.application.OrderService.OrderPaymentView;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.DiscountApplied;
import vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.storefront.application.StorefrontProjectionService;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.OrderRequestBodies;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.support.PublishedExamSetSupport;

/**
 * T5 AC-12 (R-11): kiểm chứng quy tắc ánh xạ trường legacy của {@code OrderDetail} và {@code OrderSummary}
 * cho đơn 3 dòng (gồm đề lẻ trùng bài với bộ đề, quyền lợi lẫn nhau / giống nhau, giao {@code optionCodes})
 * và đơn 1 dòng giữ nguyên hình dạng như {@code develop}.
 */
class OrderLegacyFieldsIT extends AbstractIntegrationTest {

    private static final String BUNDLE_CODE = "DS-BO-SP2E-3MON";
    private static final String MATH_CODE = "DS-SP2E-MATH-2026";
    private static final String MIXED_BENEFITS_NOTE =
            "Quyền lợi khác nhau theo sản phẩm, xem chi tiết trên web";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PublishedExamSetSupport.useDatabase(registry, POSTGRES);
    }

    @Autowired private ApplicationContext context;
    @Autowired private BundleDevDataBuilder bundleDevDataBuilder;
    @Autowired private PublishedExamPort publishedExamPort;
    @Autowired private StorefrontProjectionService storefrontProjectionService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private org.springframework.transaction.PlatformTransactionManager txManager;

    private CommerceTestFixtures fixtures;
    private boolean projectedMathHere;
    private UUID mathExamId;

    @BeforeEach
    void setUp() {
        PublishedExamSetSupport.ensureBuilt(context);
        bundleDevDataBuilder.build();
        mathExamId = examIdByCode(MATH_CODE);
        Integer cnt = jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.storefront_product WHERE exam_id = ?", Integer.class, mathExamId);
        projectedMathHere = (cnt == null || cnt == 0);
        if (projectedMathHere) {
            storefrontProjectionService.project(mathExamId);
        }
        fixtures = new CommerceTestFixtures(jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
        if (projectedMathHere && mathExamId != null) {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE exam_id = ?", mathExamId);
        }
    }

    @Test
    void multiLineOrderWithOverlappingExamAndBundleComputesLegacyFieldsAndLines() throws Exception {
        var buyer = fixtures.createLearner();
        var customC = fixtures.insertOnSaleProduct("HSA", 120_000L, 4);
        // Cố ý đặt benefits khác cho customC để kích nhánh MIXED_BENEFITS_NOTE.
        jdbc.update("""
                UPDATE commerce.storefront_product
                SET detail = jsonb_set(detail, '{benefits}', '{"aiExplanation":false,"strengthWeakness":true,"note":"Ghi chú riêng C"}'::jsonb)
                WHERE exam_id = ?
                """, customC.examId());

        String mathName = jdbc.queryForObject(
                "SELECT name FROM commerce.storefront_product WHERE code = ?", String.class, MATH_CODE);
        long mathPrice = jdbc.queryForObject(
                "SELECT list_price_vnd FROM commerce.storefront_product WHERE code = ?", Long.class, MATH_CODE);
        long bundlePrice = jdbc.queryForObject(
                "SELECT list_price_vnd FROM commerce.storefront_product WHERE code = ?", Long.class, BUNDLE_CODE);
        int mathAttempts = jdbc.queryForObject(
                "SELECT attempts_granted FROM commerce.storefront_product WHERE code = ?", Integer.class, MATH_CODE);
        int bundleAttemptsPerExam = jdbc.queryForObject(
                "SELECT attempts_granted FROM commerce.storefront_product WHERE code = ?", Integer.class, BUNDLE_CODE);

        long expectedListTotal = mathPrice * 2L + bundlePrice + 120_000L;
        int expectedAttemptsTotal = (2 * mathAttempts) + (3 * bundleAttemptsPerExam) + 4;

        // Đơn 3 dòng: [MATH x 2, BUNDLE (chứa MATH, VAN, ANH) x 1, customC x 1].
        List<CartLineRequest> cart = List.of(
                new CartLineRequest(MATH_CODE, 2),
                new CartLineRequest(BUNDLE_CODE, 1),
                new CartLineRequest(customC.code(), 1));
        Map<String, Object> req = OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), cart, null, expectedListTotal);

        String createRaw = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-leg-3-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, req)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String orderCode = mapper.readTree(createRaw).path("order").path("code").asText();

        // 1. OrderSummary (/me/orders): productName = "<first> +2", lineCount = 3, tổng giá và tổng lượt.
        mockMvc.perform(get("/api/v1/me/orders").with(fixtures.asLearner(buyer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].code").value(orderCode))
                .andExpect(jsonPath("$.items[0].productCode").value(MATH_CODE))
                .andExpect(jsonPath("$.items[0].productName").value(mathName + " +2"))
                .andExpect(jsonPath("$.items[0].listPriceVnd").value(expectedListTotal))
                .andExpect(jsonPath("$.items[0].attemptsGranted").value(expectedAttemptsTotal))
                .andExpect(jsonPath("$.items[0].lineCount").value(3));

        // 2. OrderDetail (/me/orders/{code}): items phẳng KHÔNG gộp trùng MATH, position liên tục 1..5, benefits AND + MIXED_BENEFITS_NOTE.
        String detailRaw = mockMvc.perform(get("/api/v1/me/orders/" + orderCode).with(fixtures.asLearner(buyer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productName").value(mathName + " +2"))
                .andExpect(jsonPath("$.listPriceVnd").value(expectedListTotal))
                .andExpect(jsonPath("$.attemptsGranted").value(expectedAttemptsTotal))
                .andExpect(jsonPath("$.benefits.aiExplanation").value(false))
                .andExpect(jsonPath("$.benefits.note").value(MIXED_BENEFITS_NOTE))
                .andExpect(jsonPath("$.lines.length()").value(3))
                .andExpect(jsonPath("$.lines[0].quantity").value(2))
                .andExpect(jsonPath("$.lines[0].unitGroups[0].count").value(2))
                .andExpect(jsonPath("$.lines[0].returnedUnits").value(0))
                .andExpect(jsonPath("$.lines[1].productType").value("BUNDLE"))
                .andExpect(jsonPath("$.lines[1].items.length()").value(3))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode items = mapper.readTree(detailRaw).path("items");
        assertThat(items).hasSize(5);
        for (int i = 0; i < 5; i++) {
            assertThat(items.get(i).path("position").asInt()).isEqualTo(i + 1);
        }
        // Bài thi MATH xuất hiện 2 lần (ở dòng 1 với 2*mathAttempts lượt và trong bộ đề dòng 2 với bundleAttemptsPerExam lượt).
        long mathOccurrences = 0;
        for (JsonNode item : items) {
            if (mathExamId.toString().equals(item.path("examId").asText())) {
                mathOccurrences++;
            }
        }
        assertThat(mathOccurrences).isEqualTo(2L);
        assertThat(items.get(0).path("attemptsGranted").asInt()).isEqualTo(2 * mathAttempts);
    }

    @Test
    void identicalBenefitsKeepOriginalNoteAndOptionCodesIntersectWhileSingleLineMatchesDevelop() throws Exception {
        var buyerMulti = fixtures.createLearner();
        var buyerSingle = fixtures.createLearner();
        var prodA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var prodB = fixtures.insertOnSaleProduct("QDA", 150_000L, 3);

        // prodA có optionCodes [OPT-A, OPT-B]; prodB có [OPT-B, OPT-C] và cùng benefits với prodA.
        jdbc.update("""
                UPDATE commerce.storefront_product
                SET detail = jsonb_set(detail, '{choices}', '[{"options":[{"code":"OPT-B"},{"code":"OPT-C"}]}]'::jsonb)
                WHERE exam_id = ?
                """, prodB.examId());

        List<CartLineRequest> twoLines = List.of(
                new CartLineRequest(prodA.code(), 1),
                new CartLineRequest(prodB.code(), 1));
        Map<String, Object> multiReq = OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyerMulti), buyerMulti.id(), twoLines, null, 250_000L);
        String multiRaw = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyerMulti))
                        .header("Idempotency-Key", "t5-leg-same-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, multiReq)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.order.productName").value(prodA.name() + " +1"))
                .andExpect(jsonPath("$.order.optionCodes.length()").value(1))
                .andExpect(jsonPath("$.order.optionCodes[0]").value("OPT-B"))
                .andExpect(jsonPath("$.order.benefits.aiExplanation").value(true))
                .andExpect(jsonPath("$.order.benefits.strengthWeakness").value(false))
                .andExpect(jsonPath("$.order.benefits.note").value("Luyện tập nâng cao"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(mapper.readTree(multiRaw).path("order").path("lines")).hasSize(2);

        // Đơn 1 dòng quantity = 1 giữ nguyên hình dạng như develop (không có hậu tố +N, đủ optionCodes & benefits).
        Map<String, Object> singleReq = OrderRequestBodies.plainSingle(prodA.code(), 1, 100_000L, buyerSingle.id());
        mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyerSingle))
                        .header("Idempotency-Key", "t5-leg-1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, singleReq)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.order.productCode").value(prodA.code()))
                .andExpect(jsonPath("$.order.productName").value(prodA.name()))
                .andExpect(jsonPath("$.order.listPriceVnd").value(100_000L))
                .andExpect(jsonPath("$.order.attemptsGranted").value(2))
                .andExpect(jsonPath("$.order.optionCodes[0]").value("OPT-A"))
                .andExpect(jsonPath("$.order.optionCodes[1]").value("OPT-B"))
                .andExpect(jsonPath("$.order.benefits.note").value("Luyện tập nâng cao"))
                .andExpect(jsonPath("$.order.lines.length()").value(1));
    }

    @Test
    void backfilledLegacyExamAndBundleOrdersMatchDevelopJsonExactly() throws Exception {
        var buyer = fixtures.createLearner();
        Instant tBase = Instant.parse("2026-11-15T08:00:00Z");
        Instant examAt = tBase;
        Instant bundleAt = tBase.plusSeconds(60);

        var autoPromo = fixtures.createAutoPromotion(
                "T5 Legacy Auto " + UUID.randomUUID(), DiscountType.AMOUNT, 20_000L, null,
                tBase.minusSeconds(3600), tBase.plusSeconds(86400), 10, PromotionScope.ALL);
        var bundlePromo = fixtures.createAutoPromotion(
                "T5 Legacy Bundle Auto " + UUID.randomUUID(), DiscountType.AMOUNT, 50_000L, null,
                tBase.minusSeconds(3600), tBase.plusSeconds(86400), 10, PromotionScope.ALL);
        var voucher = fixtures.createVoucher(
                "T5LEG" + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase(),
                DiscountType.AMOUNT, 30_000L, null,
                10, 5, true, PromotionScope.ALL, PromotionAudienceType.ALL);

        UUID legacyExamOrderId = Ids.newId();
        String legacyExamCode = "DHLEGEX" + shortToken();
        UUID legacyExamId = Ids.newId();
        UUID legacyExamItemId = Ids.newId();
        UUID legacyExamPayId = Ids.newId();
        UUID legacyExamHistId = Ids.newId();

        UUID legacyBundleId = Ids.newId();
        String legacyBundleCode = "BDLEG" + shortToken();
        UUID legacyBundleOrderId = Ids.newId();
        String legacyBundleOrderCode = "DHLEGBD" + shortToken();
        UUID childExam1 = Ids.newId();
        UUID childExam2 = Ids.newId();
        UUID childExam3 = Ids.newId();
        UUID bItem1 = Ids.newId();
        UUID bItem2 = Ids.newId();
        UUID bItem3 = Ids.newId();
        UUID legacyBundlePayId = Ids.newId();
        UUID legacyBundleHistId = Ids.newId();

        UUID hsaKindId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE code_normalized = 'hsa' LIMIT 1", UUID.class);

        try {
            jdbc.update("""
                    INSERT INTO commerce.bundle (id, code, code_normalized, name, exam_kind_item_id, created_at, updated_at)
                    VALUES (?, ?, ?, 'Bộ đề hình cũ', ?, ?, ?)
                    """, legacyBundleId, legacyBundleCode, legacyBundleCode.toLowerCase(), hsaKindId,
                    Timestamp.from(bundleAt), Timestamp.from(bundleAt));

            UUID examLineId = Ids.newId();
            UUID bundleLineId = Ids.newId();
            new org.springframework.transaction.support.TransactionTemplate(txManager).executeWithoutResult(status -> {
                jdbc.update("""
                        INSERT INTO commerce.purchase_order
                            (id, code, user_id, buyer_username, buyer_full_name,
                             voucher_id, voucher_code, voucher_discount_vnd, discount_applied, amount_due_vnd,
                             payment_method, state, paid_at, fulfilled_at,
                             created_at, updated_at, version)
                        VALUES (?, ?, ?, ?, ?,
                                ?, ?, 30000, 'COMBINED', 150000,
                                'VNPAY', 'FULFILLED', ?, ?, ?, ?, 0)
                        """, legacyExamOrderId, legacyExamCode, buyer.id(), buyer.username(), buyer.fullName(),
                        voucher.getId(), voucher.getCode(),
                        Timestamp.from(examAt.plusSeconds(10)), Timestamp.from(examAt.plusSeconds(15)),
                        Timestamp.from(examAt), Timestamp.from(examAt.plusSeconds(15)));
                jdbc.update("""
                        INSERT INTO commerce.purchase_order_line
                            (id, order_id, position, product_type, exam_id, exam_version_no,
                             product_code, product_name, option_codes, benefits, quantity, attempts_per_unit, created_at)
                        VALUES (?, ?, 1, 'EXAM', ?, 2,
                                'EX-LEG-1', 'Đề hình cũ', ARRAY['OPT-A', 'OPT-B']::text[],
                                '{"aiExplanation":true,"strengthWeakness":true,"note":"Ghi chú đề cũ"}'::jsonb,
                                1, 3, ?)
                        """, examLineId, legacyExamOrderId, legacyExamId, Timestamp.from(examAt));
                jdbc.update("""
                        INSERT INTO commerce.purchase_order_unit
                            (id, line_id, order_id, ordinal, list_price_vnd, promotion_id, promotion_discount_vnd,
                             voucher_discount_vnd, amount_due_vnd)
                        VALUES (?, ?, ?, 1, 200000, ?, 20000, 30000, 150000)
                        """, Ids.newId(), examLineId, legacyExamOrderId, autoPromo.getId());
                jdbc.update("""
                        INSERT INTO commerce.purchase_order_item
                            (id, order_id, order_line_id, exam_id, exam_version_no, exam_code, exam_name, option_codes,
                             attempts_granted, benefits, position)
                        VALUES (?, ?, ?, ?, 2, 'EX-LEG-1', 'Đề hình cũ', ARRAY['OPT-A', 'OPT-B']::text[],
                                3, '{"aiExplanation":true,"strengthWeakness":true,"note":"Ghi chú đề cũ"}'::jsonb, 1)
                        """, legacyExamItemId, legacyExamOrderId, examLineId, legacyExamId);

                jdbc.update("""
                        INSERT INTO commerce.purchase_order
                            (id, code, user_id, buyer_username, buyer_full_name,
                             voucher_id, voucher_code, voucher_discount_vnd, discount_applied, amount_due_vnd,
                             payment_method, state, paid_at, fulfilled_at,
                             created_at, updated_at, version)
                        VALUES (?, ?, ?, ?, ?,
                                NULL, NULL, 0, 'PROMOTION_ONLY', 250000,
                                'VNPAY', 'FULFILLED', ?, ?, ?, ?, 0)
                        """, legacyBundleOrderId, legacyBundleOrderCode, buyer.id(), buyer.username(), buyer.fullName(),
                        Timestamp.from(bundleAt.plusSeconds(10)), Timestamp.from(bundleAt.plusSeconds(15)),
                        Timestamp.from(bundleAt), Timestamp.from(bundleAt.plusSeconds(15)));
                jdbc.update("""
                        INSERT INTO commerce.purchase_order_line
                            (id, order_id, position, product_type, bundle_id, bundle_version_no,
                             product_code, product_name, option_codes, benefits, quantity, attempts_per_unit, created_at)
                        VALUES (?, ?, 1, 'BUNDLE', ?, 3,
                                ?, 'Bộ đề hình cũ', '{}'::text[],
                                '{"aiExplanation":true,"strengthWeakness":false,"note":"Ghi chú bộ cũ"}'::jsonb,
                                1, 2, ?)
                        """, bundleLineId, legacyBundleOrderId, legacyBundleId, legacyBundleCode, Timestamp.from(bundleAt));
                jdbc.update("""
                        INSERT INTO commerce.purchase_order_unit
                            (id, line_id, order_id, ordinal, list_price_vnd, promotion_id, promotion_discount_vnd,
                             voucher_discount_vnd, amount_due_vnd)
                        VALUES (?, ?, ?, 1, 300000, ?, 50000, 0, 250000)
                        """, Ids.newId(), bundleLineId, legacyBundleOrderId, bundlePromo.getId());
                insertLegacyBundleItem(bItem1, legacyBundleOrderId, bundleLineId, childExam1, "EX-BD-1", "Đề con 1", List.of("OPT-1"), 2, 10);
                insertLegacyBundleItem(bItem2, legacyBundleOrderId, bundleLineId, childExam2, "EX-BD-2", "Đề con 2", List.of("OPT-2"), 2, 20);
                insertLegacyBundleItem(bItem3, legacyBundleOrderId, bundleLineId, childExam3, "EX-BD-3", "Đề con 3", List.of("OPT-3"), 2, 30);
            });
            jdbc.update("""
                    INSERT INTO commerce.payment
                        (id, order_id, attempt_seq, txn_ref, vnp_create_date, vnp_expire_date, amount_vnd,
                         state, is_duplicate, vnp_transaction_no, bank_code, card_type, pay_date, response_code,
                         created_at, updated_at, version)
                    VALUES (?, ?, 1, ?, '20261115150000', '20261115151500', 150000,
                            'SUCCEEDED', false, '14000001', 'NCB', 'ATM', '20261115150010', '00', ?, ?, 0)
                    """, legacyExamPayId, legacyExamOrderId, legacyExamCode + "01",
                    Timestamp.from(examAt.plusSeconds(1)), Timestamp.from(examAt.plusSeconds(10)));
            jdbc.update("""
                    INSERT INTO commerce.order_history (id, order_id, from_state, to_state, actor, reason, at)
                    VALUES (?, ?, 'PAID', 'FULFILLED', 'SYSTEM', 'FULFILLED', ?)
                    """, legacyExamHistId, legacyExamOrderId, Timestamp.from(examAt.plusSeconds(15)));

            jdbc.update("""
                    INSERT INTO commerce.payment
                        (id, order_id, attempt_seq, txn_ref, vnp_create_date, vnp_expire_date, amount_vnd,
                         state, is_duplicate, vnp_transaction_no, bank_code, card_type, pay_date, response_code,
                         created_at, updated_at, version)
                    VALUES (?, ?, 1, ?, '20261115150100', '20261115151600', 250000,
                            'SUCCEEDED', false, '14000002', 'NCB', 'ATM', '20261115150110', '00', ?, ?, 0)
                    """, legacyBundlePayId, legacyBundleOrderId, legacyBundleOrderCode + "01",
                    Timestamp.from(bundleAt.plusSeconds(1)), Timestamp.from(bundleAt.plusSeconds(10)));
            jdbc.update("""
                    INSERT INTO commerce.order_history (id, order_id, from_state, to_state, actor, reason, at)
                    VALUES (?, ?, 'PAID', 'FULFILLED', 'SYSTEM', 'FULFILLED', ?)
                    """, legacyBundleHistId, legacyBundleOrderId, Timestamp.from(bundleAt.plusSeconds(15)));

            // Ảnh JSON dựng từ hàng đầu đơn theo đúng cách develop buildOrderDetail / toSummary (trước khi có lines).
            Map<String, Object> examBenefits = GrantBenefits.of(true, true, "Ghi chú đề cũ").toMap();
            Map<String, Object> bundleBenefits = GrantBenefits.of(true, false, "Ghi chú bộ cũ").toMap();

            JsonNode expectedExamDetail = buildDevelopDetailJson(
                    legacyExamOrderId, legacyExamCode, buyer, ProductType.EXAM,
                    legacyExamId, 2, null, null, List.of("OPT-A", "OPT-B"),
                    "EX-LEG-1", "Đề hình cũ", 200_000L, autoPromo.getId(), 20_000L,
                    voucher.getId(), voucher.getCode(), 30_000L, DiscountApplied.COMBINED, 150_000L,
                    3, examBenefits, PaymentMethod.VNPAY, OrderState.FULFILLED,
                    examAt.plusSeconds(10), examAt.plusSeconds(15), examAt, examAt.plusSeconds(15),
                    List.of(new OrderItemView(legacyExamItemId, legacyExamId, 2, "EX-LEG-1", "Đề hình cũ",
                            List.of("OPT-A", "OPT-B"), 3, examBenefits, 1)),
                    List.of(new OrderPaymentView(legacyExamPayId, 1, legacyExamCode + "01", 150_000L,
                            PaymentState.SUCCEEDED, false, "14000001", "NCB", "ATM", "20261115150010", "00",
                            examAt.plusSeconds(1))),
                    List.of(new OrderHistoryView(legacyExamHistId, "PAID", "FULFILLED", "SYSTEM", "FULFILLED",
                            examAt.plusSeconds(15))));

            JsonNode expectedBundleDetail = buildDevelopDetailJson(
                    legacyBundleOrderId, legacyBundleOrderCode, buyer, ProductType.BUNDLE,
                    null, null, legacyBundleId, 3, List.of(),
                    legacyBundleCode, "Bộ đề hình cũ", 300_000L, bundlePromo.getId(), 50_000L,
                    null, null, 0L, DiscountApplied.PROMOTION_ONLY, 250_000L,
                    2, bundleBenefits, PaymentMethod.VNPAY, OrderState.FULFILLED,
                    bundleAt.plusSeconds(10), bundleAt.plusSeconds(15), bundleAt, bundleAt.plusSeconds(15),
                    List.of(
                            new OrderItemView(bItem1, childExam1, 1, "EX-BD-1", "Đề con 1",
                                    List.of("OPT-1"), 2, bundleBenefits, 10),
                            new OrderItemView(bItem2, childExam2, 1, "EX-BD-2", "Đề con 2",
                                    List.of("OPT-2"), 2, bundleBenefits, 20),
                            new OrderItemView(bItem3, childExam3, 1, "EX-BD-3", "Đề con 3",
                                    List.of("OPT-3"), 2, bundleBenefits, 30)),
                    List.of(new OrderPaymentView(legacyBundlePayId, 1, legacyBundleOrderCode + "01", 250_000L,
                            PaymentState.SUCCEEDED, false, "14000002", "NCB", "ATM", "20261115150110", "00",
                            bundleAt.plusSeconds(1))),
                    List.of(new OrderHistoryView(legacyBundleHistId, "PAID", "FULFILLED", "SYSTEM", "FULFILLED",
                            bundleAt.plusSeconds(15))));

            ArrayNode expectedSummaryItems = mapper.createArrayNode();
            expectedSummaryItems.add(buildDevelopSummaryJson(
                    legacyBundleOrderId, legacyBundleOrderCode, ProductType.BUNDLE, null, legacyBundleId,
                    legacyBundleCode, "Bộ đề hình cũ", 300_000L, 50_000L, 0L, DiscountApplied.PROMOTION_ONLY,
                    250_000L, 2, PaymentMethod.VNPAY, OrderState.FULFILLED,
                    bundleAt.plusSeconds(10), bundleAt.plusSeconds(15), bundleAt));
            expectedSummaryItems.add(buildDevelopSummaryJson(
                    legacyExamOrderId, legacyExamCode, ProductType.EXAM, legacyExamId, null,
                    "EX-LEG-1", "Đề hình cũ", 200_000L, 20_000L, 30_000L, DiscountApplied.COMBINED,
                    150_000L, 3, PaymentMethod.VNPAY, OrderState.FULFILLED,
                    examAt.plusSeconds(10), examAt.plusSeconds(15), examAt));

            for (UUID orderId : List.of(legacyExamOrderId, legacyBundleOrderId)) {
                assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM commerce.purchase_order_line WHERE order_id = ?", Integer.class, orderId))
                        .isEqualTo(1);
                assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM commerce.purchase_order_unit WHERE order_id = ?", Integer.class, orderId))
                        .isEqualTo(1);
                assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM commerce.purchase_order_item WHERE order_id = ? AND order_line_id IS NULL",
                        Integer.class, orderId)).isZero();
            }

            // So toàn bộ cây JSON GET /me/orders/{code} (trừ trường mới lines) với ảnh develop (trùng từng byte).
            ObjectNode actualExamDetail = (ObjectNode) mapper.readTree(
                    mockMvc.perform(get("/api/v1/me/orders/" + legacyExamCode).with(fixtures.asLearner(buyer)))
                            .andExpect(status().isOk())
                            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertThat(actualExamDetail.path("lines")).hasSize(1);
            actualExamDetail.remove("lines");
            assertThat(actualExamDetail).isEqualTo(expectedExamDetail);
            assertThat(mapper.writeValueAsString(actualExamDetail))
                    .isEqualTo(mapper.writeValueAsString(expectedExamDetail));

            ObjectNode actualBundleDetail = (ObjectNode) mapper.readTree(
                    mockMvc.perform(get("/api/v1/me/orders/" + legacyBundleOrderCode).with(fixtures.asLearner(buyer)))
                            .andExpect(status().isOk())
                            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertThat(actualBundleDetail.path("lines")).hasSize(1);
            actualBundleDetail.remove("lines");
            assertThat(actualBundleDetail).isEqualTo(expectedBundleDetail);
            assertThat(mapper.writeValueAsString(actualBundleDetail))
                    .isEqualTo(mapper.writeValueAsString(expectedBundleDetail));

            // So toàn bộ cây JSON GET /me/orders (trừ trường mới lineCount trên mỗi phần tử).
            JsonNode actualList = mapper.readTree(
                    mockMvc.perform(get("/api/v1/me/orders").with(fixtures.asLearner(buyer)))
                            .andExpect(status().isOk())
                            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
            ArrayNode actualSummaryItems = (ArrayNode) actualList.path("items");
            assertThat(actualSummaryItems).hasSize(2);
            for (JsonNode item : actualSummaryItems) {
                assertThat(item.path("lineCount").asInt()).isEqualTo(1);
                ((ObjectNode) item).remove("lineCount");
            }
            assertThat(actualSummaryItems).isEqualTo(expectedSummaryItems);
            assertThat(mapper.writeValueAsString(actualSummaryItems))
                    .isEqualTo(mapper.writeValueAsString(expectedSummaryItems));
        } finally {
            jdbc.update("DELETE FROM commerce.order_history WHERE order_id IN (?, ?)",
                    legacyExamOrderId, legacyBundleOrderId);
            jdbc.update("DELETE FROM commerce.payment WHERE order_id IN (?, ?)",
                    legacyExamOrderId, legacyBundleOrderId);
            jdbc.update("DELETE FROM commerce.purchase_order_item WHERE order_id IN (?, ?)",
                    legacyExamOrderId, legacyBundleOrderId);
            jdbc.update("DELETE FROM commerce.purchase_order WHERE id IN (?, ?)",
                    legacyExamOrderId, legacyBundleOrderId);
            jdbc.update("DELETE FROM commerce.bundle WHERE id = ?", legacyBundleId);
        }
    }

    private void insertLegacyBundleItem(
            UUID itemId, UUID orderId, UUID lineId, UUID examId, String examCode, String examName,
            List<String> optionCodes, int attemptsGranted, int position) {
        jdbc.update("""
                INSERT INTO commerce.purchase_order_item
                    (id, order_id, order_line_id, exam_id, exam_version_no, exam_code, exam_name, option_codes,
                     attempts_granted, benefits, position)
                VALUES (?, ?, ?, ?, 1, ?, ?, ?::text[], ?, '{"aiExplanation":true,"strengthWeakness":false,"note":"Ghi chú bộ cũ"}'::jsonb, ?)
                """, itemId, orderId, lineId, examId, examCode, examName,
                "{" + String.join(",", optionCodes) + "}", attemptsGranted, position);
    }

    private JsonNode buildDevelopDetailJson(
            UUID id, String code, CommerceTestFixtures.LearnerAccount buyer, ProductType productType,
            UUID examId, Integer examVersionNo, UUID bundleId, Integer bundleVersionNo, List<String> optionCodes,
            String productCode, String productName, long listPriceVnd, UUID promotionId, long promotionDiscountVnd,
            UUID voucherId, String voucherCode, long voucherDiscountVnd, DiscountApplied discountApplied,
            long amountDueVnd, int attemptsGranted, Map<String, Object> benefits, PaymentMethod paymentMethod,
            OrderState state, Instant paidAt, Instant fulfilledAt, Instant createdAt, Instant updatedAt,
            List<OrderItemView> items, List<OrderPaymentView> payments, List<OrderHistoryView> history)
            throws Exception {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("code", code);
        map.put("userId", buyer.id());
        map.put("buyerUsername", buyer.username());
        map.put("buyerFullName", buyer.fullName());
        map.put("productType", productType);
        map.put("examId", examId);
        map.put("examVersionNo", examVersionNo);
        map.put("bundleId", bundleId);
        map.put("bundleVersionNo", bundleVersionNo);
        map.put("optionCodes", optionCodes);
        map.put("productCode", productCode);
        map.put("productName", productName);
        map.put("listPriceVnd", listPriceVnd);
        map.put("promotionId", promotionId);
        map.put("promotionDiscountVnd", promotionDiscountVnd);
        map.put("voucherId", voucherId);
        map.put("voucherCode", voucherCode);
        map.put("voucherDiscountVnd", voucherDiscountVnd);
        map.put("discountApplied", discountApplied);
        map.put("amountDueVnd", amountDueVnd);
        map.put("attemptsGranted", attemptsGranted);
        map.put("benefits", benefits);
        map.put("paymentMethod", paymentMethod);
        map.put("state", state);
        map.put("replacedByOrderId", null);
        map.put("replacedByOrderCode", null);
        map.put("expiresAt", null);
        map.put("paidAt", paidAt);
        map.put("fulfilledAt", fulfilledAt);
        map.put("createdAt", createdAt);
        map.put("updatedAt", updatedAt);
        map.put("items", items);
        map.put("payments", payments);
        map.put("history", history);
        return mapper.readTree(mapper.writeValueAsString(map));
    }

    private JsonNode buildDevelopSummaryJson(
            UUID id, String code, ProductType productType, UUID examId, UUID bundleId,
            String productCode, String productName, long listPriceVnd, long promotionDiscountVnd,
            long voucherDiscountVnd, DiscountApplied discountApplied, long amountDueVnd, int attemptsGranted,
            PaymentMethod paymentMethod, OrderState state, Instant paidAt, Instant fulfilledAt, Instant createdAt)
            throws Exception {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("code", code);
        map.put("productType", productType);
        map.put("examId", examId);
        map.put("bundleId", bundleId);
        map.put("productCode", productCode);
        map.put("productName", productName);
        map.put("listPriceVnd", listPriceVnd);
        map.put("promotionDiscountVnd", promotionDiscountVnd);
        map.put("voucherDiscountVnd", voucherDiscountVnd);
        map.put("discountApplied", discountApplied);
        map.put("amountDueVnd", amountDueVnd);
        map.put("attemptsGranted", attemptsGranted);
        map.put("paymentMethod", paymentMethod);
        map.put("state", state);
        map.put("expiresAt", null);
        map.put("paidAt", paidAt);
        map.put("fulfilledAt", fulfilledAt);
        map.put("createdAt", createdAt);
        return mapper.readTree(mapper.writeValueAsString(map));
    }

    private static String shortToken() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }

    private UUID examIdByCode(String code) {
        return publishedExamPort.listPublishedExamIds().stream()
                .map(id -> publishedExamPort.findServing(id).orElse(null))
                .filter(s -> s != null && s.version() != null && code.equals(s.version().code()))
                .map(PublishedExamPort.ServingExam::examId)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing DS exam: " + code));
    }
}
