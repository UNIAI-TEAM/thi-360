package vn.unicom.thi360.ai.application.task;

import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;

@Component
public class AiSignals {

    private static final AiSignals NOOP = new AiSignals();

    @Autowired
    public AiSignals(RealtimePublisher realtimePublisher) {}

    private AiSignals() {}

    public static AiSignals noop() {
        return NOOP;
    }

    public void taskChanged(TaskFeature feature, UUID ownerId, Map<String, Object> subject) {}
}
