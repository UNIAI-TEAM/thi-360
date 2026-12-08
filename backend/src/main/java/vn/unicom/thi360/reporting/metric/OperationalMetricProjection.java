package vn.unicom.thi360.reporting.metric;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.audit.spi.AiTask.Feature;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.*;
import java.util.HashSet;

/** Reduces the safe fact history at a fixed import watermark, independent of delivery/replay order. */
@Service
public final class OperationalMetricProjection {
    public enum Availability { DATA, CONFIRMED_ZERO, NO_MATCH, SOURCE_UNAVAILABLE }
    public record Partition(Dataset dataset, Feed feed, UUID teamId) {
        public Partition {
            Objects.requireNonNull(dataset);
            Objects.requireNonNull(feed);
            if ((feed == Feed.AI_TASK) != (teamId == null))
                throw new IllegalArgumentException("Ticket metrics require a single assigned team");
        }
    }

    /** Half-open business period. Authorization for this partition belongs to the report caller. */
    public record Window(Instant from, Instant until, long watermark) {
        public Window {
            if (!Objects.requireNonNull(from).isBefore(until) || watermark < 0)
                throw new IllegalArgumentException("Invalid metric window");
        }
    }

    /** Only the source owner can attest coverage. A proof belongs to one immutable watermark;
     * observations, a successful poll or the absence of events cannot create this proof. */
    public record Coverage(Partition partition, Window covered) {
        public Coverage {
            Objects.requireNonNull(partition);
            Objects.requireNonNull(covered);
        }

        boolean confirms(Partition requested, Window window) {
            return partition.equals(requested) && covered.watermark() == window.watermark()
                    && !covered.from().isAfter(window.from()) && !covered.until().isBefore(window.until());
        }
    }

    public record UsageTotals(long distinctUsers, long chargedUnits) {}
    /** Usage is present only when every selected task's latest observed state carries a source measurement. */
    public record Counts(long distinctIds, Optional<TaskCounts> tasks, Optional<UsageTotals> usage) {
        public Counts(long distinctIds, Optional<TaskCounts> tasks) { this(distinctIds, tasks, Optional.empty()); }
    }
    public record TaskCounts(long processing, long succeeded, long failed) {}
    public record Reading(Availability availability, Optional<Counts> counts) {}

    private static final Comparator<Fact> TASK_ORDER = Comparator.comparing(Fact::taskVersion)
            .thenComparing(Fact::occurredAt).thenComparingLong(Fact::importOrder);

    /** Counts tickets by the event's own business time. For AI, counts tasks observed in the
     * period and classifies each by the latest effective version/state before the period ends. */
    public Reading read(Partition partition, Window window, Optional<Feature> feature,
                        Optional<Coverage> coverage, Iterable<Fact> history) {
        return read(partition, window, feature, coverage, history, Map.of());
    }

    Reading read(Partition partition, Window window, Optional<Feature> feature,
                 Optional<Coverage> coverage, Iterable<Fact> history, Map<UUID, AiTaskUsageSource.Measurement> usage) {
        if (feature.isPresent() && partition.feed() != Feed.AI_TASK)
            throw new IllegalArgumentException("Feature only applies to AI");
        if (coverage.filter(c -> c.confirms(partition, window)).isEmpty())
            return new Reading(Availability.SOURCE_UNAVAILABLE, Optional.empty());

        // A replay of the same event retains its first import position, including on timestamp ties.
        Map<UUID, Fact> events = new HashMap<>();
        for (Fact fact : history) {
            if (fact.dataset() == partition.dataset() && fact.feed() == partition.feed()
                    && Objects.equals(fact.teamId(), partition.teamId())
                    && fact.importOrder() <= window.watermark() && fact.occurredAt().isBefore(window.until())) {
                events.merge(fact.eventId(), fact, (a, b) -> a.importOrder() <= b.importOrder() ? a : b);
            }
        }

        Map<UUID, Fact> latest = new HashMap<>();
        var active = new HashSet<UUID>();
        for (Fact fact : events.values()) {
            if (!fact.occurredAt().isBefore(window.from())) active.add(fact.businessId());
            if (partition.feed() == Feed.AI_TASK)
                latest.merge(fact.businessId(), fact, (a, b) -> TASK_ORDER.compare(a, b) >= 0 ? a : b);
        }

        if (partition.feed() != Feed.AI_TASK)
            return count(active.size(), Optional.empty(), false);
        long processing = 0, succeeded = 0, failed = 0, units = 0;
        var users = new HashSet<UUID>();
        boolean fullyMeasured = true;
        for (UUID task : active) {
            Fact fact = latest.get(task);
            if (feature.isPresent() && fact.feature() != feature.get()) continue;
            var measured = usage.get(fact.eventId());
            if (measured == null) fullyMeasured = false;
            else {
                users.add(measured.userKey());
                units = Math.addExact(units, measured.units());
            }
            switch (fact.state()) {
                case REQUESTED, RUNNING -> processing++;
                case COMPLETED -> succeeded++;
                case FAILED -> failed++;
            }
        }
        long total = processing + succeeded + failed;
        var states = Optional.of(new TaskCounts(processing, succeeded, failed));
        if (total == 0) return count(0, states, feature.isPresent() && !active.isEmpty());
        var totals = fullyMeasured ? Optional.of(new UsageTotals(users.size(), units)) : Optional.<UsageTotals>empty();
        return new Reading(Availability.DATA, Optional.of(new Counts(total, states, totals)));
    }

    private static Reading count(long n, Optional<TaskCounts> tasks, boolean filteredRows) {
        if (n == 0 && filteredRows) return new Reading(Availability.NO_MATCH, Optional.empty());
        return new Reading(n == 0 ? Availability.CONFIRMED_ZERO : Availability.DATA,
                Optional.of(new Counts(n, tasks)));
    }
}
