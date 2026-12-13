package vn.unicom.thi360.realtime.channel;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.RealtimeProperties;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.Topic;

@Component
public class Coalescer {

    @FunctionalInterface
    public interface FrameSink {
        void emit(Channel channel, Topic topic, @Nullable String key, Set<Audience> audiences);
    }

    private final RecipientPolicy recipientPolicy;
    private final RealtimeProperties properties;
    private final WindowScheduler scheduler;
    private final FrameSink frameSink;
    private final ConcurrentHashMap<String, Map<TopicKey, WindowState>> windowsByChannel =
            new ConcurrentHashMap<>();

    @Autowired
    public Coalescer(
            RecipientPolicy recipientPolicy,
            RealtimeProperties properties,
            ChannelTimers channelTimers,
            FrameWriter frameWriter) {
        this(recipientPolicy, properties, channelTimers::scheduleOnce, frameWriter::enqueueData);
    }

    public Coalescer(
            RecipientPolicy recipientPolicy,
            RealtimeProperties properties,
            WindowScheduler scheduler,
            FrameSink frameSink) {
        this.recipientPolicy = Objects.requireNonNull(recipientPolicy, "recipientPolicy must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
        this.frameSink = Objects.requireNonNull(frameSink, "frameSink must not be null");
    }

    public void offer(Channel channel, Signal signal) {
        if (channel == null || signal == null || !channel.isReady()) {
            return;
        }
        if (!matchesChannelKindAndOwner(channel, signal.audience())) {
            return;
        }

        TopicKey topicKey = new TopicKey(signal.topic(), signal.key());
        Map<TopicKey, WindowState> channelWindows =
                windowsByChannel.computeIfAbsent(channel.id(), ignored -> new ConcurrentHashMap<>());

        WindowState existing = channelWindows.get(topicKey);
        if (existing != null && existing.tryRecord(signal.audience())) {
            return;
        }

        // Check eligibility outside any lock so unauthorized audiences never consume the leading slot.
        if (!recipientPolicy.allows(channel, signal.audience())) {
            return;
        }

        if (!channel.isReady()) {
            return;
        }

        WindowState created = new WindowState();
        boolean emitLeading = false;
        synchronized (channelWindows) {
            if (!channel.isReady() || !windowsByChannel.containsKey(channel.id())) {
                return;
            }
            WindowState current = channelWindows.get(topicKey);
            if (current != null && current.tryRecord(signal.audience())) {
                return;
            }
            channelWindows.put(topicKey, created);
            Duration window = properties.windowFor(signal.topic());
            created.attachHandle(scheduler.schedule(window, () -> flushTrailing(channel, topicKey, created)));
            emitLeading = true;
        }

        if (emitLeading) {
            frameSink.emit(channel, signal.topic(), signal.key(), Set.of(signal.audience()));
        }
    }

    public void clearChannel(String channelId) {
        if (channelId == null) {
            return;
        }
        Map<TopicKey, WindowState> removed = windowsByChannel.remove(channelId);
        if (removed == null) {
            return;
        }
        synchronized (removed) {
            for (WindowState state : removed.values()) {
                state.cancel();
            }
            removed.clear();
        }
    }

    private void flushTrailing(Channel channel, TopicKey topicKey, WindowState state) {
        Map<TopicKey, WindowState> channelWindows = windowsByChannel.get(channel.id());
        Set<Audience> trailing;
        if (channelWindows == null) {
            state.cancel();
            return;
        }
        synchronized (channelWindows) {
            if (channelWindows.get(topicKey) != state) {
                return;
            }
            channelWindows.remove(topicKey);
            trailing = state.closeAndDrain();
        }
        if (trailing.isEmpty() || !channel.isReady()) {
            return;
        }
        if (recipientPolicy.canReceiveAny(channel, trailing)) {
            frameSink.emit(channel, topicKey.topic(), topicKey.key(), trailing);
        }
    }

    private static boolean matchesChannelKindAndOwner(Channel channel, Audience audience) {
        return switch (audience) {
            case Audience.Owner owner -> channel.kind() == ChannelKind.LEARNER
                    && channel.accountId().equals(owner.accountId())
                    && channel.realm() == owner.realm();
            case Audience.Staff ignored -> channel.kind() == ChannelKind.STAFF;
        };
    }

    record TopicKey(Topic topic, @Nullable String key) {}

    private static final class WindowState {
        private final Set<Audience> pending = new LinkedHashSet<>();
        private boolean active = true;
        private WindowScheduler.Handle handle;

        synchronized boolean tryRecord(Audience audience) {
            if (!active) {
                return false;
            }
            pending.add(audience);
            return true;
        }

        synchronized void attachHandle(WindowScheduler.Handle handle) {
            this.handle = handle;
            if (!active && handle != null) {
                handle.cancel();
            }
        }

        synchronized Set<Audience> closeAndDrain() {
            active = false;
            Set<Audience> copy = Set.copyOf(pending);
            pending.clear();
            return copy;
        }

        synchronized void cancel() {
            active = false;
            pending.clear();
            if (handle != null) {
                handle.cancel();
            }
        }
    }
}
