package vn.unicom.thi360.support.intake;

import java.util.Locale;
import java.util.UUID;
import vn.unicom.thi360.identity.spi.UserDirectory.UserDetailSummary;
import vn.unicom.thi360.identity.spi.UserDirectory.UserSummary;

/** Helpers for human-readable support desk fields (summary truncation, masked email, display names). */
public final class SupportDisplay {
    public static final int QUEUE_SUMMARY_MAX_CHARS = 140;

    private SupportDisplay() {}

    public static String queueShortCode(UUID queueId) {
        if (queueId == null) {
            return null;
        }
        return "NH-" + queueId.toString().substring(0, 6).toUpperCase(Locale.ROOT);
    }

    public static String truncateSummary(String raw, int maxCodePoints) {
        if (raw == null || maxCodePoints < 2) {
            return null;
        }
        String collapsed = raw.strip().replaceAll("\\s+", " ");
        if (collapsed.isBlank()) {
            return null;
        }
        if (collapsed.codePointCount(0, collapsed.length()) <= maxCodePoints) {
            return collapsed;
        }
        int end = collapsed.offsetByCodePoints(0, maxCodePoints - 1);
        return collapsed.substring(0, end).stripTrailing() + "…";
    }

    public static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        String trimmed = email.strip();
        int at = trimmed.indexOf('@');
        if (at <= 0 || at == trimmed.length() - 1) {
            return null;
        }
        String local = trimmed.substring(0, at);
        String domain = trimmed.substring(at + 1);
        if (local.length() <= 1) {
            return "*@" + domain;
        }
        if (local.length() == 2) {
            return local.charAt(0) + "*@" + domain;
        }
        int keep = local.length() <= 4 ? 1 : 2;
        return local.substring(0, keep) + "***@" + domain;
    }

    public static String safeUsername(String username) {
        if (username == null || username.isBlank()) {
            return null;
        }
        String trimmed = username.strip();
        if (trimmed.contains("@")) {
            return maskEmail(trimmed);
        }
        return trimmed;
    }

    public static String displayName(UserDetailSummary detail) {
        if (detail == null) {
            return null;
        }
        if (detail.fullName() != null && !detail.fullName().isBlank()) {
            return detail.fullName().strip();
        }
        return safeUsername(detail.username());
    }

    public static String displayName(UserSummary summary) {
        if (summary == null) {
            return null;
        }
        if (summary.fullName() != null && !summary.fullName().isBlank()) {
            return summary.fullName().strip();
        }
        return safeUsername(summary.username());
    }
}
