package vn.unicom.thi360.attempt.api;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(
        name = "StudentNotificationView",
        discriminatorProperty = "kind",
        discriminatorMapping = {
            @DiscriminatorMapping(value = "ESSAY_GRADED", schema = SystemNotificationView.class),
            @DiscriminatorMapping(value = "ESSAY_REGRADED", schema = SystemNotificationView.class),
            @DiscriminatorMapping(value = "APPEAL_APPROVED", schema = SystemNotificationView.class),
            @DiscriminatorMapping(value = "APPEAL_REJECTED", schema = SystemNotificationView.class),
            @DiscriminatorMapping(value = "ANNOUNCEMENT", schema = AnnouncementNotificationView.class)
        })
@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "kind",
        visible = true)
@JsonSubTypes({
    @JsonSubTypes.Type(value = SystemNotificationView.class, name = "ESSAY_GRADED"),
    @JsonSubTypes.Type(value = SystemNotificationView.class, name = "ESSAY_REGRADED"),
    @JsonSubTypes.Type(value = SystemNotificationView.class, name = "APPEAL_APPROVED"),
    @JsonSubTypes.Type(value = SystemNotificationView.class, name = "APPEAL_REJECTED"),
    @JsonSubTypes.Type(value = AnnouncementNotificationView.class, name = "ANNOUNCEMENT")
})
public sealed interface StudentNotificationView
        permits SystemNotificationView, AnnouncementNotificationView {

    UUID id();

    String kind();

    Instant createdAt();

    Instant readAt();
}
