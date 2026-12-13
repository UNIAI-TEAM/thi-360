package vn.unicom.thi360.realtime.bus;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.ResourceRef;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.security.Realm;

@Component
public class SignalCodec {

    private static final String RESYNC_JSON = "{\"resync\":true}";

    private final ObjectMapper objectMapper;

    public SignalCodec(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public sealed interface BusMessage permits BusMessage.Resync, BusMessage.Delivered {
        record Resync() implements BusMessage {}

        record Delivered(Signal signal) implements BusMessage {}
    }

    public String encodeSignal(Signal signal) {
        Objects.requireNonNull(signal, "signal must not be null");
        ObjectNode node = objectMapper.createObjectNode();
        node.put("t", signal.topic().wireName());
        if (signal.key() != null) {
            node.put("k", signal.key());
        }
        switch (signal.audience()) {
            case Audience.Owner owner -> {
                node.put("o", owner.accountId().toString());
                node.put("r", owner.realm().name());
                writeResource(node, owner.resource());
            }
            case Audience.Staff staff -> {
                ArrayNode perms = node.putArray("p");
                for (String code : staff.anyOfPermissionCodes()) {
                    perms.add(code);
                }
                writeResource(node, staff.resource());
            }
        }
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to encode realtime signal", ex);
        }
    }

    public String encodeResync() {
        return RESYNC_JSON;
    }

    public Optional<BusMessage> decode(String json) {
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            if (!root.isObject()) {
                return Optional.empty();
            }
            if (root.path("resync").asBoolean(false)) {
                return Optional.of(new BusMessage.Resync());
            }
            Optional<Topic> topic = Topic.fromWireName(root.path("t").asText(null));
            if (topic.isEmpty()) {
                return Optional.empty();
            }
            String key = root.hasNonNull("k") ? root.get("k").asText() : null;
            ResourceRef resource = readResource(root.get("res"));
            Audience audience;
            if (root.hasNonNull("o")) {
                UUID accountId = UUID.fromString(root.get("o").asText());
                Realm realm = Realm.valueOf(root.path("r").asText("APP"));
                audience = new Audience.Owner(accountId, realm, resource);
            } else if (root.has("p") && root.get("p").isArray()) {
                Set<String> codes = new LinkedHashSet<>();
                for (JsonNode elem : root.get("p")) {
                    if (elem.isTextual() && !elem.asText().isBlank()) {
                        codes.add(elem.asText());
                    }
                }
                if (codes.isEmpty()) {
                    return Optional.empty();
                }
                audience = new Audience.Staff(codes, resource);
            } else {
                return Optional.empty();
            }
            return Optional.of(new BusMessage.Delivered(new Signal(topic.get(), key, audience)));
        } catch (RuntimeException | JsonProcessingException ex) {
            return Optional.empty();
        }
    }

    private static void writeResource(ObjectNode node, ResourceRef resource) {
        if (resource == null) {
            return;
        }
        ArrayNode res = node.putArray("res");
        res.add(resource.kind());
        res.add(resource.id());
    }

    private static ResourceRef readResource(JsonNode resNode) {
        if (resNode == null || !resNode.isArray() || resNode.size() != 2) {
            return null;
        }
        String kind = resNode.get(0).asText(null);
        String id = resNode.get(1).asText(null);
        if (kind == null || kind.isBlank() || id == null || id.isBlank()) {
            return null;
        }
        return new ResourceRef(kind, id);
    }
}
