package vn.unicom.thi360.exam.tracefeed.spi;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Author configuration on a pinned issued path; never evidence that a picked question matched a rule. */
public interface ConfiguredRuleFeed {
    record Rule(String id, String groupId, List<UUID> nodeIds) {
        public Rule { nodeIds = List.copyOf(nodeIds); }
    }
    record Configuration(boolean sectionMatrix, boolean blockMatrix, List<Rule> rules) {
        public Configuration { rules = List.copyOf(rules); }
    }
    Optional<Configuration> configured(UUID examId, int version, String partCode, String sectionId, String blockId,
            String confirmedOptionCode);
}
