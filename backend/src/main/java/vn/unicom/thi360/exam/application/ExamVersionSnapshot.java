package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.catalog.spi.CatalogCombinationView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.domain.AnswerQuotaPlan;
import vn.unicom.thi360.exam.domain.AnswerQuotaRoute;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.BlockCounts;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.Percentages;
import vn.unicom.thi360.exam.domain.ResolvedCounts;

/** Records integer quota allocations alongside the unchanged structure snapshot. */
final class ExamVersionSnapshot {
    private final ObjectMapper mapper;
    private final ExamStructureCodec codec;

    ExamVersionSnapshot(ObjectMapper mapper) {
        this.mapper = mapper;
        this.codec = new ExamStructureCodec(mapper);
    }

    /** Whether a catalog combination belongs to a codeSource part; shared by the snapshot and the version list. */
    static boolean inBranch(JsonNode part, CatalogCombinationView definition) {
        String branch = part.path("codeSource").path("branch").asText(null);
        return branch == null || (definition.branch() != null && branch.equals(definition.branch().name()));
    }

    ObjectNode combinations(JsonNode document, Set<String> selectedPaths, UUID kindId, CatalogLookup catalog) {
        ObjectNode result = mapper.createObjectNode();
        ArrayNode combinations = result.putArray("combinations");
        Set<String> selected = new LinkedHashSet<>();
        for (String path : selectedPaths) selected.addAll(List.of(path.split("\\+")));
        boolean hasCodeSource = false;
        for (JsonNode part : document.path("parts")) hasCodeSource |= part.hasNonNull("codeSource");
        if (!hasCodeSource) return result;
        var definitions = catalog.listCombinations(kindId);
        for (JsonNode part : document.path("parts")) {
            if (!part.hasNonNull("codeSource")) continue;
            String partId = part.path("id").asText();
            for (var definition : definitions) {
                if (!selected.contains(partId + ":" + definition.itemCode())) continue;
                if (!inBranch(part, definition)) continue;
                ObjectNode item = combinations.addObject();
                item.put("partId", partId);
                item.put("code", definition.itemCode());
                item.put("name", definition.itemNameVi());
                if (definition.branch() == null) item.putNull("branch"); else item.put("branch", definition.branch().name());
                item.put("versionNo", definition.versionNo());
                ArrayNode subjects = item.putArray("subjects");
                int position = 0;
                for (var subject : definition.subjects()) {
                    ObjectNode row = subjects.addObject();
                    row.put("code", subject.code());
                    row.put("name", subject.nameVi());
                    row.put("position", position++);
                }
            }
        }
        return result;
    }

    ObjectNode selectedCombinations(ObjectNode all, Set<String> selectedPaths) {
        Set<String> selected = new LinkedHashSet<>();
        for (String path : selectedPaths) selected.addAll(List.of(path.split("\\+")));
        ObjectNode result = mapper.createObjectNode();
        ArrayNode combinations = result.putArray("combinations");
        for (JsonNode item : all.path("combinations")) {
            if (selected.contains(item.path("partId").asText() + ":" + item.path("code").asText())) {
                combinations.add(item);
            }
        }
        return result;
    }

