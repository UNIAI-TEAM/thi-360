package vn.unicom.thi360.support.workflow;

import java.time.*;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

final class SupportSlaCalendar {
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalTime OPEN = LocalTime.of(8, 0), CLOSE = LocalTime.of(17, 30);

    record CalendarYear(String version, String source, Set<LocalDate> holidays) {
        CalendarYear {
            if (version == null || version.isBlank() || source == null || source.isBlank())
                throw new IllegalArgumentException("Calendar source and version required");
            holidays = Set.copyOf(holidays);
        }
    }

    static Instant technicalDue(Instant received) {
        return workingHours(received, 24, Map.of(), false).orElseThrow();
    }

    static Optional<Instant> fulfillmentDue(Instant payment, Map<Integer, CalendarYear> calendar) {
        return workingHours(payment, 48, calendar, true);
    }

    static Optional<Instant> workingDaysAfter(
            Instant origin, int days, Map<Integer, CalendarYear> calendar) {
        if (days <= 0) throw new IllegalArgumentException("Positive day count required");
        LocalDate day = origin.atZone(ZONE).toLocalDate();
        while (days > 0) {
            day = day.plusDays(1);
            if (weekend(day)) continue;
            var year = calendar.get(day.getYear());
            if (year == null) return Optional.empty();
            if (!year.holidays().contains(day)) days--;
        }
        return Optional.of(at(day, CLOSE));
    }

    private static Optional<Instant> workingHours(
            Instant start,
            int hours,
            Map<Integer, CalendarYear> calendar,
            boolean excludeHolidays) {
        var remaining = Duration.ofHours(hours);
        for (LocalDate day = start.atZone(ZONE).toLocalDate(); ; day = day.plusDays(1)) {
            if (weekend(day)) continue;
            Instant end = at(day, CLOSE);
            if (!start.isBefore(end)) continue;
            if (excludeHolidays) {
                var year = calendar.get(day.getYear());
                if (year == null) return Optional.empty();
                if (year.holidays().contains(day)) continue;
            }
            Instant open = at(day, OPEN);
            Instant from = start.isAfter(open) ? start : open;
            Duration available = Duration.between(from, end);
            if (remaining.compareTo(available) <= 0) return Optional.of(from.plus(remaining));
            remaining = remaining.minus(available);
        }
    }

    private static boolean weekend(LocalDate day) {
        return day.getDayOfWeek().getValue() >= 6;
    }

    private static Instant at(LocalDate day, LocalTime time) {
        return day.atTime(time).atZone(ZONE).toInstant();
    }

    private SupportSlaCalendar() {}
}
