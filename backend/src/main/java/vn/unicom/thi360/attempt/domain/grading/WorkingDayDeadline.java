package vn.unicom.thi360.attempt.domain.grading;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;

public final class WorkingDayDeadline {

    private WorkingDayDeadline() {}

    public static Instant due(Instant start, int workingDays, ZoneId zone) {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(zone, "zone");
        if (workingDays <= 0) {
            throw new IllegalArgumentException("workingDays must be positive");
        }

        ZonedDateTime cursor = start.atZone(zone);
        DayOfWeek day = cursor.getDayOfWeek();
        if (day == DayOfWeek.SATURDAY) {
            cursor = cursor.toLocalDate().plusDays(2).atStartOfDay(zone);
        } else if (day == DayOfWeek.SUNDAY) {
            cursor = cursor.toLocalDate().plusDays(1).atStartOfDay(zone);
        }

        int weekdayIndex = cursor.getDayOfWeek().getValue() - 1;
        LocalTime time = cursor.toLocalTime();
        if (time.equals(LocalTime.MIDNIGHT)) {
            long lastWeekdayOffset = (long) weekdayIndex + workingDays - 1;
            long weeks = lastWeekdayOffset / 5;
            int lastWeekdayIndex = (int) (lastWeekdayOffset % 5);
            long calendarDaysToLastWorkingDay = weeks * 7 + (lastWeekdayIndex - weekdayIndex);
            LocalDate dueDate = cursor.toLocalDate().plusDays(calendarDaysToLastWorkingDay + 1);
            return dueDate.atStartOfDay(zone).toInstant();
        }

        long totalWeekdays = (long) weekdayIndex + workingDays;
        long weeks = totalWeekdays / 5;
        int targetWeekdayIndex = (int) (totalWeekdays % 5);
        long calendarDaysToAdd = weeks * 7 + (targetWeekdayIndex - weekdayIndex);

        LocalDate targetDate = cursor.toLocalDate().plusDays(calendarDaysToAdd);
        return ZonedDateTime.of(targetDate, time, zone).toInstant();
    }
}
