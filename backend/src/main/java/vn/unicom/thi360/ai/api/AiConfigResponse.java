package vn.unicom.thi360.ai.api;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.StoredAiConfig;

public record AiConfigResponse(
        long version,
        boolean enabled,
        UUID updatedBy,
        Instant updatedAt,
        Map<ConnectionRole, AiConnectionResponse> connections) {

    public static AiConfigResponse from(StoredAiConfig config) {
        Map<ConnectionRole, AiConnectionResponse> map = new LinkedHashMap<>();
        for (ConnectionRole role : ConnectionRole.values()) {
            map.put(role, AiConnectionResponse.from(config.connection(role)));
        }
        return new AiConfigResponse(
                config.version(),
                config.enabled(),
                config.updatedBy(),
                config.updatedAt(),
                map);
    }
}
