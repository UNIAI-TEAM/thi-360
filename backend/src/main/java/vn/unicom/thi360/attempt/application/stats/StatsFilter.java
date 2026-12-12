package vn.unicom.thi360.attempt.application.stats;

import java.util.UUID;
import vn.unicom.thi360.attempt.application.AttemptDateFilter;
import vn.unicom.thi360.attempt.application.AttemptDateFilter.DateBound;

public record StatsFilter(
        DateBound from,
        DateBound to,
        String examKind,
        UUID examId,
        UUID graderId) {

    public static StatsFilter parse(
            String from,
            String to,
            String examKind,
            UUID examId,
            UUID graderId) {
        return new StatsFilter(
                AttemptDateFilter.parseBound(from, true),
                AttemptDateFilter.parseBound(to, false),
                normalizeBlank(examKind),
                examId,
                graderId);
    }

    public boolean hasAttemptFilter() {
        return examKind != null || examId != null;
    }

    public boolean hasDateFilter() {
        return from != null || to != null;
    }

    private static String normalizeBlank(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
