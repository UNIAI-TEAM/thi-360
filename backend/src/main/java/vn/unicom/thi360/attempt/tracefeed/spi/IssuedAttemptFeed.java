package vn.unicom.thi360.attempt.tracefeed.spi;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Issued records only; absence establishes neither a complete graph nor an official score history. */
public interface IssuedAttemptFeed {
    record IssuedExam(UUID attemptId, UUID grantId, UUID examId, int examVersionNo) {}
    record IssuedItem(UUID itemId, UUID questionId, int questionVersionNo, String partCode, String sectionId,
            String blockId, String confirmedOptionCode) {}
    record Part(UUID id, String state, boolean confirmed) {}

    Optional<IssuedExam> exam(UUID attemptId);
    Optional<UUID> adjustment(UUID originalAttempt, UUID compensationGrant);
    List<Part> parts(UUID attemptId, boolean optionalOnly, UUID afterId, int limit);
    List<IssuedItem> items(UUID attemptId, UUID partId, UUID afterItemId, int size);
    record IssuedKnowledge(boolean observed, List<UUID> ids) {}
    Optional<IssuedKnowledge> knowledge(UUID attempt, UUID item, UUID question, long version, UUID after, int size);
}
