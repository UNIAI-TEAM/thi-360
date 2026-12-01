package vn.unicom.thi360.exam.application.structure;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.domain.ExamContext;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;

/**
 * Check-time rules of the exam kind (plan B1, P-13), asked once per check by {@code ExamCheckRules}; every violation is
 * a blocking issue of the check and so of the publish, never of the preview. Save rules are asked again, so a structure
 * that never went through the PUT (a template, an older row) cannot be published against them.
 */
@Component
public class KindCheckRules {
    private final CatalogLookup catalog;

    public KindCheckRules() {
        this(null);
    }

    @Autowired
    public KindCheckRules(CatalogLookup catalog) {
        this.catalog = catalog;
    }

    public List<KindRuleViolation> check(ExamContext ctx, ExamStructureDocument doc, ExamKindStructureRules rules) {
        if (rules == null) return List.of();
        // The document stands for its own stored version: R-16 compares two versions and the check has only one.
        return KindStructureRuleSet.check(ctx, rules, doc, doc, parents(doc)::get);
    }

    private Map<UUID, UUID> parents(ExamStructureDocument doc) {
        Map<UUID, UUID> parents = new HashMap<>();
        if (catalog != null && KindSections.of(doc).stream().anyMatch(located -> !located.section().topicMatrix().isEmpty())) {
            catalog.listGroupItems("KNOWLEDGE").forEach(node -> parents.put(node.id(), node.parentId()));
        }
        return parents;
    }
}
