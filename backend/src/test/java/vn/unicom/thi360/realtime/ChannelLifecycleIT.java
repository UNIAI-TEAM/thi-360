package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import vn.unicom.thi360.realtime.bus.SlotStore;
import vn.unicom.thi360.realtime.channel.Channel;
import vn.unicom.thi360.realtime.channel.ChannelKind;
import vn.unicom.thi360.realtime.channel.ChannelRegistry;
import vn.unicom.thi360.realtime.channel.ChannelTimers;
import vn.unicom.thi360.realtime.channel.CloseReason;
import vn.unicom.thi360.realtime.channel.Coalescer;
import vn.unicom.thi360.realtime.channel.FrameTransport;
import vn.unicom.thi360.realtime.channel.FrameWriter;
import vn.unicom.thi360.realtime.channel.RecipientPolicy;
import vn.unicom.thi360.realtime.channel.SseFrameTransport;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.RecipientAccess;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RealtimeStreamClient;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(ChannelLifecycleIT.MutableClockConfig.class)
@TestPropertySource(properties = {
    "thi360.realtime.ping=250ms",
    "thi360.realtime.max-age=30m",
    "thi360.realtime.windows.default=50ms"
})
class ChannelLifecycleIT extends AbstractRealtimeStreamIT {

    @TestConfiguration
    static class MutableClockConfig {
        @Bean
        @Primary
        MutableClock testMutableClock() {
            return new MutableClock();
        }
    }

    @Autowired
    private MutableClock mutableClock;

    @Autowired
    private ChannelRegistry channelRegistry;

    @Autowired
    private SlotStore slotStore;

    @Autowired
    private SessionStore sessionStore;

    @Autowired
    private RecipientAccess recipientAccess;

    @Autowired
    private RealtimePublisher realtimePublisher;

    @AfterEach
    void resetClock() {
        mutableClock.reset();
    }

    @Test
    void expiredAccessTokenWithinDecoderSkewReturns401AccessExpiredBeforeSlotAcquire() throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.life.exp5s");
        mutableClock.setAt(learner.expiresAt().plusSeconds(5));

        RealtimeStreamClient.HttpProbe probe = streamClient().probe("/api/v1/me/events", learner.cookieHeader());
        assertThat(probe.status()).isEqualTo(401);
        JsonNode body = objectMapper.readTree(probe.body());
        assertThat(body.path("code").asText()).isEqualTo("ACCESS_EXPIRED");

