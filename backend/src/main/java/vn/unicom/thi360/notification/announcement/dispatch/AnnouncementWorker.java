package vn.unicom.thi360.notification.announcement.dispatch;

import jakarta.annotation.PreDestroy;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("worker")
@ConditionalOnProperty(
        name = "thi360.announcement.scheduling-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class AnnouncementWorker {

    private final AnnouncementDispatcher dispatcher;
    private final AtomicBoolean running = new AtomicBoolean(true);

    public AnnouncementWorker(AnnouncementDispatcher dispatcher) {
        this.dispatcher = Objects.requireNonNull(dispatcher);
    }

    @Scheduled(
            fixedDelayString = "${thi360.announcement.poll-delay:" + AnnouncementWorkerProperties.DEFAULT_POLL_DELAY + "}",
            scheduler = AnnouncementSchedulerRegistrar.SCHEDULER_BEAN)
    public void poll() {
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            if (!dispatcher.runOnce()) {
                return;
            }
        }
    }

    @PreDestroy
    void stop() {
        running.set(false);
    }
}
