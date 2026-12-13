package vn.unicom.thi360.notification.push.application;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.attempt.spi.InsertedNotification;
import vn.unicom.thi360.attempt.spi.StudentNotificationListener;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore;

@Component
@EnableConfigurationProperties(PushWorkerProperties.class)
public class PushJobEnqueuer implements StudentNotificationListener {

    private final PushDeviceDirectory pushDeviceDirectory;
    private final PushJobStore pushJobStore;
    private final PushWorkerProperties properties;
    private final Clock clock;

    public PushJobEnqueuer(
            PushDeviceDirectory pushDeviceDirectory,
            PushJobStore pushJobStore,
            PushWorkerProperties properties,
            Clock clock) {
        this.pushDeviceDirectory = Objects.requireNonNull(pushDeviceDirectory);
        this.pushJobStore = Objects.requireNonNull(pushJobStore);
        this.properties = Objects.requireNonNull(properties);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public void onInserted(List<InsertedNotification> rows) {
    }
}
