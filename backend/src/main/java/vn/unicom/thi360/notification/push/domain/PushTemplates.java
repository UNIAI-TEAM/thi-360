package vn.unicom.thi360.notification.push.domain;

import vn.unicom.thi360.attempt.spi.PushContent;

public final class PushTemplates {

    public record RenderedPush(String kind, String title, String body) {}

    private PushTemplates() {}

    public static RenderedPush render(String kind, String locale, String examName) {
        return new RenderedPush(kind == null ? "" : kind, "", examName == null ? "" : examName);
    }

    public static RenderedPush render(PushContent content, String locale) {
        return switch (content) {
            case PushContent.SystemPush system -> render(system.kind(), locale, system.examName());
            case PushContent.AnnouncementPush ann -> new RenderedPush("ANNOUNCEMENT", ann.title(), ann.body());
        };
    }
}
