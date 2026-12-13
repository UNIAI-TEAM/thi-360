package vn.unicom.thi360.notification.announcement.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.commerce.spi.SaleProduct;
import vn.unicom.thi360.notification.announcement.domain.AnnouncementStatus;
import vn.unicom.thi360.notification.announcement.domain.Audience;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
import vn.unicom.thi360.notification.announcement.domain.Timing;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;

@Repository
public class AnnouncementJdbcRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public AnnouncementJdbcRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    public record LockedAnnouncement(
            UUID id,
            String title,
            String body,
            SaleProduct.Type linkProductType,
            UUID linkProductId,
            String linkProductCode,
            String linkProductName,
            AudienceType audienceType,
            SaleProduct.Type audienceProductType,
            UUID audienceProductId,
            TimingMode timingMode,
            Instant scheduledAt,
            AnnouncementStatus status,
            int version,
            Instant startedAt
    ) {
    }

    public record PushDeliveryStats(
            int notificationsCreated,
            int accepted,
            int pending,
            int failed,
            int recipientsWithoutDevice
    ) {
    }

    public Optional<LockedAnnouncement> lockForUpdate(UUID id) {
        return Optional.empty();
    }

    public int updateScheduled(
            UUID id,
            int expectedVersion,
            String title,
            String body,
            SaleProduct link,
            Audience audience,
            Timing timing,
            int estimatedCount,
            UUID updatedBy,
            Instant now) {
        return 0;
    }

    public int cancelScheduled(UUID id, int expectedVersion, UUID cancelledBy, Instant now) {
        return 0;
    }

    public void replaceSelectedUsers(UUID announcementId, List<UUID> userIds) {
    }

    public List<UUID> findSelectedUserIds(UUID announcementId) {
        return List.of();
    }

    public PushDeliveryStats loadPushStats(UUID announcementId) {
        return new PushDeliveryStats(0, 0, 0, 0, 0);
    }
}
