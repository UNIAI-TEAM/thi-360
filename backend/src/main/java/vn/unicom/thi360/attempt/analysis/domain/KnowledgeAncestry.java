package vn.unicom.thi360.attempt.analysis.domain;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class KnowledgeAncestry {

    public static final short CHAPTER_DEPTH = 1;
    public static final short TOPIC_DEPTH = 2;

    public record KnowledgeNode(UUID id, String code, String nameVi, String nameEn, short depth) {
        public KnowledgeNode {
            Objects.requireNonNull(id, "id must not be null");
        }
    }

    private final Map<UUID, List<KnowledgeNode>> chainsByNodeId;

    public KnowledgeAncestry(Map<UUID, List<KnowledgeNode>> chainsByNodeId) {
        Map<UUID, List<KnowledgeNode>> copy = new LinkedHashMap<>();
        if (chainsByNodeId != null) {
            chainsByNodeId.forEach((id, chain) -> {
                if (id != null && chain != null && !chain.isEmpty()) {
                    copy.put(id, List.copyOf(chain));
                }
            });
        }
        this.chainsByNodeId = Map.copyOf(copy);
    }

    public static KnowledgeAncestry empty() {
        return new KnowledgeAncestry(Map.of());
    }

    public List<KnowledgeNode> chainOf(UUID nodeId) {
        return chainsByNodeId.getOrDefault(nodeId, List.of());
    }

    public Optional<KnowledgeNode> chapterOf(UUID nodeId) {
        return atDepth(nodeId, CHAPTER_DEPTH);
    }

    public Optional<KnowledgeNode> topicOf(UUID nodeId) {
        return atDepth(nodeId, TOPIC_DEPTH);
    }

    public Optional<KnowledgeNode> leafOf(UUID nodeId) {
        List<KnowledgeNode> chain = chainsByNodeId.get(nodeId);
        return chain == null || chain.isEmpty() ? Optional.empty() : Optional.of(chain.getLast());
    }

    public Set<UUID> ancestorIdsOf(UUID nodeId) {
        List<KnowledgeNode> chain = chainsByNodeId.get(nodeId);
        if (chain == null || chain.isEmpty()) {
            return Set.of();
        }
        Set<UUID> ids = new LinkedHashSet<>(chain.size() * 2);
        for (KnowledgeNode node : chain) {
            ids.add(node.id());
        }
        return ids;
    }

    public Map<UUID, List<KnowledgeNode>> asMap() {
        return chainsByNodeId;
    }

    private Optional<KnowledgeNode> atDepth(UUID nodeId, short depth) {
        List<KnowledgeNode> chain = chainsByNodeId.get(nodeId);
        if (chain == null) {
            return Optional.empty();
        }
        for (KnowledgeNode node : chain) {
            if (node.depth() == depth) {
                return Optional.of(node);
            }
        }
        return Optional.empty();
    }
}
