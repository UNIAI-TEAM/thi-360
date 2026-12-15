package vn.unicom.thi360.realtime.emit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.audit.infrastructure.AuditOutboxPayload;
import vn.unicom.thi360.audit.infrastructure.AuditPartitionManager;
import vn.unicom.thi360.audit.infrastructure.AuditStoreRepository;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditOutcome;
import vn.unicom.thi360.realtime.RealtimeProperties;
import vn.unicom.thi360.realtime.bus.RedisSignalTransport;
import vn.unicom.thi360.realtime.bus.SignalTransport;
import vn.unicom.thi360.realtime.channel.ChannelTimers;
import vn.unicom.thi360.realtime.channel.FrameWriter;
import vn.unicom.thi360.realtime.channel.RecipientPolicy;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RealtimeStreamClient;
import vn.unicom.thi360.realtime.support.RecordingSignalSink;
import vn.unicom.thi360.shared.ids.Ids;

@Import(AuditSignalsIT.TransportConfig.class)
@TestPropertySource(properties = {
    "thi360.realtime.windows.[audit.feed]=1500ms"
})
class AuditSignalsIT extends AbstractRealtimeStreamIT {

    static final class TransportFailureHook {
        private final AtomicBoolean failPublish = new AtomicBoolean(false);
        private final AtomicReference<CountDownLatch> failureHit = new AtomicReference<>();

        CountDownLatch armFailure() {
            CountDownLatch latch = new CountDownLatch(1);
            failureHit.set(latch);
            failPublish.set(true);
            return latch;
        }

        void reset() {
            failPublish.set(false);
            failureHit.set(null);
        }

        void throwIfArmed() {
            if (failPublish.get()) {
                CountDownLatch latch = failureHit.get();
                if (latch != null) {
                    latch.countDown();
                }
                throw new RuntimeException("simulated redis publish failure");
            }
        }
    }

    @TestConfiguration
    static class TransportConfig {
        @Bean
        RecordingSignalSink auditSignalSink() {
            return new RecordingSignalSink();
        }

        @Bean
        TransportFailureHook auditTransportFailureHook() {
            return new TransportFailureHook();
        }

        @Bean
        @Primary
        SignalTransport auditForwardingTransport(
                RecordingSignalSink auditSignalSink,
                TransportFailureHook auditTransportFailureHook,
                RedisSignalTransport redisSignalTransport) {
            return new SignalTransport() {
                @Override
                public void publishSignals(List<Signal> signals) {
                    auditTransportFailureHook.throwIfArmed();
                    auditSignalSink.publishSignals(signals);
                    redisSignalTransport.publishSignals(signals);
                }

                @Override
                public void publishResync() {
                    auditSignalSink.publishResync();
                    redisSignalTransport.publishResync();
                }
            };
        }

        @Bean
        @Primary
        OrderSignalsIT.CoalescerProbe auditCoalescerProbe(
                RecipientPolicy recipientPolicy,
                RealtimeProperties realtimeProperties,
                ChannelTimers channelTimers,
                FrameWriter frameWriter) {
            return new OrderSignalsIT.CoalescerProbe(recipientPolicy, realtimeProperties, channelTimers, frameWriter);
        }
    }

    @Autowired
    private RecordingSignalSink signalSink;

    @Autowired
    private TransportFailureHook transportFailureHook;

    @Autowired
    private OrderSignalsIT.CoalescerProbe coalescerProbe;

    @Autowired
    private AuditStoreRepository auditStoreRepository;

    @Autowired
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Autowired
    private AuditPartitionManager auditPartitionManager;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private RealtimeProperties realtimeProperties;

    @BeforeEach
    void resetState() {
        transportFailureHook.reset();
        signalSink.clear();
        coalescerProbe.reset();
    }

    @Test
    void insertIdempotentEmitsOnceIgnoresReplayAndRespectsRollback() throws Exception {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        AuditOutboxPayload firstPayload = samplePayload("EXAM.PUBLISH");

        boolean inserted = Boolean.TRUE.equals(tx.execute(status -> auditStoreRepository.insertIdempotent(firstPayload)));
        assertThat(inserted).isTrue();

        List<Signal> signals = awaitAuditSignals(1, Duration.ofMillis(500));
        assertThat(signals).hasSize(1);
        assertThat(signals.getFirst().key()).isNull();
        assertThat(signals.getFirst().audience())
                .isEqualTo(new Audience.Staff(Set.of(StaffPermissionCodes.AUDIT_VIEW), null));

        signalSink.clear();
        boolean replayed = Boolean.TRUE.equals(tx.execute(status -> auditStoreRepository.insertIdempotent(firstPayload)));
        assertThat(replayed).isFalse();
        assertThat(signalSink.awaitQuiet(Duration.ofMillis(300))).isTrue();

        AuditOutboxPayload rolledBackPayload = samplePayload("EXAM.ARCHIVE");
        signalSink.clear();
        tx.executeWithoutResult(status -> {
            assertThat(auditStoreRepository.insertIdempotent(rolledBackPayload)).isTrue();
            status.setRollbackOnly();
        });
        assertThat(signalSink.awaitQuiet(Duration.ofMillis(300))).isTrue();
    }

