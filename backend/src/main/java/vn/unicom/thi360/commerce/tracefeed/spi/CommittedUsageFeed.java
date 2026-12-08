package vn.unicom.thi360.commerce.tracefeed.spi;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Source evidence, not an authorization grant for navigating either endpoint of an edge. */
public interface CommittedUsageFeed {
    record Usage(UUID evidenceId, UUID grantId, UUID attemptId) {}
    record GrantExam(UUID grantId, UUID examId, int grantedVersion) {}

    Optional<Usage> forAttempt(UUID attemptId);
    List<Usage> forGrant(UUID grantId, UUID afterEvidenceId, int size);
    Optional<GrantExam> grantedVersion(UUID grantId);
    Optional<UUID> purchaseOrder(UUID grantId);
    Optional<String> grantKind(UUID grantId);
    Optional<UUID> classAssignment(UUID grantId);
    Optional<UUID> assignedClass(UUID assignment);
    Optional<UUID> compensatedAttempt(UUID grantId);
}
