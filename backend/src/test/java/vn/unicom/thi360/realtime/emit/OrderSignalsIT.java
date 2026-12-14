package vn.unicom.thi360.realtime.emit;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.test.context.TestPropertySource;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.application.PaymentOutcomeApplier;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.realtime.bus.RedisSignalTransport;
import vn.unicom.thi360.realtime.bus.SignalTransport;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RecordingSignalSink;
import vn.unicom.thi360.shared.security.Realm;

@Import(OrderSignalsIT.TransportConfig.class)
@TestPropertySource(properties = {
    "thi360.realtime.windows.default=250ms",
    "thi360.realtime.windows.ops.queues=700ms"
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
    private CatalogLookup catalogLookup;

    @Autowired
    private PromotionRepository promotionRepository;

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
