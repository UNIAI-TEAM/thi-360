package vn.unicom.thi360.commerce.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.gateway.MockVnpayGateway;
import vn.unicom.thi360.commerce.payment.gateway.VnpaySigner;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.SecurityProperties;

/**
 * Kiểm thử thao tác bỏ cờ cần rà soát {@code POST /api/v1/admin/orders/{code}/review/resolve} (UNI-3216).
 */
class OrderReviewResolveIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private OutboxRelay outboxRelay;
    @Autowired private SecurityProperties securityProperties;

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
    void resolveClearsFlagRecordsHistoryAndAuditAndAllowsReflagging() throws Exception {
        var buyer = fixtures.createLearner(true, "vi");
        var exam = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        var order = fixtures.insertStubOrder(
                buyer, exam, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY,
                200_000L, Instant.now().plusSeconds(900), null);
        var p1 = fixtures.insertStubPayment(order, 1, 200_000L, PaymentState.CREATED);

        // Bật cờ qua IPN 07 thật.
        callIpn(p1.txnRef(), 200_000L, "07", "01", "90081001");
        Map<String, Object> flaggedRow = jdbc.queryForMap(
                "SELECT needs_review, review_reason FROM commerce.purchase_order WHERE id = ?", order.id());
        assertThat(flaggedRow.get("needs_review")).isEqualTo(true);
        assertThat(flaggedRow.get("review_reason")).isEqualTo("VNPAY_IPN_RESPONSE_07");

        UUID adminId = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/admin/orders/" + order.code() + "/review/resolve")
                        .with(asUser(adminId, "ops-recover", Permissions.ORDER_RECOVER))
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "reason", "Da kiem tra giao dich nghi ngo tren VNPAY portal, khong co sai lech",
                                "evidenceRef", "RECON-20261211-01"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(order.code()))
                .andExpect(jsonPath("$.needsReview").value(false))
                .andExpect(jsonPath("$.reviewReason").value(nullValue()))
                .andExpect(jsonPath("$.attentionTypes", not(hasItem("NEEDS_REVIEW"))))
                .andExpect(jsonPath("$.orderHistory[?(@.actor=='ops-recover')].reason",
                        hasItem("ORDER_REVIEW_RESOLVED:VNPAY_IPN_RESPONSE_07:RECON-20261211-01")));

        Map<String, Object> clearedRow = jdbc.queryForMap(
                "SELECT needs_review, review_reason FROM commerce.purchase_order WHERE id = ?", order.id());
        assertThat(clearedRow.get("needs_review")).isEqualTo(false);
        assertThat(clearedRow.get("review_reason")).isNull();

        while (outboxRelay.relayBatch() > 0) {
            // Đẩy outbox.
        }
        Map<String, Object> auditRow = jdbc.queryForMap("""
                SELECT actor_username, reason,
                       before->>'needsReview' AS before_needs_review,
                       before->>'reviewReason' AS before_review_reason,
                       after->>'needsReview' AS after_needs_review,
                       after->>'previousReviewReason' AS after_prev_reason,
                       after->>'evidenceRef' AS after_evidence_ref
                FROM audit.audit_event
                WHERE module = 'commerce' AND action = 'ORDER_REVIEW_RESOLVED' AND target_id = ?
                """, order.id().toString());
        assertThat(auditRow.get("actor_username")).isEqualTo("ops-recover");
        assertThat(auditRow.get("reason"))
                .isEqualTo("Da kiem tra giao dich nghi ngo tren VNPAY portal, khong co sai lech");
        assertThat(auditRow.get("before_needs_review")).isEqualTo("true");
        assertThat(auditRow.get("before_review_reason")).isEqualTo("VNPAY_IPN_RESPONSE_07");
        assertThat(auditRow.get("after_needs_review")).isEqualTo("false");
        assertThat(auditRow.get("after_prev_reason")).isEqualTo("VNPAY_IPN_RESPONSE_07");
        assertThat(auditRow.get("after_evidence_ref")).isEqualTo("RECON-20261211-01");

        // Sự kiện mới về sau (ví dụ IPN 99 trên lần thanh toán mới) vẫn bật lại cờ như cũ.
        var p2 = fixtures.insertStubPayment(order, 2, 200_000L, PaymentState.CREATED);
        callIpn(p2.txnRef(), 200_000L, "99", "01", "90081002");
        Map<String, Object> reflaggedRow = jdbc.queryForMap(
                "SELECT needs_review, review_reason FROM commerce.purchase_order WHERE id = ?", order.id());
        assertThat(reflaggedRow.get("needs_review")).isEqualTo(true);
        assertThat(reflaggedRow.get("review_reason")).isEqualTo("VNPAY_IPN_RESPONSE_99");
    }

    @Test
    void rejectsWhenNotFlaggedAndReturns404ForUnknownOrder() throws Exception {
        var buyer = fixtures.createLearner(true, "vi");
        var exam = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        var order = fixtures.insertStubOrder(
                buyer, exam, OrderState.FULFILLED, PaymentMethod.VNPAY,
                200_000L, null, Instant.now());

        UUID adminId = UUID.randomUUID();
        String body = mapper.writeValueAsString(Map.of(
                "reason", "Thu bo co khi don khong co co",
                "evidenceRef", "EV-NONE"));

        // Đơn không có cờ -> 409 ORDER_REVIEW_NOT_FLAGGED.
        mockMvc.perform(post("/api/v1/admin/orders/" + order.code() + "/review/resolve")
                        .with(asUser(adminId, "ops-recover", Permissions.ORDER_RECOVER))
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_REVIEW_NOT_FLAGGED"));

        // Không tìm thấy đơn -> 404 ORDER_NOT_FOUND.
        mockMvc.perform(post("/api/v1/admin/orders/DH-NOT-EXISTS/review/resolve")
                        .with(asUser(adminId, "ops-recover", Permissions.ORDER_RECOVER))
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
    }

    @Test
    void validatesReasonAndEvidenceRef() throws Exception {
        var buyer = fixtures.createLearner(true, "vi");
        var exam = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        var order = fixtures.insertStubOrder(
                buyer, exam, OrderState.FULFILLED, PaymentMethod.VNPAY,
                200_000L, null, Instant.now());
        jdbc.update("UPDATE commerce.purchase_order SET needs_review = true, review_reason = 'DOUBLE_CHARGE_REPLACED_ORDER' WHERE id = ?",
                order.id());

        UUID adminId = UUID.randomUUID();
        String url = "/api/v1/admin/orders/" + order.code() + "/review/resolve";

        // Lý do trống -> 400.
        mockMvc.perform(post(url)
                        .with(asUser(adminId, "ops-recover", Permissions.ORDER_RECOVER))
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("reason", "   ", "evidenceRef", "EV-1"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // Lý do > 1000 ký tự -> 400.
        mockMvc.perform(post(url)
                        .with(asUser(adminId, "ops-recover", Permissions.ORDER_RECOVER))
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("reason", "a".repeat(1001), "evidenceRef", "EV-1"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // Chứng từ trống -> 400.
        mockMvc.perform(post(url)
                        .with(asUser(adminId, "ops-recover", Permissions.ORDER_RECOVER))
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("reason", "Ly do hop le", "evidenceRef", ""))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // Chứng từ > 200 ký tự -> 400.
        mockMvc.perform(post(url)
                        .with(asUser(adminId, "ops-recover", Permissions.ORDER_RECOVER))
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("reason", "Ly do hop le", "evidenceRef", "e".repeat(201)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void requiresOrderRecoverPermissionAndAllowsPlatformAdmin() throws Exception {
        var buyer = fixtures.createLearner(true, "vi");
        var exam = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        var order = fixtures.insertStubOrder(
                buyer, exam, OrderState.FULFILLED, PaymentMethod.VNPAY,
                200_000L, null, Instant.now());
        jdbc.update("UPDATE commerce.purchase_order SET needs_review = true, review_reason = 'DOUBLE_CHARGE_REPLACED_ORDER' WHERE id = ?",
                order.id());

        String url = "/api/v1/admin/orders/" + order.code() + "/review/resolve";
        String body = mapper.writeValueAsString(Map.of(
                "reason", "Da xu ly xong doi soat",
                "evidenceRef", "EV-PERM-01"));

        // Không có phiên -> 401.
        mockMvc.perform(post(url)
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        // Thiếu ORDER.RECOVER -> 403.
        mockMvc.perform(post(url)
                        .with(asUser(UUID.randomUUID(), "viewer-refunder", Permissions.ORDER_VIEW, Permissions.ORDER_REFUND))
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Học viên -> 403.
        mockMvc.perform(post(url)
                        .with(fixtures.asLearner(buyer))
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Cờ vẫn nguyên khi bị từ chối.
        assertThat(jdbc.queryForObject(
                "SELECT needs_review FROM commerce.purchase_order WHERE id = ?", Boolean.class, order.id()))
                .isTrue();

        // Super admin (PLATFORM_ADMIN / MASTER) qua cổng như mọi endpoint admin.
        mockMvc.perform(post(url)
                        .with(asPlatformAdmin())
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.needsReview").value(false))
                .andExpect(jsonPath("$.reviewReason").value(nullValue()));
    }

    private void callIpn(String txnRef, long amountVnd, String responseCode, String txStatus, String txnNo)
            throws Exception {
        Map<String, String> params = new TreeMap<>();
        params.put("vnp_Amount", Long.toString(amountVnd * 100L));
        params.put("vnp_BankCode", "NCB");
        params.put("vnp_CardType", "ATM");
        params.put("vnp_OrderInfo", "Thanh toan don test");
        params.put("vnp_PayDate", "20261211100100");
        params.put("vnp_ResponseCode", responseCode);
        params.put("vnp_TmnCode", MockVnpayGateway.DEFAULT_MOCK_TMN_CODE);
        params.put("vnp_TransactionNo", txnNo);
        params.put("vnp_TransactionStatus", txStatus);
        params.put("vnp_TxnRef", txnRef);
        params.put("vnp_SecureHash", VnpaySigner.signPayParams(params, MockVnpayGateway.DEFAULT_MOCK_SECRET));
        MockHttpServletRequestBuilder req = get("/api/v1/public/payments/vnpay/ipn");
        params.forEach(req::param);
        mockMvc.perform(req).andExpect(status().isOk()).andExpect(jsonPath("$.RspCode").value("00"));
    }
}
