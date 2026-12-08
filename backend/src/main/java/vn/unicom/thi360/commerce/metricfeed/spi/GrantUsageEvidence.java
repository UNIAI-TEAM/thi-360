package vn.unicom.thi360.commerce.metricfeed.spi;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Committed source rows by immutable ID. A lookup does not attest completeness of a period. */
public interface GrantUsageEvidence {
    enum Origin { PURCHASE, CLASS, COMPENSATION }
    record Grant(UUID grantId, UUID entitlementId, UUID examId, int examVersion, Origin origin,
                 UUID originId, Instant grantedAt, int allowedAttempts) {}
    record Used(UUID usageId, UUID grantId, UUID attemptId, Instant usedAt, long version) {}

    Optional<Grant> grant(UUID grantId);
    Optional<Used> usedByAttempt(UUID attemptId);
}
