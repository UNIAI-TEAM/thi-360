package vn.unicom.thi360.realtime.channel;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.RealtimeProperties;
import vn.unicom.thi360.realtime.bus.SlotStore;
import vn.unicom.thi360.realtime.spi.RecipientAccess;
import vn.unicom.thi360.shared.security.SessionStore;

@Component
public class ChannelTimers implements DisposableBean {

    private final SessionStore sessionStore;
    private final RecipientAccess recipientAccess;
    private final SlotStore slotStore;
    private final RealtimeProperties properties;
    private final Clock clock;
    private final ScheduledExecutorService scheduler;
    private final ConcurrentHashMap<String, ChannelTasks> activeTasks = new ConcurrentHashMap<>();

    public ChannelTimers(
            SessionStore sessionStore,
            RecipientAccess recipientAccess,
            SlotStore slotStore,
            RealtimeProperties properties,
            Clock clock) {
        this.sessionStore = Objects.requireNonNull(sessionStore, "sessionStore must not be null");
        this.recipientAccess = Objects.requireNonNull(recipientAccess, "recipientAccess must not be null");
        this.slotStore = Objects.requireNonNull(slotStore, "slotStore must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        AtomicInteger counter = new AtomicInteger(1);
        this.scheduler = Executors.newScheduledThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "rt-timer-" + counter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        });
    }

    public WindowScheduler.Handle scheduleOnce(Duration delay, Runnable task) {
        long ms = Math.max(0L, delay.toMillis());
        ScheduledFuture<?> future = scheduler.schedule(task, ms, TimeUnit.MILLISECONDS);
        return () -> future.cancel(false);
    }

    public void start(
            Channel channel,
            Consumer<Channel> onPing,
            BiConsumer<Channel, CloseReason> onClose) {
        long closeDelayMs = Math.max(0L, Duration.between(clock.instant(), channel.closeAt()).toMillis());
        long pingMs = Math.max(1L, properties.ping().toMillis());

        ScheduledFuture<?> closeFuture = scheduler.schedule(
                () -> onClose.accept(channel, CloseReason.EXPIRED),
                closeDelayMs,
                TimeUnit.MILLISECONDS);
        ScheduledFuture<?> pingFuture = scheduler.scheduleAtFixedRate(
                () -> runPingTick(channel, onPing, onClose),
                pingMs,
                pingMs,
                TimeUnit.MILLISECONDS);

        ChannelTasks tasks = new ChannelTasks(closeFuture, pingFuture);
        ChannelTasks previous = activeTasks.put(channel.id(), tasks);
        if (previous != null) {
            previous.cancel();
        }
        if (channel.isClosed()) {
            cancel(channel.id());
        }
    }

    public void cancel(String channelId) {
        if (channelId == null) {
            return;
        }
        ChannelTasks tasks = activeTasks.remove(channelId);
        if (tasks != null) {
            tasks.cancel();
        }
    }

    void runPingTick(
            Channel channel,
            Consumer<Channel> onPing,
            BiConsumer<Channel, CloseReason> onClose) {
        if (channel.isClosed()) {
            cancel(channel.id());
            return;
        }
        if (!channel.closeAt().isAfter(clock.instant())) {
            onClose.accept(channel, CloseReason.EXPIRED);
            return;
        }

        Optional<SessionStore.SessionData> sessionOpt;
        try {
            sessionOpt = sessionStore.findSession(channel.sid());
        } catch (RuntimeException ex) {
            onClose.accept(channel, CloseReason.STORE_ERROR);
            return;
        }
        if (sessionOpt.isEmpty()) {
            onClose.accept(channel, CloseReason.SESSION_GONE);
            return;
        }
        SessionStore.SessionData session = sessionOpt.get();
        if (!channel.accountId().equals(session.userId()) || channel.realm() != session.realm()) {
            onClose.accept(channel, CloseReason.SESSION_GONE);
            return;
        }

        boolean eligible;
        try {
            eligible = switch (channel.kind()) {
                case LEARNER -> recipientAccess.learnerActive(channel.accountId(), channel.sid());
                case STAFF -> recipientAccess.staffChannelEligible(channel.accountId());
            };
        } catch (RuntimeException ex) {
            onClose.accept(channel, CloseReason.STORE_ERROR);
            return;
        }
        if (!eligible) {
            onClose.accept(channel, CloseReason.INELIGIBLE);
            return;
        }

        boolean member;
        try {
            member = slotStore.isMember(channel.realm(), channel.accountId(), channel.id());
        } catch (RuntimeException ex) {
            onClose.accept(channel, CloseReason.STORE_ERROR);
            return;
        }
        if (!member) {
            onClose.accept(channel, CloseReason.EVICTED);
            return;
        }

        onPing.accept(channel);
    }

    @Override
    public void destroy() {
        for (ChannelTasks tasks : activeTasks.values()) {
            tasks.cancel();
        }
        activeTasks.clear();
        scheduler.shutdownNow();
    }

    private record ChannelTasks(ScheduledFuture<?> closeFuture, ScheduledFuture<?> pingFuture) {
        void cancel() {
            closeFuture.cancel(false);
            pingFuture.cancel(false);
        }
    }
}
