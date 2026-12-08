package vn.unicom.thi360.questionbank.tracefeed.spi;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Versioned question tags. They do not identify a selected solver MAPID. */
public interface QuestionTagsFeed {
    record Tag(UUID itemId, boolean primary) {}
    Optional<List<Tag>> tags(UUID questionId, int issuedVersion);
}
