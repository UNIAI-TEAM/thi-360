package vn.unicom.thi360.attempt.metricfeed.spi;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Parent-level retained evidence. Failure counts refer to observed events, never guessed history. */
public interface AttemptLifecycleEvidence {
    record Activity(UUID attemptId, UUID grantId, Instant openedAt, Instant finishedAt, String endReason,
                    boolean closeWitness, boolean generationFailure, boolean saveFailure, boolean gradingFailure) {}
    record PeriodFilter(Instant from, Instant until, UUID examId, UUID productVersionId,
                        String form, UUID subjectId, String status) {
        public PeriodFilter {
            if (from == null || until == null || !from.isBefore(until)) {
                throw new IllegalArgumentException("Invalid attempt period");
            }
        }
    }
    record ClosedAttempt(UUID attemptId, boolean awaitingGrade) {}
    record PeriodSummary(long started, List<ClosedAttempt> witnessedClosed, long technicalFailure, Instant asOf) {
        public PeriodSummary {
            witnessedClosed = List.copyOf(witnessedClosed);
        }
    }

    Optional<Activity> observed(UUID attemptId, Instant from, Instant until);
    PeriodSummary summarizePeriod(PeriodFilter filter);
}
