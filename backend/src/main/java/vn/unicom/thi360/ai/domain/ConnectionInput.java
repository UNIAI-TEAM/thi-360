package vn.unicom.thi360.ai.domain;

public record ConnectionInput(
        boolean enabled,
        ConnectionMode mode,
        ProviderKind provider,
        ApiStyle apiStyle,
        String baseUrl,
        KeyInput key,
        String model) {

    public ConnectionInput {
        key = key == null ? new KeyInput.Keep() : key;
    }
}
