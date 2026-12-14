package vn.unicom.thi360.realtime.emit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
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
    "thi360.realtime.windows.[audit.feed]=700ms"
})
class AuditSignalsIT extends AbstractRealtimeStreamIT {

    @TestConfiguration
    static class TransportConfig {
        @Bean
        RecordingSignalSink auditSignalSink() {
            return new RecordingSignalSink();
        }

        @Bean
        AtomicBoolean failAuditSignalPublish() {
            return new AtomicBoolean(false);
        }

        @Bean
        @Primary
        SignalTransport auditForwardingTransport(
                RecordingSignalSink auditSignalSink,
                AtomicBoolean failAuditSignalPublish,
                RedisSignalTransport redisSignalTransport) {
            return new SignalTransport() {
                @Override
                public void publishSignal(Signal signal) {
                    if (failAuditSignalPublish.get()) {
                        throw new RuntimeException("simulated redis publish failure");
                    }
                    auditSignalSink.publishSignal(signal);
                    redisSignalTransport.publishSignal(signal);
                }

                @Override
                public void publishResync() {
                    auditSignalSink.publishResync();
                    redisSignalTransport.publishResync();
                }
            };
        }
    }

    @Autowired
    private RecordingSignalSink signalSink;

    @Autowired
    private AtomicBoolean failAuditSignalPublish;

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
        failAuditSignalPublish.set(false);
        signalSink.clear();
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
    void publishFailureNeverFailsAuditTransaction() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        failAuditSignalPublish.set(true);
        AuditOutboxPayload transportFailPayload = samplePayload("AUDIT.TRANSPORT_FAIL");
        boolean inserted1 = Boolean.TRUE.equals(
                tx.execute(status -> auditStoreRepository.insertIdempotent(transportFailPayload)));
        assertThat(inserted1).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit.audit_event WHERE id = ?",
                Integer.class,
                transportFailPayload.id())).isEqualTo(1);
        failAuditSignalPublish.set(false);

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
        assertThat(realtimeProperties.windowFor(Topic.AUDIT_FEED)).isEqualTo(Duration.ofMillis(700));
        LiveSession staffAudit = provisionStaffAndLogin("rt.aud.view", StaffPermissionCodes.AUDIT_VIEW);
        LiveSession staffOrder = provisionStaffAndLogin("rt.aud.order", StaffPermissionCodes.ORDER_VIEW);
        LiveSession platform = loginPlatformAdmin();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        try (var connAudit = openAndAwaitReady("/api/v1/admin/events", staffAudit.cookieHeader());
                var connOrder = openAndAwaitReady("/api/v1/admin/events", staffOrder.cookieHeader());
                var connPlatform = openAndAwaitReady("/api/v1/admin/events", platform.cookieHeader())) {

            assertRecipients(
                    () -> tx.executeWithoutResult(
                            status -> auditStoreRepository.insertIdempotent(samplePayload("AUDIT.STREAM_1"))),
                    Topic.AUDIT_FEED,
                    null,
                    List.of(connAudit, connPlatform),
                    List.of(connOrder));

            // Mid-coalescing window (700ms): enqueue second insert, revoke AUDIT.VIEW -> staffAudit gets no trailing frame
            tx.executeWithoutResult(
                    status -> auditStoreRepository.insertIdempotent(samplePayload("AUDIT.STREAM_2")));
            revokeDirectPermission(staffAudit.userId(), StaffPermissionCodes.AUDIT_VIEW);

            RealtimeStreamClient.SseFrame platformTrailing = connPlatform.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(platformTrailing).isNotNull();
            assertThat(platformTrailing.event()).isEqualTo(Topic.AUDIT_FEED.wireName());
            assertThat(platformTrailing.key()).isNull();

            assertThat(connAudit.pollNonPingFrame(Duration.ofMillis(1000))).isNull();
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
