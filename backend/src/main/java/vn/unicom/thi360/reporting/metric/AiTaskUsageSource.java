package vn.unicom.thi360.reporting.metric;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;

/** Optional source of cumulative quota already charged to this task at this exact transition.
 * The user key is opaque, stable within the dataset, and never returned by the report.
 * Missing measurement is unknown; an explicitly measured zero is valid. */
public interface AiTaskUsageSource {
    record Transition(Dataset dataset, UUID taskId, int version, UUID eventId) {}
    record Measurement(UUID userKey, long units) {
        public Measurement {
            Objects.requireNonNull(userKey);
            if (units < 0) throw new IllegalArgumentException("Negative AI usage");
        }
    }
    Optional<Measurement> measured(Transition transition);
}
