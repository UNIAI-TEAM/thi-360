package vn.unicom.thi360.realtime.channel;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import vn.unicom.thi360.shared.security.Realm;

public final class Channel {

    private static final ChannelState OPENING = new ChannelState.Opening();
    private static final ChannelState READY = new ChannelState.Ready();

    private final String id;
    private final ChannelKind kind;
    private final Realm realm;
    private final UUID accountId;
    private final String sid;
    private final Instant accessExpiresAt;
    private final Instant closeAt;
    private final AtomicReference<ChannelState> state = new AtomicReference<>(OPENING);
    private final AtomicBoolean writeGateOpen = new AtomicBoolean(false);
    private final AtomicReference<Runnable> detachAction = new AtomicReference<>();
    private volatile FrameTransport transport;

    public Channel(
            String id,
            ChannelKind kind,
            Realm realm,
            UUID accountId,
            String sid,
            Instant accessExpiresAt,
            Instant closeAt) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.kind = Objects.requireNonNull(kind, "kind must not be null");
        this.realm = Objects.requireNonNull(realm, "realm must not be null");
        this.accountId = Objects.requireNonNull(accountId, "accountId must not be null");
        this.sid = Objects.requireNonNull(sid, "sid must not be null");
        this.accessExpiresAt = Objects.requireNonNull(accessExpiresAt, "accessExpiresAt must not be null");
        this.closeAt = Objects.requireNonNull(closeAt, "closeAt must not be null");
    }

    public String id() {
        return id;
    }

    public ChannelKind kind() {
        return kind;
    }

    public Realm realm() {
        return realm;
    }

    public UUID accountId() {
        return accountId;
    }

    public String sid() {
        return sid;
    }

    public Instant accessExpiresAt() {
        return accessExpiresAt;
    }

    public Instant closeAt() {
        return closeAt;
    }

    public ChannelState state() {
        return state.get();
    }

    public boolean isOpening() {
        return state.get() instanceof ChannelState.Opening;
    }

    public boolean isReady() {
        return state.get() instanceof ChannelState.Ready;
    }

    public boolean isClosed() {
        return state.get() instanceof ChannelState.Closed;
    }

    public Optional<CloseReason> closeReason() {
        return state.get() instanceof ChannelState.Closed closed
                ? Optional.of(closed.reason())
                : Optional.empty();
    }

    public boolean isWriteGateOpen() {
        return writeGateOpen.get();
    }

    public boolean openWriteGate() {
        return !isClosed() && writeGateOpen.compareAndSet(false, true);
    }

    void onDetach(Runnable action) {
        detachAction.set(action);
    }

    void runDetach() {
        Runnable action = detachAction.getAndSet(null);
        if (action != null) {
            action.run();
        }
    }

    public boolean markReady() {
        return state.compareAndSet(OPENING, READY);
    }

    public boolean close(CloseReason reason) {
        Objects.requireNonNull(reason, "reason must not be null");
        ChannelState closed = new ChannelState.Closed(reason);
        while (true) {
            ChannelState current = state.get();
            if (current instanceof ChannelState.Closed) {
                return false;
            }
            if (state.compareAndSet(current, closed)) {
                return true;
            }
        }
    }

    public void attachTransport(FrameTransport transport) {
        this.transport = Objects.requireNonNull(transport, "transport must not be null");
    }

    public FrameTransport transport() {
        return transport;
    }
}
