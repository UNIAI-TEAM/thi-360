package vn.unicom.thi360.support.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.time.Instant;

class SupportSlaCalendarTest {
    @Test
    void technicalClockCountsWeekdaysAcrossWeekendAndPublicHoliday() {
        assertThat(SupportSlaCalendar.technicalDue(Instant.parse("2026-12-04T09:30:00Z")))
                .isEqualTo(Instant.parse("2026-12-09T05:00:00Z"));
        assertThat(SupportSlaCalendar.technicalDue(Instant.parse("2026-12-31T09:30:00Z")))
                .isEqualTo(Instant.parse("2027-01-05T05:00:00Z"));
    }
}
