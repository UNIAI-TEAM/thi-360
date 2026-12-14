package vn.unicom.thi360.realtime.emit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.expiry.OrderExpiryRepository;
import vn.unicom.thi360.commerce.payment.application.PaymentOutcomeApplier;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.vnpay.QueryDrClaimRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.refund.api.MarkRefundFailedRequest;
import vn.unicom.thi360.commerce.refund.domain.RefundKind;
import vn.unicom.thi360.commerce.refund.domain.RefundState;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.realtime.RealtimeProperties;
import vn.unicom.thi360.realtime.bus.RedisSignalTransport;
import vn.unicom.thi360.realtime.bus.SignalTransport;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RealtimeStreamClient;
import vn.unicom.thi360.realtime.support.RecordingSignalSink;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SecurityProperties;

@Import(OrderSignalsIT.TransportConfig.class)
@TestPropertySource(properties = {
    "thi360.realtime.windows.default=250ms",
    "thi360.realtime.windows.[ops.queues]=700ms"
})
class OrderSignalsIT extends AbstractRealtimeStreamIT {

    @TestConfiguration
    static class TransportConfig {
        @Bean
        RecordingSignalSink orderSignalSink() {
            return new RecordingSignalSink();
        }

        @Bean
        @Primary
        SignalTransport orderForwardingTransport(
                RecordingSignalSink orderSignalSink, RedisSignalTransport redisSignalTransport) {
            return new SignalTransport() {
                @Override
                public void publishSignal(Signal signal) {
                    orderSignalSink.publishSignal(signal);
                    redisSignalTransport.publishSignal(signal);
                }

                @Override
                public void publishResync() {
                    orderSignalSink.publishResync();
                    redisSignalTransport.publishResync();
                }
            };
        }
    }

    @Autowired
    private RecordingSignalSink signalSink;

    @Autowired
    private PaymentOutcomeApplier paymentOutcomeApplier;

    @Autowired
    private OrderExpiryRepository orderExpiryRepository;

    @Autowired
    private QueryDrClaimRepository queryDrClaimRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private CatalogLookup catalogLookup;

    @Autowired
    private PromotionRepository promotionRepository;

    @Autowired
    private SecurityProperties securityProperties;

    @Autowired
    private RealtimeProperties realtimeProperties;

    private CommerceTestFixtures fixtures;

    @BeforeEach
    void setUp() {
        fixtures = new CommerceTestFixtures(jdbcTemplate, objectMapper, catalogLookup, promotionRepository, testSecuritySupport);
        signalSink.clear();
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
    }

    @Test
    void paymentEmitsOnlyToBuyer() throws Exception {
        var buyer = fixtures.createLearner();
        var otherLearner = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 150_000L, 2);
        var order = fixtures.insertStubOrder(
                buyer, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY,
                150_000L, Instant.now().plusSeconds(900), null);
        var payment = fixtures.insertStubPayment(order, 1, 150_000L, PaymentState.CREATED);

        signalSink.clear();

        Map<String, String> vnpParams = Map.of(
                "vnp_ResponseCode", "00",
                "vnp_TransactionStatus", "00",
                "vnp_TransactionNo", "14550001",
                "vnp_BankCode", "NCB",
                "vnp_CardType", "ATM",
                "vnp_PayDate", "20261215100000");
        var result = paymentOutcomeApplier.applyIpnOutcome(
                payment.id(), order.id(), vnpParams, Map.of("source", "it"));
        assertThat(result.rspCode()).isEqualTo("00");

        List<Signal> orderSignals = awaitTopicSignals(Topic.ORDER_STATUS, 1, Duration.ofMillis(400));
        assertThat(orderSignals)
                .as("payment success must emit exactly 1 order.status signal to the buyer")
                .hasSize(1);
        assertThat(orderSignals.getFirst().key()).isEqualTo(order.code());
        assertThat(orderSignals.getFirst().audience())
                .isEqualTo(new Audience.Owner(buyer.id(), Realm.APP, null));
        assertThat(orderSignals)
                .noneMatch(s -> s.audience() instanceof Audience.Owner owner
                        && owner.accountId().equals(otherLearner.id()));

