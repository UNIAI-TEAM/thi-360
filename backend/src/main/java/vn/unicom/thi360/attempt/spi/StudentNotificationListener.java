package vn.unicom.thi360.attempt.spi;

import java.util.List;

public interface StudentNotificationListener {

    void onInserted(List<InsertedNotification> rows);
}
