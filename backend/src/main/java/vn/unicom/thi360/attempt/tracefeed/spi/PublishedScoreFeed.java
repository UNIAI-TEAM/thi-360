package vn.unicom.thi360.attempt.tracefeed.spi;

import java.time.Instant;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** A committed publication proves one version transition, not the current score or complete history. */
public interface PublishedScoreFeed {
    record Revision(UUID publicationId, UUID attemptId, long baseVersion, long resultVersion, Instant publishedAt) {}

    Optional<Revision> publication(UUID attemptId, UUID publicationId);
    Optional<Revision> previous(UUID attemptId, long resultVersion);
    Optional<Revision> next(UUID attemptId, long baseVersion);

    /** One observed official decision; first observed need not mean original issuance. */
    record Official(UUID id, UUID attemptId, long ordinal, long attemptVersion, UUID previousId,
            boolean initialIssuance, Instant effectiveAt, BigDecimal raw, BigDecimal displayed,
            BigDecimal rawMaximum, BigDecimal scaleMaximum) {}

    record IssuedLeaf(UUID itemId, UUID questionId, int questionVersion, UUID partId,
            Optional<List<UUID>> issuedMapIds) {
        public IssuedLeaf {
            issuedMapIds = issuedMapIds.map(List::copyOf);
        }
    }

    Optional<Official> officialAt(UUID attemptId, Instant inclusiveCutoff);
    Optional<Official> officialRevision(UUID attemptId, UUID revisionId);

    /** Empty map-id observation means known empty; absent observation means unobserved. */
    List<IssuedLeaf> issuedLeaves(UUID attemptId, UUID revisionId, UUID afterItemId, int limit);
}
