package vn.unicom.thi360.exam.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.catalog.spi.CatalogItemRefView;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.exam.domain.UnresolvedNode;

/**
 * Turns the MAPID codes a template names ({@code unresolved}) into the node ids of this environment, within the tree
 * of each section's subject (plan B1, P-4). Called once by {@code ExamTemplateService.templateDocument} for every path
 * that takes a template as the working document, and once per template list; never on a stored document. A code with
 * no active node in the tree of its section's subject stays in {@code unresolved}, so nothing of the template is lost
 * (spec R-6).
 */
@Component
public class TemplateMapidResolver {

    private static final String KNOWLEDGE_GROUP = "KNOWLEDGE";
    private static final String SUBJECT_GROUP = "SUBJECT";

    private final CatalogLookup catalog;

    @Autowired
    public TemplateMapidResolver(CatalogLookup catalog) {
        this.catalog = catalog;
    }

    /** For the plain unit tests of {@link ExamTemplateService}: templates without MAPID codes, no catalog. */
    TemplateMapidResolver() {
        this(null);
    }

    public ExamStructureDocument resolve(ExamStructureDocument doc) {
        return resolveAll(List.of(doc)).getFirst();
    }

    /** One catalog read for all the documents (UNI-3009); a document that names no code comes back as given. */
    public List<ExamStructureDocument> resolveAll(List<ExamStructureDocument> docs) {
        List<Map<String, Set<String>>> codes = docs.stream().map(TemplateMapidResolver::codesBySubject).toList();
        Map<String, Set<String>> wanted = new HashMap<>();
        codes.forEach(named -> named.forEach((subject, set) ->
                wanted.computeIfAbsent(subject, key -> new LinkedHashSet<>()).addAll(set)));
        if (wanted.isEmpty()) {
            return docs;
        }
        Map<String, Map<String, UUID>> nodesBySubject = nodesBySubject(wanted);
        List<ExamStructureDocument> resolved = new ArrayList<>(docs.size());
        for (int i = 0; i < docs.size(); i++) {
            ExamStructureDocument doc = docs.get(i);
            resolved.add(codes.get(i).isEmpty() ? doc : new ExamStructureDocument(
                    doc.parts().stream().map(part -> resolvePart(part, nodesBySubject)).toList(), doc.examQuotas()));
        }
        return resolved;
    }

    private static Map<String, Set<String>> codesBySubject(ExamStructureDocument doc) {
        Map<String, Set<String>> codes = new HashMap<>();
        for (ExamPart part : doc.parts()) {
            part.sections().forEach(section -> collect(section, codes));
            part.subjectPool().forEach(section -> collect(section, codes));
            part.options().forEach(option -> option.sections().forEach(section -> collect(section, codes)));
        }
        return codes;
    }

    private static void collect(ExamSection section, Map<String, Set<String>> codes) {
        if (section.subjectCode() == null) {
            return;
        }
        List<UnresolvedNode> named = new ArrayList<>();
        section.mapidRules().forEach(rule -> named.addAll(rule.unresolved()));
        section.topicMatrix().forEach(row -> named.addAll(row.unresolved()));
        named.forEach(node -> codes.computeIfAbsent(section.subjectCode(), key -> new LinkedHashSet<>())
                .add(node.code()));
    }

    /** One read of the active tree and one of its subject links, whatever the number of documents and codes. */
    private Map<String, Map<String, UUID>> nodesBySubject(Map<String, Set<String>> codesBySubject) {
        Set<String> wanted = new HashSet<>();
        codesBySubject.values().forEach(codes -> codes.forEach(code -> wanted.add(normalized(code))));
        Map<String, CatalogItemView> active = new HashMap<>();
        catalog.listActiveGroupItems(KNOWLEDGE_GROUP).stream()
                .filter(item -> wanted.contains(item.codeNormalized()))
                .forEach(item -> active.put(item.codeNormalized(), item));
        var refs = active.isEmpty() ? Map.<UUID, List<CatalogItemRefView>>of()
                : catalog.findEffectiveItemRefs(active.values().stream().map(CatalogItemView::id).toList());
        Map<String, Map<String, UUID>> nodes = new HashMap<>();
        codesBySubject.forEach((subject, codes) -> codes.forEach(code -> Optional.ofNullable(active.get(normalized(code)))
                .filter(item -> refs.getOrDefault(item.id(), List.of()).stream()
                        .anyMatch(ref -> SUBJECT_GROUP.equals(ref.refGroupCode()) && subject.equals(ref.refItemCode())))
                .ifPresent(item -> nodes.computeIfAbsent(subject, key -> new HashMap<>()).put(code, item.id()))));
        return nodes;
    }

    private static String normalized(String code) {
        return code.trim().toLowerCase(Locale.ROOT);
    }

    private static ExamPart resolvePart(ExamPart part, Map<String, Map<String, UUID>> nodes) {
        return new ExamPart(part.id(), part.order(), part.name(), part.durationMinutes(), part.questionCount(),
                part.questionCountOnPaper(), part.questionCountRequired(), part.participation(), part.maxPoints(),
                resolveSections(part.sections(), nodes),
                part.options().stream().map(option -> new ExamPartOption(option.id(), option.kind(), option.code(),
                        option.name(), option.chooseSubjects(), option.countsByPick(),
                        resolveSections(option.sections(), nodes), option.blocks(), option.expertConfirmed())).toList(),
                resolveSections(part.subjectPool(), nodes), part.codeSource(), part.displaySegments());
    }

    private static List<ExamSection> resolveSections(List<ExamSection> sections, Map<String, Map<String, UUID>> nodes) {
        return sections.stream().map(section -> {
            Map<String, UUID> tree = nodes.getOrDefault(section.subjectCode(), Map.of());
            return new ExamSection(section.id(), section.subjectCode(), section.questionCount(),
                    section.knowledgeScope(), section.answerQuotas(), section.matrix(), section.choiceGroup(),
                    section.blocks(), section.topicQuotas(), section.audioRequirement(), section.mapidMode(),
                    section.mapidRules().stream().map(rule -> resolveRule(rule, tree)).toList(),
                    section.mixBlocks(), section.layoutMode(),
                    section.topicMatrix().stream().map(row -> resolveRow(row, tree)).toList());
        }).toList();
    }

    private static MapidRule resolveRule(MapidRule rule, Map<String, UUID> tree) {
        return new MapidRule(rule.id(), rule.type(), rule.groupId(), nodeIds(rule.nodeIds(), rule.unresolved(), tree),
                rule.comparator(), rule.count(), rule.percent(), missing(rule.unresolved(), tree));
    }

    private static TopicMatrixRow resolveRow(TopicMatrixRow row, Map<String, UUID> tree) {
        return new TopicMatrixRow(row.id(), row.name(), row.gradeCode(),
                nodeIds(row.nodeIds(), row.unresolved(), tree), missing(row.unresolved(), tree), row.cells(),
                row.enforcement());
    }

    private static List<UUID> nodeIds(List<UUID> current, List<UnresolvedNode> codes, Map<String, UUID> tree) {
        Set<UUID> ids = new LinkedHashSet<>(current);
        codes.stream().map(node -> tree.get(node.code())).filter(Objects::nonNull).forEach(ids::add);
        return List.copyOf(ids);
    }

    private static List<UnresolvedNode> missing(List<UnresolvedNode> codes, Map<String, UUID> tree) {
        return codes.stream().filter(node -> !tree.containsKey(node.code())).toList();
    }
}
