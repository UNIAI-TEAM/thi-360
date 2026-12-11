package vn.unicom.thi360.commerce.fulfillment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementRowLocker;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderCommand;
import vn.unicom.thi360.commerce.entitlement.domain.Entitlement;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.refund.VerifiedRefundClaimFixture;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.StoredTestProduct;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.SecurityProperties;

class CartFulfillmentConcurrencyIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private FulfillmentService fulfillmentService;
    @Autowired private EntitlementPort entitlementPort;
    @Autowired private SecurityProperties securityProperties;

    @MockitoSpyBean
    private EntitlementGrantService entitlementGrantService;

    @MockitoSpyBean
    private EntitlementRowLocker entitlementRowLocker;

    private CommerceTestFixtures fixtures;
    private VerifiedRefundClaimFixture claims;

    @BeforeEach
    void setUp() {
        reset(entitlementGrantService);
        reset(entitlementRowLocker);
        reset(AopTestUtils.<EntitlementRowLocker>getUltimateTargetObject(entitlementRowLocker));
        claims = new VerifiedRefundClaimFixture(jdbc, mapper, mockMvc, securityProperties.adminOrigins().getFirst());
        fixtures = new CommerceTestFixtures(jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);
    }

    @AfterEach
    void tearDown() {
        reset(entitlementGrantService);
        reset(entitlementRowLocker);
        reset(AopTestUtils.<EntitlementRowLocker>getUltimateTargetObject(entitlementRowLocker));
        claims.cleanup();
        fixtures.cleanup();
    }

    @Test
    void reversedMultiLineOrdersFulfillConcurrentlyWithoutDeadlock() throws Exception {
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examB = fixtures.insertOnSaleProduct("QDA", 120_000L, 3);

        var order1 = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(),
                List.of(
                        OrderLineSnapshot.exam(examA, 2, 2, null, 0L, 0L, List.of("OPT-A"), Map.of()),
                        OrderLineSnapshot.exam(examB, 1, 3, null, 0L, 0L, List.of("OPT-B"), Map.of())));
        fixtures.insertStubPayment(order1, 1, 320_000L, PaymentState.SUCCEEDED);

        var order2 = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(),
                List.of(
                        OrderLineSnapshot.exam(examB, 2, 3, null, 0L, 0L, List.of("OPT-B"), Map.of()),
                        OrderLineSnapshot.exam(examA, 1, 2, null, 0L, 0L, List.of("OPT-A"), Map.of())));
        fixtures.insertStubPayment(order2, 1, 340_000L, PaymentState.SUCCEEDED);

        CountDownLatch bothLockedOrders = new CountDownLatch(2);
        Set<UUID> targetOrders = Set.of(order1.id(), order2.id());
        Set<UUID> arrived = ConcurrentHashMap.newKeySet();
        doAnswer(inv -> {
            GrantOrderCommand cmd = inv.getArgument(0);
            if (targetOrders.contains(cmd.orderId()) && arrived.add(cmd.orderId())) {
                bothLockedOrders.countDown();
                assertThat(bothLockedOrders.await(5, TimeUnit.SECONDS)).isTrue();
            }
            return inv.callRealMethod();
        }).when(entitlementGrantService).grantForOrder(any());

        List<Boolean> outcomes = runConcurrently(
                () -> fulfillmentService.fulfill(order1.id()),
                () -> fulfillmentService.fulfill(order2.id()));

        assertThat(outcomes).containsExactly(true, true);
        assertThat(orderState(order1.id())).isEqualTo("FULFILLED");
        assertThat(orderState(order2.id())).isEqualTo("FULFILLED");

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.entitlement_grant WHERE order_id IN (?, ?) AND exam_id = ?",
                Integer.class, order1.id(), order2.id(), examA.examId())).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.entitlement_grant WHERE order_id IN (?, ?) AND exam_id = ?",
                Integer.class, order1.id(), order2.id(), examB.examId())).isEqualTo(2);
        assertThat(attemptsTotal(buyer.id(), examA.examId())).isEqualTo(6);
        assertThat(attemptsTotal(buyer.id(), examB.examId())).isEqualTo(9);
    }

    @Test
    void fulfillmentConcurrentWithAttemptStartDoesNotDeadlock() throws Exception {
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examB = fixtures.insertOnSaleProduct("QDA", 120_000L, 1);

        var seedOrder = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(),
                List.of(OrderLineSnapshot.exam(examA, 1, 2, null, 0L, 0L, List.of("OPT-A"), Map.of())));
        fixtures.insertStubPayment(seedOrder, 1, 100_000L, PaymentState.SUCCEEDED);
        assertThat(fulfillmentService.fulfill(seedOrder.id())).isTrue();
        UUID entitlementA = jdbc.queryForObject(
                "SELECT id FROM commerce.entitlement WHERE user_id = ? AND exam_id = ? AND source = 'PURCHASE'",
                UUID.class, buyer.id(), examA.examId());

        var multiOrder = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(),
                List.of(
                        OrderLineSnapshot.exam(examB, 1, 1, null, 0L, 0L, List.of("OPT-B"), Map.of()),
                        OrderLineSnapshot.exam(examA, 2, 2, null, 0L, 0L, List.of("OPT-A"), Map.of())));
        fixtures.insertStubPayment(multiOrder, 1, 320_000L, PaymentState.SUCCEEDED);

        CountDownLatch orderLocked = new CountDownLatch(1);
        CountDownLatch releaseBoth = new CountDownLatch(1);
        doAnswer(inv -> {
            GrantOrderCommand cmd = inv.getArgument(0);
            if (multiOrder.id().equals(cmd.orderId())) {
                orderLocked.countDown();
                assertThat(releaseBoth.await(5, TimeUnit.SECONDS)).isTrue();
            }
            return inv.callRealMethod();
        }).when(entitlementGrantService).grantForOrder(any());

        UUID attemptId = Ids.newId();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> fulfillFuture = pool.submit(() -> fulfillmentService.fulfill(multiOrder.id()));
            assertThat(orderLocked.await(5, TimeUnit.SECONDS)).isTrue();
            Future<?> reserveFuture = pool.submit(() -> {
                releaseBoth.countDown();
                return entitlementPort.reserve(buyer.id(), entitlementA, attemptId);
            });

            assertThat(fulfillFuture.get(15, TimeUnit.SECONDS)).isTrue();
            assertThat(reserveFuture.get(15, TimeUnit.SECONDS)).isNotNull();
        } finally {
            pool.shutdownNow();
        }

        assertThat(orderState(multiOrder.id())).isEqualTo("FULFILLED");
        assertThat(attemptsTotal(buyer.id(), examA.examId())).isEqualTo(6);
        assertThat(jdbc.queryForObject(
                "SELECT attempts_reserved FROM commerce.entitlement WHERE id = ?", Integer.class, entitlementA))
                .isEqualTo(1);
        assertThat(attemptsTotal(buyer.id(), examB.examId())).isEqualTo(1);
    }

    @Test
    void grantAndFullRefundLockOppositeSignExamUuidsInSameUnsignedOrder() throws Exception {
        var buyer = fixtures.createLearner();
        UUID kindId = catalogLookup.findActiveItem("EXAM", "HSA").orElseThrow().id();
        UUID examLow = new UUID(0x7fff_ffff_0000_4000L, Ids.newId().getLeastSignificantBits());
        UUID examHigh = new UUID(0x8000_0000_0000_4000L, Ids.newId().getLeastSignificantBits());
        assertThat(examLow.compareTo(examHigh)).isPositive();
        assertThat(EntitlementGrantService.UNSIGNED_UUID_ORDER.compare(examLow, examHigh)).isNegative();

        StoredTestProduct prodLow = new StoredTestProduct(
                examLow, kindId, "EXLO-" + CommerceTestFixtures.shortToken(), "Exam Low", 1, 100_000L, 2);
        StoredTestProduct prodHigh = new StoredTestProduct(
                examHigh, kindId, "EXHI-" + CommerceTestFixtures.shortToken(), "Exam High", 1, 120_000L, 2);

        var order = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(),
                List.of(
                        OrderLineSnapshot.exam(prodHigh, 1, 2, null, 0L, 0L, List.of("OPT-H"), Map.of()),
                        OrderLineSnapshot.exam(prodLow, 1, 2, null, 0L, 0L, List.of("OPT-L"), Map.of())));
        var payment = fixtures.insertStubPayment(order, 1, 220_000L, PaymentState.CREATED);
        jdbc.update("""
                UPDATE commerce.payment
                SET state = 'SUCCEEDED', vnp_transaction_no = '98000001', bank_code = 'NCB',
                    pay_date = '20261121100100', response_code = '00', transaction_status = '00', updated_at = now()
                WHERE id = ?
                """, payment.id());

        List<UUID> grantLockOrder = new CopyOnWriteArrayList<>();
        List<UUID> refundLockOrder = new CopyOnWriteArrayList<>();
        EntitlementRowLocker lockerTarget = AopTestUtils.getUltimateTargetObject(entitlementRowLocker);
        doAnswer(inv -> {
            UUID userId = inv.getArgument(0);
            UUID examId = inv.getArgument(1);
            if (buyer.id().equals(userId)) {
                grantLockOrder.add(examId);
            }
            return inv.callRealMethod();
        }).when(lockerTarget).lockOrCreatePurchase(any(), any());
        Set<UUID> testExams = Set.of(examLow, examHigh);
        doAnswer(inv -> {
            Entitlement ent = (Entitlement) inv.callRealMethod();
            if (testExams.contains(ent.getExamId())) {
                refundLockOrder.add(ent.getExamId());
            }
            return ent;
        }).when(lockerTarget).lockById(any());

        assertThat(fulfillmentService.fulfill(order.id())).isTrue();
        assertThat(grantLockOrder).containsExactly(examLow, examHigh);

        UUID adminId = UUID.randomUUID();
        var admin = asUser(adminId, "ops-admin", Permissions.ORDER_REFUND);
        mockMvc.perform(post("/api/v1/admin/orders/" + order.code() + "/payments/" + payment.id() + "/refunds")
                        .with(admin)
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .header("Idempotency-Key", "r1-lock-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "amountVnd", 220_000L,
                                "kind", "API",
                                "reason", "Kiem tra thu tu khoa unsigned khi hoan toan bo",
                                "decisionId", claims.next(order.code(), payment.id(), 220_000L, admin)))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"));

        assertThat(orderState(order.id())).isEqualTo("REFUNDED");
        assertThat(refundLockOrder).containsExactlyElementsOf(grantLockOrder);
    }

    @SafeVarargs
    private static <T> List<T> runConcurrently(Callable<T>... tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
        try {
            List<Future<T>> futures = List.of(tasks).stream().map(pool::submit).toList();
            List<T> results = new ArrayList<>(tasks.length);
            for (Future<T> f : futures) {
                results.add(f.get(20, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private String orderState(UUID orderId) {
        return jdbc.queryForObject("SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, orderId);
    }

    private int attemptsTotal(UUID userId, UUID examId) {
        Integer total = jdbc.queryForObject("""
                SELECT attempts_total FROM commerce.entitlement
                WHERE user_id = ? AND exam_id = ? AND source = 'PURCHASE'
                """, Integer.class, userId, examId);
        return total == null ? 0 : total;
    }
}
