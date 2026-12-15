package vn.unicom.thi360.identity.api;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;

public record OpsScopeMutationRequest(
        @NotNull(message = "{support.group.api.kind.required}") OpsScopeKind kind,
        UUID groupId,
        MetricGroup metricGroup,
        String reason) {}
