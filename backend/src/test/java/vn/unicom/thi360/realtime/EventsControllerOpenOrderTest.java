package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import vn.unicom.thi360.realtime.api.AdminEventsController;
import vn.unicom.thi360.realtime.api.MeEventsController;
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
import vn.unicom.thi360.realtime.spi.RecipientAccess;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionFilter;
import vn.unicom.thi360.shared.security.SessionStore;

class EventsControllerOpenOrderTest {

    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private record Harness(
            SlotStore slotStore,
            ChannelRegistry registry,
            FrameWriter writer,
            ChannelTimers timers) implements AutoCloseable {
        @Override
        public void close() {
            registry.destroy();
            writer.destroy();
            timers.destroy();
        }
    }

    private Harness createHarness(RecipientAccess access) {
        SlotStore slotStore = mock(SlotStore.class);
        SessionStore sessionStore = mock(SessionStore.class);
        RealtimeProperties props = new RealtimeProperties(
                Duration.ofSeconds(25), Duration.ofMinutes(30), 10, null, 100, Duration.ofSeconds(5), null);
        RecipientPolicy policy = new RecipientPolicy(access, List.of());
        ChannelTimers timers = new ChannelTimers(sessionStore, access, slotStore, props, FIXED_CLOCK);
        FrameWriter writer = new FrameWriter(slotStore, policy, props, new ObjectMapper());
        Coalescer coalescer = new Coalescer(policy, props, timers, writer);
        ChannelRegistry registry = new ChannelRegistry(
                slotStore, writer, coalescer, timers, new SseFrameTransport.DefaultFactory(), props, FIXED_CLOCK);
        return new Harness(slotStore, registry, writer, timers);
    }

    private static RecipientAccess allowAllAccess() {
        RecipientAccess access = mock(RecipientAccess.class);
        when(access.learnerActive(any(), anyString())).thenReturn(true);
        when(access.staffChannelEligible(any())).thenReturn(true);
        return access;
    }

