package vn.unicom.thi360.identity.api;

import jakarta.validation.constraints.NotNull;

public record UpdateSupportGroupRequest(
        String nameVi,
        String nameEn,
        @NotNull(message = "{support.group.api.version.required}") Integer version) {}
