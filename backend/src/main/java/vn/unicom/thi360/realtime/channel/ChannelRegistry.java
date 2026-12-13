package vn.unicom.thi360.realtime.channel;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import vn.unicom.thi360.realtime.RealtimeProperties;
import vn.unicom.thi360.realtime.bus.SlotStore;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Realm;

@Component
public class ChannelRegistry implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ChannelRegistry.class);

    private final SlotStore slotStore;
    private final FrameWriter frameWriter;
    private final Coalescer coalescer;
    private final ChannelTimers channelTimers;
    private final FrameTransportFactory transportFactory;
    private final RealtimeProperties properties;
    private final Clock clock;
    private final ConcurrentHashMap<String, Channel> channels = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CloseReason> lastClosedReasons = new ConcurrentHashMap<>();
    private volatile BooleanSupplier busReadySupplier = () -> true;
    private volatile Consumer<String> evictPublisher = ignored -> {};

    public ChannelRegistry(
            SlotStore slotStore,
            FrameWriter frameWriter,
            Coalescer coalescer,
            ChannelTimers channelTimers,
            FrameTransportFactory transportFactory,
            RealtimeProperties properties,
            Clock clock) {
        this.slotStore = Objects.requireNonNull(slotStore, "slotStore must not be null");
        this.frameWriter = Objects.requireNonNull(frameWriter, "frameWriter must not be null");
        this.coalescer = Objects.requireNonNull(coalescer, "coalescer must not be null");
        this.channelTimers = Objects.requireNonNull(channelTimers, "channelTimers must not be null");
        this.transportFactory = Objects.requireNonNull(transportFactory, "transportFactory must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.frameWriter.configureHooks(() -> busReadySupplier.getAsBoolean(), this::closeChannel);
    }

    public void attachBus(BooleanSupplier busReadySupplier, Consumer<String> evictPublisher) {
        this.busReadySupplier = Objects.requireNonNull(busReadySupplier, "busReadySupplier must not be null");
        this.evictPublisher = Objects.requireNonNull(evictPublisher, "evictPublisher must not be null");
    }

    public SseEmitter open(
            ChannelKind kind,
            Realm realm,
            UUID accountId,
            String sid,
            Instant accessExpiresAt) {
        Objects.requireNonNull(kind, "kind must not be null");
        Objects.requireNonNull(realm, "realm must not be null");
        Objects.requireNonNull(accountId, "accountId must not be null");
        Objects.requireNonNull(sid, "sid must not be null");
        Objects.requireNonNull(accessExpiresAt, "accessExpiresAt must not be null");

        Instant now = clock.instant();
        Instant maxCloseAt = now.plus(properties.maxAge());
        Instant closeAt = accessExpiresAt.isBefore(maxCloseAt) ? accessExpiresAt : maxCloseAt;

        String channelId = Ids.newId().toString();
        List<String> evicted = slotStore.acquire(realm, accountId, channelId, closeAt);
        for (String evictedId : evicted) {
            evictPublisher.accept(evictedId);
            handleEvict(evictedId);
        }

        SseEmitter emitter = transportFactory.createEmitter();
        Channel channel = new Channel(channelId, kind, realm, accountId, sid, accessExpiresAt, closeAt);
        channel.attachTransport(transportFactory.create(channel, emitter));

        emitter.onCompletion(() -> closeChannel(channel, CloseReason.CLIENT_GONE));
        emitter.onTimeout(() -> closeChannel(channel, CloseReason.EXPIRED));
        emitter.onError(ex -> closeChannel(channel, CloseReason.CLIENT_GONE));

        channels.put(channelId, channel);
        channelTimers.start(channel, frameWriter::enqueuePing, this::closeChannel);
        frameWriter.enqueueReady(channel);
        return emitter;
    }

    public Channel openWithTransport(
            ChannelKind kind,
            Realm realm,
            UUID accountId,
            String sid,
            Instant accessExpiresAt,
            FrameTransport transport) {
        return openWithTransport(kind, realm, accountId, sid, accessExpiresAt, transport, true);
    }

    public Channel openWithTransport(
            ChannelKind kind,
            Realm realm,
            UUID accountId,
            String sid,
            Instant accessExpiresAt,
            FrameTransport transport,
            boolean enqueueReadyNow) {
        Instant now = clock.instant();
        Instant maxCloseAt = now.plus(properties.maxAge());
        Instant closeAt = accessExpiresAt.isBefore(maxCloseAt) ? accessExpiresAt : maxCloseAt;

        String channelId = Ids.newId().toString();
        List<String> evicted = slotStore.acquire(realm, accountId, channelId, closeAt);
        for (String evictedId : evicted) {
            evictPublisher.accept(evictedId);
            handleEvict(evictedId);
        }

        Channel channel = new Channel(channelId, kind, realm, accountId, sid, accessExpiresAt, closeAt);
        channel.attachTransport(transport);
        channels.put(channelId, channel);
        channelTimers.start(channel, frameWriter::enqueuePing, this::closeChannel);
        if (enqueueReadyNow) {
            frameWriter.enqueueReady(channel);
        }
        return channel;
    }

    public void triggerReady(Channel channel) {
        if (channel != null && channel.isOpening()) {
            frameWriter.enqueueReady(channel);
        }
    }

    public void dispatchSignal(Signal signal) {
        if (signal == null) {
            return;
        }
        for (Channel channel : channels.values()) {
            if (!channel.isReady()) {
                continue;
            }
            if (signal.audience() instanceof Audience.Owner owner) {
                if (channel.kind() != ChannelKind.LEARNER
                        || !channel.accountId().equals(owner.accountId())
                        || channel.realm() != owner.realm()) {
                    continue;
                }
            } else if (channel.kind() != ChannelKind.STAFF) {
                continue;
            }
            frameWriter.dispatch(() -> coalescer.offer(channel, signal));
        }
    }

    public void dispatchResync() {
        for (Channel channel : channels.values()) {
            if (channel.isReady()) {
                frameWriter.enqueueResync(channel);
            }
        }
    }

    public void handleEvict(String channelId) {
        if (channelId == null) {
            return;
        }
        Channel channel = channels.get(channelId);
        if (channel == null || channel.isClosed()) {
            return;
        }
        if (channel.isOpening()) {
            closeChannel(channel, CloseReason.EVICTED);
            return;
        }
        frameWriter.enqueueEvict(channel);
    }

    public void onBusLost() {
        for (Channel channel : List.copyOf(channels.values())) {
            closeChannel(channel, CloseReason.BUS_LOST);
        }
    }

    public void onBusReady() {
        for (Channel channel : channels.values()) {
            if (channel.isOpening()) {
                frameWriter.enqueueReady(channel);
            }
        }
    }

    public void closeChannel(Channel channel, CloseReason reason) {
        if (channel == null || !channel.close(reason)) {
            return;
        }
        lastClosedReasons.put(channel.id(), reason);
        channels.remove(channel.id(), channel);
        channelTimers.cancel(channel.id());
        coalescer.clearChannel(channel.id());
        frameWriter.removeChannel(channel.id());
        FrameTransport transport = channel.transport();
        if (transport != null) {
            transport.complete();
        }
        try {
            slotStore.release(channel.realm(), channel.accountId(), channel.id());
        } catch (RuntimeException ex) {
            log.atWarn().setCause(ex).log("Failed to release realtime slot on channel close");
        }
    }

    public void closeAll(CloseReason reason) {
        for (Channel channel : List.copyOf(channels.values())) {
            closeChannel(channel, reason);
        }
    }

    public Collection<Channel> activeChannels() {
        return List.copyOf(channels.values());
    }

    public int activeCount() {
        return channels.size();
    }

    public Optional<CloseReason> lastCloseReason(String channelId) {
        return Optional.ofNullable(lastClosedReasons.get(channelId));
    }

    @Override
    public void destroy() {
        closeAll(CloseReason.BUS_LOST);
    }
}
