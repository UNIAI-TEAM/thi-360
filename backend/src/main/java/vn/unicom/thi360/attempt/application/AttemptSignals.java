package vn.unicom.thi360.attempt.application;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;

@Component
public class AttemptSignals {

    private static final AttemptSignals NOOP = new AttemptSignals();

    @Autowired
    public AttemptSignals(RealtimePublisher realtimePublisher) {}

    private AttemptSignals() {}

    public static AttemptSignals noop() {
        return NOOP;
    }

    public void attemptChanged(UUID attemptId, UUID ownerId) {}

    public void learnerBell(UUID ownerId) {}

    public void gradingQueueChanged() {}
}
