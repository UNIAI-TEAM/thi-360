package vn.unicom.thi360.notification.push.application;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.notification.push.application.PushDispatcher.CycleResult;
import vn.unicom.thi360.notification.push.application.PushDispatcher.CycleState;

@Component
@Profile("worker")
@ConditionalOnProperty(
        name = "thi360.push.worker.scheduling-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class PushWorker {

    private static final long MIN_SWEEP_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(1);

    private final PushDispatcher dispatcher;
    private final PushWorkerProperties properties;
    private final AtomicBoolean running = new AtomicBoolean(true);

    public PushWorker(PushDispatcher dispatcher, PushWorkerProperties properties) {
        this.dispatcher = dispatcher;
        this.properties = properties;
    }

    @Scheduled(
            fixedDelayString = "${thi360.push.worker.poll-delay:" + PushWorkerProperties.DEFAULT_POLL_DELAY + "}",
            scheduler = PushSchedulerRegistrar.SCHEDULER_BEAN)
    public void poll() {
        long lastSweepNanos = 0L;
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            long nowNanos = System.nanoTime();
            boolean shouldSweep = lastSweepNanos == 0L || (nowNanos - lastSweepNanos) >= MIN_SWEEP_INTERVAL_NANOS;
            if (shouldSweep) {
                lastSweepNanos = nowNanos;
            }
            CycleResult result = dispatcher.dispatchCycle(shouldSweep);
            if (result.state() == CycleState.IDLE) {
                return;
            }
            if (result.state() == CycleState.SATURATED) {
                try {
                    dispatcher.awaitPermitAvailable(properties.pollDelay());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    @PreDestroy
    void stop() {
        running.set(false);
        dispatcher.signalShutdown();
    }
}
