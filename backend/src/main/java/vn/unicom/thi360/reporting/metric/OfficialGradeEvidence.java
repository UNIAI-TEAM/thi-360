package vn.unicom.thi360.reporting.metric;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.metricfeed.spi.IssuedAttemptEvidence;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource.*;

/** Exact authorized-attempt evidence. No global coverage, backfill or FR-15 threshold is implied. */
@Component
@Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
public class OfficialGradeEvidence {
    public record Segment(String part, String section, UUID subject) {}
    public record Scale(UUID exam, int examVersion, String form, String scope, String part, UUID subject,
                 Set<Segment> issuedSegments, String method, BigDecimal rawMax, BigDecimal scaleMax) {}
    public record Question(int version, Optional<Outcome> outcome) {}
    public record Grade(UUID attemptId, UUID revisionId, long ordinal, Instant effectiveAt, BigDecimal raw,
                 BigDecimal display, Optional<Scale> reportedScale, Map<UUID,Question> questions) {}

    private final OfficialGradeSource source;

    private final IssuedAttemptEvidence issued;
    OfficialGradeEvidence(OfficialGradeSource source, IssuedAttemptEvidence issued) { this.source = source; this.issued = issued; }

    /** Reopening uses the saved identity, not a new call to at(). Dataset is supplied by the trusted import. */
    Optional<Grade> read(UUID authorizedAttempt, Optional<UUID> pinnedRevision, Instant asOf,
                         MetricEventConsumer.Dataset dataset) {
        return pinnedRevision.flatMap(id -> source.revision(id).filter(r -> id.equals(r.id())
                        && authorizedAttempt.equals(r.attemptId()) && !r.effectiveAt().isAfter(asOf)))
                .filter(this::matchesIssued).map(r -> project(r, dataset));
    }

    private boolean matchesIssued(Revision r) {
        var parent = issued.issued(r.attemptId()).orElse(null);
        if (parent == null || !r.attemptId().equals(parent.attemptId()) || !r.grantId().equals(parent.grantId())
                || !r.examId().equals(parent.examId()) || r.examVersion()!=parent.examVersion()) return false;
        var items = parent.items().stream().collect(Collectors.toMap(IssuedAttemptEvidence.Item::attemptItemId,i -> i));
        for (var grade : r.items()) {
            var i = items.remove(grade.itemId());
            if (i == null || !grade.questionId().equals(i.questionId()) || grade.questionVersion()!=i.questionVersion()
                    || !i.placement().equals(Optional.of(new IssuedAttemptEvidence.Placement(
                            grade.partId(),grade.partCode(),grade.sectionId(),grade.blockId())))) return false;
            var knowledge = grade.knowledge() instanceof Knowledge.Observed k
                    ? Optional.of(Set.copyOf(k.mapids())) : Optional.empty();
            if (!knowledge.equals(i.issuedMapids())) return false;
        }
        // EXAM intentionally omits unscored containers and out-of-scope items from its decision.
        return true;
    }

    /** Projects a committed official revision directly from the attempt module without re-querying. */
    public static Grade projectOfficial(Revision r) {
        return project(r, MetricEventConsumer.Dataset.OFFICIAL);
    }

    private static Grade project(Revision r, MetricEventConsumer.Dataset dataset) {
        var questions = new HashMap<UUID,Question>();
        for (Item i : r.items()) {
            var sample = new Question(i.questionVersion(), Optional.ofNullable(i.outcome()));
            questions.merge(i.questionId(), sample, (a,b) -> {
                if (a.version() != b.version()) throw new IllegalStateException("Conflicting issued question versions");
                return new Question(a.version(), a.outcome().equals(b.outcome()) ? a.outcome() : Optional.empty());
            });
        }
        Optional<Scale> scale = Optional.empty();
        if (dataset == MetricEventConsumer.Dataset.OFFICIAL && r.faultFlag() == null && !"FAULT_CLOSED".equals(r.endReason())
                && r.rawMax() != null && r.scaleMax() != null && r.scoringMethod() != null && !r.items().isEmpty()) {
            var segments = r.items().stream().map(i -> new Segment(i.partCode(), i.sectionId(), i.subjectId()))
                    .collect(Collectors.toUnmodifiableSet());
            scale = Optional.of(new Scale(r.examId(), r.examVersion(), r.examKind(), r.scope(), r.partCode(),
                    r.subjectId(), segments, r.scoringMethod(), r.rawMax().stripTrailingZeros(), r.scaleMax().stripTrailingZeros()));
        }
        return new Grade(r.attemptId(), r.id(), r.revision(), r.effectiveAt(), r.rawScore(), r.displayScore(), scale,
                Map.copyOf(questions));
    }
}
