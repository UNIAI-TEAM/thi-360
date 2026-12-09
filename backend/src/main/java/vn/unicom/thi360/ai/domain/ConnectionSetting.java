package vn.unicom.thi360.ai.domain;

import java.net.URI;

public sealed interface ConnectionSetting permits ConnectionSetting.Own, ConnectionSetting.Shared {

    String model();

    record Own(ProviderKind kind, ApiStyle style, URI baseUrl, KeyRef key, String model)
            implements ConnectionSetting {
    }

    record Shared(String model) implements ConnectionSetting {
    }
}