    ObjectNode parts(JsonNode document, JsonNode checkResult, JsonNode witnesses, Set<String> selectedPaths,
                     String timing, Integer durationMinutes) {
        ObjectNode snapshot = document.deepCopy();
        Map<String, JsonNode> sectionNodes = indexSectionNodes(document);
        for (JsonNode part : snapshot.path("parts")) {
            Set<String> sectionIds = new LinkedHashSet<>();
            part.path("sections").forEach(section -> sectionIds.add(section.path("id").asText()));
            part.path("subjectPool").forEach(section -> sectionIds.add(section.path("id").asText()));
            for (JsonNode option : part.path("options")) {
                option.path("sections").forEach(section -> sectionIds.add(section.path("id").asText()));
                if (!option.path("blocks").isEmpty()) sectionIds.add(option.path("id").asText() + ":blocks");
            }
            ArrayNode paths = ((ObjectNode) part).putArray("paths");
            for (JsonNode checked : checkResult.path("paths")) {
                String pathId = checked.path("pathId").asText();
                if (!selectedPaths.contains(pathId)) continue;
                JsonNode proof = null;
                for (JsonNode witness : witnesses) {
                    List<String> choices = new ArrayList<>();
                    witness.path("path").path("chosen").forEach(choice -> choices.add(choice.path("optionId").asText()));
                    if (pathId.equals(choices.isEmpty() ? "default" : String.join("+", choices))) {
                        proof = witness.path("path");
                        break;
                    }
                }
                ObjectNode path = paths.addObject().put("pathId", pathId);
                Totals totals = new Totals();
                if (proof == null || !proof.path("sections").isArray()) {
                    totals.questions = null;
                    totals.points = null;
                } else {
                    for (JsonNode section : proof.path("sections")) {
                        if (sectionIds.contains(section.path("sectionId").asText())) {
                            totals.add(section, null, sectionNodes, codec);
                        }
                    }
                    for (JsonNode choices : proof.path("picks")) {
                        if (choices.isEmpty()) continue;
                        JsonNode pick = choices.get(0);
                        JsonNode option = null;
                        for (JsonNode candidate : part.path("options")) {
                            if (candidate.path("id").asText().equals(pick.path("optionId").asText())) option = candidate;
                        }
                        if (option == null) continue;
                        int i = 0;
                        for (JsonNode section : pick.path("sections")) {
                            JsonNode count = pick.path("counts").path(i++);
                            totals.add(section, count.isIntegralNumber() ? count.intValue() : null, sectionNodes, codec);
                        }
                        totals.trim(pick, option);
                    }
                }
                if (totals.questions == null) path.putNull("questionCount"); else path.put("questionCount", totals.questions);
                if (totals.points == null) path.putNull("maxPoints"); else path.put("maxPoints", totals.points);
                if ("PER_PART".equals(timing) && part.path("durationMinutes").isIntegralNumber()) {
                    path.put("durationMinutes", part.path("durationMinutes").intValue());
                } else if ("SHARED".equals(timing) && document.path("parts").size() == 1 && durationMinutes != null) {
                    path.put("durationMinutes", durationMinutes);
                } else path.putNull("durationMinutes");
            }
        }
        return snapshot;
    }

    private Map<String, JsonNode> indexSectionNodes(JsonNode document) {
        Map<String, JsonNode> map = new LinkedHashMap<>();
        for (JsonNode part : document.path("parts")) {
            for (JsonNode section : part.path("sections")) map.put(section.path("id").asText(), section);
            for (JsonNode section : part.path("subjectPool")) map.put(section.path("id").asText(), section);
            for (JsonNode option : part.path("options")) {
                for (JsonNode section : option.path("sections")) map.put(section.path("id").asText(), section);
                if (option.path("blocks").isArray() && !option.path("blocks").isEmpty()) {
                    ObjectNode synthetic = mapper.createObjectNode();
                    synthetic.put("id", option.path("id").asText() + ":blocks");
                    synthetic.set("blocks", option.path("blocks"));
                    map.put(synthetic.path("id").asText(), synthetic);
                }
            }
        }
        return map;
    }

    private static final class Totals {
        Integer questions = 0;
        BigDecimal points = BigDecimal.ZERO;

