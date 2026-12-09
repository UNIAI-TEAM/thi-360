package vn.unicom.thi360.ai.api;

import jakarta.validation.constraints.NotNull;
import java.util.EnumMap;
import java.util.Map;
import vn.unicom.thi360.ai.domain.AiConfigCommand;
import vn.unicom.thi360.ai.domain.ConnectionInput;
import vn.unicom.thi360.ai.domain.ConnectionRole;

public record UpdateAiConfigRequest(
        @NotNull Long version,
        boolean enabled,
        Map<ConnectionRole, ConnectionInputDto> connections) {

    public AiConfigCommand toCommand() {
        Map<ConnectionRole, ConnectionInput> map = new EnumMap<>(ConnectionRole.class);
        if (connections != null) {
            for (Map.Entry<ConnectionRole, ConnectionInputDto> entry : connections.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    map.put(entry.getKey(), entry.getValue().toDomain());
                }
            }
        }
        return new AiConfigCommand(version, enabled, map);
    }
}
