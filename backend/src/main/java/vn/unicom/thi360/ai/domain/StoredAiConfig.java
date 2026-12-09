package vn.unicom.thi360.ai.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

public record StoredAiConfig(
        long version,
        boolean enabled,
        UUID updatedBy,
        Instant updatedAt,
        Map<ConnectionRole, StoredConnection> connections) {

    public StoredAiConfig {
        EnumMap<ConnectionRole, StoredConnection> copy = new EnumMap<>(ConnectionRole.class);
        for (ConnectionRole role : ConnectionRole.values()) {
            StoredConnection existing = connections == null ? null : connections.get(role);
            copy.put(role, existing != null ? existing : StoredConnection.defaultFor(role));
        }
        connections = Collections.unmodifiableMap(copy);
    }

    public StoredConnection connection(ConnectionRole role) {
        return connections.get(role);
    }

    public static StoredAiConfig empty() {
        return new StoredAiConfig(0L, false, null, Instant.EPOCH, Map.of());
    }
}
