package vn.unicom.thi360.attempt.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import vn.unicom.thi360.attempt.domain.grading.WorkingDayDeadline;

class WorkingDayDeadlineTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    static Stream<Arguments> deadlineCases() {
        return Stream.of(
                Arguments.of(
                        "Thursday 08:00 (2026-12-03) + 3 -> Tuesday 08:00 (2026-12-08)",
                        "2026-12-03T08:00:00+07:00",
                        3,
                        "2026-12-08T08:00:00+07:00"),
                Arguments.of(
                        "Saturday 10:00 + 3 -> Thursday 00:00",
                        "2026-12-05T10:00:00+07:00",
                        3,
                        "2026-12-10T00:00:00+07:00"),
                Arguments.of(
                        "Sunday 23:59:59 + 3 -> Thursday 00:00",
                        "2026-12-06T23:59:59+07:00",
                        3,
                        "2026-12-10T00:00:00+07:00"),
                Arguments.of(
                        "Monday 10:00 + 3 -> Thursday 10:00",
                        "2026-12-07T10:00:00+07:00",
                        3,
                        "2026-12-10T10:00:00+07:00"),
                Arguments.of(
                        "Friday 23:30 + 1 -> Monday 23:30",
                        "2026-12-04T23:30:00+07:00",
                        1,
                        "2026-12-07T23:30:00+07:00"),
                Arguments.of(
                        "Friday 00:00 + 1 -> Saturday 00:00 (24h of Friday complete)",
                        "2026-12-04T00:00:00+07:00",
                        1,
                        "2026-12-05T00:00:00+07:00"),
                Arguments.of(
                        "Friday 00:00:01 + 1 -> Monday 00:00:01 (remaining 1s spills into Monday)",
                        "2026-12-04T00:00:01+07:00",
                        1,
                        "2026-12-07T00:00:01+07:00"),
                Arguments.of(
                        "Friday 00:00 + 2 -> Tuesday 00:00",
                        "2026-12-04T00:00:00+07:00",
                        2,
                        "2026-12-08T00:00:00+07:00"),
                Arguments.of(
                        "Saturday 00:00 + 1 -> Tuesday 00:00",
                        "2026-12-05T00:00:00+07:00",
                        1,
                        "2026-12-08T00:00:00+07:00"),
                Arguments.of(
                        "Monday 00:00 + 5 -> Saturday 00:00 (120h of Mon-Fri complete)",
                        "2026-12-07T00:00:00+07:00",
                        5,
                        "2026-12-12T00:00:00+07:00"),
                Arguments.of(
                        "UTC Friday 18:00 (= VN Saturday 01:00) + 3 -> VN Thursday 00:00",
                        "2026-12-04T18:00:00Z",
                        3,
                        "2026-12-10T00:00:00+07:00"),
                Arguments.of(
                        "UTC Sunday 17:00 (= VN Monday 00:00) + 3 -> VN Thursday 00:00",
                        "2026-12-06T17:00:00Z",
                        3,
                        "2026-12-10T00:00:00+07:00"),
                Arguments.of(
                        "UTC Thursday 17:30 (= VN Friday 00:30) + 1 -> VN Monday 00:30",
                        "2026-12-03T17:30:00Z",
                        1,
                        "2026-12-07T00:30:00+07:00"),
                Arguments.of(
                        "Public holiday not excluded (2026-09-02 National Day) + 3",
                        "2026-09-01T09:00:00+07:00",
                        3,
                        "2026-09-04T09:00:00+07:00"),
                Arguments.of(
                        "Year boundary and Jan 1 not excluded: Thu 2026-12-31 08:00 + 3 -> Tue 2027-01-05 08:00",
                        "2026-12-31T08:00:00+07:00",
                        3,
                        "2027-01-05T08:00:00+07:00"),
                Arguments.of(
                        "Max configurable 30 working days (= 6 full calendar weeks)",
                        "2026-12-07T09:15:30.123Z",
                        30,
                        "2027-01-18T09:15:30.123Z"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("deadlineCases")
    void computesWorkingDayDeadline(String label, String startIso, int workingDays, String expectedIso) {
        Instant start = OffsetDateTime.parse(startIso).toInstant();
        Instant expected = OffsetDateTime.parse(expectedIso).toInstant();

        assertThat(WorkingDayDeadline.due(start, workingDays, VN)).isEqualTo(expected);
    }

    @Test
    void fridayMidnightPlusOneIsOverdueOnSaturday() {
        Instant start = OffsetDateTime.parse("2026-12-04T00:00:00+07:00").toInstant();
        Instant due = WorkingDayDeadline.due(start, 1, VN);

        Instant saturdayMidnight = OffsetDateTime.parse("2026-12-05T00:00:00+07:00").toInstant();
        Instant saturdayJustAfter = OffsetDateTime.parse("2026-12-05T00:00:01+07:00").toInstant();
        Instant saturdayTenAm = OffsetDateTime.parse("2026-12-05T10:00:00+07:00").toInstant();

        assertThat(due).isEqualTo(saturdayMidnight);
        assertThat(saturdayMidnight.isAfter(due)).isFalse();
        assertThat(saturdayJustAfter.isAfter(due)).isTrue();
        assertThat(saturdayTenAm.isAfter(due)).isTrue();
    }

    @Test
    void rejectsInvalidArguments() {
        Instant now = Instant.parse("2026-12-03T01:00:00Z");

        assertThatThrownBy(() -> WorkingDayDeadline.due(null, 3, VN))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> WorkingDayDeadline.due(now, 3, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> WorkingDayDeadline.due(now, 0, VN))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WorkingDayDeadline.due(now, -2, VN))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
