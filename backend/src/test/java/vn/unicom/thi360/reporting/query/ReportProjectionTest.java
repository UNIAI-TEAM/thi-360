package vn.unicom.thi360.reporting.query;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.metricfeed.spi.AttemptLifecycleEvidence;
import vn.unicom.thi360.attempt.metricfeed.spi.AttemptLifecycleEvidence.ClosedAttempt;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource.*;
import vn.unicom.thi360.commerce.metricfeed.spi.GrantUsageEvidence;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.Channel;
import vn.unicom.thi360.reporting.metric.OfficialGradeEvidence.Scale;
import vn.unicom.thi360.reporting.metric.OfficialGradeEvidence.Segment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ReportProjectionTest {
    @Test void equalDescriptorsKeepDistinctSnapshotRefsWithoutIdentifiers() throws Exception {
        var exam = UUID.randomUUID();
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var first = new Scale(exam, 1, "F", "S", "P", a, Set.of(new Segment("P", "S", a)), "LINEAR", BigDecimal.TEN, BigDecimal.TEN);
        var second = new Scale(exam, 1, "F", "S", "P", b, Set.of(new Segment("P", "S", b)), "LINEAR", BigDecimal.TEN, BigDecimal.TEN);
        var buckets = new LinkedHashMap<Scale, Map<BigDecimal, Long>>();
        buckets.put(first, Map.of(BigDecimal.ZERO, 1L));
        buckets.put(second, Map.of(BigDecimal.TEN, 1L));

        var id = UUID.randomUUID();
        var measure = ReportLearning.projectScores(id, buckets);
        var bands = measure.distribution();
        assertEquals(ReportSnapshotReader.Availability.DATA, measure.availability());
        assertEquals(2, bands.size());
        assertNotNull(bands.getFirst().scaleRef());
        assertNotNull(bands.getLast().scaleRef());
        assertNotEquals(bands.getFirst().scaleRef(), bands.getLast().scaleRef());

        var json = new ObjectMapper().findAndRegisterModules();
        var wire = json.writeValueAsString(bands);
        for (var hidden : List.of(a.toString(), b.toString(), exam.toString())) {
            assertFalse(wire.contains(hidden));
        }

        // Different snapshot IDs get distinct opaque scaleRefs.
        var fresh = ReportLearning.projectScores(UUID.randomUUID(), buckets).distribution();
        assertTrue(fresh.stream().noneMatch(x -> bands.stream().anyMatch(y -> x.scaleRef().equals(y.scaleRef()))));

        // Unique descriptor omits scaleRef and preserves true zero.
        var single = ReportLearning.projectScores(id, Map.of(first, Map.of(BigDecimal.ZERO, 1L)));
        assertNull(single.distribution().getFirst().scaleRef());
        assertEquals(BigDecimal.ZERO, single.distribution().getFirst().buckets().getFirst().display());
    }

    @Test void directCaptureRequiresTerminalUseExcludesWholeExamOnSubjectFilterAndRejectsSellingDims() {
        var attempts = mock(AttemptLifecycleEvidence.class);
        var gradeSource = mock(OfficialGradeSource.class);
        var grants = mock(GrantUsageEvidence.class);
        var learning = new ReportLearning(Optional.of(attempts), Optional.of(gradeSource), Optional.of(grants));

        // 1. Selling dimensions return NOT_APPLICABLE without touching sources.
        var sellingFilter = new ReportFilter(MetricGroup.EXAM_LEARNING, LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 1),
                null, Channel.WEB, null, null, null, null, null);
        var sellingTotals = new HashMap<String, ReportSnapshotReader.Measure>();
        learning.capture(UUID.randomUUID(), sellingFilter, new HashMap<>(), sellingTotals);
        assertEquals(ReportSnapshotReader.Availability.NOT_APPLICABLE, sellingTotals.get("started").availability());
        assertEquals("UNSUPPORTED_SELLING_DIMENSION", sellingTotals.get("started").reason());
        verifyNoInteractions(attempts, gradeSource, grants);

        // 2. Closed attempt without terminal use is excluded; mixed-subject grade (subjectId=null) excluded on subject filter.
        var subjectId = UUID.randomUUID();
        var examId = UUID.randomUUID();
        var usedAttempt = UUID.randomUUID();
        var unconfirmedAttempt = UUID.randomUUID();
        var wholeExamAttempt = UUID.randomUUID();
        var asOf = Instant.parse("2026-02-01T12:00:00Z");

        var filter = new ReportFilter(MetricGroup.EXAM_LEARNING, LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28),
                null, null, null, null, null, null, new ReportFilter.Dimensions(examId, null, null, subjectId, null));
        when(attempts.summarizePeriod(any())).thenReturn(new AttemptLifecycleEvidence.PeriodSummary(
                3L,
                List.of(new ClosedAttempt(usedAttempt, true), new ClosedAttempt(unconfirmedAttempt, true)),
                1L,
                asOf));

        var item = new Item(UUID.randomUUID(), UUID.randomUUID(), 1, UUID.randomUUID(), "P1", "S1", "B1", subjectId,
                Outcome.CORRECT, BigDecimal.ONE, BigDecimal.ONE, new Knowledge.Observed(List.of()));
        var matchingRev = new Revision(UUID.randomUUID(), usedAttempt, 1, 2, null, true, Kind.AUTOMATIC, null,
                asOf.minusSeconds(10), examId, 1, "THPTQG", "SUBJECT", null, subjectId, UUID.randomUUID(),
                "RAW", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TEN, "SUBMITTED", null, List.of(item));
        var wholeExamRev = new Revision(UUID.randomUUID(), wholeExamAttempt, 1, 2, null, true, Kind.AUTOMATIC, null,
                asOf.minusSeconds(5), examId, 1, "HSA", "FULL", null, null, UUID.randomUUID(),
                "RAW", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TEN, "SUBMITTED", null, List.of(item));
        when(gradeSource.latestOfficialInPeriod(any())).thenReturn(List.of(matchingRev, wholeExamRev));
        when(grants.usedAttemptIds(any(), eq(asOf))).thenReturn(Set.of(usedAttempt, wholeExamAttempt));

        var cuts = new HashMap<String, ReportSnapshotReader.Cut>();
        var totals = new HashMap<String, ReportSnapshotReader.Measure>();
        learning.capture(UUID.randomUUID(), filter, cuts, totals);

        assertEquals(asOf, cuts.get("attempts").asOf());
        assertEquals(3L, totals.get("started").value());
        assertEquals(1L, totals.get("completed").value());
        assertEquals(1L, totals.get("awaitingGrade").value());
        assertEquals(1L, totals.get("technicalFailure").value());
        assertEquals(1, totals.get("scoreDistribution").distribution().size());
        assertEquals(1L, totals.get("scoreDistribution").distribution().getFirst().buckets().getFirst().attempts());
        assertEquals(ReportSnapshotReader.Availability.SOURCE_UNAVAILABLE, totals.get("knowledgeRate").availability());
        assertEquals("NO_PUBLISHED_RULE", totals.get("knowledgeRate").reason());
        assertEquals(1L, totals.get("knowledgeRate").observed().attempts());
        assertEquals(1L, totals.get("knowledgeRate").observed().questions());
        assertEquals(1L, totals.get("knowledgeRate").observed().outcomes().get("CORRECT"));
    }
}
