package vn.unicom.thi360.realtime.bus;

import io.lettuce.core.RedisChannelHandler;
import io.lettuce.core.RedisConnectionStateListener;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import io.lettuce.core.pubsub.api.async.RedisPubSubAsyncCommands;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.SubscriptionListener;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.channel.ChannelRegistry;

@Component
public class SignalBus implements MessageListener, SubscriptionListener, SmartLifecycle {

    public static final String SIGNAL_CHANNEL = "thi360:rt:signal";
    public static final String EVICT_CHANNEL = "thi360:rt:evict";

    private static final Logger log = LoggerFactory.getLogger(SignalBus.class);
    private static final Set<String> REQUIRED_CHANNELS = Set.of(SIGNAL_CHANNEL, EVICT_CHANNEL);

    private final RedisConnectionFactory connectionFactory;
    private final StringRedisTemplate redisTemplate;
    private final SignalCodec codec;
    private final ChannelRegistry channelRegistry;
    private final Set<String> subscribedChannels = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean busReady = new AtomicBoolean(false);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicReference<CountDownLatch> readyLatch = new AtomicReference<>(new CountDownLatch(1));
    private final AtomicReference<PubSubBinding> activePubSub = new AtomicReference<>();
    private final ScheduledExecutorService recoveryScheduler;
    private volatile RedisMessageListenerContainer container;