        void add(JsonNode section, Integer selectedCount, Map<String, JsonNode> sectionNodes,
                ExamStructureCodec codec) {
            Integer sectionCount = selectedCount != null ? selectedCount
                    : section.path("questionCount").isIntegralNumber() ? section.path("questionCount").intValue() : null;
            ResolvedCounts resolved = null;
            JsonNode sourceSection = sectionNodes.get(section.path("sectionId").asText());
            if (sourceSection != null) {
                ExamSection decoded = decodeSection(codec, sourceSection);
                if (decoded != null) resolved = BlockCounts.resolve(decoded, sectionCount);
            }
            int fixed = 0;
            for (JsonNode group : section.path("groups")) {
                if ("SET".equals(group.path("kind").asText())) fixed += group.path("setCount").asInt() * group.path("setSize").asInt();
                else if (group.path("questionCount").isIntegralNumber()) fixed += group.path("questionCount").intValue();
            }
            for (JsonNode group : section.path("groups")) {
                Integer count;
                if ("SET".equals(group.path("kind").asText())) {
                    count = group.path("setCount").asInt() * group.path("setSize").asInt();
                } else if (group.path("questionCount").isIntegralNumber()) {
                    count = group.path("questionCount").intValue();
                } else {
                    String groupId = group.path("groupId").asText(null);
                    Integer byId = resolved == null || groupId == null ? null : resolved.of(groupId);
                    count = byId != null ? byId : sectionCount == null ? null : Math.max(0, sectionCount - fixed);
                }
                if (count == null) {
                    questions = null;
                    points = null;
                } else {
                    if (questions != null) questions += count;
                    if (count > 0 && !group.path("requiredPointsPerUnit").isNumber()) points = null;
                    else if (points != null && count > 0) points = points.add(group.path("requiredPointsPerUnit").decimalValue().multiply(BigDecimal.valueOf(count)));
                }
            }
        }

        void trim(JsonNode pick, JsonNode option) {
            if (!option.path("countsByPick").isArray()) return;
            int actual = 0, target = 0;
            for (JsonNode count : pick.path("counts")) actual += count.asInt();
            for (JsonNode count : option.path("countsByPick")) target += count.asInt();
            int drop = actual - target;
            if (drop <= 0) return;
            if (questions != null) questions -= drop;
            int natural = 0, social = 0;
            for (JsonNode section : pick.path("sections")) {
                if ("NATURAL".equals(section.path("choiceGroup").asText())) natural++;
                if ("SOCIAL".equals(section.path("choiceGroup").asText())) social++;
            }
            String trimmed = natural == 0 || social == 0 ? null : natural < social ? "NATURAL" : "SOCIAL";
            Set<BigDecimal> values = new LinkedHashSet<>();
            for (JsonNode section : pick.path("sections")) {
                if (trimmed != null && !trimmed.equals(section.path("choiceGroup").asText())) continue;
                for (JsonNode group : section.path("groups")) {
                    if (!"SINGLE".equals(group.path("kind").asText())) continue;
                    if (!group.path("requiredPointsPerUnit").isNumber()) { points = null; return; }
                    values.add(group.path("requiredPointsPerUnit").decimalValue().stripTrailingZeros());
                }
            }
            if (values.size() != 1) points = null;
            else if (points != null) points = points.subtract(values.iterator().next().multiply(BigDecimal.valueOf(drop)));
        }
    }

    ArrayNode omittedGroups(JsonNode document) {
        ArrayNode groups = mapper.createArrayNode();
        collectOmitted(document, groups);
        return groups;
    }

    private void collectOmitted(JsonNode node, ArrayNode groups) {
        if (node.isArray()) {
            node.forEach(child -> collectOmitted(child, groups));
        } else if (node.isObject()) {
            if (node.path("omitted").asBoolean(false)) {
                ObjectNode group = groups.addObject();
                group.set("name", node.path("name"));
                int count = node.path("questionCount").asInt();
                if (count == 0) count = node.path("setCount").asInt() * node.path("setSize").asInt();
                if (node.path("requiredPointsPerQuestion").isNumber()) {
                    group.put("points", node.path("requiredPointsPerQuestion").decimalValue()
                            .multiply(java.math.BigDecimal.valueOf(count)));
                } else {
                    group.putNull("points");
                }
            } else {
                node.elements().forEachRemaining(child -> collectOmitted(child, groups));
            }
        }
    }

    ObjectNode resolvedQuotas(JsonNode document, Set<String> selectedPaths) {
        return resolvedQuotas(document, selectedPaths, null);
    }

