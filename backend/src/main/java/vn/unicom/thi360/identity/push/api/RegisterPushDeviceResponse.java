package vn.unicom.thi360.identity.push.api;

import io.swagger.v3.oas.annotations.media.Schema;

public record RegisterPushDeviceResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1")
        int registrationVersion
) {}
