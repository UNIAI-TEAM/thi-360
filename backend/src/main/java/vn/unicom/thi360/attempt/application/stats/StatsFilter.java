package vn.unicom.thi360.attempt.application.stats;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import vn.unicom.thi360.shared.api.BusinessRuleException;

public record StatsFilter(
        DateBound from,
        DateBound to,
        String examKind,
        UUID examId,
        UUID graderId) {

    public static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public record DateBound(Instant instant, boolean exclusive) {}

    public static StatsFilter parse(
            String from,
            String to,
            String examKind,
            UUID examId,
            UUID graderId) {
        return new StatsFilter(
                parseBound(from, true),
                parseBound(to, false),
                normalizeBlank(examKind),
                examId,
                graderId);
    }

    public boolean hasAttemptFilter() {
        return examKind != null || examId != null;
    }

    private static DateBound parseBound(String raw, boolean startOfDay) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        try {
            return new DateBound(OffsetDateTime.parse(trimmed).toInstant(), false);
        } catch (DateTimeParseException ignored) {
            try {
                LocalDate date = LocalDate.parse(trimmed);
                if (startOfDay) {
                    return new DateBound(date.atStartOfDay(VN_ZONE).toInstant(), false);
                }
                return new DateBound(date.plusDays(1).atStartOfDay(VN_ZONE).toInstant(), true);
            } catch (DateTimeParseException ex) {
                throw new BusinessRuleException("INVALID_DATE_FILTER", null);
            }
        }
    }

    private static String normalizeBlank(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
