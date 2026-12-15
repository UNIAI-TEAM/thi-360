package vn.unicom.thi360.support.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.support.workflow.BusinessCalendarReader.CalendarYear;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines.*;

class RefundBusinessDeadlinesTest {
    private final Map<Integer, CalendarYear> holidays =
            Map.of(
                    2026, new CalendarYear(2026, 1, "test-2026", Set.of()),
                    2027,
                            new CalendarYear(
                                    2027,
                                    1,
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
        var origin = new Milestone(UUID.randomUUID(), paid);
        var known =
                (Known)
                        new ConfiguredBusinessDeadlines(year -> Optional.ofNullable(holidays.get(year)))
                                .calculate(Rule.VERIFIED_PAYMENT_48H_V1, origin);
        assertThat(known.dueAt()).isEqualTo(Instant.parse("2027-01-08T10:00:00Z"));
        assertThat(known.origin()).isEqualTo(origin);
        assertThat(known.calendars())
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of(
                                2026,
                                new CalendarRef("v1", "test-2026"),
                                2027,
                                new CalendarRef("v1", "test-2027")));
        var only2026 = Map.of(2026, holidays.get(2026));
        assertThat(
                        new ConfiguredBusinessDeadlines(year -> Optional.ofNullable(only2026.get(year)))
                                .calculate(Rule.VERIFIED_PAYMENT_48H_V1, origin))
                .isEqualTo(new MissingYear(Rule.VERIFIED_PAYMENT_48H_V1, origin, 2027));
    }

    @Test
    void responseAndCreditCountTheNextWorkingDayAsOne() {
        var deadlines = new ConfiguredBusinessDeadlines(year -> Optional.ofNullable(holidays.get(year)));
        var email = new Milestone(UUID.randomUUID(), Instant.parse("2026-12-10T03:00:00Z"));
        var approved = new Milestone(UUID.randomUUID(), Instant.parse("2026-12-15T05:00:00Z"));
        assertThat(((Known) deadlines.calculate(Rule.VALID_EMAIL_3D_V1, email)).dueAt())
                .isEqualTo(Instant.parse("2026-12-15T10:30:00Z"));
        assertThat(((Known) deadlines.calculate(Rule.REFUND_APPROVED_7D_V1, approved)).dueAt())
                .isEqualTo(Instant.parse("2026-12-24T10:30:00Z"));
    }
}
