package vn.unicom.thi360.notification.push;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import vn.unicom.thi360.shared.push.ChannelState;
import vn.unicom.thi360.shared.push.PushChannel;
import vn.unicom.thi360.shared.push.PushMessage;
import vn.unicom.thi360.shared.push.PushOutcome;

public final class FakePushChannel implements PushChannel {

    private final Platform platform;
    private final AtomicReference<Supplier<ChannelState>> prepareSupplier =
            new AtomicReference<>(() -> ChannelState.READY);
    private final AtomicReference<Function<PushMessage, CompletableFuture<PushOutcome>>> sendHandler =
            new AtomicReference<>(msg -> CompletableFuture.completedFuture(new PushOutcome.Accepted()));
    private final CopyOnWriteArrayList<PushMessage> received = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<UUID, Instant> firstSeenAtByNotification = new ConcurrentHashMap<>();
    private final ScheduledExecutorService delayExecutor = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("fake-push-delay-").daemon(true).factory());

    public FakePushChannel(Platform platform) {
        this.platform = Objects.requireNonNull(platform);
    }

    public void reset() {
        prepareSupplier.set(() -> ChannelState.READY);
        sendHandler.set(msg -> CompletableFuture.completedFuture(new PushOutcome.Accepted()));
        received.clear();
        firstSeenAtByNotification.clear();
    }

    public void setChannelState(ChannelState state) {
        prepareSupplier.set(() -> state);
    }

    public void setPrepareSupplier(Supplier<ChannelState> supplier) {
        prepareSupplier.set(Objects.requireNonNull(supplier));
    }

    public void setOutcome(PushOutcome outcome) {
        sendHandler.set(msg -> CompletableFuture.completedFuture(outcome));
    }

    public void setSendHandler(Function<PushMessage, CompletableFuture<PushOutcome>> handler) {
        sendHandler.set(Objects.requireNonNull(handler));
    }

    public void setDelayedAccept(Duration delay) {
        long delayMs = Math.max(1L, delay.toMillis());
        sendHandler.set(msg -> {
            CompletableFuture<PushOutcome> future = new CompletableFuture<>();
            delayExecutor.schedule(() -> future.complete(new PushOutcome.Accepted()), delayMs, TimeUnit.MILLISECONDS);
            return future;
        });
    }

    public List<PushMessage> received() {
        return List.copyOf(received);
    }

    public int receivedCount() {
        return received.size();
    }

    public Instant firstSeenAt(UUID notificationId) {
        return firstSeenAtByNotification.get(notificationId);
    }

    public void shutdown() {
        delayExecutor.shutdownNow();
    }

    @Override
    public Platform platform() {
        return platform;
    }

    @Override
    public ChannelState prepare() {
        return prepareSupplier.get().get();
    }

    @Override
    public CompletableFuture<PushOutcome> send(PushMessage message) {
        firstSeenAtByNotification.putIfAbsent(message.notificationId(), Instant.now());
        received.add(message);
        return sendHandler.get().apply(message);
    }
}
