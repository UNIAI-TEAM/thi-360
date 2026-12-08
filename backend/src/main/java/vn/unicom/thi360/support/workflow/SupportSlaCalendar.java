package vn.unicom.thi360.support.workflow;

import java.time.*;

final class SupportSlaCalendar {
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalTime OPEN = LocalTime.of(8, 0), CLOSE = LocalTime.of(17, 30);

    record Window(Instant from, Instant close) {
        Duration available() {
            return Duration.between(from, close);
        }
    }

    static Window window(Instant start, LocalDate day) {
        if (day.getDayOfWeek().getValue() > 5) return null;
        var end = day.atTime(CLOSE).atZone(ZONE).toInstant();
        if (!start.isBefore(end)) return null;
        var open = day.atTime(OPEN).atZone(ZONE).toInstant();
        return new Window(start.isAfter(open) ? start : open, end);
    }

    static Instant technicalDue(Instant received) {
        return workingHours(received, 24);
    }

    private static Instant workingHours(Instant start, int hours) {
        var remaining = Duration.ofHours(hours);
        for (LocalDate day = start.atZone(ZONE).toLocalDate(); ; day = day.plusDays(1)) {
            if (weekend(day)) continue;
            Instant end = at(day, CLOSE);
            if (!start.isBefore(end)) continue;
            Instant open = at(day, OPEN);
            Instant from = start.isAfter(open) ? start : open;
            Duration available = Duration.between(from, end);
            if (remaining.compareTo(available) <= 0) return from.plus(remaining);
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
