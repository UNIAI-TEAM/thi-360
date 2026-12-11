package vn.unicom.thi360.identity.spi;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GraderDirectory {

    List<GraderCandidate> search(String query, int limit);

    boolean isEligible(UUID userId);

    Optional<MaskIdentity> maskIdentity(UUID userId);
}
