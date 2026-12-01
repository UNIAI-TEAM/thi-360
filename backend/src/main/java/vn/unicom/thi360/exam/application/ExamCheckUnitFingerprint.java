package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.exam.domain.ExamKindProfile;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamQuota;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.solver.SectionOnPath;
import vn.unicom.thi360.exam.infrastructure.ExamKindProfileRepository;

/** Stable identity and canonical solver inputs for one jointly solved subject. */
@Component
public class ExamCheckUnitFingerprint {
    private final ObjectMapper mapper;
    private final ExamCheckFingerprint fingerprints;
    private final ExamKindProfileRepository profiles;

    @Autowired
    public ExamCheckUnitFingerprint(ObjectMapper mapper, ExamCheckFingerprint fingerprints,
            ExamKindProfileRepository profiles) {
        this.mapper = mapper;
        this.fingerprints = fingerprints;
        this.profiles = profiles;
    }

    /** Without kind structure rules: every kind fingerprints as one without a profile rule. */
    public ExamCheckUnitFingerprint(ObjectMapper mapper, ExamCheckFingerprint fingerprints) {
        this(mapper, fingerprints, null);
    }

    public record Identity(String key, List<String> sectionIds, String fingerprint) { }

    /**
     * {@code catalog} supplies the slice of the catalog this unit reads (FU-BE9-1), in place of the revision of the whole
     * catalog, so a catalog edit changes the fingerprint of the units that use the edited item only.
     */
    public Identity calculate(String subject, List<ExamSection> sections, List<ExamQuota> quotas,
            ExamCheckFingerprint.Config config, Long profileRevision, ExamCheckUnitCatalogSlice catalog,
            List<SectionOnPath> resolvedSections) {
        List<ExamSection> ordered = sections.stream().sorted(Comparator.comparing(ExamSection::id)).toList();
        List<String> ids = ordered.stream().map(ExamSection::id).toList();
        var input = mapper.createObjectNode();
        input.put("subjectCode", subject);
        input.set("sections", mapper.valueToTree(ordered));
        if (!resolvedSections.isEmpty()) {
            var resolvedCounts = mapper.createObjectNode();
            for (SectionOnPath section : resolvedSections) {
                if (section.questionCount() != null) resolvedCounts.put(section.sectionId(), section.questionCount());
            }
            input.set("resolvedCounts", resolvedCounts);
        }
        List<ExamQuota> required = new ArrayList<>();
        for (ExamQuota quota : quotas) {
            if (quota.enforcement() == QuotaEnforcement.REQUIRED && quota.subjectCodes().size() == 1
                    && subject.equals(quota.subjectCodes().getFirst())) required.add(quota);
        }
        input.set("examQuotas", mapper.valueToTree(required));
        removeDisplayNames(input);
        input.set("catalog", catalog.of(subject, input));
        // The kind's structure rules decide the source filters (plan B1); a kind without them adds nothing, so the
        // fingerprint of every legacy unit stays byte for byte.
        ExamKindStructureRules rules = structureRules(config.kindItemId());
        if (rules != null) input.set("structureRules", mapper.valueToTree(rules));
        String key;
        try { key = mapper.writeValueAsString(List.of(subject, ids)); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException(e); }
        return new Identity(key, ids, fingerprints.calculate(input, config, profileRevision, 0L));
    }

    private ExamKindStructureRules structureRules(java.util.UUID kindItemId) {
        return kindItemId == null || profiles == null ? null
                : profiles.findById(kindItemId).map(ExamKindProfile::getStructureRules).orElse(null);
    }

    private static void removeDisplayNames(JsonNode node) {
        if (node.isObject()) {
            ((ObjectNode) node).remove("name");
            node.elements().forEachRemaining(ExamCheckUnitFingerprint::removeDisplayNames);
        } else if (node.isArray()) {
            node.elements().forEachRemaining(ExamCheckUnitFingerprint::removeDisplayNames);
        }
    }
}
