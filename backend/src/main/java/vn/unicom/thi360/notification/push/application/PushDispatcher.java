package vn.unicom.thi360.notification.push.application;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import vn.unicom.thi360.attempt.spi.NotificationPushContentPort;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore;

@Service
public class PushDispatcher {

    public enum CycleState {
        IDLE,
        SATURATED,
        DISPATCHED
    }

    public record CycleResult(CycleState state, int claimed, int dispatched, CompletableFuture<Void> completion) {
        public static CycleResult idle() {
            return new CycleResult(CycleState.IDLE, 0, 0, CompletableFuture.completedFuture(null));
        }

        public static CycleResult saturated() {
            return new CycleResult(CycleState.SATURATED, 0, 0, CompletableFuture.completedFuture(null));
        }
    }

    private final PushJobStore pushJobStore;
    private final PushDeviceDirectory pushDeviceDirectory;
    private final NotificationPushContentPort contentPort;
    private final PushChannelRegistry channelRegistry;
    private final PushMetrics pushMetrics;
    private final PushWorkerProperties properties;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;

    public PushDispatcher(
            PushJobStore pushJobStore,
            PushDeviceDirectory pushDeviceDirectory,
            NotificationPushContentPort contentPort,
            PushChannelRegistry channelRegistry,
            PushMetrics pushMetrics,
            PushWorkerProperties properties,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.pushJobStore = Objects.requireNonNull(pushJobStore);
        this.pushDeviceDirectory = Objects.requireNonNull(pushDeviceDirectory);
        this.contentPort = Objects.requireNonNull(contentPort);
        this.channelRegistry = Objects.requireNonNull(channelRegistry);
        this.pushMetrics = Objects.requireNonNull(pushMetrics);
        this.properties = Objects.requireNonNull(properties);
        this.transactionManager = Objects.requireNonNull(transactionManager);
        this.clock = Objects.requireNonNull(clock);
    }

    public int runOnce() {
        return 0;
    }

    public CycleResult dispatchCycle(boolean runSweep) {
        return CycleResult.idle();
    }

    public boolean awaitPermitAvailable(Duration timeout) throws InterruptedException {
        return false;
    }

    public void signalShutdown() {
    }
}
