package vn.unicom.thi360.mobilecontract;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.gateway.MockVnpayGateway;
import vn.unicom.thi360.commerce.payment.gateway.VnpaySigner;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;

public class MobileCommerceFixturesIT extends AbstractIntegrationTest {

    public static final class Fixtures {
        public static final Set<String> SET = Set.of(
                "api/orders-list-200.json",
                "api/orders-list-200-empty.json",
                "api/orders-detail-200-pending-payment.json",
                "api/orders-detail-200-paid.json",
                "api/orders-detail-200-fulfilled.json",
                "api/orders-detail-200-replaced.json",
                "api/orders-detail-200-expired.json",
                "api/orders-detail-200-cancelled.json",
                "api/orders-detail-200-refunded.json",
                "api/orders-detail-200-payment-failed.json",
                "api/orders-detail-200-free-voucher.json",
                "api/orders-detail-200-duplicate-payment.json",
                "api/orders-detail-404-order-not-found.json",
                "api/orders-cancel-200.json",
                "api/orders-cancel-409-order-not-pending.json",
                "api/vnpay-return-200-succeeded.json",
                "api/vnpay-return-200-failed.json",
                "api/vnpay-return-200-pending.json",
                "api/vnpay-return-404-order-not-found.json",
                "api/vnpay-return-422-vnpay-signature-invalid.json");

        private Fixtures() {}
    }

    public static final Set<String> FIXTURES = Fixtures.SET;

    private static final Set<String> ORDER_DYNAMIC = Set.of(
            "id",
            "code",
            "userId",
            "buyerUsername",
            "buyerFullName",
            "paymentUrl",
            "txnRef",
            "productCode",
            "productName",
            "examId",
            "examCode",
            "examName",
            "voucherId",
            "voucherCode",
            "replacedByOrderId",
            "replacedByOrderCode",
            "expiresAt",
            "paidAt",
            "fulfilledAt",
            "cancelledAt",
            "refundedAt",
            "createdAt",
            "updatedAt",
            "at",
            "vnpCreateDate",
            "vnpExpireDate",
            "vnpTransactionNo",
            "$.history[*].reason",
            "$.order.history[*].reason");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;

    private CommerceTestFixtures fixtures;
    private MobileFixtureCertifier certifier;

    @BeforeEach
    void setUp() {
        fixtures = new CommerceTestFixtures(jdbc, objectMapper, catalogLookup, promotionRepository, testSecuritySupport);
        certifier = new MobileFixtureCertifier(objectMapper);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
    }

    @Test
    void allCommerceContractFixturesMatchLiveResponses() throws Exception {
        certifyOrderListDetailCancelFixtures();
        certifyVnpayReturnFixtures();
        certifier.assertCertifiedExactly(FIXTURES);
    }

