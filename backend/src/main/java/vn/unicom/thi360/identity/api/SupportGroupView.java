package vn.unicom.thi360.identity.api;

import java.util.UUID;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupStatus;

public record SupportGroupView(
        UUID id,
        String nameVi,
        String nameEn,
        SupportGroupStatus status,
        boolean intake,
        long activeMemberCount,
        int version,
        boolean canManageMembers) {}
