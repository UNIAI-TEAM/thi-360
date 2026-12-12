package vn.unicom.thi360.commerce.fulfillment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.expiry.OrderExpiryService;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.gateway.MockVnpayGateway;
import vn.unicom.thi360.commerce.payment.gateway.VnpaySigner;
import vn.unicom.thi360.commerce.payment.vnpay.VnpayTestClockConfig;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService.ReserveRequest;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderUnitSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.VoucherSnapshot;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.security.SecurityProperties;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(VnpayTestClockConfig.class)
class CartLifecycleIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private PromotionRedemptionService promotionRedemptionService;
    @Autowired private OrderExpiryService orderExpiryService;
    @Autowired private FulfillmentService fulfillmentService;
    @Autowired private SecurityProperties securityProperties;
    @Autowired private MutableClock mutableClock;

    private CommerceTestFixtures fixtures;

    @BeforeEach
    void setUp() {
        mutableClock.setAt(Instant.now());
        fixtures = new CommerceTestFixtures(jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);
    }

    @AfterEach
    void tearDown() {
        mutableClock.reset();
        fixtures.cleanup();
    }

    @Test
    void expireThenLatePayment() throws Exception {
        Instant t0 = mutableClock.instant();
        var buyer1 = fixtures.createLearner();
        var buyer2 = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examB = fixtures.insertOnSaleProduct("QDA", 200_000L, 3);

        var headerlessAuto = fixtures.createAutoPromotion(
                "AC34 Headerless Auto", DiscountType.AMOUNT, 20_000L, null,
                t0.minus(1, ChronoUnit.HOURS), t0.plus(1, ChronoUnit.DAYS),
                1, PromotionScope.ALL);
        var orderHeaderless = fixtures.insertOrder(buyer1, new OrderSnapshot(
                OrderState.PENDING_PAYMENT,
                PaymentMethod.VNPAY,
                List.of(OrderLineSnapshot.exam(examA)),
                null,
                t0.minusSeconds(60),
                null,
                null,
                t0.minusSeconds(960)));
        fixtures.insertStubPayment(orderHeaderless, 1, 100_000L, PaymentState.FAILED);
        promotionRedemptionService.reserveForOrder(
                buyer1.id(), orderHeaderless.id(), orderHeaderless.code(),
                List.of(new ReserveRequest(headerlessAuto.getId(), 20_000L)));

        orderExpiryService.expirePendingOrders();

        assertThat(orderState(orderHeaderless.id())).isEqualTo("EXPIRED");
        assertThat(redemptionState(orderHeaderless.id(), headerlessAuto.getId())).isEqualTo("RELEASED");
        assertThat(promoStat(headerlessAuto.getId(), "used_count")).isZero();

        var competingOrder0 = fixtures.insertCartOrder(
                buyer2, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY, null,
                List.of(OrderLineSnapshot.exam(examA)));
        promotionRedemptionService.reserveForOrder(
                buyer2.id(), competingOrder0.id(), competingOrder0.code(),
                List.of(new ReserveRequest(headerlessAuto.getId(), 20_000L)));
        assertThat(promoStat(headerlessAuto.getId(), "used_count")).isEqualTo(1);

        var latePay0 = fixtures.insertStubPayment(orderHeaderless, 2, 100_000L, PaymentState.CREATED);
        sendIpn(latePay0.txnRef(), 100_000L, "97000001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.RspCode").value("00"));
        assertThat(orderState(orderHeaderless.id())).isEqualTo("FULFILLED");
        assertThat(redemptionState(orderHeaderless.id(), headerlessAuto.getId())).isEqualTo("CONFIRMED");
        assertThat(promoStat(headerlessAuto.getId(), "used_count")).isEqualTo(2);
        assertThat(promoStat(headerlessAuto.getId(), "over_limit_count")).isEqualTo(1);

        var auto1 = fixtures.createAutoPromotion(
                "AC34 Auto 1", DiscountType.AMOUNT, 20_000L, null,
                t0.minus(1, ChronoUnit.HOURS), t0.plus(1, ChronoUnit.DAYS),
                1, PromotionScope.ALL);
        var auto2 = fixtures.createAutoPromotion(
                "AC34 Auto 2", DiscountType.AMOUNT, 30_000L, null,
                t0.minus(1, ChronoUnit.HOURS), t0.plus(1, ChronoUnit.DAYS),
                1, PromotionScope.ALL);
        var voucher = fixtures.createVoucher(
                "AC34V", DiscountType.AMOUNT, 50_000L, null,
                t0.minus(1, ChronoUnit.HOURS), t0.plus(1, ChronoUnit.DAYS),
                1, 1, true, PromotionScope.ALL, PromotionAudienceType.ALL);

        OrderLineSnapshot line1 = OrderLineSnapshot.exam(
                examA, 2, 2, auto1.getId(), 20_000L, 10_000L,
                List.of("OPT-A"), Map.of("aiExplanation", true));
        OrderLineSnapshot line2 = OrderLineSnapshot.exam(
                examB, 1, 3, auto2.getId(), 30_000L, 30_000L,
                List.of("OPT-B"), Map.of("aiExplanation", false));
        var order = fixtures.insertOrder(buyer1, new OrderSnapshot(
                OrderState.PENDING_PAYMENT,
                PaymentMethod.VNPAY,
                List.of(line1, line2),
                new VoucherSnapshot(voucher.getId(), voucher.getCode(), 50_000L),
                t0.minusSeconds(60),
                null,
                null,
                t0.minusSeconds(960)));
        fixtures.insertStubPayment(order, 1, 280_000L, PaymentState.FAILED);
        promotionRedemptionService.reserveForOrder(
                buyer1.id(), order.id(), order.code(),
                List.of(
                        new ReserveRequest(auto1.getId(), 40_000L),
                        new ReserveRequest(auto2.getId(), 30_000L),
                        new ReserveRequest(voucher.getId(), 50_000L)));

        assertThat(promoStat(auto1.getId(), "used_count")).isEqualTo(1);
        assertThat(promoStat(auto2.getId(), "used_count")).isEqualTo(1);
        assertThat(promoStat(voucher.getId(), "used_count")).isEqualTo(1);

        orderExpiryService.expirePendingOrders();

        assertThat(orderState(order.id())).isEqualTo("EXPIRED");
        for (UUID promoId : List.of(auto1.getId(), auto2.getId(), voucher.getId())) {
            assertThat(redemptionState(order.id(), promoId)).isEqualTo("RELEASED");
            assertThat(promoStat(promoId, "used_count")).isZero();
        }

        var buyer3 = fixtures.createLearner();
        var competingOrder = fixtures.insertCartOrder(
                buyer3, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY, null,
                List.of(OrderLineSnapshot.exam(examB)));
        promotionRedemptionService.reserveForOrder(
                buyer3.id(), competingOrder.id(), competingOrder.code(),
                List.of(
                        new ReserveRequest(auto1.getId(), 20_000L),
                        new ReserveRequest(auto2.getId(), 30_000L),
                        new ReserveRequest(voucher.getId(), 50_000L)));

        var latePayment = fixtures.insertStubPayment(order, 2, 280_000L, PaymentState.CREATED);
        sendIpn(latePayment.txnRef(), 280_000L, "97000002")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.RspCode").value("00"));

        assertThat(orderState(order.id())).isEqualTo("FULFILLED");
        for (UUID promoId : List.of(auto1.getId(), auto2.getId(), voucher.getId())) {
            assertThat(redemptionState(order.id(), promoId)).isEqualTo("CONFIRMED");
            assertThat(promoStat(promoId, "used_count")).isEqualTo(2);
            assertThat(promoStat(promoId, "over_limit_count")).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.entitlement_grant WHERE order_id = ?", Integer.class, order.id()))
                .isEqualTo(2);
        assertThat(attemptsLeft(buyer1.id(), examA.examId())).isEqualTo(6);
        assertThat(attemptsLeft(buyer1.id(), examB.examId())).isEqualTo(3);

        sendIpn(latePayment.txnRef(), 280_000L, "97000002")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.RspCode").value("02"));
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.entitlement_grant WHERE order_id = ?", Integer.class, order.id()))
                .isEqualTo(2);
    }

    @Test
    void lateSuccessReviewReclaimsHeaderlessRedemption() throws Exception {
        Instant t0 = mutableClock.instant();
        var buyer1 = fixtures.createLearner();
        var buyer2 = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var autoPromo = fixtures.createAutoPromotion(
                "AC34 Review Auto", DiscountType.AMOUNT, 20_000L, null,
                t0.minus(1, ChronoUnit.HOURS), t0.plus(1, ChronoUnit.DAYS),
                1, PromotionScope.ALL);

        var order = fixtures.insertOrder(buyer1, new OrderSnapshot(
                OrderState.PENDING_PAYMENT,
                PaymentMethod.VNPAY,
                List.of(OrderLineSnapshot.exam(examA)),
                null,
                t0.minusSeconds(60),
                null,
                null,
                t0.minusSeconds(960)));
        var failedPayment = fixtures.insertStubPayment(order, 1, 100_000L, PaymentState.FAILED);
        promotionRedemptionService.reserveForOrder(
                buyer1.id(), order.id(), order.code(),
                List.of(new ReserveRequest(autoPromo.getId(), 20_000L)));

        orderExpiryService.expirePendingOrders();
        assertThat(orderState(order.id())).isEqualTo("EXPIRED");
        assertThat(redemptionState(order.id(), autoPromo.getId())).isEqualTo("RELEASED");

        var competing = fixtures.insertCartOrder(
                buyer2, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY, null,
                List.of(OrderLineSnapshot.exam(examA)));
        promotionRedemptionService.reserveForOrder(
                buyer2.id(), competing.id(), competing.code(),
                List.of(new ReserveRequest(autoPromo.getId(), 20_000L)));

        jdbc.update("UPDATE commerce.payment SET late_success_review = 'PENDING', late_success_at = now() WHERE id = ?",
                failedPayment.id());

        mockMvc.perform(post("/api/v1/admin/orders/" + order.code() + "/payments/" + failedPayment.id() + "/late-success")
                        .with(asUser(UUID.randomUUID(), "ops-recover", Permissions.ORDER_RECOVER))
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .header("Idempotency-Key", "t6-ls-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "decision", "ACCEPT",
                                "reason", "Doi soat sao ke khop giao dich",
                                "evidenceRef", "RECON-T6-01"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("FULFILLED"));

        assertThat(redemptionState(order.id(), autoPromo.getId())).isEqualTo("CONFIRMED");
        assertThat(promoStat(autoPromo.getId(), "used_count")).isEqualTo(2);
        assertThat(promoStat(autoPromo.getId(), "over_limit_count")).isEqualTo(1);
        assertThat(attemptsLeft(buyer1.id(), examA.examId())).isEqualTo(2);
    }

    @Test
    void dealSlotReturnsOnExpiry() {
        Instant t0 = mutableClock.instant();
        var buyer = fixtures.createLearner();
        var examG = fixtures.insertOnSaleProduct("HSA", 50_000L, 1);
        var dealPromo = fixtures.createAutoPromotion(
                "AC66 Free Deal", DiscountType.PERCENT, 100L, null,
                t0.minus(1, ChronoUnit.HOURS), t0.plus(1, ChronoUnit.DAYS),
                10, PromotionScope.ALL);
        jdbc.update("UPDATE commerce.promotion SET per_user_limit = 1 WHERE id = ?", dealPromo.getId());

        OrderLineSnapshot line = OrderLineSnapshot.examUnits(
                examG,
                1,
                List.of(
                        new OrderUnitSnapshot(50_000L, dealPromo.getId(), 50_000L, 0L),
                        OrderUnitSnapshot.fullPrice(50_000L),
                        OrderUnitSnapshot.fullPrice(50_000L)),
                List.of("OPT-A"),
                Map.of("aiExplanation", true));
        var pendingOrder = fixtures.insertOrder(buyer, new OrderSnapshot(
                OrderState.PENDING_PAYMENT,
                PaymentMethod.VNPAY,
                List.of(line),
                null,
                t0.minusSeconds(60),
                null,
                null,
                t0.minusSeconds(960)));
        fixtures.insertStubPayment(pendingOrder, 1, 100_000L, PaymentState.FAILED);
        promotionRedemptionService.reserveForOrder(
                buyer.id(), pendingOrder.id(), pendingOrder.code(),
                List.of(new ReserveRequest(dealPromo.getId(), 50_000L)));

        assertThat(activeUnitsForUser(dealPromo.getId(), buyer.id())).isEqualTo(1);

        var blockedOrder = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.FREE, t0,
                List.of(OrderLineSnapshot.exam(
                        examG, 1, 1, dealPromo.getId(), 50_000L, 0L,
                        List.of("OPT-A"), Map.of("aiExplanation", true))));
        assertThatThrownBy(() -> promotionRedemptionService.reserveForOrder(
                buyer.id(), blockedOrder.id(), blockedOrder.code(),
                List.of(new ReserveRequest(dealPromo.getId(), 50_000L))))
                .isInstanceOf(BusinessRuleException.class);

        orderExpiryService.expirePendingOrders();

        assertThat(orderState(pendingOrder.id())).isEqualTo("EXPIRED");
        assertThat(redemptionState(pendingOrder.id(), dealPromo.getId())).isEqualTo("RELEASED");
        assertThat(activeUnitsForUser(dealPromo.getId(), buyer.id())).isZero();
        assertThat(promoStat(dealPromo.getId(), "used_count")).isZero();

        promotionRedemptionService.reserveForOrder(
                buyer.id(), blockedOrder.id(), blockedOrder.code(),
                List.of(new ReserveRequest(dealPromo.getId(), 50_000L)));
        assertThat(activeUnitsForUser(dealPromo.getId(), buyer.id())).isEqualTo(1);
        assertThat(fulfillmentService.fulfill(blockedOrder.id())).isTrue();
        assertThat(orderState(blockedOrder.id())).isEqualTo("FULFILLED");
        assertThat(redemptionState(blockedOrder.id(), dealPromo.getId())).isEqualTo("CONFIRMED");
        assertThat(attemptsLeft(buyer.id(), examG.examId())).isEqualTo(1);
    }

    private ResultActions sendIpn(String txnRef, long amountVnd, String txnNo) throws Exception {
        Map<String, String> params = new TreeMap<>();
        params.put("vnp_Amount", Long.toString(amountVnd * 100L));
        params.put("vnp_BankCode", "NCB");
        params.put("vnp_CardType", "ATM");
        params.put("vnp_OrderInfo", "Thanh toan don tre");
        params.put("vnp_PayDate", "20261121100100");
        params.put("vnp_ResponseCode", "00");
        params.put("vnp_TmnCode", MockVnpayGateway.DEFAULT_MOCK_TMN_CODE);
        params.put("vnp_TransactionNo", txnNo);
        params.put("vnp_TransactionStatus", "00");
        params.put("vnp_TxnRef", txnRef);
        params.put("vnp_SecureHash", VnpaySigner.signPayParams(params, MockVnpayGateway.DEFAULT_MOCK_SECRET));
        MockHttpServletRequestBuilder req = get("/api/v1/public/payments/vnpay/ipn");
        params.forEach(req::param);
        return mockMvc.perform(req);
    }

    private String orderState(UUID orderId) {
        return jdbc.queryForObject("SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, orderId);
    }

    private String redemptionState(UUID orderId, UUID promoId) {
        return jdbc.queryForObject(
                "SELECT state FROM commerce.promotion_redemption WHERE order_id = ? AND promotion_id = ?",
                String.class, orderId, promoId);
    }

    private int promoStat(UUID promoId, String col) {
        Integer val = jdbc.queryForObject(
                "SELECT " + col + " FROM commerce.promotion WHERE id = ?", Integer.class, promoId);
        return val == null ? 0 : val;
    }

    private int activeUnitsForUser(UUID promoId, UUID userId) {
        Integer sum = jdbc.queryForObject("""
                SELECT COALESCE(SUM(units), 0)
                FROM commerce.promotion_redemption
                WHERE promotion_id = ? AND user_id = ? AND state IN ('RESERVED', 'CONFIRMED')
                """, Integer.class, promoId, userId);
        return sum == null ? 0 : sum;
    }

    private int attemptsLeft(UUID userId, UUID examId) {
        Integer left = jdbc.queryForObject("""
                SELECT attempts_total - attempts_used - attempts_reserved - attempts_revoked
                FROM commerce.entitlement
                WHERE user_id = ? AND exam_id = ? AND source = 'PURCHASE'
                """, Integer.class, userId, examId);
        return left == null ? 0 : left;
    }
}