    private void certifyOrderListDetailCancelFixtures() throws Exception {
        var buyer = fixtures.createLearner();
        var emptyBuyer = fixtures.createLearner();
        var freeBuyer = fixtures.createLearner();

        var product = fixtures.insertOnSaleProduct("HSA", 200_000L, 3);
        var freeVoucher = fixtures.createVoucher(
                "FREE", DiscountType.PERCENT, 100L, null, 10, 2, false, PromotionScope.ALL, PromotionAudienceType.ALL);

        Map<String, Object> redirectReq = Map.of(
                "code", product.code(),
                "expectedAccountId", buyer.id(),
                "expectedVersionNo", 1,
                "expectedAmountDue", 200_000L);
        MvcResult createRedirect = postOrder(buyer, "ord-redir-" + UUID.randomUUID(), redirectReq);
        JsonNode createdOrder = objectMapper.readTree(createRedirect.getResponse().getContentAsString()).path("order");
        String pendingOrderCode = createdOrder.path("code").asText();

        postOrder(buyer, "ord-reuse-" + UUID.randomUUID(), redirectReq);

        MvcResult createFulfilled = postOrder(freeBuyer, "ord-free-ok-" + UUID.randomUUID(), Map.of(
                "code", product.code(),
                "voucherCode", freeVoucher.getCode(),
                "expectedAccountId", freeBuyer.id(),
                "expectedVersionNo", 1,
                "expectedAmountDue", 0L));
        String freeFulfilledCode = objectMapper.readTree(createFulfilled.getResponse().getContentAsString())
                .path("order").path("code").asText();

        certifier.certify("api/orders-list-200.json", 200,
                mockMvc.perform(get("/api/v1/me/orders").with(fixtures.asLearner(buyer))).andReturn(),
                ORDER_DYNAMIC);
        certifier.certify("api/orders-list-200-empty.json", 200,
                mockMvc.perform(get("/api/v1/me/orders").with(fixtures.asLearner(emptyBuyer))).andReturn(),
                Set.of());

        certifier.certify("api/orders-detail-200-pending-payment.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + pendingOrderCode).with(fixtures.asLearner(buyer))).andReturn(),
                ORDER_DYNAMIC);

        certifier.certify("api/orders-detail-200-free-voucher.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + freeFulfilledCode).with(fixtures.asLearner(freeBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var detailBuyer = fixtures.createLearner();
        Instant now = Instant.now();

        var paidOrder = fixtures.insertStubOrder(
                detailBuyer, product, OrderState.PAID, PaymentMethod.VNPAY, 200_000L, now.plusSeconds(900), now);
        fixtures.insertStubPayment(paidOrder, 1, 200_000L, PaymentState.SUCCEEDED);
        certifier.certify("api/orders-detail-200-paid.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + paidOrder.code()).with(fixtures.asLearner(detailBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var fulfilledOrder = fixtures.insertStubOrder(
                detailBuyer, product, OrderState.FULFILLED, PaymentMethod.VNPAY, 200_000L, now.plusSeconds(900), now);
        jdbc.update("UPDATE commerce.purchase_order SET fulfilled_at = now() WHERE id = ?", fulfilledOrder.id());
        fixtures.insertStubPayment(fulfilledOrder, 1, 200_000L, PaymentState.SUCCEEDED);
        certifier.certify("api/orders-detail-200-fulfilled.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + fulfilledOrder.code()).with(fixtures.asLearner(detailBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var replacedOrder = fixtures.insertStubOrder(
                detailBuyer, product, OrderState.REPLACED, PaymentMethod.VNPAY, 200_000L, now.plusSeconds(900), null);
        jdbc.update("UPDATE commerce.purchase_order SET replaced_by_order_id = ? WHERE id = ?",
                fulfilledOrder.id(), replacedOrder.id());
        fixtures.insertStubPayment(replacedOrder, 1, 200_000L, PaymentState.CREATED);
        certifier.certify("api/orders-detail-200-replaced.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + replacedOrder.code()).with(fixtures.asLearner(detailBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var expiredOrder = fixtures.insertStubOrder(
                detailBuyer, product, OrderState.EXPIRED, PaymentMethod.VNPAY, 200_000L, now.minusSeconds(60), null);
        fixtures.insertStubPayment(expiredOrder, 1, 200_000L, PaymentState.CREATED);
        certifier.certify("api/orders-detail-200-expired.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + expiredOrder.code()).with(fixtures.asLearner(detailBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var cancelledOrder = fixtures.insertStubOrder(
                detailBuyer, product, OrderState.CANCELLED, PaymentMethod.VNPAY, 200_000L, now.plusSeconds(900), null);
        fixtures.insertStubPayment(cancelledOrder, 1, 200_000L, PaymentState.CREATED);
        certifier.certify("api/orders-detail-200-cancelled.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + cancelledOrder.code()).with(fixtures.asLearner(detailBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var refundedOrder = fixtures.insertStubOrder(
                detailBuyer, product, OrderState.REFUNDED, PaymentMethod.VNPAY, 200_000L, now.plusSeconds(900), now);
        jdbc.update("UPDATE commerce.purchase_order SET fulfilled_at = now() WHERE id = ?", refundedOrder.id());
        fixtures.insertStubPayment(refundedOrder, 1, 200_000L, PaymentState.SUCCEEDED);
        certifier.certify("api/orders-detail-200-refunded.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + refundedOrder.code()).with(fixtures.asLearner(detailBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var failedPayOrder = fixtures.insertStubOrder(
                detailBuyer, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY, 200_000L, now.plusSeconds(900), null);
        fixtures.insertStubPayment(failedPayOrder, 1, 200_000L, PaymentState.FAILED);
        certifier.certify("api/orders-detail-200-payment-failed.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + failedPayOrder.code()).with(fixtures.asLearner(detailBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var dupBuyer = fixtures.createLearner();
        var dupOrder = fixtures.insertStubOrder(
                dupBuyer, product, OrderState.FULFILLED, PaymentMethod.VNPAY, 200_000L, now.plusSeconds(900), now);
        jdbc.update("UPDATE commerce.purchase_order SET fulfilled_at = now() WHERE id = ?", dupOrder.id());
        fixtures.insertStubPayment(dupOrder, 1, 200_000L, PaymentState.SUCCEEDED);
        var dupPay2 = fixtures.insertStubPayment(dupOrder, 2, 200_000L, PaymentState.CREATED);
        callIpn(dupPay2.txnRef(), 200_000L, "93000991");
        certifier.certify("api/orders-detail-200-duplicate-payment.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + dupOrder.code()).with(fixtures.asLearner(dupBuyer))).andReturn(),
                ORDER_DYNAMIC);

        certifier.certify("api/orders-detail-404-order-not-found.json", 404,
                mockMvc.perform(get("/api/v1/me/orders/DH999999ZZZZZZ").with(fixtures.asLearner(buyer))).andReturn(),
                Set.of("traceId"));

        mockMvc.perform(post("/api/v1/me/orders/" + pendingOrderCode + "/pay")
                        .with(fixtures.asLearner(buyer)))
                .andExpect(status().isOk());

        certifier.certify("api/orders-cancel-200.json", 200,
                mockMvc.perform(post("/api/v1/me/orders/" + pendingOrderCode + "/cancel")
                                .with(fixtures.asLearner(buyer)))
                        .andReturn(),
                ORDER_DYNAMIC);

        certifier.certify("api/orders-cancel-409-order-not-pending.json", 409,
                mockMvc.perform(post("/api/v1/me/orders/" + pendingOrderCode + "/cancel")
                                .with(fixtures.asLearner(buyer)))
                        .andReturn(),
                Set.of("traceId"));
    }

    private void certifyVnpayReturnFixtures() throws Exception {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 200_000L, 3);
        var order = fixtures.insertStubOrder(
                buyer, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY,
                200_000L, Instant.now().plusSeconds(900), null);
        var payment = fixtures.insertStubPayment(order, 1, 200_000L, PaymentState.CREATED);

        certifier.certify("api/vnpay-return-200-succeeded.json", 200,
                getVnpayReturn(signedVnpayParams(payment.txnRef(), 200_000L, "00", "00")),
                Set.of("orderCode"));

        certifier.certify("api/vnpay-return-200-failed.json", 200,
                getVnpayReturn(signedVnpayParams(payment.txnRef(), 200_000L, "24", "02")),
                Set.of("orderCode"));

        certifier.certify("api/vnpay-return-200-pending.json", 200,
                getVnpayReturn(signedVnpayParams(payment.txnRef(), 200_000L, "99", "01")),
                Set.of("orderCode"));

        certifier.certify("api/vnpay-return-404-order-not-found.json", 404,
                getVnpayReturn(signedVnpayParams("DH999999ZZZZZZ01", 200_000L, "00", "00")),
                Set.of("traceId"));

        Map<String, String> tampered = new TreeMap<>(signedVnpayParams(payment.txnRef(), 200_000L, "00", "00"));
        tampered.put("vnp_Amount", "100");
        certifier.certify("api/vnpay-return-422-vnpay-signature-invalid.json", 422,
                getVnpayReturn(tampered),
                Set.of("traceId"));
    }

    private MvcResult postOrder(
            CommerceTestFixtures.LearnerAccount learner, String idempotencyKey, Map<String, Object> payload)
            throws Exception {
        return mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(learner))
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isCreated())
                .andReturn();
    }

    private MvcResult getVnpayReturn(Map<String, String> params) throws Exception {
        MockHttpServletRequestBuilder req = get("/api/v1/public/payments/vnpay/return");
        params.forEach(req::param);
        return mockMvc.perform(req).andReturn();
    }

    private void callIpn(String txnRef, long amountVnd, String txnNo) throws Exception {
        Map<String, String> params = new TreeMap<>();
        params.put("vnp_Amount", Long.toString(amountVnd * 100L));
        params.put("vnp_BankCode", "NCB");
        params.put("vnp_CardType", "ATM");
        params.put("vnp_OrderInfo", "Thanh toan don test");
        params.put("vnp_PayDate", "20261121100100");
        params.put("vnp_ResponseCode", "00");
        params.put("vnp_TmnCode", MockVnpayGateway.DEFAULT_MOCK_TMN_CODE);
        params.put("vnp_TransactionNo", txnNo);
        params.put("vnp_TransactionStatus", "00");
        params.put("vnp_TxnRef", txnRef);
        params.put("vnp_SecureHash", VnpaySigner.signPayParams(params, MockVnpayGateway.DEFAULT_MOCK_SECRET));
        MockHttpServletRequestBuilder req = get("/api/v1/public/payments/vnpay/ipn");
        params.forEach(req::param);
        mockMvc.perform(req).andExpect(status().isOk());
    }

    private static Map<String, String> signedVnpayParams(
            String txnRef, long amountVnd, String responseCode, String txnStatus) {
        Map<String, String> params = new TreeMap<>();
        params.put("vnp_Amount", Long.toString(amountVnd * 100L));
        params.put("vnp_BankCode", "NCB");
        params.put("vnp_CardType", "ATM");
        params.put("vnp_OrderInfo", "Thanh toan don test");
        params.put("vnp_PayDate", "20261121100100");
        params.put("vnp_ResponseCode", responseCode);
        params.put("vnp_TmnCode", MockVnpayGateway.DEFAULT_MOCK_TMN_CODE);
        params.put("vnp_TransactionNo", "92000001");
        params.put("vnp_TransactionStatus", txnStatus);
        params.put("vnp_TxnRef", txnRef);
        params.put("vnp_SecureHash", VnpaySigner.signPayParams(params, MockVnpayGateway.DEFAULT_MOCK_SECRET));
        return params;
    }
}
