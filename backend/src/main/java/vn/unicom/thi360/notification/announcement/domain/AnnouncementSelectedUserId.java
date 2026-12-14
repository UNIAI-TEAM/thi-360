package vn.unicom.thi360.notification.announcement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Embeddable
public class AnnouncementSelectedUserId implements Serializable {

    @Column(name = "announcement_id", nullable = false)
    private UUID announcementId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    protected AnnouncementSelectedUserId() {
    }

    public AnnouncementSelectedUserId(UUID announcementId, UUID userId) {
        this.announcementId = Objects.requireNonNull(announcementId, "announcementId must not be null");
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
    }

    public UUID getAnnouncementId() {
        return announcementId;
    }

    public UUID getUserId() {
        return userId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof AnnouncementSelectedUserId that)) {
            return false;
        }
        return Objects.equals(announcementId, that.announcementId)
                && Objects.equals(userId, that.userId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(announcementId, userId);
    }
}
