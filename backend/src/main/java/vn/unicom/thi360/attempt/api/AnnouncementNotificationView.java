package vn.unicom.thi360.attempt.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(name = "AnnouncementNotificationView")
public record AnnouncementNotificationView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"ANNOUNCEMENT"})
        String kind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String body,
        @Schema(nullable = true) NotificationLinkView link,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
        @Schema(nullable = true) Instant readAt)
        implements StudentNotificationView {

    @Schema(name = "AnnouncementNotificationLink")
    public record NotificationLinkView(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"EXAM", "BUNDLE"})
            String type,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code) {}
}
