package vn.unicom.thi360.commerce.refund;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.gateway.MockVnpayGateway;
import vn.unicom.thi360.commerce.payment.gateway.VnpayGateway;
import vn.unicom.thi360.commerce.payment.gateway.VnpayGateway.QueryDrResult;
import vn.unicom.thi360.commerce.payment.gateway.VnpayGateway.RefundResult;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.Promotion;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.BundleExamSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.LearnerAccount;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderUnitSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.StoredTestProduct;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.StubOrder;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.StubPayment;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.SecurityProperties;

abstract class LineReturnBaseIT extends AbstractIntegrationTest {

    private static final AtomicLong TXN_NO_SEQ = new AtomicLong(90081000L);

    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected ObjectMapper mapper;
    @Autowired protected CatalogLookup catalogLookup;
    @Autowired protected PromotionRepository promotionRepository;
    @Autowired protected FulfillmentService fulfillmentService;
    @Autowired protected SecurityProperties securityProperties;
    @Autowired protected OutboxRelay outboxRelay;

    @MockitoSpyBean
    protected VnpayGateway vnpayGateway;

    protected CommerceTestFixtures fixtures;
    protected VerifiedRefundClaimFixture claims;
    protected final List<UUID> createdBundleIds = new ArrayList<>();

    @BeforeEach
    void setUpBase() {
        Mockito.reset(vnpayGateway);
        claims = new VerifiedRefundClaimFixture(jdbc, mapper, mockMvc, adminOrigin());
        fixtures = new CommerceTestFixtures(jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);
    }

    @AfterEach
    void tearDownBase() {
        claims.cleanup();
        Mockito.reset(vnpayGateway);
        fixtures.cleanup();
        for (UUID bundleId : createdBundleIds) {
            jdbc.update("DELETE FROM commerce.bundle WHERE id = ?", bundleId);
        }
        createdBundleIds.clear();
    }

    protected String adminOrigin() {
        return securityProperties.adminOrigins().getFirst();
    }

    protected record Dt11Order(
            LearnerAccount buyer,
            StoredTestProduct examA,
            StoredTestProduct examB1,
            StoredTestProduct examB2,
            StubOrder order,
            StubPayment payment,
            String txnNo,
            UUID lineAId,
            UUID lineBId) {
    }

    protected Dt11Order createFulfilledDt11Order() {
        LearnerAccount buyer = fixtures.createLearner(true, "vi");
        StoredTestProduct examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        StoredTestProduct examB1 = fixtures.insertOnSaleProduct("HSA", 150_000L, 2);
        StoredTestProduct examB2 = fixtures.insertOnSaleProduct("HSA", 150_000L, 2);
        Instant now = Instant.now();
        Promotion promoA = fixtures.createAutoPromotion(
                "Promo A 20%", DiscountType.PERCENT, 20L, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, PromotionScope.ALL);

        UUID bundleId = insertPublishedBundle(examA.examKindItemId(), 300_000L, 2);
        String bundleCode = jdbc.queryForObject("SELECT code FROM commerce.bundle WHERE id = ?", String.class, bundleId);

        OrderLineSnapshot lineA = OrderLineSnapshot.exam(
                examA, 2, 2, promoA.getId(), 20_000L, 0L,
                List.of("OPT-A"), Map.of("aiExplanation", true));
        OrderLineSnapshot lineB = OrderLineSnapshot.bundle(
                bundleId, 1, bundleCode, "Bundle " + bundleCode, 1, 2,
                List.of(OrderUnitSnapshot.fullPrice(300_000L)),
                List.of(BundleExamSnapshot.from(examB1), BundleExamSnapshot.from(examB2)),
                Map.of("aiExplanation", true));

        StubOrder order = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, now, List.of(lineA, lineB));
        String txnNo = String.valueOf(TXN_NO_SEQ.incrementAndGet());
        StubPayment payment = insertSucceededPayment(order, 1, 460_000L, txnNo);
        assertThat(fulfillmentService.fulfill(order.id())).isTrue();

