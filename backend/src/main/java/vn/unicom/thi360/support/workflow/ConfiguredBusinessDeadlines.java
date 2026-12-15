package vn.unicom.thi360.support.workflow;

import java.time.Duration;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.support.workflow.BusinessCalendarReader.CalendarYear;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines;

@Service
class ConfiguredBusinessDeadlines implements BusinessDeadlines {

    private final BusinessCalendarReader reader;

    ConfiguredBusinessDeadlines(BusinessCalendarReader reader) {
        this.reader = reader;
    }

    @Override
    public Result calculate(Rule rule, Milestone origin) {
        Objects.requireNonNull(origin);
        var start = origin.effectiveAt();
        var calendars = new TreeMap<Integer, CalendarRef>();
        // Read fresh from DB per calculate() invocation; only memoize within this single call.
        var loadedYears = new HashMap<Integer, Optional<CalendarYear>>();
        boolean hours = rule == Rule.VERIFIED_PAYMENT_48H_V1;
        int days =
                switch (rule) {
                    case VALID_EMAIL_3D_V1 -> 3;
                    case REFUND_APPROVED_7D_V1 -> 7;
                    case VERIFIED_PAYMENT_48H_V1 -> 0;
                };
        Duration remaining = Duration.ofHours(48);
        LocalDate first = start.atZone(SupportSlaCalendar.ZONE).toLocalDate();
        if (!hours) first = first.plusDays(1);
        for (LocalDate day = first; ; day = day.plusDays(1)) {
            var window = SupportSlaCalendar.window(start, day);
            if (window == null) continue;
            var yearOpt = loadedYears.computeIfAbsent(day.getYear(), reader::findYear);
            if (yearOpt.isEmpty()) return new MissingYear(rule, origin, day.getYear());
            var year = yearOpt.get();
            calendars.putIfAbsent(day.getYear(), new CalendarRef(year.versionRef(), year.source()));
            if (year.holidays().contains(day)) continue;
            if (!hours) {
                if (--days == 0) return new Known(rule, origin, window.close(), calendars);
            } else {
                if (remaining.compareTo(window.available()) <= 0)
                    return new Known(rule, origin, window.from().plus(remaining), calendars);
                remaining = remaining.minus(window.available());
            }
        }
    }
}
