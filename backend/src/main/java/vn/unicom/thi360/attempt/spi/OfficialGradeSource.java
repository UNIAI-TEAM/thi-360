package vn.unicom.thi360.attempt.spi;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Internal projection of committed grading decisions. An absent row is unobserved, never a zero score. */
public interface OfficialGradeSource {
    enum Kind { AUTOMATIC, ESSAY_FINAL, CORRECTION }
    enum Outcome { CORRECT, PARTIAL, WRONG, BLANK }
    sealed interface Knowledge {
        record Unobserved() implements Knowledge {}
        record Observed(List<UUID> mapids) implements Knowledge {
            public Observed { mapids = List.copyOf(mapids); }
        }
    }
    record Item(UUID itemId, UUID questionId, int questionVersion, UUID partId, String partCode,
                String sectionId, String blockId, UUID subjectId, Outcome outcome, BigDecimal earned,
                BigDecimal maximum, Knowledge knowledge) {}
    record Revision(UUID id, UUID attemptId, long revision, long attemptVersion, UUID previousId, boolean initialIssuance,
                    Kind source, UUID correctionPublicationId, Instant effectiveAt, UUID examId, int examVersion,
                    String examKind, String scope, String partCode, UUID subjectId, UUID grantId, String scoringMethod,
                    BigDecimal rawScore, BigDecimal displayScore, BigDecimal rawMax, BigDecimal scaleMax,
                    String endReason, String faultFlag, List<Item> items) {
        public Revision { items = List.copyOf(items); }
    }

    record PeriodFilter(Instant from, Instant until, Instant asOf, UUID examId, UUID productVersionId,
                        String form, UUID subjectId, String status) {
        public PeriodFilter {
            if (from == null || until == null || asOf == null || !from.isBefore(until)) {
                throw new IllegalArgumentException("Invalid official grade period");
            }
        }
    }

    Optional<Revision> revision(UUID revisionId);

    /** Returns the latest official revision as of {@code asOf} for each attempt whose effective time lies in {@code [from, until)}. */
    default List<Revision> latestOfficialInPeriod(PeriodFilter filter) {
        return List.of();
    }
}