        List<UUID> lineIds = fixtures.lineIdsOf(order.id());
        return new Dt11Order(buyer, examA, examB1, examB2, order, payment, txnNo, lineIds.get(0), lineIds.get(1));
    }

    protected UUID insertPublishedBundle(UUID examKindItemId, long listPriceVnd, int attemptsPerExam) {
        UUID bundleId = UUID.randomUUID();
        String bundleCode = "BND" + CommerceTestFixtures.shortToken();
        jdbc.update("""
                INSERT INTO commerce.bundle
                    (id, code, code_normalized, name, exam_kind_item_id, list_price_vnd, attempts_per_exam,
                     status, serving_version, revision, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'PUBLISHED', 1, 0, now(), now())
                """, bundleId, bundleCode, bundleCode.toLowerCase(), "Bundle " + bundleCode,
                examKindItemId, listPriceVnd, attemptsPerExam);
        createdBundleIds.add(bundleId);
        return bundleId;
    }

    protected StubPayment insertSucceededPayment(StubOrder order, int seq, long amountVnd, String txnNo) {
        StubPayment payment = fixtures.insertStubPayment(order, seq, amountVnd, PaymentState.SUCCEEDED);
        jdbc.update("""
                UPDATE commerce.payment
                SET vnp_transaction_no = ?, bank_code = 'NCB', pay_date = '20261121100100',
                    response_code = '00', transaction_status = '00', updated_at = now()
                WHERE id = ?
                """, txnNo, payment.id());
        return payment;
    }

    protected int heldReturnedUnits(UUID lineId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.order_line_return_unit WHERE line_id = ? AND holds = true",
                Integer.class, lineId);
        return count == null ? 0 : count;
    }

    protected int grantAttemptsRevoked(UUID lineId, UUID examId) {
        Integer revoked = jdbc.queryForObject(
                "SELECT attempts_revoked FROM commerce.entitlement_grant WHERE order_line_id = ? AND exam_id = ?",
                Integer.class, lineId, examId);
        return revoked == null ? 0 : revoked;
    }

    protected long unitBalance(UUID lineId, int ordinal) {
        Long bal = jdbc.queryForObject("""
                SELECT u.amount_due_vnd - COALESCE(SUM(a.amount_vnd), 0)
                FROM commerce.purchase_order_unit u
                LEFT JOIN commerce.unit_refund_allocation a ON a.unit_id = u.id
                WHERE u.line_id = ? AND u.ordinal = ?
                GROUP BY u.id, u.amount_due_vnd
                """, Long.class, lineId, ordinal);
        return bal == null ? 0L : bal;
    }

    protected void relayAllOutbox() {
        while (outboxRelay.relayBatch() > 0) {
            // Drain outbox events for audit assertions.
        }
    }

    protected static RefundResult refundResult(
            boolean signatureValid, String responseCode, String txStatus,
            String txnRef, long amountVnd, String txnNo, String txType) {
        Map<String, Object> raw = new LinkedHashMap<>();
        if (responseCode != null) {
            raw.put("vnp_ResponseCode", responseCode);
        }
        if (txStatus != null) {
            raw.put("vnp_TransactionStatus", txStatus);
        }
        raw.put("vnp_TmnCode", MockVnpayGateway.DEFAULT_MOCK_TMN_CODE);
        return new RefundResult(
                signatureValid, "req-" + UUID.randomUUID(), responseCode, "Refund " + responseCode,
                txnRef, amountVnd, "NCB", "20261121100500", txnNo, txType, txStatus, "Line return test", raw);
    }

    protected static QueryDrResult queryDrResult(
            boolean signatureValid, String responseCode, String txStatus,
            String txnRef, long amountVnd, String txnNo) {
        Map<String, Object> raw = new LinkedHashMap<>();
        if (responseCode != null) {
            raw.put("vnp_ResponseCode", responseCode);
        }
        if (txStatus != null) {
            raw.put("vnp_TransactionStatus", txStatus);
        }
        raw.put("vnp_TmnCode", MockVnpayGateway.DEFAULT_MOCK_TMN_CODE);
        return new QueryDrResult(
                signatureValid, "qreq-" + UUID.randomUUID(), responseCode, "QueryDr " + responseCode,
                txnRef, amountVnd, "NCB", "20261121100500", txnNo, "03", txStatus, "QueryDr test", "", "", raw);
    }
}
