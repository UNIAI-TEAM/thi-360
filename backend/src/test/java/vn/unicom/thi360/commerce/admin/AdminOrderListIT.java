package vn.unicom.thi360.commerce.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.support.PublishedExamSetSupport;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderSnapshot;
import vn.unicom.thi360.identity.spi.Permissions;

/**
 * Kiểm thử danh sách đơn hàng quản trị: cột, sắp xếp mặc định mới nhất trước, tìm kiếm {@code q},
 * bộ lọc ({@code examId}, {@code from/to}, {@code paymentStatus}, {@code refundStatus}, {@code paymentMethod}),
 * và suy diễn trạng thái thanh toán / hoàn tiền theo TM 8.1 & 9.1 (AC-2, AC-3).
 */
class AdminOrderListIT extends AbstractIntegrationTest {
    @DynamicPropertySource
    static void isolatedDatabase(DynamicPropertyRegistry registry) {
        PublishedExamSetSupport.pointAt(registry, PublishedExamSetSupport.createDatabase(
                POSTGRES, "order_list_" + UUID.randomUUID().toString().replace("-", "")));
    }

    @Autowired private vn.unicom.thi360.commerce.refund.infrastructure.RefundRepository refunds;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;

    private CommerceTestFixtures fixtures;

    @BeforeEach
    void setUp() {
        fixtures = new CommerceTestFixtures(jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);
    }

    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM commerce.refund");
        fixtures.cleanup();
    }

    @Test
    void listsOrdersNewestFirstWithRequiredColumnsSearchAndFilters() throws Exception {
        var buyer1 = fixtures.createLearner();
        var buyer2 = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        var examB = fixtures.insertOnSaleProduct("QDA", 150_000L, 1);

        Instant tBase = Instant.parse("2026-11-20T10:00:00Z");

        var o1 = fixtures.insertStubOrder(
                buyer1, examA, OrderState.FULFILLED, PaymentMethod.VNPAY, 200_000L, null, tBase.plusSeconds(30));
        setOrderTimestamps(o1.id(), tBase);
        var p1 = fixtures.insertStubPayment(o1, 1, 200_000L, PaymentState.SUCCEEDED);
        jdbc.update("UPDATE commerce.payment SET vnp_transaction_no = 'VNP99110011' WHERE id = ?", p1.id());

        var freeVoucher1 = fixtures.createVoucher(
                "ALF1", DiscountType.PERCENT, 100L, null, 10, 2, false,
                PromotionScope.ALL, PromotionAudienceType.ALL);
        var o2 = fixtures.insertOrder(
                buyer2, OrderSnapshot.freeByVoucher(examB, freeVoucher1, OrderState.PAID, tBase.plusSeconds(3600)));
        setOrderTimestamps(o2.id(), tBase.plusSeconds(3600));

        var o3 = fixtures.insertStubOrder(
                buyer2, examA, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY,
                200_000L, tBase.plusSeconds(8100), null);
        setOrderTimestamps(o3.id(), tBase.plusSeconds(7200));
        var p3 = fixtures.insertStubPayment(o3, 1, 200_000L, PaymentState.FAILED);
        jdbc.update("UPDATE commerce.payment SET vnp_transaction_no = 'VNP99330033' WHERE id = ?", p3.id());

        UUID adminId = UUID.randomUUID();

        // 1. Mặc định sắp xếp mới nhất trước và trả đủ cột TM 9.1.
        String listRaw = mockMvc.perform(get("/api/v1/admin/orders")
                        .with(asUser(adminId, "viewer", Permissions.ORDER_VIEW))
                        .param("from", tBase.minusSeconds(1).toString())
                        .param("to", tBase.plusSeconds(7201).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(3))
                .andExpect(jsonPath("$.items[0].orderId").value(o3.id().toString()))
                .andExpect(jsonPath("$.items[0].code").value(o3.code()))
                .andExpect(jsonPath("$.items[0].buyerUserId").value(buyer2.id().toString()))
                .andExpect(jsonPath("$.items[0].buyerUsername").value(buyer2.username()))
                .andExpect(jsonPath("$.items[0].buyerFullName").value(buyer2.fullName()))
                .andExpect(jsonPath("$.items[0].productType").value("EXAM"))
                .andExpect(jsonPath("$.items[0].examId").value(examA.examId().toString()))
                .andExpect(jsonPath("$.items[0].productCode").value(examA.code()))
                .andExpect(jsonPath("$.items[0].productName").value(examA.name()))
                .andExpect(jsonPath("$.items[0].listPriceVnd").value(200_000L))
                .andExpect(jsonPath("$.items[0].amountDueVnd").value(200_000L))
                .andExpect(jsonPath("$.items[0].paymentMethod").value("VNPAY"))
                .andExpect(jsonPath("$.items[0].orderState").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.items[0].paymentStatus").value("FAILED"))
                .andExpect(jsonPath("$.items[0].refundStatus").value("NONE"))
                .andExpect(jsonPath("$.items[0].needsReview").value(false))
                .andExpect(jsonPath("$.items[0].attentionTypes").isArray())
                .andExpect(jsonPath("$.items[0].createdAt").isNotEmpty())
                .andExpect(jsonPath("$.items[1].code").value(o2.code()))
                .andExpect(jsonPath("$.items[2].code").value(o1.code()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(mapper.readTree(listRaw).path("items").size()).isEqualTo(3);

        // 2. Tìm kiếm q không phân biệt hoa thường theo code, username, txnRef, vnpTransactionNo.
        mockMvc.perform(get("/api/v1/admin/orders")
                        .with(asUser(adminId, "viewer", Permissions.ORDER_VIEW))
                        .param("q", o1.code().toLowerCase()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].code").value(o1.code()));

        mockMvc.perform(get("/api/v1/admin/orders")
                        .with(asUser(adminId, "viewer", Permissions.ORDER_VIEW))
                        .param("q", buyer1.username().toUpperCase()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].code").value(o1.code()));

        mockMvc.perform(get("/api/v1/admin/orders")
                        .with(asUser(adminId, "viewer", Permissions.ORDER_VIEW))
                        .param("q", p3.txnRef().toLowerCase()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].code").value(o3.code()));

        mockMvc.perform(get("/api/v1/admin/orders")
                        .with(asUser(adminId, "viewer", Permissions.ORDER_VIEW))
                        .param("q", "vnp99110011"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].code").value(o1.code()));

        // 3. Lọc theo examId (khớp qua purchase_order_item), khoảng thời gian from/to và paymentMethod.
        mockMvc.perform(get("/api/v1/admin/orders")
                        .with(asUser(adminId, "viewer", Permissions.ORDER_VIEW))
                        .param("examId", examA.examId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items[0].code").value(o3.code()))
                .andExpect(jsonPath("$.items[1].code").value(o1.code()));

        mockMvc.perform(get("/api/v1/admin/orders")
                        .with(asUser(adminId, "viewer", Permissions.ORDER_VIEW))
                        .param("from", tBase.plusSeconds(3500).toString())
                        .param("to", tBase.plusSeconds(3700).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].code").value(o2.code()));

        mockMvc.perform(get("/api/v1/admin/orders")
                        .with(asUser(adminId, "viewer", Permissions.ORDER_VIEW))
                        .param("paymentMethod", "FREE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].code").value(o2.code()))
                .andExpect(jsonPath("$.items[0].paymentStatus").value("FREE"));

        // 4. Trang vượt quá tổng số trang (page=5) vẫn giữ nguyên totalItems & totalPages; q > 200 ký tự -> 400.
        mockMvc.perform(get("/api/v1/admin/orders")
                        .with(asUser(adminId, "viewer", Permissions.ORDER_VIEW))
                        .param("from", tBase.minusSeconds(1).toString())
                        .param("to", tBase.plusSeconds(7201).toString())
                        .param("page", "5")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.page").value(5))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalItems").value(3))
                .andExpect(jsonPath("$.totalPages").value(2));

        mockMvc.perform(get("/api/v1/admin/orders")
                        .with(asUser(adminId, "viewer", Permissions.ORDER_VIEW))
                        .param("q", "A".repeat(201)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("q"));
    }

    @Test
    void derivesPaymentStatusByPriorityAndRefundStatusAcrossAllStates() throws Exception {
        var buyer = fixtures.createLearner();
        var exam = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        UUID adminId = UUID.randomUUID();
        Instant base = Instant.now().minus(2, ChronoUnit.DAYS);

        // A. Thứ tự ưu tiên paymentStatus (TM 8.1): SUCCEEDED thắng PENDING và FAILED.
        var orderPaySucceeded = fixtures.insertStubOrder(
                buyer, exam, OrderState.PAID, PaymentMethod.VNPAY, 200_000L, null, base);
        fixtures.insertStubPayment(orderPaySucceeded, 1, 200_000L, PaymentState.FAILED);
        fixtures.insertStubPayment(orderPaySucceeded, 2, 200_000L, PaymentState.UNKNOWN);
        fixtures.insertStubPayment(orderPaySucceeded, 3, 200_000L, PaymentState.SUCCEEDED);

        // B. PENDING (CREATED hoặc UNKNOWN) thắng FAILED khi chưa có SUCCEEDED.
        var orderPayPending = fixtures.insertStubOrder(
                buyer, exam, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY, 200_000L, base.plusSeconds(900), null);
        fixtures.insertStubPayment(orderPayPending, 1, 200_000L, PaymentState.FAILED);
        fixtures.insertStubPayment(orderPayPending, 2, 200_000L, PaymentState.UNKNOWN);

        // C. FAILED khi mọi lần đều thất bại.
        var orderPayFailed = fixtures.insertStubOrder(
                buyer, exam, OrderState.EXPIRED, PaymentMethod.VNPAY, 200_000L, base.plusSeconds(900), null);
        fixtures.insertStubPayment(orderPayFailed, 1, 200_000L, PaymentState.FAILED);

        // D. FREE khi đơn miễn phí không có dòng payment.
        var freeVoucher2 = fixtures.createVoucher(
                "ALF2", DiscountType.PERCENT, 100L, null, 10, 2, false,
                PromotionScope.ALL, PromotionAudienceType.ALL);
        var orderPayFree = fixtures.insertOrder(
                buyer, OrderSnapshot.freeByVoucher(exam, freeVoucher2, OrderState.FULFILLED, base));

        // E. refundStatus: NONE, IN_PROGRESS (PROCESSING/UNKNOWN), PARTIAL, FULL (kể cả khi tổng thu > 1 lần SUCCEEDED).
        var orderRefundPartial = fixtures.insertStubOrder(
                buyer, exam, OrderState.FULFILLED, PaymentMethod.VNPAY, 200_000L, null, base);
        var pPartial = fixtures.insertStubPayment(orderRefundPartial, 1, 200_000L, PaymentState.SUCCEEDED);
        insertRefund(orderRefundPartial.id(), pPartial.id(), 50_000L, "SUCCEEDED");
        insertRefund(orderRefundPartial.id(), pPartial.id(), 50_000L, "FAILED");

        var orderRefundInProgress = fixtures.insertStubOrder(
                buyer, exam, OrderState.FULFILLED, PaymentMethod.VNPAY, 200_000L, null, base);
        var pInProg = fixtures.insertStubPayment(orderRefundInProgress, 1, 200_000L, PaymentState.SUCCEEDED);
        insertRefund(orderRefundInProgress.id(), pInProg.id(), 40_000L, "SUCCEEDED");
        insertRefund(orderRefundInProgress.id(), pInProg.id(), 60_000L, "UNKNOWN");

        var orderRefundProcessing = fixtures.insertStubOrder(
                buyer, exam, OrderState.FULFILLED, PaymentMethod.VNPAY, 200_000L, null, base);
        var pProc = fixtures.insertStubPayment(orderRefundProcessing, 1, 200_000L, PaymentState.SUCCEEDED);
        insertRefund(orderRefundProcessing.id(), pProc.id(), 50_000L, "PROCESSING");

        var orderRefundFull = fixtures.insertStubOrder(
                buyer, exam, OrderState.REFUNDED, PaymentMethod.VNPAY, 200_000L, null, base);
        var pFull = fixtures.insertStubPayment(orderRefundFull, 1, 200_000L, PaymentState.SUCCEEDED);
        insertRefund(orderRefundFull.id(), pFull.id(), 200_000L, "SUCCEEDED");

        // Kiểm tra lọc theo từng paymentStatus & refundStatus.
        assertFilterReturnsCodes(adminId, "paymentStatus", "SUCCEEDED", List.of(
                orderPaySucceeded.code(), orderRefundPartial.code(),
                orderRefundInProgress.code(), orderRefundProcessing.code(), orderRefundFull.code()));
        assertFilterReturnsCodes(adminId, "paymentStatus", "PENDING", List.of(orderPayPending.code()));
        assertFilterReturnsCodes(adminId, "paymentStatus", "FAILED", List.of(orderPayFailed.code()));
        assertFilterReturnsCodes(adminId, "paymentStatus", "FREE", List.of(orderPayFree.code()));

        assertFilterReturnsCodes(adminId, "refundStatus", "NONE", List.of(
                orderPaySucceeded.code(), orderPayPending.code(), orderPayFailed.code(), orderPayFree.code()));
        assertFilterReturnsCodes(adminId, "refundStatus", "IN_PROGRESS",
                List.of(orderRefundInProgress.code(), orderRefundProcessing.code()));
        assertFilterReturnsCodes(adminId, "refundStatus", "PARTIAL", List.of(orderRefundPartial.code()));
        assertFilterReturnsCodes(adminId, "refundStatus", "FULL", List.of(orderRefundFull.code()));
    }

    private void assertFilterReturnsCodes(
            UUID adminId, String paramName, String paramValue, List<String> expectedCodes) throws Exception {
        String raw = mockMvc.perform(get("/api/v1/admin/orders")
                        .with(asUser(adminId, "viewer", Permissions.ORDER_VIEW))
                        .param(paramName, paramValue)
                        .param("size", "50"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode items = mapper.readTree(raw).path("items");
        List<String> actualCodes = new ArrayList<>();
        for (JsonNode item : items) {
            assertThat(item.path(paramName).asText()).isEqualTo(paramValue);
            actualCodes.add(item.path("code").asText());
        }
        assertThat(actualCodes).containsExactlyInAnyOrderElementsOf(expectedCodes);
    }

    @Test
    void receiptsAndDrilldownUsePaymentDayRatherThanCreationDay() throws Exception {
        var product = fixtures.insertOnSaleProduct("HSA", 200_000L, 1);
        var buyer = fixtures.createLearner();
        Instant paid = Instant.parse("2030-01-01T17:00:00Z"); // 02/01 midnight in Vietnam
        var order = fixtures.insertStubOrder(buyer, product, OrderState.FULFILLED, PaymentMethod.VNPAY,
                200_000L, null, paid.minusSeconds(86_400));
        jdbc.update("UPDATE commerce.purchase_order SET paid_at=?,created_at=? WHERE id=?",
                Timestamp.from(paid), Timestamp.from(paid.minusSeconds(86_400)), order.id());
        var admin = asUser(UUID.randomUUID(), "viewer", Permissions.ORDER_VIEW);
        mockMvc.perform(get("/api/v1/admin/orders/receipts-report?end=2030-01-02&days=7").with(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].day").value("2030-01-02"))
                .andExpect(jsonPath("$[0].amountVnd").value(200_000)).andExpect(jsonPath("$[0].orders").value(1));
        mockMvc.perform(get("/api/v1/admin/orders").param("from", paid.toString())
                        .param("collected", "true").with(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].code").value(order.code()));
        mockMvc.perform(get("/api/v1/admin/orders/receipts-report?end=2030-01-02&days=7")
                        .with(asUser(UUID.randomUUID(), "grader", Permissions.GRADING_VIEW)))
                .andExpect(status().isForbidden());
    }

    @Test
    void receiptsByLine() throws Exception {
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examChild = fixtures.insertOnSaleProduct("HSA", 150_000L, 1);
        var autoPromo = fixtures.createAutoPromotion(
                "Promo A", DiscountType.AMOUNT, 20_000L, null,
                Instant.now().minusSeconds(600), Instant.now().plusSeconds(3600), null, PromotionScope.ALL);
        UUID bundleId = UUID.randomUUID();
        String bundleCode = "BND" + CommerceTestFixtures.shortToken();
        UUID examKindItemId = catalogLookup.findActiveItem("EXAM", "HSA").orElseThrow().id();
        jdbc.update("""
                INSERT INTO commerce.bundle(id,code,code_normalized,name,exam_kind_item_id,created_at,updated_at)
                VALUES (?,?,?,?,?,now(),now())
                """, bundleId, bundleCode, bundleCode.toLowerCase(), "Bundle B", examKindItemId);
        var buyer = fixtures.createLearner();
        Instant paid = Instant.parse("2030-01-05T04:00:00Z");

        var order = fixtures.insertOrder(buyer, new OrderSnapshot(
                OrderState.FULFILLED,
                PaymentMethod.VNPAY,
                List.of(
                        CommerceTestFixtures.OrderLineSnapshot.exam(
                                examA, 2, examA.attemptsGranted(), autoPromo.getId(), 20_000L, 0L,
                                List.of("OPT-A"), java.util.Map.of("aiExplanation", true)),
                        CommerceTestFixtures.OrderLineSnapshot.bundle(
                                bundleId, 1, bundleCode, "Bundle B", 1, 1,
                                List.of(CommerceTestFixtures.OrderUnitSnapshot.fullPrice(300_000L)),
                                List.of(CommerceTestFixtures.BundleExamSnapshot.from(examChild)),
                                java.util.Map.of("aiExplanation", true))),
                null,
                null,
                paid,
                paid,
                paid.minusSeconds(60)));
        jdbc.update("UPDATE commerce.purchase_order SET paid_at=?,created_at=? WHERE id=?",
                Timestamp.from(paid), Timestamp.from(paid.minusSeconds(60)), order.id());

        var admin = asUser(UUID.randomUUID(), "viewer", Permissions.ORDER_VIEW);
        var res = mockMvc.perform(get("/api/v1/admin/orders/receipts-report?end=2030-01-05&days=7").with(admin))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = mapper.readTree(res.getResponse().getContentAsString());
        assertThat(body.isArray()).isTrue();
        assertThat(body.size()).isEqualTo(2);

        java.util.Map<String, JsonNode> byProductId = new java.util.HashMap<>();
        for (JsonNode row : body) {
            byProductId.put(row.path("productId").asText(), row);
        }
        JsonNode rowA = byProductId.get(examA.examId().toString());
        assertThat(rowA).isNotNull();
        assertThat(rowA.path("day").asText()).isEqualTo("2030-01-05");
        assertThat(rowA.path("productType").asText()).isEqualTo("EXAM");
        assertThat(rowA.path("orders").asLong()).isEqualTo(1L);
        assertThat(rowA.path("amountVnd").asLong()).isEqualTo(160_000L);
        assertThat(rowA.path("dayOrders").asLong()).isEqualTo(1L);

        JsonNode rowB = byProductId.get(bundleId.toString());
        assertThat(rowB).isNotNull();
        assertThat(rowB.path("day").asText()).isEqualTo("2030-01-05");
        assertThat(rowB.path("productType").asText()).isEqualTo("BUNDLE");
        assertThat(rowB.path("orders").asLong()).isEqualTo(1L);
        assertThat(rowB.path("amountVnd").asLong()).isEqualTo(300_000L);
        assertThat(rowB.path("dayOrders").asLong()).isEqualTo(1L);

        var examC = fixtures.insertOnSaleProduct("HSA", 50_000L, 1);
        var sameDayOrder = fixtures.insertOrder(buyer, new OrderSnapshot(
                OrderState.FULFILLED,
                PaymentMethod.VNPAY,
                List.of(
                        CommerceTestFixtures.OrderLineSnapshot.exam(
                                examA, 1, examA.attemptsGranted(), null, 0L, 0L, List.of(), java.util.Map.of()),
                        CommerceTestFixtures.OrderLineSnapshot.exam(
                                examC, 1, examC.attemptsGranted(), null, 0L, 0L, List.of(), java.util.Map.of())),
                null,
                null,
                paid.plusSeconds(120),
                paid.plusSeconds(120),
                paid.plusSeconds(60)));
        jdbc.update("UPDATE commerce.purchase_order SET paid_at=?,created_at=? WHERE id=?",
                Timestamp.from(paid.plusSeconds(120)), Timestamp.from(paid.plusSeconds(60)), sameDayOrder.id());

        Instant prevPaid = Instant.parse("2029-12-28T04:00:00Z");
        var prevPeriodOrder = fixtures.insertOrder(buyer, new OrderSnapshot(
                OrderState.FULFILLED,
                PaymentMethod.VNPAY,
                List.of(
                        CommerceTestFixtures.OrderLineSnapshot.exam(
                                examA, 1, examA.attemptsGranted(), null, 0L, 0L, List.of(), java.util.Map.of()),
                        CommerceTestFixtures.OrderLineSnapshot.bundle(
                                bundleId, 1, bundleCode, "Bundle B", 1, 1,
                                List.of(CommerceTestFixtures.OrderUnitSnapshot.fullPrice(300_000L)),
                                List.of(CommerceTestFixtures.BundleExamSnapshot.from(examChild)),
                                java.util.Map.of())),
                null,
                null,
                prevPaid,
                prevPaid,
                prevPaid.minusSeconds(60)));
        jdbc.update("UPDATE commerce.purchase_order SET paid_at=?,created_at=? WHERE id=?",
                Timestamp.from(prevPaid), Timestamp.from(prevPaid.minusSeconds(60)), prevPeriodOrder.id());

        var resMulti = mockMvc.perform(get("/api/v1/admin/orders/receipts-report?end=2030-01-05&days=7")
                        .with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode multiBody = mapper.readTree(resMulti.getResponse().getContentAsString());
        assertThat(multiBody.size()).isEqualTo(5);

        java.util.Map<String, JsonNode> byDayProduct = new java.util.HashMap<>();
        for (JsonNode row : multiBody) {
            byDayProduct.put(row.path("day").asText() + ":" + row.path("productId").asText(), row);
        }
        assertThat(byDayProduct.get("2030-01-05:" + examA.examId()).path("orders").asLong()).isEqualTo(2L);
        assertThat(byDayProduct.get("2030-01-05:" + examA.examId()).path("amountVnd").asLong()).isEqualTo(260_000L);
        assertThat(byDayProduct.get("2030-01-05:" + examA.examId()).path("dayOrders").asLong()).isEqualTo(2L);

        assertThat(byDayProduct.get("2030-01-05:" + bundleId).path("orders").asLong()).isEqualTo(1L);
        assertThat(byDayProduct.get("2030-01-05:" + bundleId).path("amountVnd").asLong()).isEqualTo(300_000L);
        assertThat(byDayProduct.get("2030-01-05:" + bundleId).path("dayOrders").asLong()).isEqualTo(2L);

        assertThat(byDayProduct.get("2030-01-05:" + examC.examId()).path("orders").asLong()).isEqualTo(1L);
        assertThat(byDayProduct.get("2030-01-05:" + examC.examId()).path("amountVnd").asLong()).isEqualTo(50_000L);
        assertThat(byDayProduct.get("2030-01-05:" + examC.examId()).path("dayOrders").asLong()).isEqualTo(2L);

        assertThat(byDayProduct.get("2029-12-28:" + examA.examId()).path("orders").asLong()).isEqualTo(1L);
        assertThat(byDayProduct.get("2029-12-28:" + examA.examId()).path("dayOrders").asLong()).isEqualTo(1L);
        assertThat(byDayProduct.get("2029-12-28:" + bundleId).path("orders").asLong()).isEqualTo(1L);
        assertThat(byDayProduct.get("2029-12-28:" + bundleId).path("dayOrders").asLong()).isEqualTo(1L);
    }

    @Test
    void dateFilterUsesHalfOpenIntervalIncludingEndOfDayMicrosecondsAndExcludingNextMidnight() throws Exception {
        var product = fixtures.insertOnSaleProduct("HSA", 200_000L, 1);
        var buyer = fixtures.createLearner();

        // 2026-11-21 in VN (UTC+7): [2026-11-20T17:00:00Z, 2026-11-21T17:00:00Z)
        Instant fromStart = Instant.parse("2026-11-20T17:00:00Z");
        Instant endOfDayMicros = Instant.parse("2026-11-21T16:59:59.999500Z"); // 23:59:59.999500+07:00
        Instant nextDayMidnight = Instant.parse("2026-11-21T17:00:00Z");      // 2026-11-22T00:00:00+07:00

        var inDayOrder = fixtures.insertStubOrder(
                buyer, product, OrderState.FULFILLED, PaymentMethod.VNPAY, 200_000L, null, endOfDayMicros);
        jdbc.update("UPDATE commerce.purchase_order SET created_at = ?, updated_at = ?, paid_at = ? WHERE id = ?",
                Timestamp.from(endOfDayMicros), Timestamp.from(endOfDayMicros), Timestamp.from(endOfDayMicros), inDayOrder.id());

        var nextDayOrder = fixtures.insertStubOrder(
                buyer, product, OrderState.FULFILLED, PaymentMethod.VNPAY, 200_000L, null, nextDayMidnight);
        jdbc.update("UPDATE commerce.purchase_order SET created_at = ?, updated_at = ?, paid_at = ? WHERE id = ?",
                Timestamp.from(nextDayMidnight), Timestamp.from(nextDayMidnight), Timestamp.from(nextDayMidnight), nextDayOrder.id());

        var admin = asUser(UUID.randomUUID(), "viewer", Permissions.ORDER_VIEW);

        // Normal order list (created_at): includes .999500, excludes next day 00:00:00.
        mockMvc.perform(get("/api/v1/admin/orders")
                        .with(admin)
                        .param("from", fromStart.toString())
                        .param("to", nextDayMidnight.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].code").value(inDayOrder.code()));

        // Collected order list (paid_at): includes .999500, excludes next day 00:00:00.
        mockMvc.perform(get("/api/v1/admin/orders")
                        .with(admin)
                        .param("collected", "true")
                        .param("from", fromStart.toString())
                        .param("to", nextDayMidnight.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].code").value(inDayOrder.code()));
    }

    @Test
    void productFilterAnyLine() throws Exception {
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examB = fixtures.insertOnSaleProduct("HSA", 150_000L, 1);
        Instant paidAt = Instant.now();

        var onlyA = fixtures.insertCartOrder(
                buyer,
                OrderState.FULFILLED,
                PaymentMethod.VNPAY,
                paidAt,
                List.of(CommerceTestFixtures.OrderLineSnapshot.exam(examA)));
        var orderAB = fixtures.insertCartOrder(
                buyer,
                OrderState.FULFILLED,
                PaymentMethod.VNPAY,
                paidAt.plusSeconds(10),
                List.of(
                        CommerceTestFixtures.OrderLineSnapshot.exam(examA),
                        CommerceTestFixtures.OrderLineSnapshot.exam(examB)));

        var admin = asUser(UUID.randomUUID(), "viewer", Permissions.ORDER_VIEW);

        String rawB = mockMvc.perform(get("/api/v1/admin/orders")
                        .with(admin)
                        .param("productId", examB.examId().toString()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode itemsB = mapper.readTree(rawB).path("items");
        List<String> codesB = new ArrayList<>();
        for (JsonNode item : itemsB) {
            codesB.add(item.path("code").asText());
        }
        assertThat(codesB)
                .withFailMessage("expected: 1 order but was: %d", codesB.size())
                .containsExactly(orderAB.code());
        assertThat(itemsB.get(0).path("productName").asText()).isEqualTo(examA.name() + " +1");
        assertThat(itemsB.get(0).path("lineCount").asInt()).isEqualTo(2);
        assertThat(itemsB.get(0).path("listPriceVnd").asLong()).isEqualTo(250_000L);

        String rawA = mockMvc.perform(get("/api/v1/admin/orders")
                        .with(asPlatformAdmin())
                        .param("productId", examA.examId().toString()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode itemsA = mapper.readTree(rawA).path("items");
        List<String> codesA = new ArrayList<>();
        for (JsonNode item : itemsA) {
            codesA.add(item.path("code").asText());
        }
        assertThat(codesA).containsExactlyInAnyOrder(onlyA.code(), orderAB.code());
    }

    private void setOrderTimestamps(UUID orderId, Instant createdAt) {
        jdbc.update("UPDATE commerce.purchase_order SET created_at = ?, updated_at = ? WHERE id = ?",
                Timestamp.from(createdAt), Timestamp.from(createdAt), orderId);
    }

    private void insertRefund(UUID orderId, UUID paymentId, long amountVnd, String state) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.refund
                    (id, vnp_request_id, idempotency_key, payment_id, order_id, amount_vnd, kind, state,
                     reason, requested_by, requested_by_id, requested_at,
                     created_at, updated_at, version)
                VALUES (?, ?, ?, ?, ?, ?, 'API', ?, 'Test refund', 'ops', ?, now(), now(), now(), 0)
                """,
                id,
                UUID.randomUUID().toString().replace("-", ""),
                "list-it-" + UUID.randomUUID(),
                paymentId,
                orderId,
                amountVnd,
                state.equals("SUCCEEDED") ? "PROCESSING" : state,
                UUID.randomUUID());
        if (state.equals("SUCCEEDED")) {
            var refund = refunds.findById(id).orElseThrow();
            refund.markSucceeded("00", "00", null, "Fixture gateway completion", refund.getRequestedAt().plusSeconds(1));
            refunds.saveAndFlush(refund);
        }
    }
}
