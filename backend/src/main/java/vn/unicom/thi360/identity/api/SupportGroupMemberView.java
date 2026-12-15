package vn.unicom.thi360.identity.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

public record SupportGroupMemberView(
        UUID userId,
        String displayName,
        String username,
        @JsonInclude(JsonInclude.Include.NON_NULL) String emailMasked,
        boolean active) {}