    public SignalBus(
            RedisConnectionFactory connectionFactory,
            StringRedisTemplate redisTemplate,
            SignalCodec codec,
            ChannelRegistry channelRegistry) {
        this.connectionFactory = Objects.requireNonNull(connectionFactory, "connectionFactory must not be null");
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
        this.channelRegistry = Objects.requireNonNull(channelRegistry, "channelRegistry must not be null");
        this.recoveryScheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread t = new Thread(runnable, "rt-bus-recovery");
            t.setDaemon(true);
            return t;
        });
        this.channelRegistry.attachBus(this::isBusReady, this::publishEvict);
    }

    public boolean isBusReady() {
        return busReady.get();
    }

    public void publishEvict(String channelId) {
        if (channelId == null || channelId.isBlank()) {
            return;
        }
        try {
            redisTemplate.convertAndSend(EVICT_CHANNEL, channelId);
        } catch (RuntimeException ex) {
            log.atWarn().setCause(ex).log("Failed to publish realtime eviction to Redis");
        }
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        if (EVICT_CHANNEL.equals(channel)) {
            channelRegistry.handleEvict(body);
            return;
        }
        if (SIGNAL_CHANNEL.equals(channel)) {
            codec.decode(body).ifPresent(decoded -> {
                switch (decoded) {
                    case SignalCodec.BusMessage.Resync ignored -> channelRegistry.dispatchResync();
                    case SignalCodec.BusMessage.Delivered delivered ->
                            channelRegistry.dispatchSignal(delivered.signal());
                }
            });
        }
    }

    @Override
    public void onChannelSubscribed(byte[] channel, long count) {
        String name = new String(channel, StandardCharsets.UTF_8);
        subscribedChannels.add(name);
        if (running.get() && subscribedChannels.containsAll(REQUIRED_CHANNELS)) {
            boolean transitioned = busReady.compareAndSet(false, true);
            readyLatch.get().countDown();
            if (transitioned) {
                channelRegistry.onBusReady();
            }
        }
    }

    @Override
    public void onChannelUnsubscribed(byte[] channel, long count) {
        String name = new String(channel, StandardCharsets.UTF_8);
        subscribedChannels.remove(name);
        if (running.get()) {
            handleDisconnect();
        }
    }

    private void handleDisconnect() {
        subscribedChannels.clear();
        readyLatch.set(new CountDownLatch(1));
        boolean wasReady = busReady.getAndSet(false);
        if (wasReady) {
            channelRegistry.onBusLost();
        }
        recoveryScheduler.schedule(this::recoverIfStillNotReady, 2, TimeUnit.SECONDS);
    }

    private void recoverIfStillNotReady() {
        if (!running.get() || busReady.get()) {
            return;
        }
        RedisMessageListenerContainer current = this.container;
        if (current != null && current.isRunning()) {
            try {
                current.stop();
                current.start();
            } catch (RuntimeException ex) {
                log.atWarn().setCause(ex).log("Failed to restart RedisMessageListenerContainer");
            }
        }
    }

    @Override
    public synchronized void start() {
        if (running.get()) {
            return;
        }
        running.set(true);
        subscribedChannels.clear();
        busReady.set(false);
        CountDownLatch latch = new CountDownLatch(1);
        readyLatch.set(latch);

        RedisMessageListenerContainer listenerContainer = new RedisMessageListenerContainer();
        listenerContainer.setConnectionFactory(subscriptionConnectionFactory());
        listenerContainer.setRecoveryInterval(500L);
        listenerContainer.setErrorHandler(ex -> {
            if (running.get()) {
                handleDisconnect();
            }
        });
        listenerContainer.addMessageListener(
                this, List.of(new ChannelTopic(SIGNAL_CHANNEL), new ChannelTopic(EVICT_CHANNEL)));
        listenerContainer.afterPropertiesSet();
        listenerContainer.start();
        this.container = listenerContainer;

        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public synchronized void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        busReady.set(false);
        subscribedChannels.clear();
        detachActivePubSub();
        RedisMessageListenerContainer current = this.container;
        this.container = null;
        if (current != null) {
            try {
                current.stop();
                current.destroy();
            } catch (Exception ex) {
                log.atWarn().setCause(ex).log("Error stopping RedisMessageListenerContainer");
            }
        }
        channelRegistry.onBusLost();
    }

    private RedisConnectionFactory subscriptionConnectionFactory() {
        if (!(connectionFactory instanceof LettuceConnectionFactory)) {
            return connectionFactory;
        }
        // Subclass LettuceConnectionFactory so ConnectionUtils.isAsync() stays true while
        // letting us bind disconnect tracking strictly to this container's pub/sub connection.
        return new LettuceConnectionFactory() {
            @Override
            public RedisConnection getConnection() {
                return wrapSubscriptionConnection(connectionFactory.getConnection());
            }
        };
    }

    private RedisConnection wrapSubscriptionConnection(RedisConnection delegate) {
        return (RedisConnection) Proxy.newProxyInstance(
                RedisConnection.class.getClassLoader(),
                new Class<?>[] {RedisConnection.class},
                (proxy, method, args) -> {
                    try {
                        Object result = method.invoke(delegate, args);
                        String name = method.getName();
                        if ("subscribe".equals(name) || "pSubscribe".equals(name)) {
                            bindPubSubConnection(delegate);
                        }
                        return result;
                    } catch (InvocationTargetException ex) {
                        throw ex.getTargetException();
                    }
                });
    }

    private void bindPubSubConnection(RedisConnection delegate) {
        Object nativeConn = delegate.getNativeConnection();
        if (!(nativeConn instanceof RedisPubSubAsyncCommands<?, ?> pubSubAsync)) {
            return;
        }
        StatefulRedisPubSubConnection<?, ?> stateful = pubSubAsync.getStatefulConnection();
        if (stateful == null) {
            return;
        }
        RedisConnectionStateListener listener = new RedisConnectionStateListener() {
            @Override
            public void onRedisDisconnected(RedisChannelHandler<?, ?> connection) {
                PubSubBinding current = activePubSub.get();
                if (running.get() && current != null && current.connection() == stateful) {
                    handleDisconnect();
                }
            }
        };
        PubSubBinding previous = activePubSub.getAndSet(new PubSubBinding(stateful, listener));
        if (previous != null) {
            previous.detach();
        }
        stateful.addListener(listener);
        if (!stateful.isOpen() && running.get()) {
            handleDisconnect();
        }
    }

    private void detachActivePubSub() {
        PubSubBinding previous = activePubSub.getAndSet(null);
        if (previous != null) {
            previous.detach();
        }
    }

    public boolean awaitReady(long timeout, TimeUnit unit) throws InterruptedException {
        if (busReady.get()) {
            return true;
        }
        return readyLatch.get().await(timeout, unit) && busReady.get();
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 100;
    }

    @jakarta.annotation.PreDestroy
    void shutdownScheduler() {
        stop();
        recoveryScheduler.shutdownNow();
    }

    private record PubSubBinding(
            StatefulRedisPubSubConnection<?, ?> connection, RedisConnectionStateListener listener) {
        void detach() {
            try {
                connection.removeListener(listener);
            } catch (RuntimeException ignored) {
            }
        }
    }
}
