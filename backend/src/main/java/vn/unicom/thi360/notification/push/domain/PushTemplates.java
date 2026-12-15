package vn.unicom.thi360.notification.push.domain;

import java.util.Locale;
import java.util.Objects;
import vn.unicom.thi360.attempt.spi.PushContent;

public final class PushTemplates {

    public record RenderedPush(String kind, String title, String body) {}

    private PushTemplates() {}

    public static RenderedPush render(String kind, String locale, String examName) {
        Objects.requireNonNull(kind, "kind must not be null");
        boolean english = isEnglish(locale);
        String body = examName == null ? "" : examName;
        String title = switch (kind) {
            case "ESSAY_GRADED" -> english ? "Essay scored" : "Đã có điểm bài tự luận";
            case "ESSAY_REGRADED" -> english ? "Essay score updated" : "Điểm bài tự luận đã được cập nhật";
            // Both appeal outcomes intentionally share the same lock-screen title so results are not leaked.
            case "APPEAL_APPROVED", "APPEAL_REJECTED" ->
                english ? "Appeal result ready" : "Phúc khảo đã có kết quả";
            default -> throw new IllegalArgumentException("Unsupported system push notification kind: " + kind);
        };
        return new RenderedPush(kind, title, body);
    }

    public static RenderedPush render(PushContent content, String locale) {
        Objects.requireNonNull(content, "content must not be null");
        return switch (content) {
            case PushContent.SystemPush system -> render(system.kind(), locale, system.examName());
            case PushContent.AnnouncementPush ann -> new RenderedPush("ANNOUNCEMENT", ann.title(), ann.body());
        };
    }

    private static boolean isEnglish(String locale) {
        if (locale == null || locale.isBlank()) {
            return false;
        }
        String normalized = locale.strip().toLowerCase(Locale.ROOT);
        return normalized.equals("en") || normalized.startsWith("en-") || normalized.startsWith("en_");
    }
}
