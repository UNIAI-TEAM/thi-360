package vn.unicom.thi360.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.bundle.devdata.BundleDevDataBuilder;
import vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.storefront.application.StorefrontProjectionService;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.OrderRequestBodies;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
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

        // Đơn 3 dòng: [MATH x 2, BUNDLE (chứa MATH, VAN, ANH) x 1, customC x 1].
        List<CartLineRequest> cart = List.of(
                new CartLineRequest(MATH_CODE, 2),
                new CartLineRequest(BUNDLE_CODE, 1),
                new CartLineRequest(customC.code(), 1));
        Map<String, Object> req = OrderRequestBodies.quotedCart(
                mockMvc, mapper, fixtures.asLearner(buyer), buyer.id(), cart, null);

        String createRaw = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "t5-leg-3-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OrderRequestBodies.toJson(mapper, req)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String orderCode = mapper.readTree(createRaw).path("order").path("code").asText();

        long expectedListTotal = mathPrice * 2L + bundlePrice + 120_000L;
        int expectedAttemptsTotal = (2 * mathAttempts) + (3 * bundleAttemptsPerExam) + 4;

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
                mockMvc, mapper, fixtures.asLearner(buyerMulti), buyerMulti.id(), twoLines, null);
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

    private UUID examIdByCode(String code) {
        return publishedExamPort.listPublishedExamIds().stream()
                .map(id -> publishedExamPort.findServing(id).orElse(null))
                .filter(s -> s != null && s.version() != null && code.equals(s.version().code()))
                .map(PublishedExamPort.ServingExam::examId)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing DS exam: " + code));
    }
}
