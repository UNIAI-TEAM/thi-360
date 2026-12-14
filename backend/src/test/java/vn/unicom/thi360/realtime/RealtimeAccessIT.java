package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import vn.unicom.thi360.realtime.bus.SlotStore;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RealtimeStreamClient;
import vn.unicom.thi360.shared.security.Realm;

@Import(RealtimeAccessIT.SlotAcquireHookConfig.class)
class RealtimeAccessIT extends AbstractRealtimeStreamIT {

    @TestConfiguration
    static class SlotAcquireHookConfig {
        @Bean
        @Primary
        HookableSlotStore hookableSlotStore(
                StringRedisTemplate redisTemplate, RealtimeProperties properties, Clock clock) {
            return new HookableSlotStore(redisTemplate, properties, clock);
        }
    }

    static class HookableSlotStore extends SlotStore {
        private final AtomicReference<RuntimeException> failNext = new AtomicReference<>();
        private final AtomicReference<HoldHook> holdNext = new AtomicReference<>();

        HookableSlotStore(StringRedisTemplate redisTemplate, RealtimeProperties properties, Clock clock) {
            super(redisTemplate, properties, clock);
        }

        void failNextAcquire(RuntimeException ex) {
            failNext.set(ex);
        }

        void holdNextAcquire(CountDownLatch entered, CountDownLatch release) {
            holdNext.set(new HoldHook(entered, release));
        }

        void reset() {
            failNext.set(null);
            holdNext.set(null);
        }

        @Override
        public List<String> acquire(Realm realm, UUID accountId, String channelId, Instant closeAt) {
            RuntimeException ex = failNext.getAndSet(null);
            if (ex != null) {
                throw ex;
            }
            HoldHook hold = holdNext.getAndSet(null);
            if (hold != null) {
                hold.entered().countDown();
                try {
                    hold.release().await(10, TimeUnit.SECONDS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }
            return super.acquire(realm, accountId, channelId, closeAt);
        }

        private record HoldHook(CountDownLatch entered, CountDownLatch release) {}
    }

    @Autowired
    private HookableSlotStore slotStore;

    @BeforeEach
    void resetSlotHook() {
        slotStore.reset();
    }

    @Test
    void anonymousRejectedWith401OnBothChannels() throws Exception {
        RealtimeStreamClient client = streamClient();
        RealtimeStreamClient.HttpProbe me = client.probe("/api/v1/me/events", Map.of());
        RealtimeStreamClient.HttpProbe admin = client.probe("/api/v1/admin/events", Map.of());

        assertThat(me.status()).isEqualTo(401);
        assertThat(admin.status()).isEqualTo(401);
    }

    @Test
    void learnerOpensMeViaCookieAndBearerAndGets403OnAdmin() throws Exception {
        LiveSession webLearner = provisionLearnerAndLogin("rt.acc.learner");
        LiveSession mobileLearner = loginMobile(webLearner.username(), TEST_PASSWORD);

        try (var webStream = openAndAwaitReady("/api/v1/me/events", webLearner.cookieHeader());
                var bearerStream = openAndAwaitReady("/api/v1/me/events", mobileLearner.bearerHeader())) {
            assertThat(webStream.status()).isEqualTo(200);
            assertThat(bearerStream.status()).isEqualTo(200);
        }

        RealtimeStreamClient.HttpProbe adminProbe =
                streamClient().probe("/api/v1/admin/events", webLearner.cookieHeader());
        assertThat(adminProbe.status()).isEqualTo(403);
    }

    @Test
    void staffWithEachOfEightPermissionsOpensAdminWhileNoneGets403AndPlatformAdminOpensAdminOnly() throws Exception {
        for (String code : StaffPermissionCodes.ALL) {
            LiveSession staff = provisionStaffAndLogin("rt.acc." + code.toLowerCase().replace('.', '_'), code);
            try (var adminStream = openAndAwaitReady("/api/v1/admin/events", staff.cookieHeader())) {
                assertThat(adminStream.status()).as("staff with %s on /admin/events", code).isEqualTo(200);
            }
            RealtimeStreamClient.HttpProbe meProbe =
                    streamClient().probe("/api/v1/me/events", staff.cookieHeader());
            assertThat(meProbe.status()).as("staff with %s on /me/events", code).isEqualTo(403);
        }

        LiveSession staffWithoutAny = provisionStaffAndLogin("rt.acc.none", "USER.VIEW");
        assertThat(streamClient().probe("/api/v1/admin/events", staffWithoutAny.cookieHeader()).status())
                .isEqualTo(403);
        assertThat(streamClient().probe("/api/v1/me/events", staffWithoutAny.cookieHeader()).status())
                .isEqualTo(403);

        LiveSession platform = loginPlatformAdmin();
        try (var platformStream = openAndAwaitReady("/api/v1/admin/events", platform.cookieHeader())) {
            assertThat(platformStream.status()).isEqualTo(200);
        }
        assertThat(streamClient().probe("/api/v1/me/events", platform.cookieHeader()).status())
                .isEqualTo(403);
    }

    @Test
    void slotAcquireFailureAndLatchHoldDoNotCommit200OnEitherEndpoint() throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.acc.order.me");
        LiveSession staff = provisionStaffAndLogin("rt.acc.order.admin", StaffPermissionCodes.ORDER_VIEW);

        assertAcquireBefore200("/api/v1/me/events", learner.cookieHeader());
        assertAcquireBefore200("/api/v1/admin/events", staff.cookieHeader());
    }

    private void assertAcquireBefore200(String path, Map<String, String> headers) throws Exception {
        slotStore.failNextAcquire(new IllegalStateException("Simulated slot acquire failure"));
        RealtimeStreamClient.HttpProbe failed = streamClient().probe(path, headers);
        assertThat(failed.status())
                .as("slot acquire failure on %s must not return 200", path)
                .isEqualTo(500);

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        slotStore.holdNextAcquire(entered, release);
        CompletableFuture<RealtimeStreamClient.StreamConnection> openFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return streamClient().open(path, headers);
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(250);
            assertThat(openFuture.isDone())
                    .as("HTTP 200 on %s must not be flushed before slot acquire completes", path)
                    .isFalse();
            release.countDown();
            try (var conn = openFuture.get(5, TimeUnit.SECONDS)) {
                assertThat(conn.status()).isEqualTo(200);
                RealtimeStreamClient.SseFrame ready = conn.nextFrame(Duration.ofSeconds(5));
                assertThat(ready).isNotNull();
                assertThat(ready.event()).isEqualTo("ready");
            }
        } finally {
            release.countDown();
        }
    }
}
