package vn.unicom.thi360.reporting.metric;

import java.security.PublicKey;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import vn.unicom.thi360.commerce.metricfeed.spi.GrantUsageEvidence.Origin;
import vn.unicom.thi360.reporting.metric.LearningCohortSelector.Binding;
import vn.unicom.thi360.reporting.metric.LearningCohortSelector.SourceRef;

/**
 * Production implementations must be supplied by approved source owners. No implementation is
 * inferred from the presence of a table or from membership in a reporting permission group.
 * On every call authorize THIS session for THIS domain and audience before returning any envelope.
 * A null original requests a new cut; otherwise retrieve the original immutable revision only.
 * MONEY uses the exact EXAM parent ref for corroboration, or null for its own GRANT census.
 */
public interface LearningCohortAuthority {
    enum Owner { EXAM, MONEY }
    enum Eligibility { OFFICIAL_ISSUED, VALID_SUBMISSION, OBSERVED_FAILURE, AWAITING_DECISION, ELIGIBLE_DECISION }
    record Member(UUID attemptId,UUID grantId,Instant effectiveAt,UUID eventId,Eligibility eligibility,UUID decisionId) {}
    record Grant(UUID id,UUID examId,int examVersion,Origin origin,UUID originId,Instant issuedAt) {}
    record Use(UUID attemptId,UUID id,UUID grantId,Instant usedAt,long version) {}
    /** Complete means the exact measure, filters and current authorized audience including exclusions.
     * For EXAM, members are all and only eligible original attempts. For MONEY references, grants
     * cover precisely their original grants; uses cover retained terminal uses as of the same cut.
     * A MONEY-only USED_ATTEMPTS manifest counts terminal uses by usedAt in the requested window;
     * grants are exactly their parents, including older grants. ISSUED_GRANTS counts grants by issuedAt.
     * The source must refuse if it cannot establish coverage, including historical gaps.
     */
    record Manifest(int format,Owner owner,Binding binding,String revision,SourceRef parent,
                    Instant coveredFrom,Instant coveredUntil,boolean complete,int total,
                    List<Member> members,List<Grant> grants,List<Use> uses) {}
    /** UTF-8 JSON Manifest bytes signed verbatim with Ed25519; no caller-selected key material. */
    record Envelope(String keyId,byte[] json,byte[] signature) {}
    Optional<Envelope> authorized(Binding binding,Owner owner,SourceRef original,SourceRef examParent);
    /** Server-side trust configuration, segregated by owner; missing/revoked keys are unavailable. */
    Optional<PublicKey> trustedKey(Owner owner,String keyId);
}
