package vn.unicom.thi360.ai.api;

import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ConnectionInput;
import vn.unicom.thi360.ai.domain.ConnectionMode;
import vn.unicom.thi360.ai.domain.KeyInput;
import vn.unicom.thi360.ai.domain.ProviderKind;

public record ConnectionInputDto(
        boolean enabled,
        ConnectionMode mode,
        ProviderKind provider,
        ApiStyle apiStyle,
        String baseUrl,
        String apiKey,
        String model) {

    public ConnectionInput toDomain() {
        return new ConnectionInput(
                enabled,
                mode,
                provider,
                apiStyle,
                baseUrl,
                KeyInput.of(apiKey),
                model);
    }

    @Override
    public String toString() {
        return "ConnectionInputDto[enabled=" + enabled
                + ", mode=" + mode
                + ", provider=" + provider
                + ", apiStyle=" + apiStyle
                + ", baseUrl=" + baseUrl
                + ", apiKey=" + (apiKey == null || apiKey.isBlank() ? "<empty>" : "****")
                + ", model=" + model + "]";
    }
}
