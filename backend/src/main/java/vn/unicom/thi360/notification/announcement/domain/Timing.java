package vn.unicom.thi360.notification.announcement.domain;

import java.time.Instant;
import java.util.Objects;

public sealed interface Timing permits Timing.Now, Timing.Scheduled {

    record Now() implements Timing {
    }

    record Scheduled(Instant scheduledAt) implements Timing {
        public Scheduled {
            Objects.requireNonNull(scheduledAt, "scheduledAt must not be null");
        }
    }
}
