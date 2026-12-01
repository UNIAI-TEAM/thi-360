package vn.unicom.thi360.attempt.application;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Raw storage of each part's asset set. Members are opaque strings; {@link AttemptAssetSets}
 * encodes and validates them, so a store returning garbage is detected rather than trusted.
 */
public interface AttemptAssetSetStore {

    /** Stored members per requested part; a part with no stored set is absent from the result. */
    Map<UUID, Set<String>> read(UUID attemptId, List<UUID> partIds);

    /** Adds {@code members} to the part's set and sets its time to live. Never deletes a key. */
    void write(UUID attemptId, UUID partId, Set<String> members, Duration ttl);
}
