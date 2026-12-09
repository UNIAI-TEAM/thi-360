package vn.unicom.thi360.attempt.analysis.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;

public enum AnalysisRange {
    D30(30),
    D90(90),
    ALL(null);

    public static final ZoneId ANALYSIS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final Integer days;

    AnalysisRange(Integer days) {
        this.days = days;
    }

    /** Inclusive lower bound at 00:00 Asia/Ho_Chi_Minh of the first day in range, or null for ALL. */
    public Instant fromInstant(Instant now) {
        if (days == null) {
            return null;
        }
        LocalDate today = now.atZone(ANALYSIS_ZONE).toLocalDate();
        return today.minusDays(days - 1L).atStartOfDay(ANALYSIS_ZONE).toInstant();
    }

    public static AnalysisRange parseOrDefault(String raw) {
        if (raw == null || raw.isBlank()) {
            return D90;
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "D30" -> D30;
            case "D90" -> D90;
            case "ALL" -> ALL;
            default -> throw new IllegalArgumentException("Unsupported range: " + raw);
        };
    }
}
