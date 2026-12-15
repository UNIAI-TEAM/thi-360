package vn.unicom.thi360.identity.api;

import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;

public record OpsScopeView(
        UUID userId,
        boolean targetActive,
        boolean targetDeleted,
        List<UserSupportGroupItem> supportGroups,
        List<MetricGroup> metricGroups,
        List<MetricGroup> manageableMetricGroups,
        boolean canGrantSupportGroup,
        boolean canRevokeSupportGroup,
        boolean canGrantMetricGroup,
        boolean canRevokeMetricGroup) {

    public record UserSupportGroupItem(
            UUID id,
            String nameVi,
            String nameEn,
            boolean active,
            boolean intake,
            boolean canRevoke) {}
}
