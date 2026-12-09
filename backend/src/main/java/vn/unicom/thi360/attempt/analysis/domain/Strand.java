package vn.unicom.thi360.attempt.analysis.domain;

import java.util.Set;
import java.util.UUID;

public record Strand(
        String strandKey,
        String name,
        Source source,
        Set<UUID> nodeIds,
        int sampleCount,
        int requiredCount) {

    public enum Source {
        REQUIRED_GROUP,
        CHAPTER
    }

    public Strand {
        nodeIds = nodeIds == null ? Set.of() : Set.copyOf(nodeIds);
    }

    public boolean isCovered() {
        return sampleCount >= requiredCount;
    }
}
