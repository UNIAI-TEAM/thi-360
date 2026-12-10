package vn.unicom.thi360.ai.spi;

import java.time.Instant;
import java.util.Optional;
import vn.unicom.thi360.audit.spi.AiTask.Feature;

/** Read-only operational AI metrics for reporting. Owned by the AI module. */
public interface AiReportSource {
    record Summary(
            long tasks,
            long processing,
            long succeeded,
            long failed,
            long distinctUsers,
            long chargedUnits) {}

    /**
     * Counts user-facing AI tasks created in [from, until) up to asOf, along with distinct users
     * and recorded model token usage for those tasks up to asOf.
     */
    Summary summarize(Instant from, Instant until, Instant asOf, Optional<Feature> feature);
}
