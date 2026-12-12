package vn.unicom.thi360.commerce.fulfillment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantLine;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderCommand;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.application.PaymentOutcomeApplier;
import vn.unicom.thi360.commerce.payment.application.PaymentOutcomeApplier.QueryDrMetadata;
import vn.unicom.thi360.commerce.payment.application.PaymentOutcomeApplier.QueryDrOutcomeAction;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.gateway.MockVnpayGateway;
import vn.unicom.thi360.commerce.payment.gateway.VnpaySigner;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService.ReserveRequest;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.BundleExamSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderUnitSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.VoucherSnapshot;
import vn.unicom.thi360.shared.ids.Ids;

class CartFulfillmentIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private PromotionRedemptionService promotionRedemptionService;
    @Autowired private FulfillmentService fulfillmentService;
    @Autowired private EntitlementGrantService entitlementGrantService;
    @Autowired private PaymentOutcomeApplier paymentOutcomeApplier;

    private CommerceTestFixtures fixtures;
    private final List<UUID> bundleIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        fixtures = new CommerceTestFixtures(jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);
        bundleIds.clear();
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
        for (UUID bundleId : bundleIds) {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE bundle_id = ?", bundleId);
            jdbc.update("DELETE FROM commerce.bundle WHERE id = ?", bundleId);
        }
        bundleIds.clear();
    }

    @Test
    void ipnFulfillsAllLines() throws Exception {
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examB1 = fixtures.insertOnSaleProduct("HSA", 150_000L, 1);
        var examB2 = fixtures.insertOnSaleProduct("HSA", 150_000L, 1);
        UUID bundleId = insertBundle("HSA", 300_000L, 1);
        var promoA = fixtures.createAutoPromotion(
                "AC32 Auto 20%", DiscountType.PERCENT, 20L, null,
                Instant.now().minusSeconds(600), Instant.now().plusSeconds(3600),
                10, PromotionScope.ALL);

        OrderLineSnapshot lineA = OrderLineSnapshot.exam(
                examA, 2, 2, promoA.getId(), 20_000L, 0L,
                List.of("OPT-A"), Map.of("aiExplanation", true));
        OrderLineSnapshot lineB = OrderLineSnapshot.bundle(
                bundleId, 1, "BDL-" + CommerceTestFixtures.shortToken(), "Bundle B",
                1, 1,
                List.of(OrderUnitSnapshot.fullPrice(300_000L)),
                List.of(BundleExamSnapshot.from(examB1), BundleExamSnapshot.from(examB2)),
                Map.of("aiExplanation", false));

        var order = fixtures.insertCartOrder(
                buyer, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY, null, List.of(lineA, lineB));
        var payment = fixtures.insertStubPayment(order, 1, 460_000L, PaymentState.CREATED);
        promotionRedemptionService.reserveForOrder(
                buyer.id(), order.id(), order.code(), List.of(new ReserveRequest(promoA.getId(), 40_000L)));

        sendIpn(payment.txnRef(), 460_000L, "96000001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.RspCode").value("00"));

        assertThat(orderState(order.id())).isEqualTo("FULFILLED");
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.promotion_redemption WHERE order_id = ? AND promotion_id = ?",
                String.class, order.id(), promoA.getId())).isEqualTo("CONFIRMED");

        List<UUID> lineIds = fixtures.lineIdsOf(order.id());
        assertThat(lineIds).hasSize(2);
        assertThat(attemptsLeft(buyer.id(), examA.examId())).isEqualTo(4);
        assertThat(attemptsLeft(buyer.id(), examB1.examId())).isEqualTo(1);
        assertThat(attemptsLeft(buyer.id(), examB2.examId())).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT order_line_id FROM commerce.entitlement_grant WHERE order_id = ? AND exam_id = ?",
                UUID.class, order.id(), examA.examId())).isEqualTo(lineIds.get(0));
        assertThat(jdbc.queryForObject(
                "SELECT order_line_id FROM commerce.entitlement_grant WHERE order_id = ? AND exam_id = ?",
                UUID.class, order.id(), examB1.examId())).isEqualTo(lineIds.get(1));
        assertThat(jdbc.queryForObject(
                "SELECT order_line_id FROM commerce.entitlement_grant WHERE order_id = ? AND exam_id = ?",
                UUID.class, order.id(), examB2.examId())).isEqualTo(lineIds.get(1));
    }

    @Test
    void ipnAmountMismatch() throws Exception {
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examB = fixtures.insertOnSaleProduct("HSA", 300_000L, 1);
        var promoA = fixtures.createAutoPromotion(
                "AC33 Auto", DiscountType.PERCENT, 20L, null,
                Instant.now().minusSeconds(600), Instant.now().plusSeconds(3600),
                10, PromotionScope.ALL);

        OrderLineSnapshot lineA = OrderLineSnapshot.exam(
                examA, 2, 2, promoA.getId(), 20_000L, 0L,
                List.of("OPT-A"), Map.of("aiExplanation", true));
        OrderLineSnapshot lineB = OrderLineSnapshot.exam(examB);

        var order = fixtures.insertCartOrder(
                buyer, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY, null, List.of(lineA, lineB));
        var payment = fixtures.insertStubPayment(order, 1, 460_000L, PaymentState.CREATED);

        sendIpn(payment.txnRef(), 160_000L, "96000002")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.RspCode").value("04"));

        assertThat(orderState(order.id())).isEqualTo("PENDING_PAYMENT");
        assertThat(jdbc.queryForObject("SELECT state FROM commerce.payment WHERE id = ?", String.class, payment.id()))
                .isEqualTo("CREATED");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.entitlement_grant WHERE order_id = ?", Integer.class, order.id()))
                .isZero();
    }

    @Test
    void duplicateSuccessGrantsOnce() throws Exception {
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examC = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        UUID bundleId = insertBundle("HSA", 150_000L, 1);

        OrderLineSnapshot line1 = OrderLineSnapshot.exam(
                examA, 1, 2, null, 0L, 0L,
                List.of("OPT-L1"), Map.of("aiExplanation", true));
        OrderLineSnapshot line2 = OrderLineSnapshot.bundle(
                bundleId, 1, "BDL-" + CommerceTestFixtures.shortToken(), "Bundle Dup",
                2, 1,
                List.of(OrderUnitSnapshot.fullPrice(150_000L), OrderUnitSnapshot.fullPrice(150_000L)),
                List.of(
                        new BundleExamSnapshot(examA.examId(), examA.versionNo(), examA.code(), examA.name(),
                                List.of("OPT-L2"), 1),
                        new BundleExamSnapshot(examC.examId(), examC.versionNo(), examC.code(), examC.name(),
                                List.of("OPT-C"), 1)),
                Map.of("aiExplanation", false));

        var order = fixtures.insertCartOrder(
                buyer, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY, null, List.of(line1, line2));
        var payment = fixtures.insertStubPayment(order, 1, 400_000L, PaymentState.CREATED);

        sendIpn(payment.txnRef(), 400_000L, "96000004")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.RspCode").value("00"));

        assertThat(orderState(order.id())).isEqualTo("FULFILLED");
        assertThat(attemptsLeft(buyer.id(), examA.examId())).isEqualTo(4);
        assertThat(attemptsLeft(buyer.id(), examC.examId())).isEqualTo(2);

        sendIpn(payment.txnRef(), 400_000L, "96000004")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.RspCode").value("02"));

        var qdrResult = paymentOutcomeApplier.applyQueryDrOutcome(
                payment.id(),
                order.id(),
                QueryDrOutcomeAction.SUCCEEDED,
                "QUERYDR_SUCCEEDED",
                null,
                new QueryDrMetadata("96000004", "NCB", "ATM", "20261121100200", "00", "00"),
                Map.of("vnp_TxnRef", payment.txnRef()),
                true);
        assertThat(qdrResult.rspCode()).isEqualTo("02");
        assertThat(qdrResult.fulfillOrderId()).isNull();

        List<UUID> lineIds = fixtures.lineIdsOf(order.id());
        var replay = entitlementGrantService.grantForOrder(new GrantOrderCommand(
                order.id(),
                order.code(),
                buyer.id(),
                List.of(
                        new GrantLine(lineIds.get(0), examA.examId(), examA.versionNo(), 2,
                                List.of("OPT-L1"), Map.of("aiExplanation", true)),
                        new GrantLine(lineIds.get(1), examA.examId(), examA.versionNo(), 2,
                                List.of("OPT-L2"), Map.of("aiExplanation", false)),
                        new GrantLine(lineIds.get(1), examC.examId(), examC.versionNo(), 2,
                                List.of("OPT-C"), Map.of("aiExplanation", false)))));
        assertThat(replay.lines()).hasSize(3).allSatisfy(l -> assertThat(l.created()).isFalse());

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.entitlement_grant WHERE order_id = ?", Integer.class, order.id()))
                .isEqualTo(3);
        assertThat(attemptsLeft(buyer.id(), examA.examId())).isEqualTo(4);
        assertThat(attemptsLeft(buyer.id(), examC.examId())).isEqualTo(2);
    }

    @Test
    void freeMultiLine() {
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examB = fixtures.insertOnSaleProduct("QDA", 150_000L, 3);
        var freeVoucher = fixtures.createVoucher(
                "FREEALL", DiscountType.PERCENT, 100L, null,
                10, 1, true, PromotionScope.ALL, PromotionAudienceType.ALL);

        OrderLineSnapshot lineA = OrderLineSnapshot.exam(
                examA, 2, 2, null, 0L, 100_000L,
                List.of("OPT-A"), Map.of("aiExplanation", true));
        OrderLineSnapshot lineB = OrderLineSnapshot.exam(
                examB, 1, 3, null, 0L, 150_000L,
                List.of("OPT-B"), Map.of("aiExplanation", false));

        var order = fixtures.insertCartOrder(
                buyer,
                OrderState.PAID,
                PaymentMethod.FREE,
                Instant.now(),
                List.of(lineA, lineB),
                new VoucherSnapshot(freeVoucher.getId(), freeVoucher.getCode(), 350_000L));
        promotionRedemptionService.reserveForOrder(
                buyer.id(), order.id(), order.code(), List.of(new ReserveRequest(freeVoucher.getId(), 350_000L)));

        assertThat(fulfillmentService.fulfill(order.id())).isTrue();

        assertThat(orderState(order.id())).isEqualTo("FULFILLED");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.payment WHERE order_id = ?", Integer.class, order.id())).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.promotion_redemption WHERE order_id = ? AND promotion_id = ?",
                String.class, order.id(), freeVoucher.getId())).isEqualTo("CONFIRMED");

        List<UUID> lineIds = fixtures.lineIdsOf(order.id());
        assertThat(attemptsLeft(buyer.id(), examA.examId())).isEqualTo(4);
        assertThat(attemptsLeft(buyer.id(), examB.examId())).isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "SELECT order_line_id FROM commerce.entitlement_grant WHERE order_id = ? AND exam_id = ?",
                UUID.class, order.id(), examA.examId())).isEqualTo(lineIds.get(0));
        assertThat(jdbc.queryForObject(
                "SELECT order_line_id FROM commerce.entitlement_grant WHERE order_id = ? AND exam_id = ?",
                UUID.class, order.id(), examB.examId())).isEqualTo(lineIds.get(1));
    }

    @Test
    void quantityAccumulates() {
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);

        var priorOrder = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(),
                List.of(OrderLineSnapshot.exam(
                        examA, 1, 1, null, 0L, 0L, List.of("OPT-A"), Map.of("aiExplanation", true))));
        fixtures.insertStubPayment(priorOrder, 1, 100_000L, PaymentState.SUCCEEDED);
        assertThat(fulfillmentService.fulfill(priorOrder.id())).isTrue();
        assertThat(attemptsLeft(buyer.id(), examA.examId())).isEqualTo(1);

        var order = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(),
                List.of(OrderLineSnapshot.exam(
                        examA, 3, 2, null, 0L, 0L, List.of("OPT-A"), Map.of("aiExplanation", true))));
        fixtures.insertStubPayment(order, 1, 300_000L, PaymentState.SUCCEEDED);

        assertThat(fulfillmentService.fulfill(order.id())).isTrue();
        assertThat(attemptsLeft(buyer.id(), examA.examId())).isEqualTo(7);

        UUID lineId = fixtures.lineIdsOf(order.id()).getFirst();
        Map<String, Object> grant = jdbc.queryForMap(
                "SELECT attempts, order_line_id FROM commerce.entitlement_grant WHERE order_id = ? AND exam_id = ?",
                order.id(), examA.examId());
        assertThat(((Number) grant.get("attempts")).intValue()).isEqualTo(6);
        assertThat(grant.get("order_line_id")).isEqualTo(lineId);
    }

    @Test
    void sameExamTwoLinesFifo() throws Exception {
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examC = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        UUID bundleId = insertBundle("HSA", 150_000L, 1);

        OrderLineSnapshot line1 = OrderLineSnapshot.exam(
                examA, 1, 2, null, 0L, 0L,
                List.of("OPT-LINE1"), Map.of("aiExplanation", true, "strengthWeakness", true));
        OrderLineSnapshot line2 = OrderLineSnapshot.bundle(
                bundleId, 1, "BDL-" + CommerceTestFixtures.shortToken(), "Bundle Containing A",
                2, 1,
                List.of(OrderUnitSnapshot.fullPrice(150_000L), OrderUnitSnapshot.fullPrice(150_000L)),
                List.of(
                        new BundleExamSnapshot(examA.examId(), examA.versionNo(), examA.code(), examA.name(),
                                List.of("OPT-LINE2"), 1),
                        new BundleExamSnapshot(examC.examId(), examC.versionNo(), examC.code(), examC.name(),
                                List.of("OPT-C"), 1)),
                Map.of("aiExplanation", false, "strengthWeakness", false));

        var order = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(), List.of(line1, line2));
        fixtures.insertStubPayment(order, 1, 400_000L, PaymentState.SUCCEEDED);

        boolean ok = fulfillmentService.fulfill(order.id());
        String error = jdbc.queryForObject(
                "SELECT fulfillment_error FROM commerce.purchase_order WHERE id = ?", String.class, order.id());
        assertThat(ok).as("fulfillment failed with error: %s", error).isTrue();

        List<UUID> lineIds = fixtures.lineIdsOf(order.id());
        List<Map<String, Object>> grantsA = jdbc.queryForList("""
                SELECT id, seq, order_line_id, attempts, array_to_string(option_codes, ',') AS opts, benefits::text AS benefits
                FROM commerce.entitlement_grant
                WHERE order_id = ? AND exam_id = ?
                ORDER BY seq ASC
                """, order.id(), examA.examId());
        assertThat(grantsA).hasSize(2);

        Map<String, Object> first = grantsA.get(0);
        Map<String, Object> second = grantsA.get(1);
        assertThat(first.get("order_line_id")).isEqualTo(lineIds.get(0));
        assertThat(((Number) first.get("attempts")).intValue()).isEqualTo(2);
        assertThat(first.get("opts")).isEqualTo("OPT-LINE1");
        JsonNode firstBenefits = mapper.readTree((String) first.get("benefits"));
        assertThat(firstBenefits.path("aiExplanation").asBoolean()).isTrue();
        assertThat(firstBenefits.path("strengthWeakness").asBoolean()).isTrue();

        assertThat(second.get("order_line_id")).isEqualTo(lineIds.get(1));
        assertThat(((Number) second.get("attempts")).intValue()).isEqualTo(2);
        assertThat(second.get("opts")).isEqualTo("OPT-LINE2");
        JsonNode secondBenefits = mapper.readTree((String) second.get("benefits"));
        assertThat(secondBenefits.path("aiExplanation").asBoolean()).isFalse();
        assertThat(secondBenefits.path("strengthWeakness").asBoolean()).isFalse();

        assertThat(((Number) first.get("seq")).longValue()).isLessThan(((Number) second.get("seq")).longValue());
        assertThat(attemptsLeft(buyer.id(), examA.examId())).isEqualTo(4);
        assertThat(attemptsLeft(buyer.id(), examC.examId())).isEqualTo(2);
    }

    private UUID insertBundle(String kindCode, long listPriceVnd, int attemptsPerExam) {
        UUID bundleId = Ids.newId();
        UUID kindId = catalogLookup.findActiveItem("EXAM", kindCode).orElseThrow().id();
        String code = "BDL" + CommerceTestFixtures.shortToken();
        jdbc.update("""
                INSERT INTO commerce.bundle
                    (id, code, code_normalized, name, exam_kind_item_id, list_price_vnd, attempts_per_exam,
                     benefit_ai_explanation, benefit_strength_weakness, status, serving_version, revision, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, false, false, 'PUBLISHED', 1, 0, now(), now())
                """, bundleId, code, code.toLowerCase(), "Bundle " + code, kindId, listPriceVnd, attemptsPerExam);
        bundleIds.add(bundleId);
        return bundleId;
    }

    private ResultActions sendIpn(String txnRef, long amountVnd, String txnNo) throws Exception {
        Map<String, String> params = new TreeMap<>();
        params.put("vnp_Amount", Long.toString(amountVnd * 100L));
        params.put("vnp_BankCode", "NCB");
        params.put("vnp_CardType", "ATM");
        params.put("vnp_OrderInfo", "Thanh toan don gio hang");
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

    private int attemptsLeft(UUID userId, UUID examId) {
        Integer left = jdbc.queryForObject("""
                SELECT attempts_total - attempts_used - attempts_reserved - attempts_revoked
                FROM commerce.entitlement
                WHERE user_id = ? AND exam_id = ? AND source = 'PURCHASE'
                """, Integer.class, userId, examId);
        return left == null ? 0 : left;
    }
}
