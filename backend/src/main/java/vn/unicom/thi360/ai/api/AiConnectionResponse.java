package vn.unicom.thi360.ai.api;

import java.time.Instant;
import java.util.List;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ConnectionMode;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.StoredConnection;

public record AiConnectionResponse(
        ConnectionRole role,
        boolean enabled,
        ConnectionMode mode,
        ProviderKind provider,
        ApiStyle apiStyle,
        String baseUrl,
        boolean hasKey,
        String keyLast4,
        String model,
        List<String> models,
        Instant modelsLoadedAt) {

    public static AiConnectionResponse from(StoredConnection conn) {
        return new AiConnectionResponse(
                conn.role(),
                conn.enabled(),
                conn.mode(),
                conn.provider(),
                conn.apiStyle(),
                conn.baseUrl(),
                conn.hasKey(),
                conn.keyLast4(),
                conn.model(),
                conn.models(),
                conn.modelsLoadedAt());
    }
}
