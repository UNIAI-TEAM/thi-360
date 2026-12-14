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
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.core.MethodParameter;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.async.StandardServletAsyncWebRequest;
import org.springframework.web.context.request.async.WebAsyncUtils;
import org.springframework.web.method.support.HandlerMethodReturnValueHandler;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitterReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import vn.unicom.thi360.realtime.api.AdminEventsController;
import vn.unicom.thi360.realtime.api.MeEventsController;
import vn.unicom.thi360.realtime.api.RealtimeSseMvcConfig;
import vn.unicom.thi360.realtime.api.RealtimeSseReturnValueHandler;
import vn.unicom.thi360.realtime.bus.SlotStore;
import vn.unicom.thi360.realtime.channel.Channel;
import vn.unicom.thi360.realtime.channel.ChannelKind;
import vn.unicom.thi360.realtime.channel.ChannelRegistry;
import vn.unicom.thi360.realtime.channel.ChannelTimers;
import vn.unicom.thi360.realtime.channel.CloseReason;
import vn.unicom.thi360.realtime.channel.Coalescer;
import vn.unicom.thi360.realtime.channel.FrameTransport;
import vn.unicom.thi360.realtime.channel.FrameTransportFactory;
import vn.unicom.thi360.realtime.channel.FrameWriter;
import vn.unicom.thi360.realtime.channel.RecipientPolicy;
import vn.unicom.thi360.realtime.channel.SseFrameTransport;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RecipientAccess;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.Topic;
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
        return createHarness(access, new SseFrameTransport.DefaultFactory());
    }

    private Harness createHarness(RecipientAccess access, FrameTransportFactory transportFactory) {
        SlotStore slotStore = mock(SlotStore.class);
        SessionStore sessionStore = mock(SessionStore.class);
        RealtimeProperties props = new RealtimeProperties(
                Duration.ofSeconds(25), Duration.ofMinutes(30), 10, null, 100, Duration.ofSeconds(5), null);
        RecipientPolicy policy = new RecipientPolicy(access, List.of());
        ChannelTimers timers = new ChannelTimers(sessionStore, access, slotStore, props, FIXED_CLOCK);
        FrameWriter writer = new FrameWriter(slotStore, policy, props, new ObjectMapper());
        Coalescer coalescer = new Coalescer(policy, props, timers, writer);
        ChannelRegistry registry = new ChannelRegistry(
                slotStore, writer, coalescer, timers, transportFactory, props, FIXED_CLOCK);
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
            when(h.slotStore().isMember(any(), any(), anyString())).thenReturn(true);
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

    @Test
    void busRecoveryDuringHeldFlushDoesNotActivateOrBufferBeforeCommit() throws Exception {
        UUID userId = UUID.randomUUID();
        RecipientAccess access = allowAllAccess();
        CurrentUserProvider userProvider = mock(CurrentUserProvider.class);
        when(userProvider.requireCurrentUser())
                .thenReturn(new CurrentUser(userId, "learner", Realm.APP, Access.EXAM, PermissionSet.empty()));
        when(userProvider.getCurrentSessionId()).thenReturn(Optional.of("sid-r2-1"));

        AtomicReference<Channel> capturedChannel = new AtomicReference<>();
        AtomicReference<SseEmitter> capturedEmitter = new AtomicReference<>();
        CopyOnWriteArrayList<String> sentEvents = new CopyOnWriteArrayList<>();
        FrameTransportFactory defaultFactory = new SseFrameTransport.DefaultFactory();
        FrameTransportFactory recordingFactory = new FrameTransportFactory() {
            @Override
            public SseEmitter createEmitter() {
                SseEmitter emitter = defaultFactory.createEmitter();
                capturedEmitter.set(emitter);
                return emitter;
            }

            @Override
            public FrameTransport create(Channel channel, SseEmitter emitter) {
                capturedChannel.set(channel);
                FrameTransport delegate = defaultFactory.create(channel, emitter);
                return new FrameTransport() {
                    @Override
                    public void send(String eventName, String jsonData) throws IOException {
                        sentEvents.add(eventName);
                        delegate.send(eventName, jsonData);
                    }

                    @Override
                    public void complete() {
                        delegate.complete();
                    }

                    @Override
                    public void completeWithError(Throwable ex) {
                        delegate.completeWithError(ex);
                    }

                    @Override
                    public void abort(Throwable ex) {
                        delegate.abort(ex);
                    }
                };
            }
        };

        try (Harness h = createHarness(access, recordingFactory)) {
            AtomicBoolean busReady = new AtomicBoolean(false);
            h.registry().attachBus(busReady::get, ignored -> {});
            when(h.slotStore().acquire(eq(Realm.APP), eq(userId), anyString(), any())).thenReturn(List.of());
            when(h.slotStore().isMember(eq(Realm.APP), eq(userId), anyString())).thenReturn(true);

            MeEventsController controller = new MeEventsController(userProvider, access, h.registry(), FIXED_CLOCK);

            CountDownLatch flushEntered1 = new CountDownLatch(1);
            CountDownLatch releaseFlush1 = new CountDownLatch(1);
            MockHttpServletRequest okReq = requestWithExp(NOW.plusSeconds(300));
            okReq.setAsyncSupported(true);
            MockHttpServletResponse okDelegateRes = new MockHttpServletResponse();
            HttpServletResponse heldOkRes = new HttpServletResponseWrapper(okDelegateRes) {
                @Override
                public void flushBuffer() throws IOException {
                    flushEntered1.countDown();
                    try {
                        releaseFlush1.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IOException("interrupted", ex);
                    }
                    super.flushBuffer();
                }
            };

            CompletableFuture<ResponseEntity<SseEmitter>> okCall = CompletableFuture.supplyAsync(() -> {
                try {
                    return controller.streamMyEvents(okReq, heldOkRes);
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            });
            assertThat(flushEntered1.await(5, TimeUnit.SECONDS)).isTrue();

            busReady.set(true);
            h.registry().onBusReady();
            for (int i = 0; i < 3; i++) {
                h.registry().dispatchResync();
                h.registry().dispatchSignal(new Signal(
                        Topic.ATTEMPT, "early-" + i, new Audience.Owner(userId, Realm.APP, null)));
            }
            Thread.sleep(150);

            Channel ch1 = capturedChannel.get();
            SseEmitter emitter1 = capturedEmitter.get();
            assertThat(ch1).isNotNull();
            assertThat(ch1.isReady())
                    .as("channel must not become READY before flushBuffer commits headers")
                    .isFalse();
            assertThat(sentEvents)
                    .as("no frames may be sent before flushBuffer commits headers")
                    .isEmpty();
            assertThat(earlySendAttempts(emitter1))
                    .as("SseEmitter.earlySendAttempts must remain empty before flushBuffer commits headers")
                    .isEmpty();

            releaseFlush1.countDown();
            ResponseEntity<SseEmitter> okEntity = okCall.get(5, TimeUnit.SECONDS);

            Thread.sleep(100);
            assertThat(ch1.isReady())
                    .as("channel must stay unactivated after controller return until MVC attaches handler")
                    .isFalse();
            assertThat(sentEvents).isEmpty();
            assertThat(earlySendAttempts(emitter1)).isEmpty();

            attachViaMvcHandler(h.registry(), okEntity, okReq, okDelegateRes);

            assertThat(awaitCondition(() -> ch1.isReady(), Duration.ofSeconds(3)))
                    .as("channel must activate and reach READY after MVC handler attachment when bus is ready")
                    .isTrue();
            Thread.sleep(100);
            assertThat(sentEvents)
                    .as("channel must receive exactly one ready frame after handler attachment")
                    .containsExactly("ready");
            h.registry().closeChannel(ch1, CloseReason.CLIENT_GONE);

            sentEvents.clear();
            busReady.set(false);
            CountDownLatch flushEntered2 = new CountDownLatch(1);
            CountDownLatch releaseFlush2 = new CountDownLatch(1);
            HttpServletResponse heldFailRes = new HttpServletResponseWrapper(new MockHttpServletResponse()) {
                @Override
                public void flushBuffer() throws IOException {
                    flushEntered2.countDown();
                    try {
                        releaseFlush2.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                    throw new IOException("flush failed after bus recovery");
                }
            };

            CompletableFuture<Throwable> failCall = CompletableFuture.supplyAsync(() -> {
                try {
                    controller.streamMyEvents(requestWithExp(NOW.plusSeconds(300)), heldFailRes);
                    return null;
                } catch (Throwable ex) {
                    return ex;
                }
            });
            assertThat(flushEntered2.await(5, TimeUnit.SECONDS)).isTrue();

            busReady.set(true);
            h.registry().onBusReady();
            h.registry().dispatchResync();
            Thread.sleep(150);

            Channel ch2 = capturedChannel.get();
            SseEmitter emitter2 = capturedEmitter.get();
            assertThat(ch2.isReady())
                    .as("channel must stay unactivated while failing flush is still held")
                    .isFalse();
            assertThat(sentEvents).isEmpty();
            assertThat(earlySendAttempts(emitter2)).isEmpty();

            releaseFlush2.countDown();
            Throwable thrown = failCall.get(5, TimeUnit.SECONDS);
            assertThat(thrown).isInstanceOf(IOException.class);
            assertThat(ch2.isClosed()).isTrue();
            assertThat(h.registry().activeChannels()).isEmpty();
            assertThat(sentEvents).isEmpty();
            assertThat(earlySendAttempts(emitter2)).isEmpty();
            verify(h.slotStore(), org.mockito.Mockito.atLeastOnce())
                    .release(eq(Realm.APP), eq(userId), eq(ch2.id()));

            sentEvents.clear();
            busReady.set(false);
            when(h.slotStore().isMember(eq(Realm.APP), eq(userId), anyString())).thenReturn(false);
            controller.streamMyEvents(requestWithExp(NOW.plusSeconds(300)), new MockHttpServletResponse());
            Channel ch3 = capturedChannel.get();
            assertThat(ch3.isClosed())
                    .as("channel evicted during header flush must close immediately on activation even when bus is down")
                    .isTrue();
            assertThat(ch3.closeReason()).contains(CloseReason.EVICTED);
            assertThat(h.registry().activeChannels()).isEmpty();
            assertThat(sentEvents).isEmpty();
        }
    }

    @Test
    void writeGateStaysClosedDuringStartAsyncAndAttachedStreamIsNotCapped() throws Exception {
        UUID userId = UUID.randomUUID();
        RecipientAccess access = allowAllAccess();
        CurrentUserProvider userProvider = mock(CurrentUserProvider.class);
        when(userProvider.requireCurrentUser())
                .thenReturn(new CurrentUser(userId, "learner", Realm.APP, Access.EXAM, PermissionSet.empty()));
        when(userProvider.getCurrentSessionId()).thenReturn(Optional.of("sid-r3-gap"));

        try (Harness h = createHarness(access)) {
            when(h.slotStore().acquire(eq(Realm.APP), eq(userId), anyString(), any())).thenReturn(List.of());
            when(h.slotStore().isMember(eq(Realm.APP), eq(userId), anyString())).thenReturn(true);

            MeEventsController controller = new MeEventsController(userProvider, access, h.registry(), FIXED_CLOCK);
            MockHttpServletRequest req = requestWithExp(NOW.plusSeconds(300));
            req.setAsyncSupported(true);
            MockHttpServletResponse res = new MockHttpServletResponse();

            ResponseEntity<SseEmitter> entity = controller.streamMyEvents(req, res);
            SseEmitter emitter = entity.getBody();
            assertThat(emitter).isNotNull();
            Channel ch = h.registry().activeChannels().iterator().next();

            AtomicReference<Object> handlerInStartAsync = new AtomicReference<>();
            AtomicBoolean readyInStartAsync = new AtomicBoolean(true);
            AtomicBoolean closedInStartAsync = new AtomicBoolean(true);
            AtomicInteger pendingInStartAsync = new AtomicInteger(-1);

            StandardServletAsyncWebRequest asyncWebRequest = new StandardServletAsyncWebRequest(req, res) {
                @Override
                public void startAsync() {
                    try {
                        Set<?> pending = earlySendAttempts(emitter);
                        h.registry().onBusReady();
                        awaitCondition(ch::isReady, Duration.ofMillis(120));
                        for (int i = 0; i < 20 && !ch.isClosed(); i++) {
                            int before = pending.size();
                            h.registry().dispatchResync();
                            if (ch.isReady()) {
                                awaitCondition(() -> ch.isClosed() || pending.size() > before, Duration.ofMillis(200));
                            }
                        }
                        handlerInStartAsync.set(emitterHandler(emitter));
                        readyInStartAsync.set(ch.isReady());
                        closedInStartAsync.set(ch.isClosed());
                        pendingInStartAsync.set(pending.size());
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                    super.startAsync();
                }
            };
            WebAsyncUtils.getAsyncManager(req).setAsyncWebRequest(asyncWebRequest);

            RealtimeSseReturnValueHandler returnValueHandler = new RealtimeSseReturnValueHandler(
                    new ResponseBodyEmitterReturnValueHandler(
                            List.of(new StringHttpMessageConverter(StandardCharsets.UTF_8))),
                    h.registry());
            MethodParameter returnType = new MethodParameter(
                    MeEventsController.class.getDeclaredMethod(
                            "streamMyEvents", HttpServletRequest.class, HttpServletResponse.class),
                    -1);

            returnValueHandler.handleReturnValue(entity, returnType, new ModelAndViewContainer(), new ServletWebRequest(req, res));

            assertThat(handlerInStartAsync.get())
                    .as("ResponseBodyEmitter.handler must still be null during startAsync")
                    .isNull();
            assertThat(readyInStartAsync.get())
                    .as("channel must not become READY while MVC is paused in startAsync before handler attachment")
                    .isFalse();
            assertThat(pendingInStartAsync.get())
                    .as("SseEmitter.earlySendAttempts must remain empty while MVC is paused in startAsync")
                    .isZero();
            assertThat(closedInStartAsync.get())
                    .as("channel must remain open while waiting for MVC handler attachment")
                    .isFalse();

            assertThat(emitterHandler(emitter))
                    .as("Spring MVC must have attached ResponseBodyEmitter.handler")
                    .isNotNull();
            assertThat(awaitCondition(ch::isReady, Duration.ofSeconds(3)))
                    .as("channel must become READY once MVC handler attachment succeeds")
                    .isTrue();
            assertThat(awaitCondition(
                            () -> countOccurrences(responseText(res), "event:ready") == 1,
                            Duration.ofSeconds(3)))
                    .as("attached channel must flush ready frame")
                    .isTrue();

            int targetResyncs = 20;
            for (int i = 1; i <= targetResyncs; i++) {
                int expected = i;
                h.registry().dispatchResync();
                assertThat(awaitCondition(
                                () -> countOccurrences(responseText(res), "event:resync") >= expected,
                                Duration.ofSeconds(2)))
                        .as("attached stream must deliver resync frame #%d without false early-frame cap", expected)
                        .isTrue();
            }
            assertThat(ch.isClosed()).isFalse();
            assertThat(countOccurrences(responseText(res), "event:ready")).isEqualTo(1);
            assertThat(countOccurrences(responseText(res), "event:resync")).isEqualTo(targetResyncs);
            assertThat(earlySendAttempts(emitter)).isEmpty();
        }
    }

    @Test
    void mvcReturnValueHandlerFailureClosesChannelAndReleasesSlot() throws Exception {
        UUID userId = UUID.randomUUID();
        RecipientAccess access = allowAllAccess();
        CurrentUserProvider userProvider = mock(CurrentUserProvider.class);
        when(userProvider.requireCurrentUser())
                .thenReturn(new CurrentUser(userId, "learner", Realm.APP, Access.EXAM, PermissionSet.empty()));
        when(userProvider.getCurrentSessionId()).thenReturn(Optional.of("sid-r3-fail"));

        try (Harness h = createHarness(access)) {
            when(h.slotStore().acquire(eq(Realm.APP), eq(userId), anyString(), any())).thenReturn(List.of());
            when(h.slotStore().isMember(eq(Realm.APP), eq(userId), anyString())).thenReturn(true);

            MeEventsController controller = new MeEventsController(userProvider, access, h.registry(), FIXED_CLOCK);
            MethodParameter returnType = meEventsReturnType();

            MockHttpServletRequest req1 = requestWithExp(NOW.plusSeconds(300));
            req1.setAsyncSupported(true);
            MockHttpServletResponse res1 = new MockHttpServletResponse();
            ResponseEntity<SseEmitter> entity1 = controller.streamMyEvents(req1, res1);
            Channel ch1 = h.registry().activeChannels().iterator().next();

            StandardServletAsyncWebRequest failingAsync = new StandardServletAsyncWebRequest(req1, res1) {
                @Override
                public void startAsync() {
                    throw new IllegalStateException("async dispatch failed");
                }
            };
            WebAsyncUtils.getAsyncManager(req1).setAsyncWebRequest(failingAsync);
            RealtimeSseReturnValueHandler handler1 = new RealtimeSseReturnValueHandler(
                    new ResponseBodyEmitterReturnValueHandler(
                            List.of(new StringHttpMessageConverter(StandardCharsets.UTF_8))),
                    h.registry());

            assertThatThrownBy(() -> handler1.handleReturnValue(
                            entity1, returnType, new ModelAndViewContainer(), new ServletWebRequest(req1, res1)))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(ch1.isClosed()).isTrue();
            assertThat(ch1.closeReason()).contains(CloseReason.CLIENT_GONE);
            assertThat(h.registry().activeChannels()).isEmpty();
            assertThat(totalRegistryMapEntries(h.registry())).isZero();
            assertThat(earlySendAttempts(entity1.getBody())).isEmpty();
            verify(h.slotStore()).release(eq(Realm.APP), eq(userId), eq(ch1.id()));

            MockHttpServletRequest req2 = requestWithExp(NOW.plusSeconds(300));
            req2.setAsyncSupported(true);
            MockHttpServletResponse res2 = new MockHttpServletResponse();
            ResponseEntity<SseEmitter> entity2 = controller.streamMyEvents(req2, res2);
            Channel ch2 = h.registry().activeChannels().iterator().next();

            HandlerMethodReturnValueHandler throwingDelegate = new HandlerMethodReturnValueHandler() {
                @Override
                public boolean supportsReturnType(MethodParameter parameter) {
                    return true;
                }

                @Override
                public void handleReturnValue(
                        Object returnValue,
                        MethodParameter parameter,
                        ModelAndViewContainer mavContainer,
                        org.springframework.web.context.request.NativeWebRequest webRequest)
                        throws Exception {
                    throw new IOException("delegate failed before handler attachment");
                }
            };
            RealtimeSseReturnValueHandler handler2 = new RealtimeSseReturnValueHandler(throwingDelegate, h.registry());

            assertThatThrownBy(() -> handler2.handleReturnValue(
                            entity2, returnType, new ModelAndViewContainer(), new ServletWebRequest(req2, res2)))
                    .isInstanceOf(IOException.class);
            assertThat(ch2.isClosed()).isTrue();
            assertThat(ch2.closeReason()).contains(CloseReason.CLIENT_GONE);
            assertThat(h.registry().activeChannels()).isEmpty();
            assertThat(totalRegistryMapEntries(h.registry())).isZero();
            verify(h.slotStore()).release(eq(Realm.APP), eq(userId), eq(ch2.id()));

            MockHttpServletRequest req3 = requestWithExp(NOW.plusSeconds(300));
            req3.setAsyncSupported(true);
            MockHttpServletResponse res3 = new MockHttpServletResponse();
            ResponseEntity<SseEmitter> entity3 = controller.streamMyEvents(req3, res3);
            Channel ch3 = h.registry().activeChannels().iterator().next();

            StandardServletAsyncWebRequest evictingAsync = new StandardServletAsyncWebRequest(req3, res3) {
                @Override
                public void startAsync() {
                    when(h.slotStore().isMember(eq(Realm.APP), eq(userId), eq(ch3.id()))).thenReturn(false);
                    h.registry().handleEvict(ch3.id());
                    super.startAsync();
                }
            };
            WebAsyncUtils.getAsyncManager(req3).setAsyncWebRequest(evictingAsync);
            handler1.handleReturnValue(
                    entity3, returnType, new ModelAndViewContainer(), new ServletWebRequest(req3, res3));

            assertThat(ch3.isClosed()).isTrue();
            assertThat(ch3.closeReason()).contains(CloseReason.EVICTED);
            assertThat(h.registry().activeChannels()).isEmpty();
            assertThat(totalRegistryMapEntries(h.registry())).isZero();
            assertThat(responseText(res3)).doesNotContain("event:ready").doesNotContain("event:evicted");
            verify(h.slotStore()).release(eq(Realm.APP), eq(userId), eq(ch3.id()));
        }
    }

    @Test
    void busReconnectBeforeDuringAndAfterHandlerAttachmentEmitsSingleReady() throws Exception {
        UUID userId = UUID.randomUUID();
        RecipientAccess access = allowAllAccess();
        CurrentUserProvider userProvider = mock(CurrentUserProvider.class);
        when(userProvider.requireCurrentUser())
                .thenReturn(new CurrentUser(userId, "learner", Realm.APP, Access.EXAM, PermissionSet.empty()));
        when(userProvider.getCurrentSessionId()).thenReturn(Optional.of("sid-r3-reconnect"));

        CopyOnWriteArrayList<String> sentEvents = new CopyOnWriteArrayList<>();
        FrameTransportFactory defaultFactory = new SseFrameTransport.DefaultFactory();
        FrameTransportFactory recordingFactory = (channel, emitter) -> {
            FrameTransport delegate = defaultFactory.create(channel, emitter);
            return new FrameTransport() {
                @Override
                public void send(String eventName, String jsonData) throws IOException {
                    sentEvents.add(eventName);
                    delegate.send(eventName, jsonData);
                }

                @Override
                public void complete() {
                    delegate.complete();
                }

                @Override
                public void completeWithError(Throwable ex) {
                    delegate.completeWithError(ex);
                }

                @Override
                public void abort(Throwable ex) {
                    delegate.abort(ex);
                }
            };
        };

        try (Harness h = createHarness(access, recordingFactory)) {
            AtomicBoolean busReady = new AtomicBoolean(false);
            h.registry().attachBus(busReady::get, ignored -> {});
            when(h.slotStore().acquire(eq(Realm.APP), eq(userId), anyString(), any())).thenReturn(List.of());
            when(h.slotStore().isMember(eq(Realm.APP), eq(userId), anyString())).thenReturn(true);

            MeEventsController controller = new MeEventsController(userProvider, access, h.registry(), FIXED_CLOCK);

            MockHttpServletRequest req1 = requestWithExp(NOW.plusSeconds(300));
            req1.setAsyncSupported(true);
            MockHttpServletResponse res1 = new MockHttpServletResponse();
            ResponseEntity<SseEmitter> entity1 = controller.streamMyEvents(req1, res1);
            Channel ch1 = h.registry().activeChannels().iterator().next();

            AtomicBoolean readyDuringStartAsync = new AtomicBoolean(true);
            AtomicInteger sentCountDuringStartAsync = new AtomicInteger(-1);
            StandardServletAsyncWebRequest recoverInGap = new StandardServletAsyncWebRequest(req1, res1) {
                @Override
                public void startAsync() {
                    busReady.set(true);
                    h.registry().onBusReady();
                    h.registry().onBusReady();
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                    readyDuringStartAsync.set(ch1.isReady());
                    sentCountDuringStartAsync.set(sentEvents.size());
                    super.startAsync();
                }
            };
            WebAsyncUtils.getAsyncManager(req1).setAsyncWebRequest(recoverInGap);
            attachViaMvcHandler(h.registry(), entity1, req1, res1);

            assertThat(readyDuringStartAsync.get()).isFalse();
            assertThat(sentCountDuringStartAsync.get()).isZero();
            assertThat(awaitCondition(ch1::isReady, Duration.ofSeconds(3))).isTrue();
            h.registry().onBusReady();
            h.registry().onBusReady();
            Thread.sleep(100);
            assertThat(sentEvents).containsExactly("ready");
            assertThat(countOccurrences(responseText(res1), "event:ready")).isEqualTo(1);
            h.registry().closeChannel(ch1, CloseReason.CLIENT_GONE);

            sentEvents.clear();
            busReady.set(false);
            MockHttpServletRequest req2 = requestWithExp(NOW.plusSeconds(300));
            req2.setAsyncSupported(true);
            MockHttpServletResponse res2 = new MockHttpServletResponse();
            ResponseEntity<SseEmitter> entity2 = controller.streamMyEvents(req2, res2);
            Channel ch2 = h.registry().activeChannels().iterator().next();

            attachViaMvcHandler(h.registry(), entity2, req2, res2);
            Thread.sleep(120);
            assertThat(ch2.isReady()).isFalse();
            assertThat(sentEvents).isEmpty();

            busReady.set(true);
            h.registry().onBusReady();
            h.registry().onBusReady();
            assertThat(awaitCondition(ch2::isReady, Duration.ofSeconds(3))).isTrue();
            Thread.sleep(100);
            assertThat(sentEvents).containsExactly("ready");
            assertThat(countOccurrences(responseText(res2), "event:ready")).isEqualTo(1);
        }
    }

    @Test
    void mvcConfigWrapsResponseEntityAndEmitterReturnValueHandlers() throws Exception {
        UUID userId = UUID.randomUUID();
        RecipientAccess access = allowAllAccess();
        CurrentUserProvider userProvider = mock(CurrentUserProvider.class);
        when(userProvider.requireCurrentUser())
                .thenReturn(new CurrentUser(userId, "learner", Realm.APP, Access.EXAM, PermissionSet.empty()));
        when(userProvider.getCurrentSessionId()).thenReturn(Optional.of("sid-r3-mvc-config"));

        try (Harness h = createHarness(access)) {
            when(h.slotStore().acquire(eq(Realm.APP), eq(userId), anyString(), any())).thenReturn(List.of());
            when(h.slotStore().isMember(eq(Realm.APP), eq(userId), anyString())).thenReturn(true);

            RequestMappingHandlerAdapter adapter = new RequestMappingHandlerAdapter();
            adapter.setApplicationContext(new StaticApplicationContext());
            adapter.afterPropertiesSet();
            RealtimeSseMvcConfig.install(adapter, h.registry());
            RealtimeSseMvcConfig.install(adapter, h.registry());

            List<HandlerMethodReturnValueHandler> handlers = adapter.getReturnValueHandlers();
            assertThat(handlers).isNotNull();
            assertThat(handlers.stream().filter(RealtimeSseReturnValueHandler.class::isInstance).count())
                    .as("both ResponseEntityReturnValueHandler and ResponseBodyEmitterReturnValueHandler must be wrapped once")
                    .isEqualTo(2L);
            assertThat(handlers).noneMatch(ResponseEntityReturnValueHandler.class::isInstance);
            assertThat(handlers).noneMatch(ResponseBodyEmitterReturnValueHandler.class::isInstance);

            MethodParameter returnType = meEventsReturnType();
            HandlerMethodReturnValueHandler selected = handlers.stream()
                    .filter(candidate -> candidate.supportsReturnType(returnType))
                    .findFirst()
                    .orElseThrow();
            assertThat(selected).isInstanceOf(RealtimeSseReturnValueHandler.class);

            MeEventsController controller = new MeEventsController(userProvider, access, h.registry(), FIXED_CLOCK);
            MockHttpServletRequest req = requestWithExp(NOW.plusSeconds(300));
            req.setAsyncSupported(true);
            MockHttpServletResponse res = new MockHttpServletResponse();
            ResponseEntity<SseEmitter> entity = controller.streamMyEvents(req, res);
            Channel ch = h.registry().activeChannels().iterator().next();

            AtomicBoolean readyInStartAsync = new AtomicBoolean(true);
            StandardServletAsyncWebRequest asyncWebRequest = new StandardServletAsyncWebRequest(req, res) {
                @Override
                public void startAsync() {
                    readyInStartAsync.set(ch.isReady());
                    super.startAsync();
                }
            };
            WebAsyncUtils.getAsyncManager(req).setAsyncWebRequest(asyncWebRequest);

            selected.handleReturnValue(entity, returnType, new ModelAndViewContainer(), new ServletWebRequest(req, res));

            assertThat(readyInStartAsync.get()).isFalse();
            assertThat(awaitCondition(ch::isReady, Duration.ofSeconds(3))).isTrue();
            assertThat(awaitCondition(
                            () -> countOccurrences(responseText(res), "event:ready") == 1,
                            Duration.ofSeconds(3)))
                    .isTrue();

            MockHttpServletRequest plainReq = new MockHttpServletRequest("GET", "/plain");
            MockHttpServletResponse plainRes = new MockHttpServletResponse();
            MethodParameter plainReturnType = new MethodParameter(
                    EventsControllerOpenOrderTest.class.getDeclaredMethod("plainEntityReturn"), -1);
            HandlerMethodReturnValueHandler plainSelected = handlers.stream()
                    .filter(candidate -> candidate.supportsReturnType(plainReturnType))
                    .findFirst()
                    .orElseThrow();
            assertThat(plainSelected).isInstanceOf(RealtimeSseReturnValueHandler.class);
            plainSelected.handleReturnValue(
                    ResponseEntity.ok("hello"),
                    plainReturnType,
                    new ModelAndViewContainer(),
                    new ServletWebRequest(plainReq, plainRes));
            assertThat(plainRes.getStatus()).isEqualTo(200);
            assertThat(responseText(plainRes)).isEqualTo("hello");
        }
    }

    @SuppressWarnings("unused")
    private static ResponseEntity<String> plainEntityReturn() {
        return ResponseEntity.ok("hello");
    }

    private static MethodParameter meEventsReturnType() throws NoSuchMethodException {
        return new MethodParameter(
                MeEventsController.class.getDeclaredMethod(
                        "streamMyEvents", HttpServletRequest.class, HttpServletResponse.class),
                -1);
    }

    private static void attachViaMvcHandler(
            ChannelRegistry registry,
            ResponseEntity<SseEmitter> entity,
            MockHttpServletRequest req,
            MockHttpServletResponse res)
            throws Exception {
        if (req.getAttribute(WebAsyncUtils.WEB_ASYNC_MANAGER_ATTRIBUTE) == null) {
            WebAsyncUtils.getAsyncManager(req).setAsyncWebRequest(new StandardServletAsyncWebRequest(req, res));
        }
        RealtimeSseReturnValueHandler handler = new RealtimeSseReturnValueHandler(
                new ResponseBodyEmitterReturnValueHandler(
                        List.of(new StringHttpMessageConverter(StandardCharsets.UTF_8))),
                registry);
        handler.handleReturnValue(entity, meEventsReturnType(), new ModelAndViewContainer(), new ServletWebRequest(req, res));
    }

    private static int totalRegistryMapEntries(ChannelRegistry registry) throws IllegalAccessException {
        int total = 0;
        for (Field field : ChannelRegistry.class.getDeclaredFields()) {
            if (Map.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                Map<?, ?> map = (Map<?, ?>) field.get(registry);
                total += map.size();
            }
        }
        return total;
    }

    private static String responseText(MockHttpServletResponse res) {
        return new String(res.getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private static Set<?> earlySendAttempts(SseEmitter emitter) throws Exception {
        Field field = ResponseBodyEmitter.class.getDeclaredField("earlySendAttempts");
        field.setAccessible(true);
        return (Set<?>) field.get(emitter);
    }

    private static Object emitterHandler(SseEmitter emitter) throws Exception {
        Field field = ResponseBodyEmitter.class.getDeclaredField("handler");
        field.setAccessible(true);
        return field.get(emitter);
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }

    private static boolean awaitCondition(java.util.function.BooleanSupplier condition, Duration timeout)
            throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        return condition.getAsBoolean();
    }

    private static MockHttpServletRequest requestWithExp(Instant exp) {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/me/events");
        req.setAttribute(SessionFilter.ACCESS_EXPIRES_AT_ATTRIBUTE, exp);
        return req;
    }
}
