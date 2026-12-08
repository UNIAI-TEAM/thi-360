package vn.unicom.thi360.support.intake.spi;

import java.util.UUID;

/** FILE/FLOW invoke these inside their authorized source transaction. */
public interface SupportCaseChanges {
    record CaseVersion(UUID ownerId, UUID queueId, long version, boolean resolved) {}

    CaseVersion lock(UUID ticketId);

    void startOrTransfer(UUID ticketId, long expectedVersion, UUID queueId);

    void resolve(
            UUID ticketId, long expectedVersion, UUID actorId, String key, String publicConclusion);

    void hideMessage(UUID ticketId, UUID messageId);

    void eraseMessage(UUID ticketId, UUID messageId);
}
