package vn.unicom.thi360.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantLine;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderCommand;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.refund.VerifiedRefundClaimFixture;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.BundleExamSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderUnitSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.VoucherSnapshot;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.SecurityProperties;

class OrderLineFixtureLifecycleIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private EntitlementGrantService entitlementGrantService;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private TransactionTemplate txTemplate;
    @Autowired private SecurityProperties securityProperties;

    private CommerceTestFixtures fixtures;

    @BeforeEach
    void setUp() {
        fixtures = new CommerceTestFixtures(
                jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport, transactionManager);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
    }

    @Test
    void lifecycleRound1WithVerifiedClaimCleanupThenFixturesCleanup() throws Exception {
        runLifecycleCase(true, TeardownMode.FIXTURES_CLEANUP);
    }

    @Test
    void lifecycleRound2WithVerifiedClaimCleanupThenDeleteStubOrdersForUser() throws Exception {
        runLifecycleCase(true, TeardownMode.DELETE_STUB_ORDERS_FOR_USER);
    }

    @Test
    void lifecycleRound3WithVerifiedClaimCleanupThenDeleteStubOrder() throws Exception {
        runLifecycleCase(true, TeardownMode.DELETE_STUB_ORDER);
    }

    @Test
    void lifecycleRound4DirectFixturesCleanup() throws Exception {
        runLifecycleCase(false, TeardownMode.FIXTURES_CLEANUP);
    }

    @Test
    void lifecycleRound5DirectDeleteStubOrder() throws Exception {
        runLifecycleCase(false, TeardownMode.DELETE_STUB_ORDER);
    }

    @Test
    void snapshots() {
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 200_000L, 4);
        var examB = fixtures.insertOnSaleProduct("QDA", 120_000L, 2);
        var autoPromo = fixtures.createAutoPromotion(
                "Snap Auto 50k", DiscountType.AMOUNT, 50_000L, null,
                Instant.now().minusSeconds(600), Instant.now().plusSeconds(3600),
                10, PromotionScope.ALL);
        var voucher40k = fixtures.createVoucher(
                "SNAPV", DiscountType.AMOUNT, 40_000L, null, 10, 2, false,
                PromotionScope.ALL, PromotionAudienceType.ALL);
        var voucher100 = fixtures.createVoucher(
                "SNAPF", DiscountType.PERCENT, 100L, null, 10, 2, false,
                PromotionScope.ALL, PromotionAudienceType.ALL);

        Instant now = Instant.now();

        var promoOrder = fixtures.insertOrder(buyer, new OrderSnapshot(
                OrderState.PAID,
                PaymentMethod.VNPAY,
                List.of(OrderLineSnapshot.exam(
                        examA, 1, 4, autoPromo.getId(), 50_000L, 0L,
                        List.of("OPT-X", "OPT-Y"), Map.of("aiExplanation", true))),
                null, null, now, null, now));
        assertOrderMatches(promoOrder.id(), 200_000L, 50_000L, 0L, 150_000L, "PROMOTION_ONLY", 1, 1, 1);

        var voucherOrder = fixtures.insertOrder(buyer, new OrderSnapshot(
                OrderState.PAID,
                PaymentMethod.VNPAY,
                List.of(OrderLineSnapshot.exam(
                        examB, 1, 2, null, 0L, 40_000L,
                        List.of("OPT-A"), Map.of("aiExplanation", true))),
                new VoucherSnapshot(voucher40k.getId(), voucher40k.getCode(), 40_000L),
                null, now, null, now));
        assertOrderMatches(voucherOrder.id(), 120_000L, 0L, 40_000L, 80_000L, "VOUCHER_ONLY", 1, 1, 1);

        var freeOrder = fixtures.insertOrder(
                buyer, OrderSnapshot.freeByVoucher(examB, voucher100, OrderState.FULFILLED, now));
        assertOrderMatches(freeOrder.id(), 120_000L, 0L, 120_000L, 0L, "VOUCHER_ONLY", 1, 1, 1);
        assertThat(jdbc.queryForObject(
                "SELECT payment_method FROM commerce.purchase_order WHERE id = ?", String.class, freeOrder.id()))
                .isEqualTo("FREE");

        UUID bundleId = UUID.randomUUID();
        String bundleCode = "SNAPBD" + CommerceTestFixtures.shortToken();
        UUID hsaKindId = catalogLookup.findActiveItem("EXAM", "HSA").orElseThrow().id();
        jdbc.update("""
                INSERT INTO commerce.bundle
                    (id, code, code_normalized, name, exam_kind_item_id, created_at, updated_at)
                VALUES (?, ?, ?, 'Snapshot Bundle', ?, now(), now())
                """, bundleId, bundleCode, bundleCode.toLowerCase(), hsaKindId);
        try {
            var bundleOrder = fixtures.insertOrder(buyer, new OrderSnapshot(
                    OrderState.PAID,
                    PaymentMethod.VNPAY,
                    List.of(OrderLineSnapshot.bundle(
                            bundleId, 1, bundleCode, "Snapshot Bundle", 2, 3,
                            List.of(OrderUnitSnapshot.fullPrice(250_000L), OrderUnitSnapshot.fullPrice(250_000L)),
                            List.of(
                                    new BundleExamSnapshot(examA.examId(), 1, examA.code(), examA.name(), List.of("OPT-A"), 3),
                                    new BundleExamSnapshot(examB.examId(), 1, examB.code(), examB.name(), List.of("OPT-A"), 3)),
                            Map.of("aiExplanation", true))),
                    null, null, now, null, now));
            assertOrderMatches(bundleOrder.id(), 500_000L, 0L, 0L, 500_000L, "NONE", 1, 2, 2);
            List<Integer> itemAttempts = jdbc.queryForList(
                    "SELECT attempts_granted FROM commerce.purchase_order_item WHERE order_id = ?",
                    Integer.class, bundleOrder.id());
            assertThat(itemAttempts).containsExactly(3, 3);
        } finally {
            fixtures.cleanup();
            jdbc.update("DELETE FROM commerce.bundle WHERE id = ?", bundleId);
        }

        var buyer2 = fixtures.createLearner();
        var examC = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        assertThatThrownBy(() -> fixtures.insertStubOrder(
                buyer2, examC, OrderState.PAID, PaymentMethod.VNPAY, 150_000L, null, now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("insertOrder");
        assertThatThrownBy(() -> fixtures.insertPaidOrder(buyer2, examC, 150_000L, now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("insertOrder");
    }

    @Test
    void outerJpaRollbackRevertsMarkerAndSnapshotRows() {
        assertThat(transactionManager).isInstanceOf(JpaTransactionManager.class);
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 120_000L, 2);
        var examB = fixtures.insertOnSaleProduct("QDA", 140_000L, 2);
        var legacyFixtures = new CommerceTestFixtures(
                jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);

        AtomicReference<UUID> markerWithTm = new AtomicReference<>();
        AtomicReference<UUID> orderWithTm = new AtomicReference<>();
        txTemplate.executeWithoutResult(status -> {
            markerWithTm.set(fixtures.createClassRoom());
            var order = fixtures.insertOrder(buyer, new OrderSnapshot(
                    OrderState.PAID,
                    PaymentMethod.VNPAY,
                    List.of(OrderLineSnapshot.exam(examA)),
                    null, null, Instant.now(), null, Instant.now()));
            orderWithTm.set(order.id());
            status.setRollbackOnly();
        });

        assertThat(countBy("classroom.class_room", "id", markerWithTm.get())).isZero();
        assertThat(countBy("commerce.purchase_order", "id", orderWithTm.get())).isZero();
        assertThat(countBy("commerce.purchase_order_line", "order_id", orderWithTm.get())).isZero();
        assertThat(countBy("commerce.purchase_order_unit", "order_id", orderWithTm.get())).isZero();
        assertThat(countBy("commerce.purchase_order_item", "order_id", orderWithTm.get())).isZero();

        AtomicReference<UUID> markerLegacy = new AtomicReference<>();
        AtomicReference<UUID> orderLegacy = new AtomicReference<>();
        UUID minimalOrderId = UUID.randomUUID();
        txTemplate.executeWithoutResult(status -> {
            markerLegacy.set(fixtures.createClassRoom());
            var order = legacyFixtures.insertOrder(buyer, new OrderSnapshot(
                    OrderState.PAID,
                    PaymentMethod.VNPAY,
                    List.of(OrderLineSnapshot.exam(examB)),
                    null, null, Instant.now(), null, Instant.now()));
            orderLegacy.set(order.id());
            CommerceTestFixtures.insertMinimalStubOrder(jdbc, minimalOrderId, buyer.id(), examB.examId(), null);
            status.setRollbackOnly();
        });

        assertThat(countBy("classroom.class_room", "id", markerLegacy.get())).isZero();
        assertThat(countBy("commerce.purchase_order", "id", orderLegacy.get())).isZero();
        assertThat(countBy("commerce.purchase_order_line", "order_id", orderLegacy.get())).isZero();
        assertThat(countBy("commerce.purchase_order_unit", "order_id", orderLegacy.get())).isZero();
        assertThat(countBy("commerce.purchase_order_item", "order_id", orderLegacy.get())).isZero();
        assertThat(countBy("commerce.purchase_order", "id", minimalOrderId)).isZero();
        assertThat(countBy("commerce.purchase_order_line", "order_id", minimalOrderId)).isZero();
        assertThat(countBy("commerce.purchase_order_unit", "order_id", minimalOrderId)).isZero();
    }

    @Test
    void midSnapshotFailureRollsBackAtomicallyAndDeferredTriggersRunAtCommit() {
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        var examB = fixtures.insertOnSaleProduct("QDA", 150_000L, 2);
        var validPromo = fixtures.createAutoPromotion(
                "MidFail Auto 20k", DiscountType.AMOUNT, 20_000L, null,
                Instant.now().minusSeconds(600), Instant.now().plusSeconds(3600),
                10, PromotionScope.ALL);
        UUID missingPromotionId = UUID.randomUUID();

        OrderSnapshot failingSnapshot = new OrderSnapshot(
                OrderState.PAID,
                PaymentMethod.VNPAY,
                List.of(
                        OrderLineSnapshot.exam(
                                examA, 1, 2, validPromo.getId(), 20_000L, 0L,
                                List.of("OPT-A"), Map.of("aiExplanation", true)),
                        OrderLineSnapshot.exam(
                                examB, 1, 2, missingPromotionId, 10_000L, 0L,
                                List.of("OPT-A"), Map.of("aiExplanation", true))),
                null, null, Instant.now(), null, Instant.now());

        assertThatThrownBy(() -> fixtures.insertOrder(buyer, failingSnapshot))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(countBy("commerce.purchase_order", "user_id", buyer.id())).isZero();
        assertThat(countBy("commerce.purchase_order_line", "exam_id", examA.examId())).isZero();
        assertThat(countBy("commerce.purchase_order_line", "exam_id", examB.examId())).isZero();
        assertThat(countBy("commerce.purchase_order_unit", "promotion_id", validPromo.getId())).isZero();
        assertThat(countBy("commerce.purchase_order_item", "exam_id", examA.examId())).isZero();
        assertThat(countBy("commerce.purchase_order_item", "exam_id", examB.examId())).isZero();

        AtomicReference<UUID> committedOrderId = new AtomicReference<>();
        txTemplate.executeWithoutResult(status -> {
            var order = fixtures.insertOrder(buyer, new OrderSnapshot(
                    OrderState.PAID,
                    PaymentMethod.VNPAY,
                    List.of(OrderLineSnapshot.exam(
                            examA, 1, 2, validPromo.getId(), 20_000L, 0L,
                            List.of("OPT-A"), Map.of("aiExplanation", true))),
                    null, null, Instant.now(), null, Instant.now()));
            committedOrderId.set(order.id());
        });
        assertOrderMatches(committedOrderId.get(), 200_000L, 20_000L, 0L, 180_000L, "PROMOTION_ONLY", 1, 1, 1);

        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> {
            var order = fixtures.insertOrder(buyer, new OrderSnapshot(
                    OrderState.PAID,
                    PaymentMethod.VNPAY,
                    List.of(OrderLineSnapshot.exam(examB)),
                    null, null, Instant.now(), null, Instant.now()));
            jdbc.update("DELETE FROM commerce.purchase_order_unit WHERE order_id = ?", order.id());
        })).isInstanceOf(Exception.class);

        assertThat(countBy("commerce.purchase_order_line", "exam_id", examB.examId())).isZero();
    }

    private enum TeardownMode {
        FIXTURES_CLEANUP,
        DELETE_STUB_ORDERS_FOR_USER,
        DELETE_STUB_ORDER
    }

    private void runLifecycleCase(boolean useVerifiedClaimFixtureStage1, TeardownMode teardownMode) throws Exception {
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examB = fixtures.insertOnSaleProduct("QDA", 150_000L, 2);

        var order = fixtures.insertCartOrder(
                buyer, OrderState.FULFILLED, PaymentMethod.VNPAY, Instant.now(),
                List.of(
                        OrderLineSnapshot.exam(examA, 2, 2, null, 0L, 0L, List.of("OPT-A"), Map.of("aiExplanation", true)),
                        OrderLineSnapshot.exam(examB, 1, 2, null, 0L, 0L, List.of("OPT-A"), Map.of("aiExplanation", true))));
        var payment = fixtures.insertStubPayment(order, 1, 350_000L, PaymentState.SUCCEEDED);

        List<UUID> lineIds = fixtures.lineIdsOf(order.id());
        UUID lineA = lineIds.get(0);
        UUID lineB = lineIds.get(1);

        entitlementGrantService.grantForOrder(new GrantOrderCommand(
                order.id(), order.code(), buyer.id(),
                List.of(
                        new GrantLine(lineA, examA.examId(), 1, 4, List.of("OPT-A"), Map.of("aiExplanation", true)),
                        new GrantLine(lineB, examB.examId(), 1, 2, List.of("OPT-A"), Map.of("aiExplanation", true)))));

        UUID unitA1 = unitId(lineA, 1);
        UUID unitA2 = unitId(lineA, 2);
        UUID unitB1 = unitId(lineB, 1);

        var claimFixture = new VerifiedRefundClaimFixture(
                jdbc, mapper, mockMvc, securityProperties.adminOrigins().getFirst());
        var adminActor = fixtures.asManager(UUID.randomUUID(), "ops-refund", Permissions.ORDER_REFUND);

        UUID faultDecisionId = claimFixture.first(order.code(), payment.id(), 30_000L, adminActor);
        UUID partialRefundId = insertSucceededRefund(order.id(), payment.id(), 30_000L, faultDecisionId);
        UUID origAllocId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.unit_refund_allocation (id, unit_id, refund_id, amount_vnd)
                VALUES (?, ?, ?, 30000)
                """, origAllocId, unitA1, partialRefundId);
        jdbc.update("""
                INSERT INTO commerce.unit_refund_allocation (id, unit_id, refund_id, amount_vnd, corrects_id)
                VALUES (?, ?, ?, -30000, ?)
                """, UUID.randomUUID(), unitA1, partialRefundId, origAllocId);

        UUID completedReturnId = UUID.randomUUID();
        UUID lineReturnClaimId = UUID.randomUUID();
        UUID lineReturnDecisionId = UUID.randomUUID();
        txTemplate.executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO commerce.verified_refund_claim
                        (id, payment_id, source_type, source_case_id, ceiling_vnd, verified_at)
                    VALUES (?, ?, 'LINE_RETURN', ?, 100000, now())
                    """, lineReturnClaimId, payment.id(), completedReturnId);
            jdbc.update("""
                    INSERT INTO commerce.refund_decision
                        (id, payment_id, verified_claim_id, amount_vnd, approved_by, approved_at, previous_id)
                    VALUES (?, ?, ?, 100000, ?, now(), ?)
                    """, lineReturnDecisionId, payment.id(), lineReturnClaimId, UUID.randomUUID(), faultDecisionId);
            UUID lineReturnRefundId = insertSucceededRefund(order.id(), payment.id(), 100_000L, lineReturnDecisionId);
            jdbc.update("""
                    INSERT INTO commerce.unit_refund_allocation (id, unit_id, refund_id, amount_vnd)
                    VALUES (?, ?, ?, 100000)
                    """, UUID.randomUUID(), unitA2, lineReturnRefundId);
            jdbc.update("""
                    INSERT INTO commerce.order_line_return
                        (id, order_id, line_id, units, amount_vnd, state, reason, created_by,
                         created_at, idempotency_key, decision_id, version)
                    VALUES (?, ?, ?, 1, 100000, 'COMPLETED', 'Return unit A2', ?, now(), ?, ?, 0)
                    """, completedReturnId, order.id(), lineA, UUID.randomUUID(), "ret-done-" + completedReturnId,
                    lineReturnDecisionId);
            jdbc.update("INSERT INTO commerce.order_line_return_unit (return_id, line_id, ordinal) VALUES (?, ?, 2)",
                    completedReturnId, lineA);

            UUID cancelledReturnId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO commerce.order_line_return
                        (id, order_id, line_id, units, amount_vnd, state, reason, created_by,
                         created_at, idempotency_key, version)
                    VALUES (?, ?, ?, 1, 150000, 'CANCELLED', 'Cancelled unit B1', ?, now(), ?, 0)
                    """, cancelledReturnId, order.id(), lineB, UUID.randomUUID(), "ret-cancel-" + cancelledReturnId);
            jdbc.update("INSERT INTO commerce.order_line_return_unit (return_id, line_id, ordinal) VALUES (?, ?, 1)",
                    cancelledReturnId, lineB);
        });

        assertThat(countBy("commerce.purchase_order_line", "order_id", order.id())).isEqualTo(2);
        assertThat(countBy("commerce.purchase_order_unit", "order_id", order.id())).isEqualTo(3);
        assertThat(countBy("commerce.order_line_return", "order_id", order.id())).isEqualTo(2);
        assertThat(countAllocationsForUnits(List.of(unitA1, unitA2, unitB1))).isEqualTo(3);

        if (useVerifiedClaimFixtureStage1) {
            claimFixture.cleanup();
            assertThat(countBy("commerce.refund", "order_id", order.id())).isZero();
            assertThat(countBy("commerce.refund_decision", "payment_id", payment.id())).isZero();
            assertThat(countBy("commerce.verified_refund_claim", "payment_id", payment.id())).isZero();
            assertThat(countBy("commerce.order_line_return", "order_id", order.id())).isZero();
            assertThat(countReturnUnitsForLines(lineIds)).isZero();
            assertThat(countAllocationsForUnits(List.of(unitA1, unitA2, unitB1))).isZero();

            assertThat(countBy("commerce.purchase_order", "id", order.id())).isEqualTo(1);
            assertThat(countBy("commerce.purchase_order_line", "order_id", order.id())).isEqualTo(2);
            assertThat(countBy("commerce.purchase_order_unit", "order_id", order.id())).isEqualTo(3);
        }

        switch (teardownMode) {
            case FIXTURES_CLEANUP -> fixtures.cleanup();
            case DELETE_STUB_ORDERS_FOR_USER -> CommerceTestFixtures.deleteStubOrdersForUser(jdbc, buyer.id());
            case DELETE_STUB_ORDER -> CommerceTestFixtures.deleteStubOrder(jdbc, order.id());
        }

        assertThat(countBy("commerce.purchase_order", "id", order.id())).isZero();
        assertThat(countBy("commerce.purchase_order_line", "order_id", order.id())).isZero();
        assertThat(countBy("commerce.purchase_order_unit", "order_id", order.id())).isZero();
        assertThat(countBy("commerce.order_line_return", "order_id", order.id())).isZero();
        assertThat(countReturnUnitsForLines(lineIds)).isZero();
        assertThat(countAllocationsForUnits(List.of(unitA1, unitA2, unitB1))).isZero();
        assertThat(countBy("commerce.refund_decision", "payment_id", payment.id())).isZero();
        assertThat(countBy("commerce.verified_refund_claim", "payment_id", payment.id())).isZero();
        assertThat(countBy("commerce.money_transition", "order_id", order.id())).isZero();
        assertThat(countBy("commerce.refund_lookup_code", "order_id", order.id())).isZero();
    }

    private void assertOrderMatches(
            UUID orderId, long list, long promo, long voucher, long due, String discountApplied,
            int expectedLines, int expectedUnits, int expectedItems) {
        Map<String, Object> header = jdbc.queryForMap("SELECT * FROM commerce.purchase_order WHERE id = ?", orderId);
        assertThat(((Number) header.get("voucher_discount_vnd")).longValue()).isEqualTo(voucher);
        assertThat(((Number) header.get("amount_due_vnd")).longValue()).isEqualTo(due);
        assertThat(header.get("discount_applied")).isEqualTo(discountApplied);
        assertThat(countBy("commerce.purchase_order_line", "order_id", orderId)).isEqualTo(expectedLines);
        assertThat(countBy("commerce.purchase_order_unit", "order_id", orderId)).isEqualTo(expectedUnits);
        assertThat(countBy("commerce.purchase_order_item", "order_id", orderId)).isEqualTo(expectedItems);
        Map<String, Object> unitSums = jdbc.queryForMap("""
                SELECT SUM(list_price_vnd) AS list_sum,
                       SUM(promotion_discount_vnd) AS promo_sum,
                       SUM(voucher_discount_vnd) AS voucher_sum,
                       SUM(amount_due_vnd) AS due_sum
                FROM commerce.purchase_order_unit
                WHERE order_id = ?
                """, orderId);
        assertThat(((Number) unitSums.get("list_sum")).longValue()).isEqualTo(list);
        assertThat(((Number) unitSums.get("promo_sum")).longValue()).isEqualTo(promo);
        assertThat(((Number) unitSums.get("voucher_sum")).longValue()).isEqualTo(voucher);
        assertThat(((Number) unitSums.get("due_sum")).longValue()).isEqualTo(due);
    }

    private UUID unitId(UUID lineId, int ordinal) {
        return jdbc.queryForObject(
                "SELECT id FROM commerce.purchase_order_unit WHERE line_id = ? AND ordinal = ?",
                UUID.class, lineId, ordinal);
    }

    private UUID insertSucceededRefund(UUID orderId, UUID paymentId, long amount, UUID decisionId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.refund
                    (id, vnp_request_id, payment_id, order_id, amount_vnd, kind, state, reason,
                     requested_by, requested_at, finished_at, idempotency_key, created_at, updated_at, decision_id)
                VALUES (?, ?, ?, ?, ?, 'API', 'SUCCEEDED', 'Lifecycle refund',
                        'admin', now(), now(), ?, now(), now(), ?)
                """, id, id.toString().replace("-", ""), paymentId, orderId, amount, "idem-" + id, decisionId);
        return id;
    }

    private int countBy(String table, String column, UUID value) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + column + " = ?",
                Integer.class, value);
        return n == null ? 0 : n;
    }

    private int countReturnUnitsForLines(List<UUID> lineIds) {
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM commerce.order_line_return_unit WHERE line_id = ANY(?)",
                Integer.class, (Object) lineIds.toArray(UUID[]::new));
        return n == null ? 0 : n;
    }

    private int countAllocationsForUnits(List<UUID> unitIds) {
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM commerce.unit_refund_allocation WHERE unit_id = ANY(?)",
                Integer.class, (Object) unitIds.toArray(UUID[]::new));
        return n == null ? 0 : n;
    }
}
