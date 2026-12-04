package vn.unicom.thi360.support.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

class SupportSlaCalendarTest {
    private final Map<Integer, SupportSlaCalendar.CalendarYear> holidays =
            Map.of(
                    2026, new SupportSlaCalendar.CalendarYear("fixture-v1", "test-2026", Set.of()),
                    2027,
                            new SupportSlaCalendar.CalendarYear(
                                    "fixture-v1",
                                    "test-2027",
                                    Set.of(LocalDate.parse("2027-01-01"))));

    @Test
    void technicalClockCountsWeekdaysAcrossWeekendAndPublicHoliday() {
        assertThat(SupportSlaCalendar.technicalDue(Instant.parse("2026-12-04T09:30:00Z")))
                .isEqualTo(Instant.parse("2026-12-09T05:00:00Z"));
        assertThat(SupportSlaCalendar.technicalDue(Instant.parse("2026-12-31T09:30:00Z")))
                .isEqualTo(Instant.parse("2027-01-05T05:00:00Z"));
    }

    @Test
    void fulfillmentRequiresEveryContributingCalendarYear() {
        var paid = Instant.parse("2026-12-31T09:30:00Z");
        assertThat(SupportSlaCalendar.fulfillmentDue(paid, holidays))
                .contains(Instant.parse("2027-01-08T10:00:00Z"));
        assertThat(SupportSlaCalendar.fulfillmentDue(paid, Map.of(2026, holidays.get(2026))))
                .isEmpty();
    }

    @Test
    void responseAndCreditCountTheNextWorkingDayAsOne() {
        assertThat(
                        SupportSlaCalendar.workingDaysAfter(
                                Instant.parse("2026-12-10T03:00:00Z"), 3, holidays))
                .contains(Instant.parse("2026-12-15T10:30:00Z"));
        assertThat(
                        SupportSlaCalendar.workingDaysAfter(
                                Instant.parse("2026-12-15T05:00:00Z"), 7, holidays))
                .contains(Instant.parse("2026-12-24T10:30:00Z"));
    }
}