    @Test
    void publishFailureNeverFailsAuditTransaction() throws Exception {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        CountDownLatch failureThrown = transportFailureHook.armFailure();
        AuditOutboxPayload transportFailPayload = samplePayload("AUDIT.TRANSPORT_FAIL");
        try {
            boolean inserted1 = Boolean.TRUE.equals(
                    tx.execute(status -> auditStoreRepository.insertIdempotent(transportFailPayload)));
            assertThat(inserted1).isTrue();
            assertThat(failureThrown.await(5, TimeUnit.SECONDS))
                    .as("async publish worker must hit the transport failure branch before flag is cleared")
                    .isTrue();
        } finally {
            transportFailureHook.reset();
        }
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit.audit_event WHERE id = ?",
                Integer.class,
                transportFailPayload.id())).isEqualTo(1);

        AuditStoreRepository failingPublisherRepo = new AuditStoreRepository(
                namedParameterJdbcTemplate,
                auditPartitionManager,
                objectMapper,
                signal -> {
                    throw new IllegalStateException("simulated publisher outage");
                });
        AuditOutboxPayload syncFailPayload = samplePayload("AUDIT.PUBLISHER_FAIL");
        boolean inserted2 = Boolean.TRUE.equals(
                tx.execute(status -> failingPublisherRepo.insertIdempotent(syncFailPayload)));
        assertThat(inserted2).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit.audit_event WHERE id = ?",
                Integer.class,
                syncFailPayload.id())).isEqualTo(1);
    }

    @Test
    void realStreamRecipients() throws Exception {
        assertThat(realtimeProperties.windowFor(Topic.AUDIT_FEED)).isEqualTo(Duration.ofMillis(1500));
        LiveSession staffAudit = provisionStaffAndLogin("rt.aud.view", StaffPermissionCodes.AUDIT_VIEW);
        LiveSession staffOrder = provisionStaffAndLogin("rt.aud.order", StaffPermissionCodes.ORDER_VIEW);
        LiveSession platform = loginPlatformAdmin();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        try (var connAudit = openAndAwaitReady("/api/v1/admin/events", staffAudit.cookieHeader());
                var connOrder = openAndAwaitReady("/api/v1/admin/events", staffOrder.cookieHeader());
                var connPlatform = openAndAwaitReady("/api/v1/admin/events", platform.cookieHeader())) {

            coalescerProbe.reset();
            assertRecipients(
                    () -> tx.executeWithoutResult(
                            status -> auditStoreRepository.insertIdempotent(samplePayload("AUDIT.STREAM_1"))),
                    Topic.AUDIT_FEED,
                    null,
                    List.of(connAudit, connPlatform),
                    List.of(connOrder));
            assertThat(coalescerProbe.awaitFlushCompleted(
                            staffAudit.userId(), Topic.AUDIT_FEED, null, 1, Duration.ofSeconds(5)))
                    .isTrue();
            assertThat(coalescerProbe.awaitFlushCompleted(
                            platform.userId(), Topic.AUDIT_FEED, null, 1, Duration.ofSeconds(5)))
                    .isTrue();

            coalescerProbe.reset();
            assertThat(authzSnapshotService.resolve(staffAudit.userId(), staffAudit.realm())
                            .permissions()
                            .hasCode(StaffPermissionCodes.AUDIT_VIEW))
                    .isTrue();

            try (var ignoredHold = coalescerProbe.holdFlush(
                    Set.of(staffAudit.userId(), platform.userId()), Topic.AUDIT_FEED, null)) {
                tx.executeWithoutResult(
                        status -> auditStoreRepository.insertIdempotent(samplePayload("AUDIT.STREAM_2")));
                RealtimeStreamClient.SseFrame auditLeading = connAudit.nextNonPingFrame(Duration.ofSeconds(5));
                assertThat(auditLeading).isNotNull();
                assertThat(auditLeading.event()).isEqualTo(Topic.AUDIT_FEED.wireName());
                assertThat(auditLeading.key()).isNull();
                RealtimeStreamClient.SseFrame platformLeading = connPlatform.nextNonPingFrame(Duration.ofSeconds(5));
                assertThat(platformLeading).isNotNull();
                assertThat(platformLeading.event()).isEqualTo(Topic.AUDIT_FEED.wireName());
                assertThat(platformLeading.key()).isNull();

                tx.executeWithoutResult(
                        status -> auditStoreRepository.insertIdempotent(samplePayload("AUDIT.STREAM_3")));
                assertThat(coalescerProbe.awaitCompletedOffers(
                                staffAudit.userId(), Topic.AUDIT_FEED, null, 2, Duration.ofSeconds(5)))
                        .as("second audit.feed signal must reach staffAudit coalescer before revocation")
                        .isTrue();
                assertThat(coalescerProbe.awaitCompletedOffers(
                                platform.userId(), Topic.AUDIT_FEED, null, 2, Duration.ofSeconds(5)))
                        .as("second audit.feed signal must reach platform coalescer before revocation")
                        .isTrue();
                assertThat(coalescerProbe.scheduledWindows(staffAudit.userId(), Topic.AUDIT_FEED, null))
                        .isEqualTo(1);
                assertThat(coalescerProbe.scheduledWindows(platform.userId(), Topic.AUDIT_FEED, null))
                        .isEqualTo(1);
                assertThat(coalescerProbe.flushStarted(staffAudit.userId(), Topic.AUDIT_FEED, null))
                        .isZero();

                revokeDirectPermission(staffAudit.userId(), StaffPermissionCodes.AUDIT_VIEW);
                assertThat(authzSnapshotService.resolve(staffAudit.userId(), staffAudit.realm())
                                .permissions()
                                .hasCode(StaffPermissionCodes.AUDIT_VIEW))
                        .isTrue();
                assertThat(coalescerProbe.flushStarted(staffAudit.userId(), Topic.AUDIT_FEED, null))
                        .isZero();
            }

            RealtimeStreamClient.SseFrame platformTrailing = connPlatform.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(platformTrailing).isNotNull();
            assertThat(platformTrailing.event()).isEqualTo(Topic.AUDIT_FEED.wireName());
            assertThat(platformTrailing.key()).isNull();
            assertThat(coalescerProbe.scheduledWindows(platform.userId(), Topic.AUDIT_FEED, null))
                    .isEqualTo(1);
            assertThat(coalescerProbe.leadingEmits(platform.userId(), Topic.AUDIT_FEED, null))
                    .isEqualTo(1);
            assertThat(coalescerProbe.trailingEmits(platform.userId(), Topic.AUDIT_FEED, null))
                    .isEqualTo(1);

            assertThat(coalescerProbe.awaitFlushCompleted(
                            staffAudit.userId(), Topic.AUDIT_FEED, null, 1, Duration.ofSeconds(5)))
                    .as("staffAudit audit.feed coalescing window must finish flushing")
                    .isTrue();
            assertThat(coalescerProbe.scheduledWindows(staffAudit.userId(), Topic.AUDIT_FEED, null))
                    .isEqualTo(1);
            assertThat(coalescerProbe.leadingEmits(staffAudit.userId(), Topic.AUDIT_FEED, null))
                    .isEqualTo(1);
            assertThat(coalescerProbe.trailingEmits(staffAudit.userId(), Topic.AUDIT_FEED, null))
                    .isZero();
            assertThat(connAudit.pollNonPingFrame(Duration.ofMillis(400))).isNull();
        }
    }

    private static AuditOutboxPayload samplePayload(String action) {
        UUID id = Ids.newId();
        return new AuditOutboxPayload(
                id,
                Instant.now(),
                Ids.newId(),
                "rt-auditor",
                List.of("admin"),
                AuditActorType.USER,
                "EXAM",
                action,
                "EXAM",
                id.toString(),
                "Realtime Audit Test",
                null,
                Map.of("action", action),
                "realtime test",
                AuditOutcome.SUCCESS,
                null,
                "trace-" + id,
                "127.0.0.1");
    }

    private List<Signal> awaitAuditSignals(int minCount, Duration maxWait) throws InterruptedException {
        long deadline = System.nanoTime() + maxWait.toNanos();
        while (System.nanoTime() < deadline) {
            List<Signal> matched = signalSink.recorded().stream()
                    .filter(s -> s.topic() == Topic.AUDIT_FEED)
                    .toList();
            if (matched.size() >= minCount) {
                return matched;
            }
            Thread.sleep(20);
        }
        return signalSink.recorded().stream()
                .filter(s -> s.topic() == Topic.AUDIT_FEED)
                .toList();
    }
}
