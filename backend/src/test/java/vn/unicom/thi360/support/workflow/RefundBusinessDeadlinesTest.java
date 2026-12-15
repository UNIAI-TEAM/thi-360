package vn.unicom.thi360.support.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.web.AppMessages;
import vn.unicom.thi360.support.workflow.BusinessCalendarDtos.SaveRequest;
import vn.unicom.thi360.support.workflow.BusinessCalendarDtos.YearSummary;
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

    @Test
    void overviewAndCalculateFollowVietnamMidnightYearBoundary() {
        var repo = mock(JdbcBusinessCalendarRepository.class);
        when(repo.listYearSummaries()).thenReturn(List.of(
                new YearSummary(2026, "TB-SYNTH-2026", 0, 1, Instant.parse("2026-06-01T00:00:00Z"), "admin")));
        var currentUser = mock(CurrentUserProvider.class);
        var audit = mock(AuditRecorder.class);
        var messages = mock(AppMessages.class);

        var beforeMidnight = new BusinessCalendarService(
                repo, currentUser, audit, Clock.fixed(Instant.parse("2026-12-31T16:59:59Z"), ZoneOffset.UTC), messages)
                .overview();
        assertThat(beforeMidnight.currentYear()).isEqualTo(2026);
        assertThat(beforeMidnight.nextYear()).isEqualTo(2027);
        assertThat(beforeMidnight.currentYearConfigured()).isTrue();
        assertThat(beforeMidnight.nextYearConfigured()).isFalse();

        var atMidnight = new BusinessCalendarService(
                repo, currentUser, audit, Clock.fixed(Instant.parse("2026-12-31T17:00:00Z"), ZoneOffset.UTC), messages)
                .overview();
        assertThat(atMidnight.currentYear()).isEqualTo(2027);
        assertThat(atMidnight.nextYear()).isEqualTo(2028);
        assertThat(atMidnight.currentYearConfigured()).isFalse();
        assertThat(atMidnight.nextYearConfigured()).isFalse();

        var emptyCalendars = Map.of(
                2026, new CalendarYear(2026, 1, "TB-SYNTH-2026", Set.of()),
                2027, new CalendarYear(2027, 1, "TB-SYNTH-2027", Set.of()));
        var deadlines = new ConfiguredBusinessDeadlines(y -> Optional.ofNullable(emptyCalendars.get(y)));

        var beforeDue = (Known) deadlines.calculate(
                Rule.VALID_EMAIL_3D_V1,
                new Milestone(UUID.randomUUID(), Instant.parse("2026-12-31T16:59:59Z")));
        assertThat(beforeDue.dueAt()).isEqualTo(Instant.parse("2027-01-05T10:30:00Z"));

        var atDue = (Known) deadlines.calculate(
                Rule.VALID_EMAIL_3D_V1,
                new Milestone(UUID.randomUUID(), Instant.parse("2026-12-31T17:00:00Z")));
        assertThat(atDue.dueAt()).isEqualTo(Instant.parse("2027-01-06T10:30:00Z"));
    }

    @Test
    void saveYearMapsUniqueViolation23505OnConcurrentInsertToVersionConflict() {
        var repo = mock(JdbcBusinessCalendarRepository.class);
        when(repo.lockYearForUpdate(2034)).thenReturn(Optional.empty());
        when(repo.insertYear(anyInt(), anyString(), anyList(), any(), any(), any(), any()))
                .thenThrow(new DataIntegrityViolationException("duplicate year", new SQLException("dup", "23505")));
        var currentUser = mock(CurrentUserProvider.class);
        when(currentUser.getCurrentUser()).thenReturn(Optional.empty());
        var service = new BusinessCalendarService(
                repo,
                currentUser,
                mock(AuditRecorder.class),
                Clock.fixed(Instant.parse("2026-06-15T00:00:00Z"), ZoneOffset.UTC),
                mock(AppMessages.class));

        assertThatThrownBy(() -> service.saveYear(2034, new SaveRequest("TB-SYNTH-2034", List.of(), 0)))
                .isInstanceOf(ConflictException.class)
                .satisfies(ex -> assertThat(((ConflictException) ex).getCode()).isEqualTo("VERSION_CONFLICT"));
    }
}