        List<Signal> opsSignals = awaitTopicSignals(Topic.OPS_QUEUES, 1, Duration.ofMillis(400));
        assertThat(opsSignals).hasSize(1);
        assertThat(opsSignals.getFirst().key()).isNull();
        assertThat(opsSignals.getFirst().audience())
                .isEqualTo(new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null));
    }

    @Test
    void queryDrNextQueryAtEmitsNothingWhileRealTransitionsAndLateSuccessEmitPair() throws Exception {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 180_000L, 2);
        var order = fixtures.insertStubOrder(
                buyer, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY,
                180_000L, Instant.now().plusSeconds(900), null);
        var openPayment = fixtures.insertStubPayment(order, 1, 180_000L, PaymentState.CREATED);

        Instant now = Instant.now();
        jdbcTemplate.update(
                "UPDATE commerce.payment SET created_at = ?, next_query_at = NULL WHERE id = ?",
                Timestamp.from(now.minus(Duration.ofHours(1))),
                openPayment.id());

        signalSink.clear();

        var workerClaimed = queryDrClaimRepository.claimEligibleForWorker(
                now, Duration.ofMinutes(15), Duration.ofHours(24), Duration.ofMinutes(5), 10);
        assertThat(workerClaimed).extracting(QueryDrClaimRepository.ClaimedPayment::paymentId)
                .contains(openPayment.id());
        queryDrClaimRepository.extendCooldownIfOpen(openPayment.id(), now, Duration.ofMinutes(5));
        jdbcTemplate.update("UPDATE commerce.payment SET next_query_at = NULL WHERE id = ?", openPayment.id());
        var orderClaimed = queryDrClaimRepository.claimOpenForOrder(
                order.id(), now, Duration.ofHours(24), Duration.ofMinutes(5));
        assertThat(orderClaimed).extracting(QueryDrClaimRepository.ClaimedPayment::paymentId)
                .containsExactly(openPayment.id());

        assertThat(signalSink.awaitQuiet(Duration.ofMillis(300))).isTrue();

        jdbcTemplate.update(
                "UPDATE commerce.payment SET created_at = ?, next_query_at = ? WHERE id = ?",
                Timestamp.from(now.minus(Duration.ofHours(30))),
                Timestamp.from(now.plus(Duration.ofMinutes(5))),
                openPayment.id());
        signalSink.clear();

        int transitioned = queryDrClaimRepository.transitionAgedPaymentsPastMaxAge(
                now.minus(Duration.ofHours(24)), now);
        assertThat(transitioned).isGreaterThanOrEqualTo(1);

        List<Signal> orderSignals = awaitTopicSignals(Topic.ORDER_STATUS, 1, Duration.ofMillis(500));
        assertThat(orderSignals).anySatisfy(s -> {
            assertThat(s.key()).isEqualTo(order.code());
            assertThat(s.audience()).isEqualTo(new Audience.Owner(buyer.id(), Realm.APP, null));
        });
        List<Signal> opsSignals = awaitTopicSignals(Topic.OPS_QUEUES, 1, Duration.ofMillis(500));
        assertThat(opsSignals).isNotEmpty();

        jdbcTemplate.update(
                "UPDATE commerce.payment SET next_query_at = ? WHERE id = ?",
                Timestamp.from(now.plus(Duration.ofMinutes(5))),
                openPayment.id());
        signalSink.clear();
        int clearedOnly = queryDrClaimRepository.transitionAgedPaymentsPastMaxAge(
                now.minus(Duration.ofHours(24)), now);
        assertThat(clearedOnly).isGreaterThanOrEqualTo(1);
        assertThat(signalSink.awaitQuiet(Duration.ofMillis(300))).isTrue();

        var lateBuyer = fixtures.createLearner();
        var lateOrder = fixtures.insertStubOrder(
                lateBuyer, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY,
                180_000L, Instant.now().plusSeconds(900), null);
        var latePayment = fixtures.insertStubPayment(lateOrder, 1, 180_000L, PaymentState.CREATED);
        paymentOutcomeApplier.applyIpnOutcome(
                latePayment.id(),
                lateOrder.id(),
                Map.of("vnp_ResponseCode", "24", "vnp_TransactionStatus", "02", "vnp_TransactionNo", "0"),
                Map.of("step", "fail"));
        paymentOutcomeApplier.applyIpnOutcome(
                latePayment.id(),
                lateOrder.id(),
                Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "00", "vnp_TransactionNo", "14559999"),
                Map.of("step", "late-success"));

        signalSink.clear();
        String idemKey = "rt-ls-" + UUID.randomUUID();
        mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/late-success",
                        lateOrder.code(), latePayment.id())
                        .with(asUser(UUID.randomUUID(), "ops-late", Permissions.ORDER_RECOVER))
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "ACCEPT",
                                "reason", "Doi soat sao ke thanh cong",
                                "evidenceRef", "RECON-RT-01"))))
                .andExpect(status().isOk());

        List<Signal> lateOrderSignals = awaitTopicSignals(Topic.ORDER_STATUS, 1, Duration.ofMillis(500));
        assertThat(lateOrderSignals).anySatisfy(s -> {
            assertThat(s.key()).isEqualTo(lateOrder.code());
            assertThat(s.audience()).isEqualTo(new Audience.Owner(lateBuyer.id(), Realm.APP, null));
        });
        List<Signal> lateOpsSignals = awaitTopicSignals(Topic.OPS_QUEUES, 1, Duration.ofMillis(500));
        assertThat(lateOpsSignals).isNotEmpty();
    }

    @Test
    void rollbackZeroRowUpdateAndRefundOpsQueuesFollowContract() throws Exception {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 120_000L, 2);
        var pendingOrder = fixtures.insertStubOrder(
                buyer, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY,
                120_000L, Instant.now().minusSeconds(60), null);

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        signalSink.clear();

        tx.executeWithoutResult(status -> {
            int updated = orderExpiryRepository.markExpired(pendingOrder.id(), Instant.now());
            assertThat(updated).isEqualTo(1);
            status.setRollbackOnly();
        });
        assertThat(signalSink.awaitQuiet(Duration.ofMillis(300))).isTrue();

        int zeroUpdated = tx.execute(status -> orderExpiryRepository.markExpired(UUID.randomUUID(), Instant.now()));
        assertThat(zeroUpdated).isZero();
        assertThat(signalSink.awaitQuiet(Duration.ofMillis(300))).isTrue();

        int committedUpdated = tx.execute(status -> orderExpiryRepository.markExpired(pendingOrder.id(), Instant.now()));
        assertThat(committedUpdated).isEqualTo(1);
        List<Signal> expiredOrderSignals = awaitTopicSignals(Topic.ORDER_STATUS, 1, Duration.ofMillis(500));
        assertThat(expiredOrderSignals).hasSize(1);
        assertThat(expiredOrderSignals.getFirst().key()).isEqualTo(pendingOrder.code());
        assertThat(awaitTopicSignals(Topic.OPS_QUEUES, 1, Duration.ofMillis(500))).hasSize(1);

        var paidOrder = fixtures.insertPaidOrder(buyer, product, 120_000L, Instant.now());
        UUID paymentId = jdbcTemplate.queryForObject(
                "SELECT id FROM commerce.payment WHERE order_id = ?", UUID.class, paidOrder.id());
        UUID refundId = Ids.newId();
        Instant now = Instant.now();
        jdbcTemplate.update(
                """
                INSERT INTO commerce.refund
                    (id, vnp_request_id, payment_id, order_id, amount_vnd, kind, state, reason, requested_by, requested_at,
                     idempotency_key, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                """,
                refundId,
                refundId.toString().replace("-", ""),
                paymentId,
                paidOrder.id(),
                120_000L,
                RefundKind.API.name(),
                RefundState.UNKNOWN.name(),
                "Hoan tien test",
                "ops-refund",
                Timestamp.from(now),
                "rt-ref-" + refundId,
                Timestamp.from(now),
                Timestamp.from(now));

        signalSink.clear();
        mockMvc.perform(post("/api/v1/admin/refunds/{id}/mark-failed", refundId)
                        .with(asUser(UUID.randomUUID(), "ops-refund", Permissions.ORDER_REFUND))
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new MarkRefundFailedRequest("Cong khong tru tien", "EVID-REF-1"))))
                .andExpect(status().isOk());

        List<Signal> refundOpsSignals = awaitTopicSignals(Topic.OPS_QUEUES, 1, Duration.ofMillis(500));
        assertThat(refundOpsSignals).hasSize(1);
        assertThat(refundOpsSignals.getFirst().audience())
                .isEqualTo(new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null));
        assertThat(signalSink.recorded().stream().filter(s -> s.topic() == Topic.ORDER_STATUS).toList())
                .isEmpty();
    }

    @Test
    void realStreamRecipients() throws Exception {
        assertThat(realtimeProperties.windowFor(Topic.OPS_QUEUES)).isEqualTo(Duration.ofMillis(700));
        LiveSession buyer = provisionLearnerAndLogin("rt.ord.buyer");
        LiveSession otherLearner = provisionLearnerAndLogin("rt.ord.other");
        LiveSession staffOrder = provisionStaffAndLogin("rt.ord.staff", StaffPermissionCodes.ORDER_VIEW);
        LiveSession staffAudit = provisionStaffAndLogin("rt.ord.audit", StaffPermissionCodes.AUDIT_VIEW);
        LiveSession platform = loginPlatformAdmin();

        var product = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var learnerAccount = new CommerceTestFixtures.LearnerAccount(
                buyer.userId(), buyer.username(), "Realtime User", buyer.username() + "@test.local");

        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        try (var connBuyer = openAndAwaitReady("/api/v1/me/events", buyer.cookieHeader());
                var connOther = openAndAwaitReady("/api/v1/me/events", otherLearner.cookieHeader());
                var connStaffOrder = openAndAwaitReady("/api/v1/admin/events", staffOrder.cookieHeader());
                var connStaffAudit = openAndAwaitReady("/api/v1/admin/events", staffAudit.cookieHeader());
                var connPlatform = openAndAwaitReady("/api/v1/admin/events", platform.cookieHeader())) {

            var order1 = fixtures.insertStubOrder(
                    learnerAccount, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY,
                    100_000L, Instant.now().minusSeconds(60), null);
            assertRecipients(
                    () -> tx.executeWithoutResult(status -> orderExpiryRepository.markExpired(order1.id(), Instant.now())),
                    Topic.ORDER_STATUS,
                    order1.code(),
                    List.of(connBuyer),
                    List.of(connOther, connStaffAudit));
            assertThat(connStaffOrder.nextNonPingFrame(Duration.ofSeconds(5)).event())
                    .isEqualTo(Topic.OPS_QUEUES.wireName());
            assertThat(connPlatform.nextNonPingFrame(Duration.ofSeconds(5)).event())
                    .isEqualTo(Topic.OPS_QUEUES.wireName());

            // Wait past the 700ms ops.queues coalescing window so order2 emits a fresh leading ops.queues frame
            Thread.sleep(800);

            var order2 = fixtures.insertStubOrder(
                    learnerAccount, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY,
                    100_000L, Instant.now().minusSeconds(60), null);
            assertRecipients(
                    () -> tx.executeWithoutResult(status -> orderExpiryRepository.markExpired(order2.id(), Instant.now())),
                    Topic.OPS_QUEUES,
                    null,
                    List.of(connStaffOrder, connPlatform),
                    List.of(connStaffAudit, connOther));
            RealtimeStreamClient.SseFrame buyerFrame2 = connBuyer.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(buyerFrame2).isNotNull();
            assertThat(buyerFrame2.event()).isEqualTo(Topic.ORDER_STATUS.wireName());
            assertThat(buyerFrame2.key()).isEqualTo(order2.code());

            // Revoke ORDER.VIEW mid-coalescing window (700ms): staffOrder must NOT receive trailing ops.queues frame
            var order3 = fixtures.insertStubOrder(
                    learnerAccount, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY,
                    100_000L, Instant.now().minusSeconds(60), null);
            tx.executeWithoutResult(status -> orderExpiryRepository.markExpired(order3.id(), Instant.now()));
            revokeDirectPermission(staffOrder.userId(), StaffPermissionCodes.ORDER_VIEW);

            RealtimeStreamClient.SseFrame buyerFrame3 = connBuyer.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(buyerFrame3).isNotNull();
            assertThat(buyerFrame3.event()).isEqualTo(Topic.ORDER_STATUS.wireName());
            assertThat(buyerFrame3.key()).isEqualTo(order3.code());

            RealtimeStreamClient.SseFrame platformOpsFrame3 = connPlatform.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(platformOpsFrame3).isNotNull();
            assertThat(platformOpsFrame3.event()).isEqualTo(Topic.OPS_QUEUES.wireName());

            assertThat(connStaffOrder.pollNonPingFrame(Duration.ofMillis(1000))).isNull();
        }
    }

    private List<Signal> awaitTopicSignals(Topic topic, int minCount, Duration maxWait) throws InterruptedException {
        long deadline = System.nanoTime() + maxWait.toNanos();
        while (System.nanoTime() < deadline) {
            List<Signal> matched = signalSink.recorded().stream()
                    .filter(s -> s.topic() == topic)
                    .toList();
            if (matched.size() >= minCount) {
                return matched;
            }
            Thread.sleep(20);
        }
        return signalSink.recorded().stream()
                .filter(s -> s.topic() == topic)
                .toList();
    }
}
