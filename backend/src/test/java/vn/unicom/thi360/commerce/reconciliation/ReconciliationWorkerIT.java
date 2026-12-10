package vn.unicom.thi360.commerce.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Date;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.support.PublishedExamSetSupport;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.reconciliation.application.ReconciliationProperties;
import vn.unicom.thi360.commerce.reconciliation.application.ReconciliationService;
import vn.unicom.thi360.commerce.reconciliation.application.ReconciliationWorker;
import vn.unicom.thi360.commerce.reconciliation.infrastructure.ReconciliationReportRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.spi.Permissions;

/**
 * Kiểm thử tích hợp cho {@link ReconciliationWorker}, {@link ReconciliationService} và API
 * {@code GET /api/v1/admin/reconciliation-reports/latest} (AC-29, AC-30, AC-38).
 */
@TestPropertySource(properties = "thi360.commerce.scheduling.enabled=true")
class ReconciliationWorkerIT extends AbstractIntegrationTest {
    @DynamicPropertySource
    static void isolatedDatabase(DynamicPropertyRegistry registry) {
        PublishedExamSetSupport.pointAt(registry, PublishedExamSetSupport.createDatabase(
                POSTGRES, "reconciliation_" + UUID.randomUUID().toString().replace("-", "")));
    }


    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private ReconciliationWorker worker;
    @Autowired private ReconciliationService reconciliationService;
    @Autowired private ReconciliationProperties reconciliationProperties;
    @Autowired private ReconciliationReportRepository reportRepository;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private Clock clock;

