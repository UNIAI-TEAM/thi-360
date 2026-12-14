package vn.unicom.thi360.realtime.channel;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.RealtimeProperties;
import vn.unicom.thi360.realtime.bus.SlotStore;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.Topic;

@Component
public class FrameWriter implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(FrameWriter.class);
    private static final String EMPTY_JSON = "{}";
    private static final long REJECT_WARN_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(5);

    private final SlotStore slotStore;
    private final RecipientPolicy recipientPolicy;
    private final RealtimeProperties properties;
    private final ObjectMapper objectMapper;
    private final ThreadPoolExecutor writerExecutor;
    private final ScheduledExecutorService watchdogExecutor;
    private final ThreadPoolExecutor closeExecutor;
    private final ConcurrentHashMap<String, ChannelQueue> queues = new ConcurrentHashMap<>();
    private final AtomicLong rejectedDispatchCount = new AtomicLong(0);
    private final AtomicLong lastRejectWarnNanos = new AtomicLong(0);
    private volatile BooleanSupplier busReadySupplier = () -> true;
    private volatile BiConsumer<Channel, CloseReason> closeCallback = (ch, reason) -> ch.close(reason);

    public FrameWriter(
            SlotStore slotStore,
            RecipientPolicy recipientPolicy,
            RealtimeProperties properties,
            ObjectMapper objectMapper) {
        this.slotStore = Objects.requireNonNull(slotStore, "slotStore must not be null");
        this.recipientPolicy = Objects.requireNonNull(recipientPolicy, "recipientPolicy must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.writerExecutor = new ThreadPoolExecutor(
                4,
                16,
                60L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(4096),
                daemonFactory("rt-writer-"),
                new ThreadPoolExecutor.AbortPolicy());
        this.writerExecutor.allowCoreThreadTimeOut(true);
        this.watchdogExecutor = Executors.newScheduledThreadPool(2, daemonFactory("rt-watchdog-"));
        this.closeExecutor = new ThreadPoolExecutor(
                2,
                4,
                60L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(4096),
                daemonFactory("rt-close-"),
                new ThreadPoolExecutor.CallerRunsPolicy());
        this.closeExecutor.allowCoreThreadTimeOut(true);
    }

    public void configureHooks(BooleanSupplier busReadySupplier, BiConsumer<Channel, CloseReason> closeCallback) {
        this.busReadySupplier = Objects.requireNonNull(busReadySupplier, "busReadySupplier must not be null");
        this.closeCallback = Objects.requireNonNull(closeCallback, "closeCallback must not be null");
    }

    public void dispatch(Runnable task) {
        try {
            writerExecutor.execute(task);
        } catch (RejectedExecutionException ex) {
            long total = rejectedDispatchCount.incrementAndGet();
            long now = System.nanoTime();
            long prev = lastRejectWarnNanos.get();
            if (now - prev >= REJECT_WARN_INTERVAL_NANOS && lastRejectWarnNanos.compareAndSet(prev, now)) {
                log.atWarn().log("Realtime writer executor rejected dispatch tasks so far: {}", total);
            }
        }
    }

    public void enqueueReady(Channel channel) {
        if (!channel.isOpening() || !channel.isWriteGateOpen()) {
            return;
        }
        ChannelQueue q = queueFor(channel);
        synchronized (q) {
            if (!channel.isOpening() || !channel.isWriteGateOpen()) {
                if (channel.isClosed()) {
                    queues.remove(channel.id(), q);
                }
                return;
            }
            q.readyPending = true;
            scheduleIfNeeded(channel, q);
        }
    }

    public void enqueuePing(Channel channel) {
        ChannelQueue q = queueFor(channel);
        synchronized (q) {
            if (!channel.isReady()) {
                return;
            }
            q.pingPending = true;
            scheduleIfNeeded(channel, q);
        }
    }

    public void enqueueResync(Channel channel) {
        ChannelQueue q = queueFor(channel);
        synchronized (q) {
            if (!channel.isReady()) {
                return;
            }
            q.resyncPending = true;
            scheduleIfNeeded(channel, q);
        }
    }

    public void enqueueData(Channel channel, Topic topic, @Nullable String key, Set<Audience> audiences) {
        if (!channel.isReady() || audiences == null || audiences.isEmpty()) {
            return;
        }
        ChannelQueue q = queueFor(channel);
        synchronized (q) {
            if (!channel.isReady()) {
                return;
            }
            q.dataFrames
                    .computeIfAbsent(new Coalescer.TopicKey(topic, key), ignored -> new LinkedHashSet<>())
                    .addAll(audiences);
            scheduleIfNeeded(channel, q);
        }
    }

    public void enqueueEvict(Channel channel) {
        ChannelQueue q = queueFor(channel);
        synchronized (q) {
            q.evictPending = true;
            q.readyPending = false;
            q.pingPending = false;
            q.resyncPending = false;
            q.dataFrames.clear();
            scheduleIfNeeded(channel, q);
        }
    }

    public void removeChannel(String channelId) {
        if (channelId != null) {
            queues.remove(channelId);
        }
    }

    private ChannelQueue queueFor(Channel channel) {
        return queues.computeIfAbsent(channel.id(), ignored -> new ChannelQueue());
    }

    private void scheduleIfNeeded(Channel channel, ChannelQueue q) {
        if (q.scheduled) {
            return;
        }
        q.scheduled = true;
        try {
            writerExecutor.execute(() -> drain(channel, q));
        } catch (RejectedExecutionException ex) {
            q.scheduled = false;
            log.atWarn().log("Realtime writer executor saturated; closing channel");
            closeCallback.accept(channel, CloseReason.WRITE_STALLED);
        }
    }

    private void drain(Channel channel, ChannelQueue q) {
        while (true) {
            FrameAction action = nextAction(channel, q);
            if (action == null) {
                return;
            }
            boolean keepGoing = executeAction(channel, q, action);
            if (!keepGoing) {
                synchronized (q) {
                    q.scheduled = false;
                }
                return;
            }
        }
    }

    private FrameAction nextAction(Channel channel, ChannelQueue q) {
        synchronized (q) {
            if (q.evictPending) {
                q.evictPending = false;
                return new FrameAction.Evict();
            }
            if (channel.isClosed()) {
                q.scheduled = false;
                return null;
            }
            if (q.readyPending) {
                if (!channel.isOpening()) {
                    q.readyPending = false;
                } else if (!channel.isWriteGateOpen() || !busReadySupplier.getAsBoolean()) {
                    q.scheduled = false;
                    return null;
                } else {
                    q.readyPending = false;
                    return new FrameAction.Ready();
                }
            }
            if (!channel.isReady()) {
                q.scheduled = false;
                return null;
            }
            if (q.resyncPending) {
                q.resyncPending = false;
                return new FrameAction.Control("resync");
            }
            if (q.pingPending) {
                q.pingPending = false;
                return new FrameAction.Control("ping");
            }
            if (!q.dataFrames.isEmpty()) {
                Iterator<Map.Entry<Coalescer.TopicKey, Set<Audience>>> it = q.dataFrames.entrySet().iterator();
                Map.Entry<Coalescer.TopicKey, Set<Audience>> entry = it.next();
                it.remove();
                return new FrameAction.Data(entry.getKey(), Set.copyOf(entry.getValue()));
            }
            q.scheduled = false;
            return null;
        }
    }

    private boolean executeAction(Channel channel, ChannelQueue q, FrameAction action) {
        return switch (action) {
            case FrameAction.Evict ignored -> {
                if (channel.isReady()) {
                    sendWithWatchdog(channel, q, "evicted", EMPTY_JSON, true);
                }
                closeCallback.accept(channel, CloseReason.EVICTED);
                yield false;
            }
            case FrameAction.Ready ignored -> {
                if (!channel.isOpening() || !channel.isWriteGateOpen()) {
                    yield !channel.isClosed();
                }
                if (!busReadySupplier.getAsBoolean()) {
                    synchronized (q) {
                        q.readyPending = true;
                    }
                    yield true;
                }
                boolean member;
                try {
                    member = slotStore.isMember(channel.realm(), channel.accountId(), channel.id());
                } catch (RuntimeException ex) {
                    closeCallback.accept(channel, CloseReason.STORE_ERROR);
                    yield false;
                }
                if (!member) {
                    closeCallback.accept(channel, CloseReason.EVICTED);
                    yield false;
                }
                if (!sendWithWatchdog(channel, q, "ready", EMPTY_JSON, false)) {
                    yield false;
                }
                if (!channel.markReady()) {
                    yield false;
                }
                yield true;
            }
            case FrameAction.Control control -> sendWithWatchdog(channel, q, control.eventName(), EMPTY_JSON, false);
            case FrameAction.Data data -> {
                if (!channel.isReady()) {
                    yield false;
                }
                boolean allowed;
                try {
                    allowed = recipientPolicy.canReceiveAny(channel, data.audiences());
                } catch (RuntimeException ex) {
                    closeCallback.accept(channel, CloseReason.STORE_ERROR);
                    yield false;
                }
                if (!allowed) {
                    yield true;
                }
                String payload = formatDataPayload(data.topicKey().key());
                yield sendWithWatchdog(channel, q, data.topicKey().topic().wireName(), payload, false);
            }
        };
    }

    private boolean sendWithWatchdog(
            Channel channel, ChannelQueue q, String eventName, String jsonData, boolean bestEffort) {
        FrameTransport transport = channel.transport();
        if (transport == null) {
            return false;
        }
        AtomicBoolean stalled = new AtomicBoolean(false);
        Thread writerThread = Thread.currentThread();
        q.activeWriterThread = writerThread;
        long stallMs = Math.max(1L, properties.writeStall().toMillis());
        ScheduledFuture<?> watchdog = watchdogExecutor.schedule(
                () -> {
                    if (stalled.compareAndSet(false, true)) {
                        transport.abort(new IOException("SSE write stalled"));
                        Thread active = q.activeWriterThread;
                        if (active != null) {
                            active.interrupt();
                        }
                        closeExecutor.execute(() -> closeCallback.accept(channel, CloseReason.WRITE_STALLED));
                    }
                },
                stallMs,
                TimeUnit.MILLISECONDS);
        try {
            transport.send(eventName, jsonData);
            return !stalled.get() && !channel.isClosed();
        } catch (IOException | RuntimeException ex) {
            if (!stalled.get() && !bestEffort) {
                closeCallback.accept(channel, CloseReason.CLIENT_GONE);
            }
            return false;
        } finally {
            watchdog.cancel(false);
            q.activeWriterThread = null;
            // Clear interrupt flag if the watchdog interrupted this worker thread during stall recovery.
            Thread.interrupted();
        }
    }

    private String formatDataPayload(@Nullable String key) {
        if (key == null) {
            return EMPTY_JSON;
        }
        try {
            return objectMapper.writeValueAsString(Map.of("key", key));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize SSE key payload", ex);
        }
    }

    private static ThreadFactory daemonFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger(1);
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + counter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
    }

    @Override
    public void destroy() {
        writerExecutor.shutdownNow();
        watchdogExecutor.shutdownNow();
        closeExecutor.shutdownNow();
    }

    private sealed interface FrameAction permits FrameAction.Ready, FrameAction.Control, FrameAction.Data, FrameAction.Evict {
        record Ready() implements FrameAction {}

        record Control(String eventName) implements FrameAction {}

        record Data(Coalescer.TopicKey topicKey, Set<Audience> audiences) implements FrameAction {}

        record Evict() implements FrameAction {}
    }

    private static final class ChannelQueue {
        boolean readyPending;
        boolean pingPending;
        boolean resyncPending;
        boolean evictPending;
        boolean scheduled;
        final LinkedHashMap<Coalescer.TopicKey, Set<Audience>> dataFrames = new LinkedHashMap<>();
        volatile Thread activeWriterThread;
    }
}
