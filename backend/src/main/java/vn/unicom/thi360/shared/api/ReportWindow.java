package vn.unicom.thi360.shared.api;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** Current reporting period plus the immediately preceding period, in Vietnamese civil days. */
public record ReportWindow(Instant from, Instant until) {
    public static ReportWindow ending(LocalDate end, int days) {
        if (days != 7 && days != 30) {
            throw new BusinessRuleException("INVALID_DATE_FILTER");
        }
        ZoneId zone = ZoneId.of("Asia/Ho_Chi_Minh");
        LocalDate exclusiveEnd = end.plusDays(1);
        return new ReportWindow(exclusiveEnd.minusDays(2L * days).atStartOfDay(zone).toInstant(),
                exclusiveEnd.atStartOfDay(zone).toInstant());
    }
}
