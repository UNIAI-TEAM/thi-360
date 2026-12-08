package vn.unicom.thi360.reporting.metric;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.metricfeed.spi.IssuedAttemptEvidence;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource.*;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;

class OfficialGradeEvidenceTest {
    @Test
    void savedDecisionsKeepTrueZeroSeparateScalesAndReadOnlyTheirPinnedRevision() {
        var spi = mock(OfficialGradeSource.class);
        var issued = mock(IssuedAttemptEvidence.class);
        var reader = new OfficialGradeEvidence(spi,issued);
        Instant at = Instant.parse("2026-12-03T00:00:00Z"), later = at.plusSeconds(60);
        UUID attempt = UUID.randomUUID(), second = UUID.randomUUID();
        UUID exam = UUID.randomUUID(), grant = UUID.randomUUID(), subject = UUID.randomUUID(), part = UUID.randomUUID();
        UUID map1 = UUID.randomUUID(), map2 = UUID.randomUUID();
        var item = new Item(UUID.randomUUID(),UUID.randomUUID(),1,part,"A","S","B",subject,Outcome.WRONG,
                BigDecimal.ZERO,BigDecimal.ONE,new Knowledge.Observed(List.of(map1,map2)));
        var zero = new Revision(UUID.randomUUID(),attempt,1,7,null,true,Kind.AUTOMATIC,null,at,exam,2,"FORM","FULL",
                null,subject,grant,"SCALED",BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ONE,BigDecimal.TEN,
                "SUBMITTED",null,List.of(item));
        var correct = new Item(item.itemId(),item.questionId(),1,part,"A","S","B",subject,Outcome.CORRECT,
                BigDecimal.ONE,BigDecimal.ONE,item.knowledge());
        var corrected = new Revision(UUID.randomUUID(),attempt,2,12,zero.id(),false,Kind.CORRECTION,UUID.randomUUID(),
                later,exam,2,"FORM","FULL",null,subject,grant,"SCALED",BigDecimal.ONE,BigDecimal.TEN,BigDecimal.ONE,
                BigDecimal.TEN,"SUBMITTED",null,List.of(correct));
        var alternate = new Revision(UUID.randomUUID(),second,1,5,null,true,Kind.AUTOMATIC,null,at,exam,2,"FORM","FULL",
                null,subject,grant,"SCALED",BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ONE,new BigDecimal("100"),
                "TIME_UP",null,List.of(item));
        for (var r : List.of(zero,corrected,alternate)) { witness(issued,r); when(spi.revision(r.id())).thenReturn(Optional.of(r)); }
        var saved = reader.read(attempt,Optional.of(zero.id()),at,Dataset.OFFICIAL).orElseThrow();
        var other = reader.read(second,Optional.of(alternate.id()),at,Dataset.OFFICIAL).orElseThrow();
        assertEquals(0,saved.display().signum());
        assertEquals(0,other.display().signum());
        assertNotEquals(saved.reportedScale().orElseThrow(),other.reportedScale().orElseThrow());
        assertEquals(Optional.of(Outcome.WRONG),saved.questions().get(item.questionId()).outcome());
        var next = reader.read(attempt,Optional.of(corrected.id()),later,Dataset.OFFICIAL).orElseThrow();
        assertEquals(Optional.of(Outcome.CORRECT),next.questions().get(item.questionId()).outcome());
        assertEquals(later,next.effectiveAt());
        assertTrue(reader.read(attempt,Optional.of(corrected.id()),at,Dataset.OFFICIAL).isEmpty());
        assertTrue(reader.read(second,Optional.of(zero.id()),at,Dataset.OFFICIAL).isEmpty());
        assertTrue(reader.read(attempt,Optional.of(zero.id()),at,Dataset.TEST).orElseThrow().reportedScale().isEmpty());
        when(issued.issued(attempt)).thenReturn(Optional.empty());
        assertTrue(reader.read(attempt,Optional.of(zero.id()),at,Dataset.OFFICIAL).isEmpty());
        witness(issued,zero);
        when(spi.revision(zero.id())).thenReturn(Optional.empty());
        assertTrue(reader.read(attempt,Optional.of(zero.id()),at,Dataset.OFFICIAL).isEmpty());
    }
    @Test
    void zeroRemainsZeroAndReopenReadsOnlyThePinnedDecision() {
        var spi = mock(OfficialGradeSource.class);
        var issued = mock(IssuedAttemptEvidence.class);
        var reader = new OfficialGradeEvidence(spi,issued);
        Instant time = Instant.parse("2026-12-03T00:00:00Z");
        UUID attempt = UUID.randomUUID(), id = UUID.randomUUID(), exam = UUID.randomUUID(), q = UUID.randomUUID();
        UUID m1 = UUID.randomUUID(), m2 = UUID.randomUUID(), part = UUID.randomUUID(), subject = UUID.randomUUID();
        var known = new Item(UUID.randomUUID(),q,2,part,"P","S","B",subject,Outcome.WRONG,BigDecimal.ZERO,
                BigDecimal.ONE,new Knowledge.Observed(List.of(m1,m2)));
        var empty = new Item(UUID.randomUUID(),UUID.randomUUID(),1,part,"P","S","B",subject,Outcome.BLANK,
                BigDecimal.ZERO,BigDecimal.ONE,new Knowledge.Observed(List.of()));
        var unknown = new Item(UUID.randomUUID(),UUID.randomUUID(),1,part,"P","S","B",subject,null,null,
                BigDecimal.ONE,new Knowledge.Unobserved());
        var revision = new Revision(id,attempt,1,30,null,true,Kind.AUTOMATIC,null,time,exam,2,"SYN","FULL",
                null,subject,UUID.randomUUID(),"RAW",BigDecimal.ZERO,BigDecimal.ZERO,new BigDecimal("3.0"),
                BigDecimal.TEN,"SUBMITTED",null,List.of(known,empty,unknown));
        witness(issued,revision);
        when(spi.revision(id)).thenReturn(Optional.of(revision));
        var pinned = Optional.of(id);
        var g = reader.read(attempt,pinned,time,Dataset.OFFICIAL).orElseThrow();
        assertEquals(0,g.display().signum());
        assertTrue(g.reportedScale().isPresent());
        assertEquals(3,g.questions().size());
        assertEquals(Optional.of(Outcome.WRONG),g.questions().get(q).outcome());
        assertEquals(Optional.of(Outcome.BLANK),g.questions().get(empty.questionId()).outcome());
        assertTrue(g.questions().get(unknown.questionId()).outcome().isEmpty());
        assertTrue(reader.read(attempt,pinned,time,Dataset.PREVIEW).orElseThrow().reportedScale().isEmpty());
        assertTrue(reader.read(attempt,pinned,time.minusNanos(1),Dataset.OFFICIAL).isEmpty());
        assertTrue(reader.read(UUID.randomUUID(),pinned,time,Dataset.OFFICIAL).isEmpty());
        assertTrue(reader.read(attempt,Optional.empty(),time,Dataset.OFFICIAL).isEmpty());
    }
    private void witness(IssuedAttemptEvidence source, Revision r) {
        var items=r.items().stream().map(i -> new IssuedAttemptEvidence.Item(i.itemId(),i.questionId(),i.questionVersion(),
                Optional.of(new IssuedAttemptEvidence.Placement(i.partId(),i.partCode(),i.sectionId(),i.blockId())),
                i.knowledge() instanceof Knowledge.Observed k ? Optional.of(Set.copyOf(k.mapids())) : Optional.empty())).toList();
        when(source.issued(r.attemptId())).thenReturn(Optional.of(
                new IssuedAttemptEvidence.Issued(r.attemptId(),r.grantId(),r.examId(),r.examVersion(),items)));
    }
}
