package vn.unicom.thi360.reporting.query;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.attempt.metricfeed.spi.AttemptLifecycleEvidence;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource.Outcome;
import vn.unicom.thi360.commerce.metricfeed.spi.GrantUsageEvidence;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.reporting.metric.OfficialGradeEvidence;
import vn.unicom.thi360.reporting.metric.OfficialGradeEvidence.Scale;
import static vn.unicom.thi360.reporting.query.ReportSnapshotReader.*;

/** Direct period capture for EXAM_LEARNING from attempt and commerce SPIs. Public summaries never expose IDs. */
@Component
final class ReportLearning {
    private static final List<String> LEARNING_KEYS = List.of(
            "started", "completed", "technicalFailure", "awaitingGrade", "scoreDistribution", "knowledgeRate");
    private static final ObjectMapper SCALE_ENCODING = new ObjectMapper();

    private final Optional<AttemptLifecycleEvidence> attempts;
    private final Optional<OfficialGradeSource> gradeSource;
    private final Optional<GrantUsageEvidence> grants;

    ReportLearning(Optional<AttemptLifecycleEvidence> attempts, Optional<OfficialGradeSource> gradeSource,
            Optional<GrantUsageEvidence> grants) {
        this.attempts = attempts;
        this.gradeSource = gradeSource;
        this.grants = grants;
    }

    void capture(UUID snapshot, ReportFilter f, Map<String, Cut> cuts, Map<String, Measure> totals) {
        if (f.group() != MetricGroup.EXAM_LEARNING) {
            return;
        }
        if (f.platform() != null || f.product() != null || f.voucherId() != null) {
            var unsupported = new Measure(Availability.NOT_APPLICABLE, null, "UNSUPPORTED_SELLING_DIMENSION");
            for (var key : LEARNING_KEYS) {
                totals.put(key, unsupported);
            }
            return;
        }
        if (attempts.isEmpty() || gradeSource.isEmpty() || grants.isEmpty()) {
            return;
        }

        var d = f.dimensions();
        UUID examId = d == null ? null : d.examId();
        UUID productVersionId = d == null ? null : d.productVersionId();
        String form = d == null ? null : d.form();
        UUID subjectId = d == null ? null : d.subjectId();
        String status = d == null ? null : d.status();

        var lifecycle = attempts.get().summarizePeriod(new AttemptLifecycleEvidence.PeriodFilter(
                f.start(), f.until(), examId, productVersionId, form, subjectId, status));
        var asOf = lifecycle.asOf();
        cuts.put("attempts", new Cut(asOf, null));

        var revisions = gradeSource.get().latestOfficialInPeriod(new OfficialGradeSource.PeriodFilter(
                f.start(), f.until(), asOf, examId, productVersionId, form, subjectId, status));

        var candidateAttempts = new LinkedHashSet<UUID>();
        for (var closed : lifecycle.witnessedClosed()) {
            candidateAttempts.add(closed.attemptId());
        }
        for (var rev : revisions) {
            candidateAttempts.add(rev.attemptId());
        }
        Set<UUID> usedAttempts = grants.get().usedAttemptIds(candidateAttempts, asOf);

        long completed = 0;
        long awaitingGrade = 0;
        for (var closed : lifecycle.witnessedClosed()) {
            if (!usedAttempts.contains(closed.attemptId())) {
                continue;
            }
            completed++;
            if (closed.awaitingGrade()) {
                awaitingGrade++;
            }
        }

        totals.put("started", countMeasure(lifecycle.started()));
        totals.put("completed", countMeasure(completed));
        totals.put("technicalFailure", countMeasure(lifecycle.technicalFailure()));
        totals.put("awaitingGrade", countMeasure(awaitingGrade));

        var buckets = new LinkedHashMap<Scale, Map<BigDecimal, Long>>();
        var outcomes = new EnumMap<Outcome, Long>(Outcome.class);
        long questions = 0;
        long ungraded = 0;
        long sampledAttempts = 0;

        for (var rev : revisions) {
            if (!usedAttempts.contains(rev.attemptId())) {
                continue;
            }
            var grade = OfficialGradeEvidence.projectOfficial(rev);
            if (grade.reportedScale().isEmpty() || grade.display() == null) {
                continue;
            }
            var scale = grade.reportedScale().get();
            // A whole-attempt grade cannot supply a subject subtotal on a mixed-subject exam.
            if ((subjectId != null && !subjectId.equals(scale.subject()))
                    || (examId != null && !examId.equals(scale.exam()))) {
                continue;
            }
            buckets.computeIfAbsent(scale, k -> new TreeMap<>())
                    .merge(grade.display().stripTrailingZeros(), 1L, Long::sum);
            if (!grade.questions().isEmpty()) {
                sampledAttempts++;
            }
            for (var q : grade.questions().values()) {
                questions++;
                if (q.outcome().isPresent()) {
                    outcomes.merge(q.outcome().get(), 1L, Long::sum);
                } else {
                    ungraded++;
                }
            }
        }

        totals.put("scoreDistribution", projectScores(snapshot, buckets));
        var outcomeMap = new TreeMap<String, Long>();
        outcomes.forEach((k, v) -> outcomeMap.put(k.name(), v));
        var observed = new ObservedSample(questions, sampledAttempts, ungraded, Map.copyOf(outcomeMap));
        totals.put("knowledgeRate", new Measure(Availability.SOURCE_UNAVAILABLE, null, "NO_PUBLISHED_RULE", null, observed));
    }

