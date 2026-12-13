package vn.unicom.thi360.identity.push.api;

import io.swagger.v3.oas.annotations.media.Schema;

public record RegisterPushDeviceRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", description = "Số thứ tự lệnh ghi theo bản cài")
        Long sequence,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"IOS", "ANDROID"})
        String platform,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1, maxLength = 4096)
        String token,
        @Schema(nullable = true, allowableValues = {"development", "production"})
        String apnsEnvironment,
        @Schema(nullable = true, maxLength = 32)
        String appVersion,
        @Schema(nullable = true, allowableValues = {"vi", "en"})
        String appLocale
) {
    @Override
    public String toString() {
        return "RegisterPushDeviceRequest[sequence=" + sequence
                + ", platform=" + platform
                + ", token=[REDACTED]"
                + ", apnsEnvironment=" + apnsEnvironment
                + ", appVersion=" + appVersion
                + ", appLocale=" + appLocale + "]";
    }
}
