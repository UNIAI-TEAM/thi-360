package vn.unicom.thi360.ai.domain;

import java.time.Instant;
import java.util.List;

public record StoredConnection(
        ConnectionRole role,
        boolean enabled,
        ConnectionMode mode,
        ProviderKind provider,
        ApiStyle apiStyle,
        String baseUrl,
        String keyEnc,
        String keyLast4,
        String model,
        List<String> models,
        Instant modelsLoadedAt) {

    public StoredConnection {
        models = models == null ? List.of() : List.copyOf(models);
    }

    public boolean hasKey() {
        return keyEnc != null && !keyEnc.isBlank();
    }

    public static StoredConnection defaultFor(ConnectionRole role) {
        ConnectionMode defaultMode = role == ConnectionRole.MAIN ? ConnectionMode.OWN : ConnectionMode.SHARED;
        return new StoredConnection(role, false, defaultMode, null, null, null, null, null, null, List.of(), null);
    }

    @Override
    public String toString() {
        return "StoredConnection[role=" + role
                + ", enabled=" + enabled
                + ", mode=" + mode
                + ", provider=" + provider
                + ", apiStyle=" + apiStyle
                + ", baseUrl=" + baseUrl
                + ", hasKey=" + hasKey()
                + ", keyLast4=" + keyLast4
                + ", model=" + model + "]";
    }
}
