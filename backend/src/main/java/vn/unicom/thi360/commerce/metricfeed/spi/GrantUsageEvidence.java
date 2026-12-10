package vn.unicom.thi360.commerce.metricfeed.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Committed commerce grant and terminal usage source facts. */
public interface GrantUsageEvidence {
    enum Origin { PURCHASE, CLASS, COMPENSATION }
    record Grant(UUID grantId, UUID entitlementId, UUID examId, int examVersion, Origin origin,
                 UUID originId, Instant grantedAt, int allowedAttempts) {}
    record Used(UUID usageId, UUID grantId, UUID attemptId, Instant usedAt, long version) {}
    record PeriodFilter(Instant from, Instant until, UUID examId) {
        public PeriodFilter {
            if (from == null || until == null || !from.isBefore(until)) {
                throw new IllegalArgumentException("Invalid grant period");
            }
        }
    }
    record PeriodSummary(long issuedGrants, long purchaseGrants, long classGrants, long compensationGrants,
                         long allowedAttempts, long usedAttempts, Instant asOf) {}

    Optional<Grant> grant(UUID grantId);
    Optional<Used> usedByAttempt(UUID attemptId);
    PeriodSummary summarizePeriod(PeriodFilter filter);

    /** Returns the subset of {@code attemptIds} that have a terminal {@code USED} record at or before {@code asOf}. */
    default Set<UUID> usedAttemptIds(Collection<UUID> attemptIds, Instant asOf) {
        return Set.of();
    }
}
