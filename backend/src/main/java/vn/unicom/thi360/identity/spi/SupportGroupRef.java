package vn.unicom.thi360.identity.spi;

import java.util.UUID;

public record SupportGroupRef(UUID id, String nameVi, String nameEn, boolean active, boolean intake) {}
