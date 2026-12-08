package vn.unicom.thi360.attempt.metricfeed.spi;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Parent-level retained evidence. Failure counts refer to observed events, never guessed history. */
public interface AttemptLifecycleEvidence {
    record Activity(UUID attemptId, UUID grantId, Instant openedAt, Instant finishedAt, String endReason,
                    boolean closeWitness, boolean generationFailure, boolean saveFailure, boolean gradingFailure) {}
    Optional<Activity> observed(UUID attemptId, Instant from, Instant until);
}