    ObjectNode resolvedQuotas(JsonNode document, Set<String> selectedPaths, ExamKindStructureRules rules) {
        Set<String> selectedOptions = new LinkedHashSet<>();
        for (String path : selectedPaths) {
            if (!"default".equals(path)) selectedOptions.addAll(List.of(path.split("\\+")));
        }
        ObjectNode resolved = mapper.createObjectNode();
        for (JsonNode part : document.path("parts")) {
            sections(part.path("sections"), Set.of(), resolved, rules);
            for (JsonNode option : part.path("options")) {
                if (!selectedOptions.contains(option.path("id").asText())) continue;
                Set<Integer> counts = new LinkedHashSet<>();
                for (JsonNode count : option.path("countsByPick")) counts.add(count.intValue());
                sections(option.path("sections"), counts, resolved, rules);
                if (option.path("blocks").isArray() && !option.path("blocks").isEmpty()) {
                    int total = Arrays.stream(legacyCounts(option.path("blocks"), null)).sum();
                    ObjectNode synthetic = mapper.createObjectNode();
                    synthetic.put("id", option.path("id").asText() + ":blocks");
                    synthetic.put("questionCount", total);
                    synthetic.set("blocks", option.path("blocks"));
                    sections(mapper.createArrayNode().add(synthetic), Set.of(), resolved, rules);
                }
            }
        }
        return resolved;
    }

    private void sections(JsonNode sections, Set<Integer> choiceCounts, ObjectNode output,
            ExamKindStructureRules rules) {
        for (JsonNode section : sections) {
            Set<Integer> totals = new LinkedHashSet<>();
            if (section.path("questionCount").isIntegralNumber()) totals.add(section.path("questionCount").intValue());
            else totals.addAll(choiceCounts);
            ObjectNode byCount = output.putObject(section.path("id").asText());
            boolean usePercentResolve = hasQuestionPercent(section.path("blocks"));
            ExamSection decoded = usePercentResolve ? decodeSection(codec, stripNonDomainMatrices(section)) : null;
            for (int total : totals) {
                ObjectNode row = byCount.putObject(Integer.toString(total));
                row.set("answerQuotas", answerQuotas(section.path("answerQuotas"), total, rules));
                row.set("matrix", matrix(section.path("matrix"), total));
                JsonNode blockNodes = section.path("blocks");
                ObjectNode blocks = row.putObject("blocks");
                if (decoded != null) {
                    ResolvedCounts counts = BlockCounts.resolve(decoded, total);
                    for (JsonNode block : blockNodes) {
                        Integer count = counts.of(block.path("id").asText());
                        blocks.set(block.path("id").asText(), count == null
                                ? com.fasterxml.jackson.databind.node.NullNode.instance
                                : matrix(block.path("matrix"), count));
                    }
                } else {
                    int[] counts = legacyCounts(blockNodes, total);
                    for (int i = 0; i < blockNodes.size(); i++) {
                        blocks.set(blockNodes.get(i).path("id").asText(),
                                matrix(blockNodes.get(i).path("matrix"), counts[i]));
                    }
                }
            }
        }
    }

    /** Legacy group counting preserved byte-for-byte for sections without {@code questionPercent} (plan B5, P7-5). */
    private static int[] legacyCounts(JsonNode blocks, Integer total) {
        int size = blocks.size();
        int[] counts = new int[size];
        if (total == null) {
            for (int i = 0; i < size; i++) {
                JsonNode block = blocks.get(i);
                if (block.path("questionCount").isIntegralNumber()) counts[i] = block.path("questionCount").intValue();
                else if (block.path("setCount").isIntegralNumber() && block.path("setSize").isIntegralNumber())
                    counts[i] = block.path("setCount").intValue() * block.path("setSize").intValue();
            }
            return counts;
        }
        int fixed = 0;
        for (int i = 0; i < size; i++) {
            JsonNode block = blocks.get(i);
            if (block.path("questionCount").isIntegralNumber()) fixed += block.path("questionCount").intValue();
            else if (block.path("setCount").isIntegralNumber() && block.path("setSize").isIntegralNumber())
                fixed += block.path("setCount").intValue() * block.path("setSize").intValue();
        }
        for (int i = 0; i < size; i++) {
            JsonNode block = blocks.get(i);
            counts[i] = block.path("questionCount").isIntegralNumber() ? block.path("questionCount").intValue()
                    : block.path("setCount").isIntegralNumber() && block.path("setSize").isIntegralNumber()
                    ? block.path("setCount").intValue() * block.path("setSize").intValue() : total - fixed;
        }
        return counts;
    }

