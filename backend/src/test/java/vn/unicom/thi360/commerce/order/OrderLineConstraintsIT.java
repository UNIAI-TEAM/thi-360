package vn.unicom.thi360.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.BundleExamSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderUnitSnapshot;

class OrderLineConstraintsIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private PlatformTransactionManager txManager;

    private CommerceTestFixtures fixtures;

    @BeforeEach
    void setUp() {
        fixtures = new CommerceTestFixtures(
                jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport, txManager);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
    }

    @Test
    void rejectsInvalidLineQuantityPositionAndDuplicateCode() {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var order = fixtures.insertStubOrder(
                buyer, product, OrderState.PAID, PaymentMethod.VNPAY, 100_000L, null, Instant.now());

        assertSqlError(() -> newTx().executeWithoutResult(s -> insertLine(order.id(), 2, UUID.randomUUID(), "Q0", 0)),
                "23514", "ck_purchase_order_line_quantity");

        assertSqlError(() -> newTx().executeWithoutResult(s -> insertLine(order.id(), 2, UUID.randomUUID(), "Q11", 11)),
                "23514", "ck_purchase_order_line_quantity");

        assertSqlError(() -> newTx().executeWithoutResult(s -> insertLine(order.id(), 21, UUID.randomUUID(), "P21", 1)),
                "23514", "ck_purchase_order_line_position");

        assertSqlError(() -> newTx().executeWithoutResult(s -> {
            UUID lineId = insertLine(order.id(), 2, UUID.randomUUID(), product.code().toLowerCase(), 1);
            insertUnit(lineId, order.id(), 1, 100_000L, 0L, 0L, 100_000L);
        }), "23505", "uq_purchase_order_line_order_product_code");
    }

    @Test
    void rejectsInvalidUnitAmounts() {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var order = fixtures.insertStubOrder(
                buyer, product, OrderState.PAID, PaymentMethod.VNPAY, 100_000L, null, Instant.now());
        UUID lineId = fixtures.lineIdsOf(order.id()).getFirst();

        assertSqlError(() -> newTx().executeWithoutResult(s ->
                insertUnit(lineId, order.id(), 2, 100_000L, 10_000L, 0L, 95_000L)),
                "23514", "ck_purchase_order_unit_amount_due_formula");

        assertSqlError(() -> newTx().executeWithoutResult(s ->
                insertUnit(lineId, order.id(), 2, 100_000L, 120_000L, 0L, -20_000L)),
                "23514", "ck_purchase_order_unit_amount_due_non_negative");
    }

    @Test
    void rejectsUpdatesToImmutableTables() {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var order = fixtures.insertStubOrder(
                buyer, product, OrderState.FULFILLED, PaymentMethod.VNPAY, 100_000L, null, Instant.now());
        var payment = fixtures.insertStubPayment(order, 1, 100_000L, PaymentState.SUCCEEDED);
        UUID lineId = fixtures.lineIdsOf(order.id()).getFirst();
        UUID unitId = jdbc.queryForObject(
                "SELECT id FROM commerce.purchase_order_unit WHERE line_id = ?", UUID.class, lineId);
        UUID refundId = insertSucceededRefund(order.id(), payment.id(), 40_000L);
        UUID allocId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.unit_refund_allocation (id, unit_id, refund_id, amount_vnd)
                VALUES (?, ?, ?, 40000)
                """, allocId, unitId, refundId);

        assertSqlError(() -> jdbc.update(
                "UPDATE commerce.purchase_order_line SET product_name = 'Tampered' WHERE id = ?", lineId),
                "23514", "trg_purchase_order_line_immutable");

        assertSqlError(() -> jdbc.update(
                "UPDATE commerce.purchase_order_unit SET list_price_vnd = 999999 WHERE id = ?", unitId),
                "23514", "trg_purchase_order_unit_immutable");

        assertSqlError(() -> jdbc.update(
                "UPDATE commerce.unit_refund_allocation SET amount_vnd = 30000 WHERE id = ?", allocId),
                "23514", "trg_unit_refund_allocation_immutable");
    }

    @Test
    void rejectsIncompleteUnitsAndMismatchedHeaderTotalAtCommit() {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);

        UUID orderBadOrdinal = insertRawOrder(buyer.id(), product.examId(), 100_000L);
        assertSqlError(() -> newTx().executeWithoutResult(s -> {
            UUID lineId = insertLine(orderBadOrdinal, 1, product.examId(), "ORDINAL2", 1);
            insertUnit(lineId, orderBadOrdinal, 2, 100_000L, 0L, 0L, 100_000L);
        }), "23514", "trg_purchase_order_line_units_complete");

        UUID orderMissingUnit = insertRawOrder(buyer.id(), product.examId(), 100_000L);
        assertSqlError(() -> newTx().executeWithoutResult(s -> {
            UUID lineId = insertLine(orderMissingUnit, 1, product.examId(), "MISSING1", 2);
            insertUnit(lineId, orderMissingUnit, 1, 100_000L, 0L, 0L, 100_000L);
        }), "23514", "trg_purchase_order_line_units_complete");

        var goodOrder = fixtures.insertStubOrder(
                buyer, product, OrderState.PAID, PaymentMethod.VNPAY, 100_000L, null, Instant.now());
        assertSqlError(() -> newTx().executeWithoutResult(s ->
                jdbc.update("UPDATE commerce.purchase_order SET amount_due_vnd = 90000 WHERE id = ?", goodOrder.id())),
                "23514", "trg_purchase_order_amount_due_matches_units");
    }

    @Test
    void rejectsInvalidPromotionMinSubtotalAndRedemptionUnits() {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var order = fixtures.insertStubOrder(
                buyer, product, OrderState.PAID, PaymentMethod.VNPAY, 100_000L, null, Instant.now());

        assertSqlError(() -> jdbc.update("""
                INSERT INTO commerce.promotion
                    (id, kind, name, discount_type, discount_value, min_eligible_subtotal_vnd,
                     starts_at, ends_at, scope, status, created_at, updated_at)
                VALUES (?, 'AUTO', 'Auto Min', 'AMOUNT', 10000, 50000,
                        now() - interval '1 hour', now() + interval '1 day', 'ALL', 'ACTIVE', now(), now())
                """, UUID.randomUUID()), "23514", "ck_promotion_min_eligible_subtotal");

        String code = "MINSUB" + CommerceTestFixtures.shortToken();
        assertSqlError(() -> jdbc.update("""
                INSERT INTO commerce.promotion
                    (id, kind, name, code, code_normalized, discount_type, discount_value, min_eligible_subtotal_vnd,
                     starts_at, ends_at, combinable, scope, audience, status, created_at, updated_at)
                VALUES (?, 'VOUCHER', 'Voucher Low Min', ?, ?, 'AMOUNT', 10000, 999,
                        now() - interval '1 hour', now() + interval '1 day', false, 'ALL', 'ALL', 'ACTIVE', now(), now())
                """, UUID.randomUUID(), code, code.toLowerCase()), "23514", "ck_promotion_min_eligible_subtotal");

        var promo = fixtures.createAutoPromotion("Redem Units", vn.unicom.thi360.commerce.promotion.domain.DiscountType.AMOUNT,
                10_000L, null, Instant.now().minusSeconds(600), Instant.now().plusSeconds(3600),
                null, vn.unicom.thi360.commerce.promotion.domain.PromotionScope.ALL);

        assertSqlError(() -> jdbc.update("""
                INSERT INTO commerce.promotion_redemption
                    (id, promotion_id, user_id, order_id, discount_vnd, units, state, created_at, updated_at)
                VALUES (?, ?, ?, ?, 10000, 0, 'RESERVED', now(), now())
                """, UUID.randomUUID(), promo.getId(), buyer.id(), order.id()),
                "23514", "ck_promotion_redemption_units");
    }

    @Test
    void rejectsCrossOrderLineReferencesOnItemAndGrant() {
        var buyer = fixtures.createLearner();
        var product1 = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var product2 = fixtures.insertOnSaleProduct("QDA", 120_000L, 2);
        var order1 = fixtures.insertStubOrder(
                buyer, product1, OrderState.PAID, PaymentMethod.VNPAY, 100_000L, null, Instant.now());
        var order2 = fixtures.insertStubOrder(
                buyer, product2, OrderState.PAID, PaymentMethod.VNPAY, 120_000L, null, Instant.now());
        UUID lineOfOrder2 = fixtures.lineIdsOf(order2.id()).getFirst();

        assertSqlError(() -> jdbc.update("""
                INSERT INTO commerce.purchase_order_item
                    (id, order_id, order_line_id, exam_id, exam_version_no, exam_code, exam_name,
                     attempts_granted, position)
                VALUES (?, ?, ?, ?, 1, 'CROSS', 'Cross Exam', 1, 2)
                """, UUID.randomUUID(), order1.id(), lineOfOrder2, product1.examId()),
                "23503", "fk_purchase_order_item_line");

        UUID entId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.entitlement (id, user_id, exam_id, source, attempts_total)
                VALUES (?, ?, ?, 'PURCHASE', 2)
                """, entId, buyer.id(), product1.examId());
        assertSqlError(() -> jdbc.update("""
                INSERT INTO commerce.entitlement_grant
                    (id, entitlement_id, kind, order_id, order_line_id, order_code, exam_id, attempts,
                     exam_version_no, granted_at, granted_by)
                VALUES (?, ?, 'PURCHASE', ?, ?, ?, ?, 2, 1, now(), 'SYSTEM')
                """, UUID.randomUUID(), entId, order1.id(), lineOfOrder2, order1.code(), product1.examId()),
                "23503", "fk_entitlement_grant_order_line");
    }

    @Test
    void lineReturnUnits() throws Exception {
        var buyer = fixtures.createLearner();
        var product1 = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var product2 = fixtures.insertOnSaleProduct("QDA", 120_000L, 2);
        var order = fixtures.insertCartOrder(
                buyer, OrderState.FULFILLED, PaymentMethod.VNPAY, Instant.now(),
                List.of(
                        OrderLineSnapshot.exam(product1, 2, 2, null, 0L, 0L, List.of("OPT-A"), Map.of()),
                        OrderLineSnapshot.exam(product2, 1, 2, null, 0L, 0L, List.of("OPT-A"), Map.of())));
        List<UUID> lineIds = fixtures.lineIdsOf(order.id());
        UUID line1 = lineIds.get(0);
        UUID line2 = lineIds.get(1);

        assertSqlError(() -> newTx().executeWithoutResult(s -> {
            UUID retId = insertReturn(order.id(), line1, 1, 100_000L, "PROCESSING", "missing-unit");
            jdbc.update("INSERT INTO commerce.order_line_return_unit (return_id, line_id, ordinal) VALUES (?, ?, 9)",
                    retId, line1);
        }), "23503", "fk_order_line_return_unit_unit");

        assertSqlError(() -> newTx().executeWithoutResult(s -> {
            UUID retId = insertReturn(order.id(), line1, 1, 100_000L, "PROCESSING", "wrong-line");
            jdbc.update("INSERT INTO commerce.order_line_return_unit (return_id, line_id, ordinal) VALUES (?, ?, 1)",
                    retId, line2);
        }), "23503", "fk_order_line_return_unit_return");

        assertSqlError(() -> newTx().executeWithoutResult(s -> {
            UUID retId = insertReturn(order.id(), line1, 2, 200_000L, "PROCESSING", "dup-ordinal");
            jdbc.update("INSERT INTO commerce.order_line_return_unit (return_id, line_id, ordinal) VALUES (?, ?, 1)",
                    retId, line1);
            jdbc.update("INSERT INTO commerce.order_line_return_unit (return_id, line_id, ordinal) VALUES (?, ?, 1)",
                    retId, line1);
        }), "23505", "pk_order_line_return_unit");

        assertSqlError(() -> newTx().executeWithoutResult(s -> {
            UUID retId = insertReturn(order.id(), line1, 2, 200_000L, "PROCESSING", "count-mismatch");
            jdbc.update("INSERT INTO commerce.order_line_return_unit (return_id, line_id, ordinal) VALUES (?, ?, 1)",
                    retId, line1);
        }), "23514", "trg_order_line_return_unit_count");

        UUID ret1 = newTx().execute(s -> {
            UUID id = insertReturn(order.id(), line1, 1, 100_000L, "PROCESSING", "holds-lifecycle");
            jdbc.update("INSERT INTO commerce.order_line_return_unit (return_id, line_id, ordinal) VALUES (?, ?, 2)",
                    id, line1);
            return id;
        });
        assertThat(holdsOf(ret1, 2)).isTrue();

        assertSqlError(() -> jdbc.update(
                "UPDATE commerce.order_line_return_unit SET holds = false WHERE return_id = ? AND ordinal = 2", ret1),
                "23514", "trg_order_line_return_unit_immutable");

        jdbc.update("UPDATE commerce.order_line_return SET state = 'CANCELLED' WHERE id = ?", ret1);
        assertThat(holdsOf(ret1, 2)).isFalse();

        UUID ret2 = newTx().execute(s -> {
            UUID id = insertReturn(order.id(), line1, 1, 100_000L, "COMPLETED", "after-cancel");
            jdbc.update("INSERT INTO commerce.order_line_return_unit (return_id, line_id, ordinal) VALUES (?, ?, 2)",
                    id, line1);
            return id;
        });
        assertThat(holdsOf(ret2, 2)).isTrue();

        jdbc.update("UPDATE commerce.order_line_return SET state = 'REVERSED' WHERE id = ?", ret2);
        assertThat(holdsOf(ret2, 2)).isTrue();

        jdbc.update("""
                UPDATE commerce.order_line_return
                SET attempts_restored_at = now(), attempts_restored_by = ?, restore_reason = 'Restored'
                WHERE id = ?
                """, UUID.randomUUID(), ret2);
        assertThat(holdsOf(ret2, 2)).isFalse();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger dupKeyFailed = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CallableTask taskA = () -> attemptConcurrentHold(order.id(), line1, 1, "race-a", ready, go);
            CallableTask taskB = () -> attemptConcurrentHold(order.id(), line1, 1, "race-b", ready, go);
            Future<String> fa = pool.submit(taskA::run);
            Future<String> fb = pool.submit(taskB::run);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            for (String outcome : List.of(fa.get(10, TimeUnit.SECONDS), fb.get(10, TimeUnit.SECONDS))) {
                if ("OK".equals(outcome)) {
                    succeeded.incrementAndGet();
                } else if ("23505:uq_order_line_return_unit_held".equals(outcome)) {
                    dupKeyFailed.incrementAndGet();
                } else {
                    throw new AssertionError("Unexpected concurrent outcome: " + outcome);
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(succeeded.get()).isEqualTo(1);
        assertThat(dupKeyFailed.get()).isEqualTo(1);
    }

    @Test
    void autoPerUserLimitAndGrantKinds() {
        UUID autoId = UUID.randomUUID();
        try {
            jdbc.update("""
                    INSERT INTO commerce.promotion
                        (id, kind, name, discount_type, discount_value, per_user_limit,
                         starts_at, ends_at, scope, status, created_at, updated_at)
                    VALUES (?, 'AUTO', 'Auto Limit 1', 'PERCENT', 100, 1,
                            now() - interval '1 hour', now() + interval '1 day', 'ALL', 'ACTIVE', now(), now())
                    """, autoId);
            assertThat(jdbc.queryForObject(
                    "SELECT per_user_limit FROM commerce.promotion WHERE id = ?", Integer.class, autoId))
                    .isEqualTo(1);

            var buyer = fixtures.createLearner();
            var product = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
            var order = fixtures.insertStubOrder(
                    buyer, product, OrderState.PAID, PaymentMethod.VNPAY, 100_000L, null, Instant.now());
            UUID lineId = fixtures.lineIdsOf(order.id()).getFirst();

            UUID classId = fixtures.createClassRoom();
            UUID assignmentId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO commerce.class_exam_assignment
                        (id, class_id, exam_id, exam_version_no, exam_code, exam_name, attempts_granted, assigned_by)
                    VALUES (?, ?, ?, 1, 'CLS', 'Class Exam', 1, ?)
                    """, assignmentId, classId, product.examId(), buyer.id());
            UUID classEntId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO commerce.entitlement (id, user_id, exam_id, source, source_ref, attempts_total)
                    VALUES (?, ?, ?, 'CLASS', ?, 2)
                    """, classEntId, buyer.id(), product.examId(), classId);

            assertSqlError(() -> jdbc.update("""
                    INSERT INTO commerce.entitlement_grant
                        (id, entitlement_id, kind, order_line_id, exam_id, class_assignment_id, attempts,
                         exam_version_no, granted_at, granted_by)
                    VALUES (?, ?, 'CLASS', ?, ?, ?, 1, 1, now(), 'SYSTEM')
                    """, UUID.randomUUID(), classEntId, lineId, product.examId(), assignmentId),
                    "23514", "ck_entitlement_grant_order_line_kind");

            UUID validClassGrant = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO commerce.entitlement_grant
                        (id, entitlement_id, kind, exam_id, class_assignment_id, attempts,
                         exam_version_no, granted_at, granted_by)
                    VALUES (?, ?, 'CLASS', ?, ?, 1, 1, now(), 'SYSTEM')
                    """, validClassGrant, classEntId, product.examId(), assignmentId);
            assertThat(jdbc.queryForObject(
                    "SELECT order_line_id FROM commerce.entitlement_grant WHERE id = ?", UUID.class, validClassGrant))
                    .isNull();

            UUID purchaseEntId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO commerce.entitlement (id, user_id, exam_id, source, attempts_total)
                    VALUES (?, ?, ?, 'PURCHASE', 2)
                    """, purchaseEntId, buyer.id(), product.examId());

            assertSqlError(() -> jdbc.update("""
                    INSERT INTO commerce.entitlement_grant
                        (id, entitlement_id, kind, order_line_id, exam_id, compensation_attempt_id, attempts,
                         exam_version_no, granted_at, granted_by, reason)
                    VALUES (?, ?, 'COMPENSATION', ?, ?, ?, 1, 1, now(), 'SYSTEM', 'comp')
                    """, UUID.randomUUID(), purchaseEntId, lineId, product.examId(), UUID.randomUUID()),
                    "23514", "ck_entitlement_grant_order_line_kind");

            UUID validCompGrant = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO commerce.entitlement_grant
                        (id, entitlement_id, kind, exam_id, compensation_attempt_id, attempts,
                         exam_version_no, granted_at, granted_by, reason)
                    VALUES (?, ?, 'COMPENSATION', ?, ?, 1, 1, now(), 'SYSTEM', 'comp')
                    """, validCompGrant, purchaseEntId, product.examId(), UUID.randomUUID());
            assertThat(jdbc.queryForObject(
                    "SELECT order_line_id FROM commerce.entitlement_grant WHERE id = ?", UUID.class, validCompGrant))
                    .isNull();

            jdbc.update("DELETE FROM commerce.entitlement_grant WHERE id IN (?, ?)", validClassGrant, validCompGrant);
            jdbc.update("DELETE FROM commerce.class_exam_assignment WHERE id = ?", assignmentId);
        } finally {
            jdbc.update("DELETE FROM commerce.promotion WHERE id = ?", autoId);
        }
    }

    @Test
    void sameExamFromTwoLines() {
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        UUID bundleId = UUID.randomUUID();
        String bundleCode = "BD2L" + CommerceTestFixtures.shortToken();
        UUID examKindId = catalogLookup.findActiveItem("EXAM", "HSA").orElseThrow().id();
        jdbc.update("""
                INSERT INTO commerce.bundle
                    (id, code, code_normalized, name, exam_kind_item_id, created_at, updated_at)
                VALUES (?, ?, ?, 'Bundle With A', ?, now(), now())
                """, bundleId, bundleCode, bundleCode.toLowerCase(), examKindId);
        try {
            var order = fixtures.insertCartOrder(
                    buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(),
                    List.of(
                            OrderLineSnapshot.exam(examA),
                            OrderLineSnapshot.bundle(
                                    bundleId, 1, bundleCode, "Bundle With A", 1, 2,
                                    List.of(OrderUnitSnapshot.fullPrice(200_000L)),
                                    List.of(BundleExamSnapshot.from(examA)),
                                    Map.of("aiExplanation", true))));

            List<UUID> lineIds = fixtures.lineIdsOf(order.id());
            assertThat(lineIds).hasSize(2);
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM commerce.purchase_order_item WHERE order_id = ? AND exam_id = ?",
                    Integer.class, order.id(), examA.examId())).isEqualTo(2);

            UUID entId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO commerce.entitlement (id, user_id, exam_id, source, attempts_total)
                    VALUES (?, ?, ?, 'PURCHASE', 6)
                    """, entId, buyer.id(), examA.examId());

            jdbc.update("""
                    INSERT INTO commerce.entitlement_grant
                        (id, entitlement_id, kind, order_id, order_line_id, order_code, exam_id, attempts,
                         exam_version_no, granted_at, granted_by)
                    VALUES (?, ?, 'PURCHASE', ?, ?, ?, ?, 2, 1, now(), 'SYSTEM')
                    """, UUID.randomUUID(), entId, order.id(), lineIds.get(0), order.code(), examA.examId());
            jdbc.update("""
                    INSERT INTO commerce.entitlement_grant
                        (id, entitlement_id, kind, order_id, order_line_id, order_code, exam_id, attempts,
                         exam_version_no, granted_at, granted_by)
                    VALUES (?, ?, 'PURCHASE', ?, ?, ?, ?, 2, 1, now(), 'SYSTEM')
                    """, UUID.randomUUID(), entId, order.id(), lineIds.get(1), order.code(), examA.examId());

            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM commerce.entitlement_grant WHERE order_id = ? AND exam_id = ?",
                    Integer.class, order.id(), examA.examId())).isEqualTo(2);

            assertSqlError(() -> jdbc.update("""
                    INSERT INTO commerce.entitlement_grant
                        (id, entitlement_id, kind, order_id, order_line_id, order_code, exam_id, attempts,
                         exam_version_no, granted_at, granted_by)
                    VALUES (?, ?, 'PURCHASE', ?, ?, ?, ?, 2, 1, now(), 'SYSTEM')
                    """, UUID.randomUUID(), entId, order.id(), lineIds.get(0), order.code(), examA.examId()),
                    "23505", "uq_entitlement_grant_line_exam");

            UUID nullLineOrder = insertRawOrder(buyer.id(), examA.examId(), 100_000L);
            jdbc.update("""
                    INSERT INTO commerce.entitlement_grant
                        (id, entitlement_id, kind, order_id, order_code, exam_id, attempts,
                         exam_version_no, granted_at, granted_by)
                    VALUES (?, ?, 'PURCHASE', ?, 'DHNULL1', ?, 1, 1, now(), 'SYSTEM')
                    """, UUID.randomUUID(), entId, nullLineOrder, examA.examId());
            assertSqlError(() -> jdbc.update("""
                    INSERT INTO commerce.entitlement_grant
                        (id, entitlement_id, kind, order_id, order_code, exam_id, attempts,
                         exam_version_no, granted_at, granted_by)
                    VALUES (?, ?, 'PURCHASE', ?, 'DHNULL1', ?, 1, 1, now(), 'SYSTEM')
                    """, UUID.randomUUID(), entId, nullLineOrder, examA.examId()),
                    "23505", "uq_entitlement_grant_order_exam");
        } finally {
            fixtures.cleanup();
            jdbc.update("DELETE FROM commerce.bundle WHERE id = ?", bundleId);
        }
    }

    @FunctionalInterface
    private interface CallableTask {
        String run() throws Exception;
    }

    private String attemptConcurrentHold(
            UUID orderId, UUID lineId, int ordinal, String idemKey, CountDownLatch ready, CountDownLatch go) {
        try {
            return newTx().execute(status -> {
                UUID retId = insertReturn(orderId, lineId, 1, 100_000L, "PROCESSING", idemKey);
                ready.countDown();
                try {
                    go.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(ex);
                }
                jdbc.update("INSERT INTO commerce.order_line_return_unit (return_id, line_id, ordinal) VALUES (?, ?, ?)",
                        retId, lineId, ordinal);
                return "OK";
            });
        } catch (Throwable ex) {
            PSQLException psql = findPsqlException(ex);
            if (psql != null) {
                String constraint = psql.getServerErrorMessage() != null
                        ? psql.getServerErrorMessage().getConstraint()
                        : null;
                return psql.getSQLState() + ":" + constraint;
            }
            return ex.getClass().getSimpleName() + ":" + ex.getMessage();
        }
    }

    private TransactionTemplate newTx() {
        TransactionTemplate template = new TransactionTemplate(txManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    private UUID insertRawOrder(UUID userId, UUID examId, long amountDue) {
        UUID orderId = UUID.randomUUID();
        String code = "DHRAW" + CommerceTestFixtures.shortToken();
        jdbc.update("""
                INSERT INTO commerce.purchase_order
                    (id, code, user_id, buyer_username, buyer_full_name, product_type, exam_id, exam_version_no,
                     option_codes, product_code, product_name, list_price_vnd, discount_applied, amount_due_vnd,
                     attempts_granted, benefits, payment_method, state, paid_at, created_at, updated_at, version)
                VALUES (?, ?, ?, 'raw.user', 'Raw User', 'EXAM', ?, 1,
                        '{}'::text[], ?, 'Raw Exam', ?, 'NONE', ?,
                        1, '{}'::jsonb, 'VNPAY', 'PAID', now(), now(), now(), 0)
                """, orderId, code, userId, examId, code, amountDue, amountDue);
        fixtures.trackOrderId(orderId);
        return orderId;
    }

    private UUID insertLine(UUID orderId, int position, UUID examId, String productCode, int quantity) {
        UUID lineId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.purchase_order_line
                    (id, order_id, position, product_type, exam_id, exam_version_no,
                     product_code, product_name, option_codes, benefits, quantity, attempts_per_unit, created_at)
                VALUES (?, ?, ?, 'EXAM', ?, 1, ?, 'Line Exam', '{}'::text[], '{}'::jsonb, ?, 1, now())
                """, lineId, orderId, position, examId, productCode, quantity);
        return lineId;
    }

    private void insertUnit(
            UUID lineId, UUID orderId, int ordinal, long list, long promo, long voucher, long due) {
        jdbc.update("""
                INSERT INTO commerce.purchase_order_unit
                    (id, line_id, order_id, ordinal, list_price_vnd, promotion_discount_vnd,
                     voucher_discount_vnd, amount_due_vnd)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), lineId, orderId, ordinal, list, promo, voucher, due);
    }

    private UUID insertReturn(UUID orderId, UUID lineId, int units, long amount, String state, String idemKey) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.order_line_return
                    (id, order_id, line_id, units, amount_vnd, state, reason, created_by,
                     created_at, idempotency_key, version)
                VALUES (?, ?, ?, ?, ?, ?, 'Constraint test', ?, now(), ?, 0)
                """, id, orderId, lineId, units, amount, state, UUID.randomUUID(), idemKey);
        return id;
    }

    private boolean holdsOf(UUID returnId, int ordinal) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT holds FROM commerce.order_line_return_unit WHERE return_id = ? AND ordinal = ?",
                Boolean.class, returnId, ordinal));
    }

    private UUID insertSucceededRefund(UUID orderId, UUID paymentId, long amount) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.refund
                    (id, vnp_request_id, payment_id, order_id, amount_vnd, kind, state, reason,
                     requested_by, requested_at, finished_at, idempotency_key, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'API', 'SUCCEEDED', 'Constraint refund',
                        'admin', now(), now(), ?, now(), now())
                """, id, id.toString().replace("-", ""), paymentId, orderId, amount, "idem-" + id);
        return id;
    }

    private static void assertSqlError(Runnable action, String expectedSqlState, String expectedConstraint) {
        assertThatThrownBy(action::run).satisfies(ex -> {
            PSQLException psql = findPsqlException(ex);
            assertThat((Object) psql).as("Expected PSQLException for %s / %s, got: %s",
                    expectedSqlState, expectedConstraint, ex).isNotNull();
            assertThat(psql.getSQLState()).isEqualTo(expectedSqlState);
            String constraint = psql.getServerErrorMessage() != null
                    ? psql.getServerErrorMessage().getConstraint()
                    : null;
            boolean matchesConstraint = expectedConstraint.equals(constraint)
                    || (psql.getMessage() != null && psql.getMessage().contains(expectedConstraint));
            assertThat(matchesConstraint)
                    .as("Expected constraint/trigger '%s', got constraint='%s', message='%s'",
                            expectedConstraint, constraint, psql.getMessage())
                    .isTrue();
        });
    }

    private static PSQLException findPsqlException(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof PSQLException psql) {
                return psql;
            }
            cur = cur.getCause();
        }
        return null;
    }
}
