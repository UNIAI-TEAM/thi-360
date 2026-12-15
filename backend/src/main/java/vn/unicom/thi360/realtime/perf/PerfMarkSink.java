package vn.unicom.thi360.realtime.perf;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.RealtimeProperties;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.Signal;

@Component
public class PerfMarkSink {

    public static final String REDIS_KEY = "thi360:perf:marks";

    private static final Logger log = LoggerFactory.getLogger(PerfMarkSink.class);

    private final StringRedisTemplate redisTemplate;
    private final RealtimeProperties properties;
    private final ObjectMapper objectMapper;

    public PerfMarkSink(
            StringRedisTemplate redisTemplate,
            RealtimeProperties properties,
            ObjectMapper objectMapper) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public boolean isEnabled() {
        return properties.perfMarks().enabled();
    }

    public record Mark(Signal signal, Instant commitAt) {}

    public void recordBatch(List<Mark> marks) {
        if (!isEnabled() || marks == null || marks.isEmpty()) {
            return;
        }
        List<String> payloads = new ArrayList<>(marks.size());
        for (Mark mark : marks) {
            if (mark == null || mark.signal() == null || mark.commitAt() == null) {
                continue;
            }
            try {
                payloads.add(encodeMark(mark.signal(), mark.commitAt()));
            } catch (JsonProcessingException | RuntimeException ex) {
                log.atWarn().setCause(ex).log("Failed to encode realtime perf mark");
            }
        }
        if (payloads.isEmpty()) {
            return;
        }
        try {
            redisTemplate.opsForList().rightPushAll(REDIS_KEY, payloads);
        } catch (RuntimeException ex) {
            log.atWarn().setCause(ex).log("Failed to write realtime perf marks");
        }
    }

    private String encodeMark(Signal signal, Instant commitAt) throws JsonProcessingException {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("topic", signal.topic().wireName());
        node.put("matchKey", resolveMatchKey(signal));
        node.put("commitAt", commitAt.toEpochMilli());
        return objectMapper.writeValueAsString(node);
    }

    public static String resolveMatchKey(Signal signal) {
        if (signal.audience() instanceof Audience.Owner owner) {
            return owner.accountId().toString();
        }
        return signal.key() != null ? signal.key() : "";
    }
}
