package vn.unicom.thi360.identity.application.supportgroup;

import java.time.Instant;
import java.util.UUID;

public record SupportGroupRecord(
        UUID id,
        String nameVi,
        String nameEn,
        SupportGroupStatus status,
        boolean intake,
        int version,
        Instant createdAt,
        UUID createdBy,
        Instant updatedAt,
        UUID updatedBy) {

    public boolean isActive() {
        return status == SupportGroupStatus.ACTIVE;
    }
}