    private static Measure countMeasure(long count) {
        return new Measure(count == 0 ? Availability.CONFIRMED_ZERO : Availability.DATA, count, "AT_ATTEMPT_CUT");
    }

    static Measure projectScores(UUID snapshot, Map<Scale, Map<BigDecimal, Long>> buckets) {
        var duplicates = new HashMap<List<?>, Integer>();
        for (var scale : buckets.keySet()) {
            duplicates.merge(descriptor(scale), 1, Integer::sum);
        }
        var bands = buckets.entrySet().stream()
                .map(e -> new ScoreBand(
                        e.getKey().method(),
                        decimal(e.getKey().rawMax()),
                        decimal(e.getKey().scaleMax()),
                        duplicates.get(descriptor(e.getKey())) > 1 ? scaleRef(snapshot, e.getKey()) : null,
                        e.getValue().entrySet().stream()
                                .map(b -> new ScoreBucket(decimal(b.getKey()), b.getValue()))
                                .sorted(Comparator.comparing(ScoreBucket::display))
                                .toList()))
                .sorted(Comparator.comparing(ScoreBand::method)
                        .thenComparing(ScoreBand::rawMax)
                        .thenComparing(ScoreBand::scaleMax)
                        .thenComparing(ScoreBand::scaleRef, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
        var state = bands.isEmpty() ? Availability.CONFIRMED_ZERO : Availability.DATA;
        return new Measure(state, null, "AT_ATTEMPT_CUT", bands, null);
    }

    private static BigDecimal decimal(BigDecimal n) {
        return new BigDecimal(n.stripTrailingZeros().toPlainString());
    }

    private static List<?> descriptor(Scale s) {
        return List.of(s.method(), decimal(s.rawMax()), decimal(s.scaleMax()));
    }

    // Only an opaque digest crosses the DTO boundary; bound to this snapshot without leaking raw UUIDs.
    private static String scaleRef(UUID snapshot, Scale s) {
        try {
            var segments = new ArrayList<String>();
            for (var seg : s.issuedSegments()) {
                segments.add(SCALE_ENCODING.writeValueAsString(Arrays.asList(seg.part(), seg.section(), seg.subject())));
            }
            Collections.sort(segments);
            var identity = Arrays.asList("report-score-scale-v1", snapshot, s.exam(), s.examVersion(), s.form(),
                    s.scope(), s.part(), s.subject(), segments, s.method(), s.rawMax().toString(), s.scaleMax().toString());
            var digest = MessageDigest.getInstance("SHA-256").digest(SCALE_ENCODING.writeValueAsBytes(identity));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException | JsonProcessingException invalid) {
            throw new IllegalStateException("Failed to encode scale ref", invalid);
        }
    }
}
