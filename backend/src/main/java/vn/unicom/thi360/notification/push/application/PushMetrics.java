package vn.unicom.thi360.notification.push.application;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.shared.push.PushChannel;

@Component
public class PushMetrics {

    private final MeterRegistry registry;
    private final AtomicLong pendingJobs = new AtomicLong(0L);

    public PushMetrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        Gauge.builder("thi360.push.pending", pendingJobs, AtomicLong::get)
                .description("Pending push jobs waiting for delivery or retry")
                .register(registry);
    }

    public void recordJobOutcome(PushChannel.Platform platform, String outcome) {
        Counter.builder("thi360.push.jobs")
                .description("Push job outcomes by platform")
                .tag("platform", platform.name().toLowerCase(Locale.ROOT))
                .tag("outcome", outcome.toLowerCase(Locale.ROOT))
                .register(registry)
                .increment();
    }

    public void updatePending(long count) {
        pendingJobs.set(Math.max(0L, count));
    }
}
