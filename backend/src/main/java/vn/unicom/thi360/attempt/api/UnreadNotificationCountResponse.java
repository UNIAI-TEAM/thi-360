package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "UnreadNotificationCountResponse")
public record UnreadNotificationCountResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long count) {}
