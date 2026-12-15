package vn.unicom.thi360.realtime.perf;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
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
        for (Mark mark : marks) {
            if (mark == null || mark.signal() == null || mark.commitAt() == null) {
                continue;
            }
            String matchKey = resolveMatchKey(mark.signal());
            ObjectNode node = objectMapper.createObjectNode();
            node.put("topic", mark.signal().topic().wireName());
            node.put("matchKey", matchKey);
            node.put("commitAt", mark.commitAt().toEpochMilli());
            try {
                String json = objectMapper.writeValueAsString(node);
                redisTemplate.opsForList().rightPush(REDIS_KEY, json);
            } catch (JsonProcessingException | RuntimeException ex) {
                log.atWarn().setCause(ex).log("Failed to write realtime perf mark");
            }
        }
    }

    public static String resolveMatchKey(Signal signal) {
        if (signal.audience() instanceof Audience.Owner owner) {
            return owner.accountId().toString();
        }
        return signal.key() != null ? signal.key() : "";
    }
}