        Set<String> slots = redisTemplate.opsForZSet().range(SlotStore.slotsKey(Realm.APP, learner.userId()), 0, -1);
        assertThat(slots).isEmpty();
    }

    @Test
    void closesAtMinOfMaxAgeAndAccessExpiry() throws Exception {
        assertThat(RealtimeProperties.defaults().maxAge()).isEqualTo(Duration.ofMinutes(30));

        LiveSession learner = provisionLearnerAndLogin("rt.life.minclose");

        // Branch 1: access token expires sooner than 30m maxAge -> closes at exp
        mutableClock.setAt(learner.expiresAt().minusMillis(450));
        try (var conn = openAndAwaitReady("/api/v1/me/events", learner.cookieHeader())) {
            Channel channel = findChannel(learner.userId());
            assertThat(channel.closeAt()).isEqualTo(learner.expiresAt());
            assertThat(conn.awaitClosed(Duration.ofSeconds(5))).isTrue();
            assertThat(channel.closeReason()).contains(CloseReason.EXPIRED);
        }

        // Branch 2: JWT exp is longer than maxAge -> ChannelRegistry.open must choose min(now + maxAge, exp)
        Instant fixedNow = Instant.now();
        mutableClock.setAt(fixedNow);
        Instant jwtExp = learner.expiresAt();
        assertThat(jwtExp).isAfter(fixedNow.plusSeconds(60));

        RealtimeProperties shortMaxAge = new RealtimeProperties(
                Duration.ofSeconds(10), Duration.ofMillis(400), 10, null, 100, Duration.ofSeconds(5), null);
        SlotStore shortSlotStore = new SlotStore(redisTemplate, shortMaxAge, mutableClock);
        RecipientPolicy shortPolicy = new RecipientPolicy(recipientAccess, List.of());
        ChannelTimers shortTimers = new ChannelTimers(
                sessionStore, recipientAccess, shortSlotStore, shortMaxAge, mutableClock);
        FrameWriter shortWriter = new FrameWriter(shortSlotStore, shortPolicy, shortMaxAge, objectMapper);
        Coalescer shortCoalescer = new Coalescer(shortPolicy, shortMaxAge, shortTimers, shortWriter);
        ChannelRegistry shortRegistry = new ChannelRegistry(
                shortSlotStore,
                shortWriter,
                shortCoalescer,
                shortTimers,
                new SseFrameTransport.DefaultFactory(),
                shortMaxAge,
                mutableClock);
        try {
            Instant beforeShortOpen = mutableClock.instant();
            shortRegistry.open(ChannelKind.LEARNER, Realm.APP, learner.userId(), learner.sid(), jwtExp);
            Instant afterShortOpen = mutableClock.instant();
            Channel ch = shortRegistry.activeChannels().stream()
                    .filter(c -> c.accountId().equals(learner.userId()))
                    .findFirst()
                    .orElseThrow();
            assertThat(ch.closeAt())
                    .as("ChannelRegistry.open must cap closeAt at now + maxAge when JWT exp is longer")
                    .isBetween(beforeShortOpen.plus(shortMaxAge.maxAge()), afterShortOpen.plus(shortMaxAge.maxAge()))
                    .isBefore(jwtExp.minusSeconds(30));

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!ch.isClosed() && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertThat(ch.isClosed()).as("channel must close when short maxAge elapses").isTrue();
            assertThat(ch.closeReason()).contains(CloseReason.EXPIRED);
            assertThat(shortSlotStore.isMember(Realm.APP, learner.userId(), ch.id())).isFalse();
        } finally {
            shortRegistry.destroy();
            shortWriter.destroy();
            shortTimers.destroy();
        }

        // Branch 3: default 30m maxAge on production bean caps closeAt when accessExpiresAt is > 30m
        Instant beforeCapOpen = mutableClock.instant();
        Instant longExp = beforeCapOpen.plus(Duration.ofHours(2));
        channelRegistry.open(ChannelKind.LEARNER, Realm.APP, learner.userId(), learner.sid(), longExp);
        Instant afterCapOpen = mutableClock.instant();
        Channel capped = findChannel(learner.userId());
        try {
            assertThat(capped.closeAt())
                    .isBetween(beforeCapOpen.plus(Duration.ofMinutes(30)), afterCapOpen.plus(Duration.ofMinutes(30)))
                    .isBefore(longExp.minus(Duration.ofMinutes(30)));
        } finally {
            channelRegistry.closeChannel(capped, CloseReason.CLIENT_GONE);
        }
    }

    @Test
    void sessionRevokedEvictedByNewLoginOrRotatedSidClosesOnNextPing() throws Exception {
        LiveSession s1 = provisionLearnerAndLogin("rt.life.revoke");
        try (var conn = openAndAwaitReady("/api/v1/me/events", s1.cookieHeader())) {
            Channel ch = findChannel(s1.userId());
            sessionStore.deleteSession(s1.sid());
            assertThat(conn.awaitClosed(Duration.ofSeconds(5))).isTrue();
            assertThat(ch.closeReason()).contains(CloseReason.SESSION_GONE);
        }

        LiveSession s2 = provisionLearnerAndLogin("rt.life.evictsess");
        try (var conn = openAndAwaitReady("/api/v1/me/events", s2.cookieHeader())) {
            Channel ch = findChannel(s2.userId());
            for (int i = 0; i < 6; i++) {
                sessionStore.createSession("newer-sid-" + i + "-" + UUID.randomUUID(), s2.userId(), Realm.APP);
            }
            assertThat(conn.awaitClosed(Duration.ofSeconds(5))).isTrue();
            assertThat(ch.closeReason()).contains(CloseReason.SESSION_GONE);
        }

        LiveSession s3 = provisionLearnerAndLogin("rt.life.rotate");
        try (var conn = openAndAwaitReady("/api/v1/me/events", s3.cookieHeader())) {
            Channel ch = findChannel(s3.userId());
            SessionStore.SessionData oldSession = sessionStore.findSession(s3.sid()).orElseThrow();
            long gen = sessionStore.currentRevocationGeneration(s3.userId());
            assertThat(sessionStore.refreshSession(oldSession, "rotated-" + UUID.randomUUID(), gen)).isTrue();
            assertThat(conn.awaitClosed(Duration.ofSeconds(5))).isTrue();
            assertThat(ch.closeReason()).contains(CloseReason.SESSION_GONE);
        }
    }

    @Test
    void eligibilityChangesAndPartialOrSwappedPermissionsHandledCorrectly() throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.life.deact");
        try (var conn = openAndAwaitReady("/api/v1/me/events", learner.cookieHeader())) {
            Channel ch = findChannel(learner.userId());
            jdbcTemplate.update("UPDATE identity.user_account SET status = 3 WHERE id = ?", learner.userId());
            assertThat(conn.awaitClosed(Duration.ofSeconds(5))).isTrue();
            assertThat(ch.closeReason()).contains(CloseReason.INELIGIBLE);
        }

        LiveSession staffLast = provisionStaffAndLogin("rt.life.lastperm", StaffPermissionCodes.ORDER_VIEW);
        try (var conn = openAndAwaitReady("/api/v1/admin/events", staffLast.cookieHeader())) {
            Channel ch = findChannel(staffLast.userId());
            revokeDirectPermission(staffLast.userId(), StaffPermissionCodes.ORDER_VIEW);
            assertThat(conn.awaitClosed(Duration.ofSeconds(5))).isTrue();
            assertThat(ch.closeReason()).contains(CloseReason.INELIGIBLE);
        }

        LiveSession staffSwap = provisionStaffAndLogin("rt.life.swap", StaffPermissionCodes.ORDER_VIEW);
        try (var conn = openAndAwaitReady("/api/v1/admin/events", staffSwap.cookieHeader())) {
            revokeDirectPermission(staffSwap.userId(), StaffPermissionCodes.ORDER_VIEW);
            grantDirectPermission(staffSwap.userId(), StaffPermissionCodes.USER_MODIFY);

            RealtimeStreamClient.SseFrame ping = conn.nextFrame(Duration.ofSeconds(3));
            assertThat(ping).isNotNull();
            assertThat(ping.event()).isEqualTo("ping");

            realtimePublisher.afterCommit(new Signal(
                    Topic.OPS_QUEUES, null, new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null)));
            assertThat(conn.pollNonPingFrame(Duration.ofMillis(400))).isNull();
        }

        LiveSession staffPartial = provisionStaffAndLogin(
                "rt.life.partial", StaffPermissionCodes.ORDER_VIEW, StaffPermissionCodes.SUPPORT_VIEW);
        try (var conn = openAndAwaitReady("/api/v1/admin/events", staffPartial.cookieHeader())) {
            revokeDirectPermission(staffPartial.userId(), StaffPermissionCodes.ORDER_VIEW);

            realtimePublisher.afterCommit(new Signal(
                    Topic.OPS_QUEUES, null, new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null)));
            assertThat(conn.pollNonPingFrame(Duration.ofMillis(350))).isNull();

            realtimePublisher.afterCommit(new Signal(
                    Topic.DESK_TICKETS, null, new Audience.Staff(Set.of(StaffPermissionCodes.SUPPORT_VIEW), null)));
            RealtimeStreamClient.SseFrame desk = conn.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(desk).isNotNull();
            assertThat(desk.event()).isEqualTo("desk.tickets");
        }
    }

    @Test
    void sessionStoreFailureClosesChannelWithStoreErrorWithoutDeletingRealSession() throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.life.storeerr");
        SessionStore failingStore = mock(SessionStore.class);
        when(failingStore.findSession(anyString())).thenThrow(new RuntimeException("Redis timeout"));

        RealtimeProperties fastPing = new RealtimeProperties(
                Duration.ofMillis(100), Duration.ofMinutes(30), 10, null, 100, Duration.ofSeconds(5), null);
        ChannelTimers timers = new ChannelTimers(failingStore, recipientAccess, slotStore, fastPing, Clock.systemUTC());
        try {
            Channel ch = new Channel(
                    "store-err-ch",
                    ChannelKind.LEARNER,
                    Realm.APP,
                    learner.userId(),
                    learner.sid(),
                    learner.expiresAt(),
                    learner.expiresAt());
            ch.attachTransport(new FrameTransport() {
                @Override
                public void send(String eventName, String jsonData) {}

                @Override
                public void complete() {}

                @Override
                public void completeWithError(Throwable ex) {}
            });
            ch.markReady();

            CountDownLatch closed = new CountDownLatch(1);
            AtomicReference<CloseReason> reasonRef = new AtomicReference<>();
            timers.start(ch, ignored -> {}, (c, reason) -> {
                if (c.close(reason)) {
                    reasonRef.set(reason);
                    closed.countDown();
                }
            });

            assertThat(closed.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(reasonRef.get()).isEqualTo(CloseReason.STORE_ERROR);
            assertThat(sessionStore.existsForUser(learner.sid(), learner.userId(), Realm.APP)).isTrue();
        } finally {
            timers.destroy();
        }
    }

    private Channel findChannel(UUID accountId) {
        return channelRegistry.activeChannels().stream()
                .filter(ch -> ch.accountId().equals(accountId))
                .findFirst()
                .orElseThrow();
    }
}
