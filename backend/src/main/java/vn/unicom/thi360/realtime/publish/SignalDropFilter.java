package vn.unicom.thi360.realtime.publish;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.testapi.TestApiPaths;

@Component
@Profile(TestApiPaths.E2E_PROFILE)
public class SignalDropFilter {

    private final ConcurrentHashMap<Topic, AtomicInteger> remainingDrops = new ConcurrentHashMap<>();

    public int dropNext(Topic topic, int count) {
        Objects.requireNonNull(topic, "topic must not be null");
        int normalized = Math.max(0, count);
        remainingDrops.computeIfAbsent(topic, ignored -> new AtomicInteger()).set(normalized);
        return normalized;
    }

    public boolean shouldDrop(Topic topic) {
        if (topic == null) {
            return false;
        }
        AtomicInteger counter = remainingDrops.get(topic);
        if (counter == null) {
            return false;
        }
        while (true) {
            int current = counter.get();
            if (current <= 0) {
                return false;
            }
            if (counter.compareAndSet(current, current - 1)) {
                return true;
            }
        }
    }

    public int remaining(Topic topic) {
        if (topic == null) {
            return 0;
        }
        AtomicInteger counter = remainingDrops.get(topic);
        return counter == null ? 0 : Math.max(0, counter.get());
    }
}
