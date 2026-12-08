package vn.unicom.thi360.support.workflow;

import org.springframework.stereotype.Service;

import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines;

import java.time.*;
import java.util.*;

@Service
class ConfiguredBusinessDeadlines implements BusinessDeadlines {
    private final BusinessCalendarSettings settings;

    ConfiguredBusinessDeadlines(BusinessCalendarSettings settings) {
        this.settings = settings;
    }

    public Result calculate(Rule rule, Milestone origin) {
        Objects.requireNonNull(origin);
        var start = origin.effectiveAt();
        var calendars = new TreeMap<Integer, CalendarRef>();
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
            var year = settings.years().get(day.getYear());
            if (year == null) return new MissingYear(rule, origin, day.getYear());
            calendars.putIfAbsent(day.getYear(), new CalendarRef(year.version(), year.source()));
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
