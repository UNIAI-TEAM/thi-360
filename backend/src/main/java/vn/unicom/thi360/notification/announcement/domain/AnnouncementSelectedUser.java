package vn.unicom.thi360.notification.announcement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "announcement_selected_user", schema = "notification")
public class AnnouncementSelectedUser {

    @EmbeddedId
    private AnnouncementSelectedUserId id;

    @Column(name = "position", nullable = false)
    private short position;

    protected AnnouncementSelectedUser() {
    }

    public AnnouncementSelectedUser(UUID announcementId, UUID userId, short position) {
        this.id = new AnnouncementSelectedUserId(announcementId, userId);
        this.position = position;
    }

    public AnnouncementSelectedUserId getId() {
        return id;
    }

    public UUID getAnnouncementId() {
        return id.getAnnouncementId();
    }

    public UUID getUserId() {
        return id.getUserId();
    }

    public short getPosition() {
        return position;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof AnnouncementSelectedUser that)) {
            return false;
        }
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}
