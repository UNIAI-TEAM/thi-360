package vn.unicom.thi360.attempt.notification;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.attempt.spi.AnnouncementContent;
import vn.unicom.thi360.attempt.spi.AnnouncementNotificationSink;

@Service
public class JdbcAnnouncementNotificationSink implements AnnouncementNotificationSink {

    @Override
    public Map<UUID, UUID> insert(UUID announcementId, AnnouncementContent content, List<UUID> userIds) {
        return Map.of();
    }
}
