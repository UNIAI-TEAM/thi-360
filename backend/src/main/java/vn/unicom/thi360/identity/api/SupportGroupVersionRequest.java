package vn.unicom.thi360.identity.api;

import jakarta.validation.constraints.NotNull;

public record SupportGroupVersionRequest(
        @NotNull(message = "{support.group.api.version.required}") Integer version,
        String reason) {}
