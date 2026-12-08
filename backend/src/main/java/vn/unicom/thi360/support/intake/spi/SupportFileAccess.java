package vn.unicom.thi360.support.intake.spi;

import java.util.Optional;
import java.util.UUID;

public interface SupportFileAccess {
    record Context(
            UUID ownerId, UUID authorId, UUID ticketId, String messageKey, boolean internal) {}

    /**
     * Called in the message transaction. Rejects an unavailable upload or a different owner/intent.
     */
    void bind(Context context, UUID messageId, UUID fileId);

    record VisibleFile(
            @jakarta.validation.constraints.NotNull UUID id,
            @jakarta.validation.constraints.NotBlank String name) {}

    Optional<VisibleFile> read(UUID viewerId, UUID ticketId, UUID messageId, UUID fileId);
}
