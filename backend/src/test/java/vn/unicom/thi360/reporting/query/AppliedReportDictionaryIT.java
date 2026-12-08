package vn.unicom.thi360.reporting.query;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup.*;

class AppliedReportDictionaryIT {
    @Test void grantsLimitDefinitionsBeforeReturningThem() {
        var all = ReportDictionary.forGroups(Set.of(COMMERCE, EXAM_LEARNING, AI, SUPPORT));
        assertEquals(8, all.stream().map(ReportDictionary.Definition::family).distinct().count());
        assertTrue(ReportDictionary.forGroups(Set.of(AI)).stream().allMatch(d -> d.group() == AI));
        assertTrue(ReportDictionary.forGroups(Set.of()).isEmpty());
        var score = all.stream().filter(d -> d.key().equals("scoreDistribution")).findFirst().orElseThrow();
        assertEquals("gradedAttemptsOnSameScale", score.denominator());
    }

    @Test void appliedDaysAreHalfOpenInVietnam() {
        var f = new ReportFilter(COMMERCE, LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-03"),
                "Asia/Ho_Chi_Minh", null, null, null, null, null, null);
        assertEquals(Instant.parse("2026-11-30T17:00:00Z"), f.start());
        assertEquals(Instant.parse("2026-12-03T17:00:00Z"), f.until());
    }
}