    @Test
    void meEventsAcquiresSlotBeforeCommitting200AndReleasesSlotOnFlushFailure() throws Exception {
        UUID userId = UUID.randomUUID();
        RecipientAccess access = allowAllAccess();
        CurrentUserProvider userProvider = mock(CurrentUserProvider.class);
        when(userProvider.requireCurrentUser())
                .thenReturn(new CurrentUser(userId, "learner", Realm.APP, Access.EXAM, PermissionSet.empty()));
        when(userProvider.getCurrentSessionId()).thenReturn(Optional.of("sid-me"));

        try (Harness h = createHarness(access)) {
            MeEventsController controller = new MeEventsController(userProvider, access, h.registry(), FIXED_CLOCK);

            // 1. Slot acquire throws -> response must NOT be committed
            when(h.slotStore().acquire(eq(Realm.APP), eq(userId), anyString(), any()))
                    .thenThrow(new IllegalStateException("Redis unavailable"));
            MockHttpServletRequest failReq = requestWithExp(NOW.plusSeconds(300));
            MockHttpServletResponse failRes = new MockHttpServletResponse();

            assertThatThrownBy(() -> controller.streamMyEvents(failReq, failRes))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(failRes.isCommitted())
                    .as("response must not be committed when slot acquire fails on /me/events")
                    .isFalse();

            // 2. Slot acquire held on latch -> response must remain uncommitted until acquire returns
            CountDownLatch acquireEntered = new CountDownLatch(1);
            CountDownLatch releaseAcquire = new CountDownLatch(1);
            AtomicBoolean committedInsideAcquire = new AtomicBoolean(true);
            MockHttpServletResponse heldRes = new MockHttpServletResponse();
            when(h.slotStore().acquire(eq(Realm.APP), eq(userId), anyString(), any())).thenAnswer(inv -> {
                committedInsideAcquire.set(heldRes.isCommitted());
                acquireEntered.countDown();
                releaseAcquire.await(5, TimeUnit.SECONDS);
                return List.of();
            });
            when(h.slotStore().isMember(eq(Realm.APP), eq(userId), anyString())).thenReturn(true);

            MockHttpServletRequest heldReq = requestWithExp(NOW.plusSeconds(300));
            CompletableFuture<Void> call = CompletableFuture.runAsync(() -> {
                try {
                    controller.streamMyEvents(heldReq, heldRes);
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            });
            assertThat(acquireEntered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(heldRes.isCommitted())
                    .as("response must not commit 200 while slot acquire is blocked on /me/events")
                    .isFalse();
            assertThat(committedInsideAcquire.get()).isFalse();
            releaseAcquire.countDown();
            call.get(5, TimeUnit.SECONDS);
            assertThat(heldRes.isCommitted()).isTrue();
            assertThat(heldRes.getStatus()).isEqualTo(200);
            assertThat(heldRes.getHeader("Cache-Control")).isEqualTo("private, no-store");
            assertThat(heldRes.getHeader("X-Accel-Buffering")).isEqualTo("no");

            // 3. flushBuffer throws IOException -> acquired slot must be released and channel cleaned up
            h.registry().closeAll(CloseReason.CLIENT_GONE);
            when(h.slotStore().acquire(eq(Realm.APP), eq(userId), anyString(), any())).thenReturn(List.of());
            MockHttpServletRequest flushFailReq = requestWithExp(NOW.plusSeconds(300));
            HttpServletResponse flushFailRes = new HttpServletResponseWrapper(new MockHttpServletResponse()) {
                @Override
                public void flushBuffer() throws IOException {
                    throw new IOException("client disconnected during flush");
                }
            };
            assertThatThrownBy(() -> controller.streamMyEvents(flushFailReq, flushFailRes))
                    .isInstanceOf(IOException.class);
            verify(h.slotStore(), org.mockito.Mockito.atLeast(2)).release(eq(Realm.APP), eq(userId), anyString());
            assertThat(h.registry().activeChannels()).isEmpty();
        }
    }

    @Test
    void adminEventsAcquiresSlotBeforeCommitting200AndReleasesSlotOnFlushFailure() throws Exception {
        UUID userId = UUID.randomUUID();
        RecipientAccess access = allowAllAccess();
        CurrentUserProvider userProvider = mock(CurrentUserProvider.class);
        when(userProvider.requireCurrentUser())
                .thenReturn(new CurrentUser(userId, "staff", Realm.APP, Access.MANAGE, PermissionSet.empty()));
        when(userProvider.getCurrentSessionId()).thenReturn(Optional.of("sid-admin"));

        try (Harness h = createHarness(access)) {
            AdminEventsController controller =
                    new AdminEventsController(userProvider, access, h.registry(), FIXED_CLOCK);

            // 1. Slot acquire throws -> response must NOT be committed
            when(h.slotStore().acquire(eq(Realm.APP), eq(userId), anyString(), any()))
                    .thenThrow(new IllegalStateException("Redis unavailable"));
            MockHttpServletRequest failReq = requestWithExp(NOW.plusSeconds(300));
            MockHttpServletResponse failRes = new MockHttpServletResponse();

            assertThatThrownBy(() -> controller.streamAdminEvents(failReq, failRes))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(failRes.isCommitted())
                    .as("response must not be committed when slot acquire fails on /admin/events")
                    .isFalse();

            // 2. Slot acquire held on latch -> response must remain uncommitted until acquire returns
            CountDownLatch acquireEntered = new CountDownLatch(1);
            CountDownLatch releaseAcquire = new CountDownLatch(1);
            AtomicBoolean committedInsideAcquire = new AtomicBoolean(true);
            MockHttpServletResponse heldRes = new MockHttpServletResponse();
            when(h.slotStore().acquire(eq(Realm.APP), eq(userId), anyString(), any())).thenAnswer(inv -> {
                committedInsideAcquire.set(heldRes.isCommitted());
                acquireEntered.countDown();
                releaseAcquire.await(5, TimeUnit.SECONDS);
                return List.of();
            });
            when(h.slotStore().isMember(eq(Realm.APP), eq(userId), anyString())).thenReturn(true);

            MockHttpServletRequest heldReq = requestWithExp(NOW.plusSeconds(300));
            CompletableFuture<Void> call = CompletableFuture.runAsync(() -> {
                try {
                    controller.streamAdminEvents(heldReq, heldRes);
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            });
            assertThat(acquireEntered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(heldRes.isCommitted())
                    .as("response must not commit 200 while slot acquire is blocked on /admin/events")
                    .isFalse();
            assertThat(committedInsideAcquire.get()).isFalse();
            releaseAcquire.countDown();
            call.get(5, TimeUnit.SECONDS);
            assertThat(heldRes.isCommitted()).isTrue();
            assertThat(heldRes.getStatus()).isEqualTo(200);

            // 3. flushBuffer throws IOException -> acquired slot must be released and channel cleaned up
            h.registry().closeAll(CloseReason.CLIENT_GONE);
            when(h.slotStore().acquire(eq(Realm.APP), eq(userId), anyString(), any())).thenReturn(List.of());
            MockHttpServletRequest flushFailReq = requestWithExp(NOW.plusSeconds(300));
            HttpServletResponse flushFailRes = new HttpServletResponseWrapper(new MockHttpServletResponse()) {
                @Override
                public void flushBuffer() throws IOException {
                    throw new IOException("client disconnected during flush");
                }
            };
            assertThatThrownBy(() -> controller.streamAdminEvents(flushFailReq, flushFailRes))
                    .isInstanceOf(IOException.class);
            verify(h.slotStore(), org.mockito.Mockito.atLeast(2)).release(eq(Realm.APP), eq(userId), anyString());
            assertThat(h.registry().activeChannels()).isEmpty();
        }
    }

    @Test
    void channelRegistryDoesNotRetainUnboundedClosedChannelHistoryAcrossChurn() throws Exception {
        RecipientAccess access = allowAllAccess();
        try (Harness h = createHarness(access)) {
            when(h.slotStore().acquire(any(), any(), anyString(), any())).thenReturn(List.of());
            FrameTransport noop = new FrameTransport() {
                @Override
                public void send(String eventName, String jsonData) {}

                @Override
                public void complete() {}

                @Override
                public void completeWithError(Throwable ex) {}
            };

            UUID accountId = UUID.randomUUID();
            for (int i = 0; i < 200; i++) {
                Channel ch = h.registry().openWithTransport(
                        ChannelKind.LEARNER, Realm.APP, accountId, "sid-" + i, NOW.plusSeconds(300), noop, false);
                h.registry().closeChannel(ch, CloseReason.EXPIRED);
                assertThat(ch.closeReason()).contains(CloseReason.EXPIRED);
            }

            assertThat(h.registry().activeChannels()).isEmpty();
            int retainedMapEntries = 0;
            for (Field field : ChannelRegistry.class.getDeclaredFields()) {
                if (Map.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    Map<?, ?> map = (Map<?, ?>) field.get(h.registry());
                    retainedMapEntries += map.size();
                }
            }
            assertThat(retainedMapEntries)
                    .as("ChannelRegistry must not retain per-channel entries after channels close")
                    .isZero();
        }
    }

    private static MockHttpServletRequest requestWithExp(Instant exp) {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/me/events");
        req.setAttribute(SessionFilter.ACCESS_EXPIRES_AT_ATTRIBUTE, exp);
        return req;
    }
}
