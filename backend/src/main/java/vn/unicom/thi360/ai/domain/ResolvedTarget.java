package vn.unicom.thi360.ai.domain;

import java.net.URI;

public record ResolvedTarget(
        ProviderKind kind,
        ApiStyle style,
        URI baseUrl,
        SecretKey key,
        String model) {

    @Override
    public String toString() {
        return "ResolvedTarget[kind=" + kind
                + ", style=" + style
                + ", baseUrl=" + baseUrl
                + ", key=****, model=" + model + "]";
    }
}