    private static boolean hasQuestionPercent(JsonNode blocks) {
        for (JsonNode block : blocks) {
            if (block.hasNonNull("questionPercent")) return true;
        }
        return false;
    }

    private static ExamSection decodeSection(ExamStructureCodec codec, JsonNode sectionNode) {
        if (!sectionNode.isObject()) return null;
        try {
            ObjectNode wrapper = codec.write(new ExamStructureDocument(List.of())).deepCopy();
            wrapper.putArray("parts").addObject().putArray("sections").add(sectionNode);
            ExamStructureDocument doc = codec.read(wrapper);
            return doc.parts().getFirst().sections().getFirst();
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private JsonNode stripNonDomainMatrices(JsonNode section) {
        if (!(section instanceof ObjectNode copySource)) return section;
        ObjectNode copy = copySource.deepCopy();
        copy.remove("matrix");
        copy.remove("answerQuotas");
        for (JsonNode block : copy.path("blocks")) {
            if (block instanceof ObjectNode blockNode) blockNode.remove("matrix");
        }
        return copy;
    }

    private JsonNode matrix(JsonNode matrix, int total) {
        if (!matrix.isObject()) return com.fasterxml.jackson.databind.node.NullNode.instance;
        ObjectNode result = mapper.createObjectNode();
        for (String key : List.of("cells", "byGrade", "byDifficulty", "byCompetency")) {
            result.set(key, quota(matrix, key, total));
        }
        return result;
    }

    private JsonNode answerQuotas(JsonNode source, int total, ExamKindStructureRules rules) {
        if (!source.isObject()) return com.fasterxml.jackson.databind.node.NullNode.instance;
        JsonNode rows = source.path("items");
        if (!rows.isArray() || rows.isEmpty()) return mapper.createArrayNode();
        AnswerQuotas parsed;
        try {
            parsed = mapper.treeToValue(source, AnswerQuotas.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("invalid answer quotas JSON", ex);
        }
        AnswerQuotaRoute route = AnswerQuotaRoute.of(parsed, rules);
        if (!route.needsNewResolution()) return quota(source, "items", total);
        AnswerQuotaPlan.Result resolved = AnswerQuotaPlan.resolve(parsed.items(), parsed.unit(), total);
        if (resolved.items().size() != rows.size()) {
            throw new IllegalArgumentException(resolved.error() == null ? "invalid answer quotas" : resolved.error().code());
        }
        ArrayNode out = mapper.createArrayNode();
        for (int i = 0; i < rows.size(); i++) {
            ObjectNode row = rows.get(i).deepCopy();
            row.put("value", resolved.items().get(i).required());
            out.add(row);
        }
        return out;
    }

    private JsonNode quota(JsonNode source, String key, int total) {
        if (!source.isObject()) return com.fasterxml.jackson.databind.node.NullNode.instance;
        ArrayNode out = mapper.createArrayNode();
        JsonNode rows = source.path(key);
        if (!rows.isArray() || rows.isEmpty()) return out;
        boolean percent = "PERCENT".equals(source.path("unit").asText());
        int[] counts;
        if (percent) {
            List<BigDecimal> values = new ArrayList<>();
            for (JsonNode row : rows) values.add(row.path("value").decimalValue());
            counts = Percentages.apportion(values, total);
        } else {
            counts = new int[rows.size()];
            for (int i = 0; i < rows.size(); i++) counts[i] = rows.get(i).path("value").decimalValue().intValueExact();
        }
        for (int i = 0; i < rows.size(); i++) {
            ObjectNode row = rows.get(i).deepCopy();
            row.put("value", counts[i]);
            out.add(row);
        }
        return out;
    }
}