    private CommerceTestFixtures fixtures;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM commerce.refund");
        jdbc.update("DELETE FROM commerce.reconciliation_report");
        fixtures = new CommerceTestFixtures(jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);
    }

    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM commerce.refund");
        jdbc.update("DELETE FROM commerce.reconciliation_report");
        fixtures.cleanup();
    }

    @Test
    void generatesDailyReportWithAllFourBucketsExposesLatestEndpointAndIsIdempotentPerDay() throws Exception {
        assertThat(reconciliationProperties.cron()).isEqualTo("0 0 2 * * *");
        assertThat(reconciliationProperties.zone()).isEqualTo("Asia/Ho_Chi_Minh");

        var buyer = fixtures.createLearner(true, "vi");
        var product = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);

        // Chưa có báo cáo -> latest trả available=false.
        mockMvc.perform(get("/api/v1/admin/reconciliation-reports/latest")
                        .with(asUser(UUID.randomUUID(), "viewer", Permissions.ORDER_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false))
                .andExpect(jsonPath("$.report").isEmpty());

        // Chèn sẵn báo cáo ngày hôm qua (today - 1) để xác minh /latest chọn đúng báo cáo ngày mới nhất (today).
        LocalDate todayVn = LocalDate.now(ZoneId.of(reconciliationProperties.zone()));
        LocalDate yesterdayVn = todayVn.minusDays(1);
        jdbc.update("""
                INSERT INTO commerce.reconciliation_report
                    (id, report_date, generated_at, paid_unfulfilled_count, unknown_payment_count,
                     unrefunded_excess_count, pending_late_success_count, details, created_at)
                VALUES (?, ?, now() - interval '1 day', 99, 99, 99, 99, '{}'::jsonb, now() - interval '1 day')
                """, UUID.randomUUID(), Date.valueOf(yesterdayVn));

        // 1. Đơn PAID chưa cấp quyền.
        var paidOrder = fixtures.insertStubOrder(
                buyer, product, OrderState.PAID, PaymentMethod.VNPAY, 200_000L, null, Instant.now());

        // 2. Payment ở trạng thái UNKNOWN.
        var unkOrder = fixtures.insertStubOrder(
                buyer, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY, 200_000L, Instant.now().plusSeconds(600), null);
        var unkPayment = fixtures.insertStubPayment(unkOrder, 1, 200_000L, PaymentState.UNKNOWN);

        // 3. Payment thu thừa chưa hoàn đủ + 1 payment thu thừa ĐÃ hoàn đủ (không được đếm).
        var excessOrder = fixtures.insertStubOrder(
                buyer, product, OrderState.FULFILLED, PaymentMethod.VNPAY, 200_000L, null, Instant.now());
        fixtures.insertStubPayment(excessOrder, 1, 200_000L, PaymentState.SUCCEEDED);
        var unrefundedDup = fixtures.insertStubPayment(excessOrder, 2, 200_000L, PaymentState.CREATED);
        jdbc.update("""
                UPDATE commerce.payment
                SET state = 'SUCCEEDED', is_duplicate = true, excess_reason = 'AFTER_COUNTED', updated_at = now()
                WHERE id = ?
                """, unrefundedDup.id());

        var refundedExcessOrder = fixtures.insertStubOrder(
                buyer, product, OrderState.FULFILLED, PaymentMethod.VNPAY, 200_000L, null, Instant.now());
        fixtures.insertStubPayment(refundedExcessOrder, 1, 200_000L, PaymentState.SUCCEEDED);
        var refundedDup = fixtures.insertStubPayment(refundedExcessOrder, 2, 200_000L, PaymentState.CREATED);
        jdbc.update("""
                UPDATE commerce.payment
                SET state = 'SUCCEEDED', is_duplicate = true, excess_reason = 'AFTER_COUNTED', updated_at = now()
                WHERE id = ?
                """, refundedDup.id());
        jdbc.update("""
                INSERT INTO commerce.refund
                    (id, vnp_request_id, idempotency_key, payment_id, order_id, amount_vnd, kind, state, reason,
                     requested_by, requested_by_id, requested_at, finished_at,
                     created_at, updated_at, version)
                VALUES (?, ?, ?, ?, ?, 200000, 'API', 'SUCCEEDED', 'Da hoan du', 'ops', ?, now(), now(), now(), now(), 0)
                """, UUID.randomUUID(), UUID.randomUUID().toString().replace("-", ""),
                "reconcile-seed-" + UUID.randomUUID(), refundedDup.id(), refundedExcessOrder.id(), UUID.randomUUID());

        // 4. Payment Ca C đang FAILED và late_success_review = PENDING (dùng người mua riêng để không trùng PENDING_PAYMENT cùng user+product).
        var lateBuyer = fixtures.createLearner(true, "vi");
        var lateOrder = fixtures.insertStubOrder(
                lateBuyer, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY, 200_000L, Instant.now().plusSeconds(600), null);
        var latePayment = fixtures.insertStubPayment(lateOrder, 1, 200_000L, PaymentState.FAILED);
        jdbc.update("""
                UPDATE commerce.payment
                SET late_success_review = 'PENDING', late_success_at = now()
                WHERE id = ?
                """, latePayment.id());

        worker.runDailyReconciliation();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM commerce.reconciliation_report", Integer.class))
                .isEqualTo(2);

        String latestRaw = mockMvc.perform(get("/api/v1/admin/reconciliation-reports/latest")
                        .with(asUser(UUID.randomUUID(), "viewer", Permissions.ORDER_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.report.reportDate").value(todayVn.toString()))
                .andExpect(jsonPath("$.report.paidUnfulfilledCount").value(1))
                .andExpect(jsonPath("$.report.unknownPaymentCount").value(1))
                .andExpect(jsonPath("$.report.unrefundedExcessCount").value(1))
                .andExpect(jsonPath("$.report.pendingLateSuccessCount").value(1))
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode details = mapper.readTree(latestRaw).path("report").path("details");
        assertThat(details.path("paidUnfulfilledOrders").get(0).path("orderCode").asText()).isEqualTo(paidOrder.code());
        assertThat(details.path("unknownPayments").get(0).path("txnRef").asText()).isEqualTo(unkPayment.txnRef());
        assertThat(details.path("unrefundedExcessPayments").get(0).path("txnRef").asText())
                .isEqualTo(unrefundedDup.txnRef());
        assertThat(details.path("pendingLateSuccessPayments").get(0).path("txnRef").asText())
                .isEqualTo(latePayment.txnRef());

        // Chạy lặp lại trong cùng ngày: bỏ qua idempotent, vẫn chỉ có 2 dòng báo cáo (hôm qua + hôm nay).
        worker.runDailyReconciliation();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM commerce.reconciliation_report", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void skipsWhenAdvisoryLockIsHeldAndConcurrentRunsInsertAtMostOneReport() throws Exception {
        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        ExecutorService lockHolder = Executors.newSingleThreadExecutor();
        try {
            Future<?> holderFuture = lockHolder.submit(() -> {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    Boolean ok = jdbc.queryForObject(
                            "SELECT pg_try_advisory_xact_lock(?)", Boolean.class, ReconciliationService.ADVISORY_LOCK_KEY);
                    assertThat(ok).isTrue();
                    lockAcquired.countDown();
                    try {
                        assertThat(releaseLock.await(15, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(ex);
                    }
                });
            });

            assertThat(lockAcquired.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(reconciliationService.generateDailyReport()).isEmpty();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM commerce.reconciliation_report", Integer.class))
                    .isZero();

            releaseLock.countDown();
            holderFuture.get(15, TimeUnit.SECONDS);
        } finally {
            lockHolder.shutdownNow();
        }

        // Sau khi nhả khóa: chạy song song 4 luồng cùng lúc chỉ tạo đúng 1 báo cáo.
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch ready = new CountDownLatch(4);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> futures = List.of(0, 1, 2, 3).stream()
                    .<Future<?>>map(i -> pool.submit(() -> {
                        ready.countDown();
                        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                        reconciliationService.generateDailyReport();
                        return null;
                    }))
                    .toList();
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(20, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM commerce.reconciliation_report", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void generateDailyReportReadsAllFourBucketsFromSameSnapshotAcrossConcurrentCommits() throws Exception {
        var product = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);

        // Khoản 1: ban đầu là PENDING late-success (nhóm 4). Giữa truy vấn nhóm 3 và nhóm 4, kết nối thứ hai
        // commit chuyển sang thu dư AUTO_EXCESS -> dưới READ COMMITTED sẽ rớt khỏi cả 2 nhóm (0 lần xuất hiện)!
        var lateBuyer = fixtures.createLearner(true, "vi");
        var lateOrder = fixtures.insertStubOrder(
                lateBuyer, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY,
                200_000L, Instant.now().plusSeconds(600), null);
        var latePayment = fixtures.insertStubPayment(lateOrder, 1, 200_000L, PaymentState.FAILED);
        jdbc.update("""
                UPDATE commerce.payment
                SET late_success_review = 'PENDING', late_success_at = now()
                WHERE id = ?
                """, latePayment.id());

        // Khoản 2: ban đầu là UNKNOWN (nhóm 2). Giữa truy vấn nhóm 2 và nhóm 3, kết nối thứ hai commit chuyển
        // sang thu dư AFTER_COUNTED -> dưới READ COMMITTED sẽ bị đếm đôi ở cả nhóm 2 và nhóm 3!
        var unkBuyer = fixtures.createLearner(true, "vi");
        var unkOrder = fixtures.insertStubOrder(
                unkBuyer, product, OrderState.FULFILLED, PaymentMethod.VNPAY,
                200_000L, null, Instant.now());
        fixtures.insertStubPayment(unkOrder, 1, 200_000L, PaymentState.SUCCEEDED);
        var unkPayment = fixtures.insertStubPayment(unkOrder, 2, 200_000L, PaymentState.UNKNOWN);

        AtomicBoolean unkCommitted = new AtomicBoolean(false);
        AtomicBoolean lateCommitted = new AtomicBoolean(false);
        ExecutorService secondConnPool = Executors.newSingleThreadExecutor();
        try {
            JdbcTemplate hookedJdbc = new JdbcTemplate(Objects.requireNonNull(jdbc.getDataSource())) {
                @Override
                public <T> List<T> query(String sql, RowMapper<T> rowMapper) {
                    List<T> rows = super.query(sql, rowMapper);
                    if (sql.contains("WHERE p.state = 'UNKNOWN'") && unkCommitted.compareAndSet(false, true)) {
                        runOnSecondConnection(() -> jdbc.update("""
                                UPDATE commerce.payment
                                SET state = 'SUCCEEDED', is_duplicate = true, excess_reason = 'AFTER_COUNTED',
                                    updated_at = now()
                                WHERE id = ?
                                """, unkPayment.id()), secondConnPool);
                    } else if (sql.contains("AND p.is_duplicate = true") && lateCommitted.compareAndSet(false, true)) {
                        runOnSecondConnection(() -> jdbc.update("""
                                UPDATE commerce.payment
                                SET state = 'SUCCEEDED', is_duplicate = true, excess_reason = 'AFTER_COUNTED',
                                    late_success_review = 'AUTO_EXCESS', updated_at = now()
                                WHERE id = ?
                                """, latePayment.id()), secondConnPool);
                    }
                    return rows;
                }
            };

            ReconciliationService hookedService = new ReconciliationService(
                    reportRepository, hookedJdbc, reconciliationProperties, transactionManager, clock);
            var report = hookedService.generateDailyReport().orElseThrow();

            assertThat(unkCommitted.get()).isTrue();
            assertThat(lateCommitted.get()).isTrue();

            // Cùng một snapshot: cả hai khoản đều nằm ở đúng 1 nhóm ban đầu, không bị mất cũng không bị đếm đôi.
            assertThat(report.unknownPaymentCount()).isEqualTo(1);
            assertThat(report.unrefundedExcessCount()).isEqualTo(0);
            assertThat(report.pendingLateSuccessCount()).isEqualTo(1);
            assertThat(report.paidUnfulfilledCount()).isEqualTo(0);
        } finally {
            secondConnPool.shutdownNow();
        }
    }

    private void runOnSecondConnection(Runnable work, ExecutorService pool) {
        try {
            pool.submit(() -> {
                TransactionTemplate separateTx = new TransactionTemplate(transactionManager);
                separateTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                separateTx.executeWithoutResult(status -> work.run());
                return null;
            }).get(15, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Concurrent commit on second connection failed", ex);
        }
    }

    @Nested
    @TestPropertySource(properties = "thi360.commerce.scheduling.enabled=false")
    class SchedulingDisabled {

        @Autowired
        private ApplicationContext disabledContext;

        @Test
        void reconciliationWorkerBeanIsAbsentWhenSchedulingDisabled() {
            assertThat(disabledContext.getBeansOfType(ReconciliationWorker.class)).isEmpty();
        }
    }
}
