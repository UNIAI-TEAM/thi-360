package vn.unicom.thi360.notification.announcement.dispatch;

import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class AnnouncementDispatcher {

    public int startDue() {
        return 0;
    }

    public boolean deliverBatch(UUID announcementId) {
        return false;
    }

    public boolean runOnce() {
        return false;
    }
}
