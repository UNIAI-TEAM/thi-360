package vn.unicom.thi360.notification.push.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.attempt.spi.InsertedNotification;
import vn.unicom.thi360.attempt.spi.StudentNotificationListener;
import vn.unicom.thi360.identity.spi.Delivery;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.identity.spi.PushTarget;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore.NewPushJob;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.push.PushChannel;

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
        if (rows == null || rows.isEmpty()) {
            return;
        }
        Set<UUID> userIds = new LinkedHashSet<>(rows.size());
        for (InsertedNotification row : rows) {
            if (row != null) {
                userIds.add(row.userId());
            }
        }
        if (userIds.isEmpty()) {
            return;
        }

        List<PushTarget> targets = pushDeviceDirectory.activeTargets(userIds);
        if (targets.isEmpty()) {
            return;
        }

        Map<UUID, List<PushTarget>> targetsByUser = new LinkedHashMap<>();
        for (PushTarget target : targets) {
            targetsByUser.computeIfAbsent(target.userId(), ignored -> new ArrayList<>()).add(target);
        }

        Instant createdAt = clock.instant();
        Instant deadlineAt = createdAt.plus(properties.jobTtl());
        List<NewPushJob> jobs = new ArrayList<>(targets.size());
        for (InsertedNotification row : rows) {
            if (row == null) {
                continue;
            }
            List<PushTarget> userTargets = targetsByUser.get(row.userId());
            if (userTargets == null || userTargets.isEmpty()) {
                continue;
            }
            for (PushTarget target : userTargets) {
                jobs.add(new NewPushJob(
                        Ids.newId(),
                        row.notificationId(),
                        row.userId(),
                        row.announcementId(),
                        target.registrationId(),
                        target.registrationVersion(),
                        toChannelPlatform(target.platform()),
                        createdAt,
                        deadlineAt,
                        createdAt));
            }
        }
        if (!jobs.isEmpty()) {
            pushJobStore.insertBatch(jobs);
        }
    }

    private static PushChannel.Platform toChannelPlatform(Delivery.Platform platform) {
        return switch (platform) {
            case IOS -> PushChannel.Platform.IOS;
            case ANDROID -> PushChannel.Platform.ANDROID;
        };
    }
}
