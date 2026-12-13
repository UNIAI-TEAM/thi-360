package vn.unicom.thi360.notification.push.application;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("worker")
@ConditionalOnProperty(
        name = "thi360.push.worker.scheduling-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class PushWorker {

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
    }

    @PreDestroy
    void stop() {
        running.set(false);
        dispatcher.signalShutdown();
    }
}
