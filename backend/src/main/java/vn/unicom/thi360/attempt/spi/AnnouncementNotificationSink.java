package vn.unicom.thi360.attempt.spi;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface AnnouncementNotificationSink {

    Map<UUID, UUID> insert(UUID announcementId, AnnouncementContent content, List<UUID> userIds);
}
