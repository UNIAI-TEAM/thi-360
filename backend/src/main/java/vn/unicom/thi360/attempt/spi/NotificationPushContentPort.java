package vn.unicom.thi360.attempt.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

public interface NotificationPushContentPort {

    Map<UUID, PushContent> find(Collection<UUID> notificationIds);
}
