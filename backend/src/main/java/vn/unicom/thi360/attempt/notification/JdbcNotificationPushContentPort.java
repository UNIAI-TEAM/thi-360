package vn.unicom.thi360.attempt.notification;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.attempt.spi.NotificationPushContentPort;
import vn.unicom.thi360.attempt.spi.PushContent;

@Service
public class JdbcNotificationPushContentPort implements NotificationPushContentPort {

    @Override
    public Map<UUID, PushContent> find(Collection<UUID> notificationIds) {
        return Map.of();
    }
}
