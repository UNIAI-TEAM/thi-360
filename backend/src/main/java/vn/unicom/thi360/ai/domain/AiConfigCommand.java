package vn.unicom.thi360.ai.domain;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

public record AiConfigCommand(
        long version,
        boolean enabled,
        Map<ConnectionRole, ConnectionInput> connections) {

    public AiConfigCommand {
        if (connections == null || connections.isEmpty()) {
            connections = Map.of();
        } else {
            EnumMap<ConnectionRole, ConnectionInput> copy = new EnumMap<>(ConnectionRole.class);
            copy.putAll(connections);
            connections = Collections.unmodifiableMap(copy);
        }
    }
}
