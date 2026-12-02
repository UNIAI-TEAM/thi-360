package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import vn.unicom.thi360.exam.application.structure.KindCheckRules;
import vn.unicom.thi360.exam.application.structure.KindRuleViolation;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaPlan;
import vn.unicom.thi360.exam.domain.AnswerQuotaRoute;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.BlockCounts;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ChildCondition;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamContext;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.OptionKind;
import vn.unicom.thi360.exam.domain.ParticipationMode;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaBasis;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.ResolvedCounts;
import vn.unicom.thi360.exam.domain.RowForm;
import vn.unicom.thi360.exam.domain.TopicQuota;
import vn.unicom.thi360.exam.domain.solver.PathResult;
import vn.unicom.thi360.exam.domain.solver.SectionOnPath;
import vn.unicom.thi360.exam.domain.solver.SubjectPick;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** Structural and exact-quota checks; source feasibility remains the solver's responsibility. */
public final class ExamCheckRules {
    /**
     * Facts about the standard template that the exam itself does not carry. {@code unpublishableSubject} is the
     * subject whose standard template has {@code publishable = false}; {@code lockedTemplate} is the loaded
     * template's structure when it has {@code fixed_counts = true}. Either is null when it does not apply.
     */
    public record TemplateFacts(String unpublishableSubject, ExamStructureDocument lockedTemplate,
                                ExamStructureDocument blockLockedTemplate, ExamStructureDocument omittedLockedTemplate) {
        public static final TemplateFacts NONE = new TemplateFacts(null, null);

        public TemplateFacts(String unpublishableSubject, ExamStructureDocument lockedTemplate) {
            this(unpublishableSubject, lockedTemplate, null, null);
        }
    }

    private final Exam exam;
    private final ExamStructureDocument document;
    private final ExamCheckIssues issues;
    private final Map<String, Map<String, List<String>>> combinationsByPart;
    private final Map<UUID, UUID> topicParents;
    private final TemplateFacts template;
    private final String kindCode;
    private final KindHook kindHook;
    private final Map<String, SectionContext> sections = new LinkedHashMap<>();
    private final Map<String, ExamPartOption> options = new LinkedHashMap<>();
    private final Map<String, ExamPart> parts = new LinkedHashMap<>();

    ExamCheckRules(ObjectMapper mapper, Exam exam, ExamStructureDocument document) {
        this(mapper, exam, document, Map.of());
    }

    /** Definitions are indexed by part ID, then combination code; values are ordered subject codes. */
    public ExamCheckRules(ObjectMapper mapper, Exam exam, ExamStructureDocument document,
                          Map<String, Map<String, List<String>>> combinationsByPart) {
        this(mapper, exam, document, combinationsByPart, Map.of());
    }

    /** Topic parents map each knowledge node to its direct parent; roots are absent. */
    public ExamCheckRules(ObjectMapper mapper, Exam exam, ExamStructureDocument document,
                          Map<String, Map<String, List<String>>> combinationsByPart,
                          Map<UUID, UUID> topicParents) {
        this(mapper, exam, document, combinationsByPart, topicParents, TemplateFacts.NONE);
    }

    public ExamCheckRules(ObjectMapper mapper, Exam exam, ExamStructureDocument document,
                          Map<String, Map<String, List<String>>> combinationsByPart,
                          Map<UUID, UUID> topicParents, TemplateFacts template) {
        this(mapper, exam, document, combinationsByPart, topicParents, template, null);
    }

    /**
     * {@code kindCode} is the catalog code of the exam's kind; the per-subject limits of
     * {@link SubjectFormLimits} apply to it only, and are skipped when it is null.
     */
    public ExamCheckRules(ObjectMapper mapper, Exam exam, ExamStructureDocument document,
                          Map<String, Map<String, List<String>>> combinationsByPart,
                          Map<UUID, UUID> topicParents, TemplateFacts template, String kindCode) {
        this(mapper, exam, document, combinationsByPart, topicParents, template, kindCode, null);
    }

    /** {@code kindHook} asks the kind's check rules from {@link #common()}; null on paths that never block on them. */
    public ExamCheckRules(ObjectMapper mapper, Exam exam, ExamStructureDocument document,
                          Map<String, Map<String, List<String>>> combinationsByPart,
                          Map<UUID, UUID> topicParents, TemplateFacts template, String kindCode, KindHook kindHook) {
        this.kindCode = kindCode;
        this.kindHook = kindHook;
        this.template = template;
        this.topicParents = topicParents;
        this.combinationsByPart = combinationsByPart;
        this.exam = exam;
        this.document = document;
        this.issues = new ExamCheckIssues(mapper);
        for (ExamPart part : document.parts()) {
            parts.put(part.id(), part);
            for (ExamSection section : part.sections()) sections.put(section.id(), new SectionContext(part, null, section, false));
            for (ExamSection section : part.subjectPool()) sections.put(section.id(), new SectionContext(part, null, section, false));
            for (ExamPartOption option : part.options()) {
                options.put(option.id(), option);
                for (ExamSection section : option.sections()) sections.put(section.id(), new SectionContext(part, option.id(), section, false));
                if (!option.blocks().isEmpty()) {
                    ExamSection synthetic = syntheticDirectSection(option);
                    sections.put(synthetic.id(), new SectionContext(part, option.id(), synthetic, true));
                }
            }
        }
    }

    List<ObjectNode> common() {
        List<ObjectNode> found = new ArrayList<>();
        if (document.parts().isEmpty() || exam.getName() == null || exam.getName().isBlank()
                || exam.getCode() == null || exam.getCode().isBlank()
                || ("PART".equals(exam.getScope()) && (exam.getPartCode() == null || exam.getPartCode().isBlank()))
                // UNI-2699: a SHARED exam needs a positive exam clock; a bad stored clock blocks publish.
                || ("SHARED".equals(exam.getTiming())
                        && (exam.getDurationMinutes() == null || exam.getDurationMinutes() <= 0))) {
            found.add(issue("INFO_MISSING", "INFO", null, null, null));
        }
        if (exam.getStructureYear() != null && exam.getMatrixYear() != null
                && !exam.getStructureYear().equals(exam.getMatrixYear()) && !exam.isYearsConfirmed()) {
            ObjectNode issue = issue("YEARS_UNCONFIRMED", "INFO", null, null, null);
            issue.put("required", exam.getStructureYear()); issue.put("available", exam.getMatrixYear()); found.add(issue);
        }
        for (ExamPart part : document.parts()) {
            if (isChoice(part) && part.codeSource() == null && part.options().isEmpty()) found.add(issue("OPTION_EMPTY", "STRUCTURE", part, null, null));
            if ("SHARED".equals(exam.getTiming()) && part.durationMinutes() != null && part.durationMinutes() != 0) {
                found.add(issue("SHARED_PART_DURATION", "STRUCTURE", part, null, null));
            }
        }
        for (SectionContext context : sections.values()) {
            for (QuestionBlock block : context.section.blocks()) {
                String code = Boolean.TRUE.equals(block.omitted()) ? "OMITTED_GROUPS_PRESENT"
                        : block.questionType() == QuestionType.ESSAY || block.childAnswerType() == QuestionType.ESSAY
                                ? "MANUAL_GRADING_REQUIRED" : null;
                if (code != null) {
                    ObjectNode warning = sectionIssue(code, "STRUCTURE", context, null);
                    blockContext(warning, block);
                    warning.put("severity", "WARNING");
                    found.add(issues.key(warning));
                }
            }
        }
        found.addAll(templateIssues());
        found.addAll(kindIssues());
        found.addAll(mapidPendingIssues());
        return found;
    }

    /**
     * MAPID_PENDING (spec R-6): one blocking issue per row whose own MAPID rules still name an unresolved template code,
     * per Required topic-matrix row with one, and per section whose own rule has one. A Reference topic row never blocks.
     */
    private List<ObjectNode> mapidPendingIssues() {
        List<ObjectNode> found = new ArrayList<>();
        for (SectionContext context : sections.values()) {
            if (context.directBlocks) continue;
            ExamSection section = context.section;
            Set<String> waiting = mapidPending(section);
            if (section.mapidRules().stream().anyMatch(rule -> rule.groupId() == null && !rule.unresolved().isEmpty())) {
                found.add(pending(sectionIssue("MAPID_PENDING", "SOURCE", context, null)));
            }
            for (QuestionBlock block : section.blocks()) {
                if (!waiting.contains(block.id())) continue;
                ObjectNode failure = sectionIssue("MAPID_PENDING", "SOURCE", context, null);
                blockContext(failure, block);
                found.add(pending(failure));
            }
            for (var row : section.topicMatrix()) {
                if (!waiting.contains(row.id())) continue;
                ObjectNode failure = sectionIssue("MAPID_PENDING", "SOURCE", context, null);
                failure.put("rowId", row.id());
                pending(failure);
                failure.put("key", failure.path("key").asText() + "|row:" + row.id());
                found.add(failure);
            }
        }
        return found;
    }

    private ObjectNode pending(ObjectNode failure) {
        return issues.target(issues.key(failure), null);
    }

    /** Ids of the rows of {@code section} that wait for MAPID: blocks with an own rule and Required topic rows. */
    static Set<String> mapidPending(ExamSection section) {
        Set<String> ids = new LinkedHashSet<>();
        for (var rule : section.mapidRules()) {
            if (rule.groupId() != null && !rule.unresolved().isEmpty()) ids.add(rule.groupId());
        }
        for (var row : section.topicMatrix()) {
            if (row.enforcement() != QuotaEnforcement.REFERENCE && !row.unresolved().isEmpty()) ids.add(row.id());
        }
        return ids;
    }

    /** Every violation of the kind's check rules (plan B1 "Điểm móc") is a blocking structure issue. */
    private List<ObjectNode> kindIssues() {
        if (kindHook == null) return List.of();
        List<ObjectNode> found = new ArrayList<>();
        for (KindRuleViolation violation : kindHook.rules().check(kindHook.context(), document, kindHook.structureRules())) {
            KindRuleViolation.Target target = violation.target();
            SectionContext context = target == null || target.sectionId() == null ? null : sections.get(target.sectionId());
            ObjectNode issue = context == null ? issue(violation.code(), "STRUCTURE", null, null, null)
                    : sectionIssue(violation.code(), "STRUCTURE", context, null);
            if (target != null) {
                if (target.blockId() != null) issue.put("blockId", target.blockId());
                if (target.rowId() != null) issue.put("rowId", target.rowId());
                if (target.position() != null) issue.put("position", target.position());
                if (target.field() != null) issue.put("field", target.field());
            }
            issues.key(issue);
            // The shared key ignores row, position and field: without them two violations of one rule would merge.
            if (target != null) {
                issue.put("key", issue.path("key").asText() + "|row:" + Objects.toString(target.rowId(), "")
                        + "|pos:" + Objects.toString(target.position(), "") + "|field:" + Objects.toString(target.field(), ""));
            }
            found.add(issue);
        }
        return found;
    }

    /** The kind check-rule hook with the facts it reads: the exam row context and the kind's structure rules. */
    public record KindHook(KindCheckRules rules, ExamContext context, ExamKindStructureRules structureRules) { }

    private ExamKindStructureRules structureRules() {
        return kindHook == null ? null : kindHook.structureRules();
    }

    /** Template-driven errors: publish ban (D11) and locked structure counts (H27). */
    List<ObjectNode> templateIssues() {
        List<ObjectNode> found = new ArrayList<>();
        if (template.unpublishableSubject() != null) {
            ObjectNode failure = issue("TEMPLATE_NOT_PUBLISHABLE", "STRUCTURE", null, null, null);
            failure.put("subjectCode", template.unpublishableSubject());
            found.add(failure);
        }
        if (template.lockedTemplate() != null) found.addAll(lockedCountIssues(template.lockedTemplate()));
        if (template.blockLockedTemplate() != null || template.omittedLockedTemplate() != null) {
            found.addAll(lockedBlockIssues());
        }
        return found;
    }

    /**
     * Compares part and section counts with the loaded template. Elements are paired by id; an element whose id has
     * no match (a duplicate regenerates every id, a PUT may send new ones) is paired by content signature (see
     * {@link #sectionSignature(ExamSection)}), never by array position. Among elements of one signature, equal counts
     * pair first and a single remaining pair is paired as a count change; anything else stays unpaired. A template
     * slot without a counterpart and an extra element are both violations, so an unidentifiable slot closes the
     * check instead of passing silently. A part is reported only when its own count differs and none of its sections
     * are reported, so one edited section yields one issue located at that section. The count of a Ngữ văn section is
     * free (R-17), and its part moves by exactly that difference.
     */
    private List<ObjectNode> lockedCountIssues(ExamStructureDocument locked) {
        List<ObjectNode> found = new ArrayList<>();
        for (Slot<ExamPart> slot : partPairs(locked.parts(), document.parts())) {
            if (slot.current() == null) {
                ObjectNode failure = issue("STRUCTURE_COUNT_LOCKED", "STRUCTURE", null, null, null);
                failure.put("required", slot.locked().questionCount());
                failure.put("available", 0);
                failure.put("key", failure.path("key").asText() + "|missing:" + slot.name(slot.locked().id()));
                found.add(failure);
            } else if (slot.locked() == null) {
                ObjectNode failure = issue("STRUCTURE_COUNT_LOCKED", "STRUCTURE", slot.current(), null, null);
                failure.put("required", 0);
                failure.put("available", slot.current().questionCount());
                found.add(failure);
            } else {
                lockedPart(found, slot.locked(), slot.current());
            }
        }
        return found;
    }

    private void lockedPart(List<ObjectNode> found, ExamPart base, ExamPart part) {
        boolean changed = lockedSections(found, part, null, base.sections(), part.sections());
        changed |= lockedSections(found, part, null, base.subjectPool(), part.subjectPool());
        for (Slot<ExamPartOption> slot : pair(base.options(), part.options(), ExamPartOption::id,
                ExamCheckRules::optionSignature, null, option -> 0)) {
            if (slot.current() == null) {
                changed |= lockedSections(found, part, slot.locked().id(), optionSections(slot.locked()), List.of());
            } else {
                List<ExamSection> expected = optionSections(slot.locked());
                changed |= lockedSections(found, part, slot.current().id(), expected, optionSections(slot.current()));
            }
        }
        Integer required = base.questionCount() == null ? null
                : Integer.valueOf(base.questionCount() + literatureCount(part) - literatureCount(base));
        if (!changed && !Objects.equals(part.questionCount(), required)) {
            ObjectNode failure = issue("STRUCTURE_COUNT_LOCKED", "STRUCTURE", part, null, null);
            failure.put("required", required);
            failure.put("available", part.questionCount());
            found.add(failure);
        }
    }

    /** Reports the differing slots of one section list; the result tells whether any section was reported. */
    private boolean lockedSections(List<ObjectNode> found, ExamPart part, String optionId,
                                   List<ExamSection> expected, List<ExamSection> actual) {
        boolean changed = false;
        for (Slot<ExamSection> slot : pair(expected, actual, ExamSection::id, ExamCheckRules::sectionSignature,
                ExamCheckRules::sectionLooseKey,
                section -> section.questionCount() != null ? section.questionCount() : groupTotal(section))) {
            if (literatureRowsFree(slot, expected, actual)) continue;
            ExamSection original = slot.locked();
            ExamSection section = slot.current();
            ObjectNode failure;
            if (section == null) {
                failure = issue("STRUCTURE_COUNT_LOCKED", "STRUCTURE", part, optionId, null);
                failure.put("required", original.questionCount() != null ? original.questionCount() : Integer.valueOf(groupTotal(original)));
                failure.put("available", 0);
                failure.put("key", failure.path("key").asText() + "|missing:" + slot.name(original.id()));
            } else {
                SectionContext context = sections.get(section.id());
                if (context == null) continue;
                if (original == null) {
                    failure = sectionIssue("STRUCTURE_COUNT_LOCKED", "STRUCTURE", context, null);
                    failure.put("required", 0);
                    failure.put("available", section.questionCount() != null ? section.questionCount() : Integer.valueOf(groupTotal(section)));
                } else if (slot.loose()) {
                    // Same slot by subject and template group, but its competencies no longer identify the template section.
                    failure = sectionIssue("STRUCTURE_COUNT_LOCKED", "STRUCTURE", context, null);
                    failure.put("required", original.questionCount() != null ? original.questionCount() : Integer.valueOf(groupTotal(original)));
                    failure.put("available", section.questionCount() != null ? section.questionCount() : Integer.valueOf(groupTotal(section)));
                } else {
                    boolean declared = !Objects.equals(section.questionCount(), original.questionCount());
                    int actualTotal = groupTotal(section);
                    int expectedTotal = groupTotal(original);
                    if (!declared && actualTotal == expectedTotal) continue;
                    failure = sectionIssue("STRUCTURE_COUNT_LOCKED", "STRUCTURE", context, null);
                    failure.put("required", declared ? original.questionCount() : Integer.valueOf(expectedTotal));
                    failure.put("available", declared ? section.questionCount() : Integer.valueOf(actualTotal));
                }
            }
            changed = true;
            found.add(failure);
        }
        return changed;
    }

    /** R-17: rows of a Ngữ văn section come and go, so its counts are not locked; losing or adding a section still is. */
    private static boolean literatureRowsFree(Slot<ExamSection> slot, List<ExamSection> expected, List<ExamSection> actual) {
        ExamSection section = slot.current() == null ? slot.locked() : slot.current();
        return isLiterature(section) && expected.stream().filter(ExamCheckRules::isLiterature).count()
                == actual.stream().filter(ExamCheckRules::isLiterature).count();
    }

    private static boolean isLiterature(ExamSection section) {
        return LiteratureScale.SUBJECT.equals(section.subjectCode());
    }

    static int literatureCount(ExamPart part) {
        return part.sections().stream().filter(ExamCheckRules::isLiterature)
                .mapToInt(section -> section.questionCount() != null ? section.questionCount() : groupTotal(section)).sum();
    }

    /**
     * Row locks of the loaded template (H42, H43). Sections are paired with the template as in
     * {@link #lockedCountIssues}; inside a pair, groups are paired by id first and then by their kind. A template
     * group that is omitted is not a row (H42): the exam group that switched it back on is reported once as
     * {@code OMITTED_BLOCK_LOCKED} and is left out of the row comparison. That group is found by its provenance
     * ({@link #reenabledBlocks}) anywhere in the exam, never through the section it sits in, so a copy with
     * regenerated ids or a group moved to another section is still caught.
     */
    private List<ObjectNode> lockedBlockIssues() {
        List<ObjectNode> found = new ArrayList<>();
        Set<QuestionBlock> reenabled = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        if (template.omittedLockedTemplate() != null) {
            reenabled.addAll(reenabledBlocks(template.omittedLockedTemplate()));
            for (SectionContext context : sections.values()) {
                for (QuestionBlock block : context.section.blocks()) {
                    if (!reenabled.contains(block)) continue;
                    ObjectNode failure = sectionIssue("OMITTED_BLOCK_LOCKED", "STRUCTURE", context, null);
                    blockContext(failure, block);
                    found.add(issues.key(failure));
                }
            }
        }
        if (template.blockLockedTemplate() != null) {
            for (SectionPair pair : sectionPairs(template.blockLockedTemplate(), reenabled)) {
                lockedRows(found, pair, reenabled);
            }
        }
        return found;
    }

    private void lockedRows(List<ObjectNode> found, SectionPair pair, Set<QuestionBlock> reenabled) {
        List<QuestionBlock> expected = pair.locked() == null ? List.of()
                : pair.locked().blocks().stream().filter(block -> !Boolean.TRUE.equals(block.omitted())).toList();
        List<QuestionBlock> actual = pair.current() == null ? List.of()
                : pair.current().blocks().stream()
                        .filter(block -> !Boolean.TRUE.equals(block.omitted()) && !reenabled.contains(block)).toList();
        SectionContext context = pair.current() == null ? null : sections.get(pair.current().id());
        Map<QuestionBlock, Integer> resolvedCounts = new IdentityHashMap<>();
        recordResolvedBlockCounts(pair.locked(), resolvedCounts);
        recordResolvedBlockCounts(pair.current(), resolvedCounts);
        for (Slot<QuestionBlock> slot : pair(expected, actual, QuestionBlock::id, ExamCheckRules::blockSignature,
                null, block -> resolvedCounts.getOrDefault(block, 0))) {
            ObjectNode failure;
            if (pair.literature()) {
                if (context == null || !answerTypeChanged(slot)) continue;
                failure = sectionIssue("BLOCK_COUNT_LOCKED", "STRUCTURE", context, null);
                blockContext(failure, slot.current());
                failure.put("dimension", "TYPE");
                failure.put("required", rowCount(slot.locked(), pair.locked()));
                failure.put("available", rowCount(slot.current(), pair.current()));
                issues.key(failure);
            } else if (slot.current() == null) {
                failure = context == null ? issue("BLOCK_COUNT_LOCKED", "STRUCTURE", pair.part(), pair.optionId(), null)
                        : sectionIssue("BLOCK_COUNT_LOCKED", "STRUCTURE", context, null);
                failure.put("required", rowCount(slot.locked(), pair.locked()));
                failure.put("available", 0);
                failure.put("dimension", "COUNT");
                issues.key(failure);
                failure.put("key", failure.path("key").asText() + "|missing:" + slot.name(slot.locked().id())
                        + (context == null ? "|" + (pair.locked() == null ? "" : pair.locked().id()) : ""));
            } else if (context == null) {
                continue;
            } else if (slot.locked() == null) {
                failure = sectionIssue("BLOCK_COUNT_LOCKED", "STRUCTURE", context, null);
                blockContext(failure, slot.current());
                failure.put("required", 0);
                failure.put("available", rowCount(slot.current(), pair.current()));
                failure.put("dimension", "COUNT");
                issues.key(failure);
            } else {
                String changed = blockChange(slot.locked(), pair.locked(), slot.current(), pair.current());
                if (changed == null) continue;
                failure = sectionIssue("BLOCK_COUNT_LOCKED", "STRUCTURE", context, null);
                blockContext(failure, slot.current());
                failure.put("dimension", changed);
                switch (changed) {
                    case "SET_COUNT" -> {
                        failure.put("required", slot.locked().setCount());
                        failure.put("available", slot.current().setCount());
                    }
                    case "SET_SIZE" -> {
                        failure.put("required", slot.locked().setSize());
                        failure.put("available", slot.current().setSize());
                    }
                    default -> {
                        failure.put("required", rowCount(slot.locked(), pair.locked()));
                        failure.put("available", rowCount(slot.current(), pair.current()));
                    }
                }
                issues.key(failure);
            }
            found.add(failure);
        }
    }

    /** The answer type of a row the template locked ({@code answerTypeLocked}), the one lock a Ngữ văn row keeps (R-17). */
    private static boolean answerTypeChanged(Slot<QuestionBlock> slot) {
        return slot.locked() != null && slot.current() != null && Boolean.TRUE.equals(slot.locked().answerTypeLocked())
                && (slot.locked().questionType() != slot.current().questionType()
                        || slot.locked().childAnswerType() != slot.current().childAnswerType());
    }

    /**
     * What a locked row has to keep: its type, then for sets the set count and size and the answer type of every child
     * position (a mixed set keeps its type per position, H39), else the question count.
     */
    private static String blockChange(QuestionBlock locked, ExamSection lockedSection, QuestionBlock current,
                                      ExamSection currentSection) {
        if (locked.questionType() != current.questionType() || locked.childAnswerType() != current.childAnswerType()) {
            return "TYPE";
        }
        if (isSet(locked) || isSet(current)) {
            if (!Objects.equals(locked.setCount(), current.setCount())) return "SET_COUNT";
            if (!Objects.equals(locked.setSize(), current.setSize())) return "SET_SIZE";
            if (!childTypes(locked).equals(childTypes(current))) return "TYPE";
            return rowCount(locked, lockedSection) != rowCount(current, currentSection) ? "COUNT" : null;
        }
        return rowCount(locked, lockedSection) == rowCount(current, currentSection) ? null : "COUNT";
    }

    private static void recordResolvedBlockCounts(ExamSection section, Map<QuestionBlock, Integer> target) {
        if (section == null) return;
        ResolvedCounts resolved = BlockCounts.resolve(section, null);
        for (QuestionBlock block : section.blocks()) {
            Integer count = resolved.of(block.id());
            if (count != null) target.put(block, count);
        }
    }

    /**
     * The answer type each child position of a mixed set is bound to, by position: how the typed intervals are cut
     * does not matter, and conditions without an answer type (knowledge filters) are not part of it.
     */
    private static List<QuestionType> childTypes(QuestionBlock block) {
        int size = block.setSize() == null ? 0 : Math.clamp(block.setSize(), 0, QuestionSourcePort.MAX_SET_CHILDREN);
        List<QuestionType> types = new ArrayList<>(java.util.Collections.nCopies(size, (QuestionType) null));
        for (ChildCondition condition : block.childConditions()) {
            if (condition.answerType() == null || condition.from() == null || condition.to() == null) continue;
            for (int position = Math.max(1, condition.from()); position <= Math.min(size, condition.to()); position++) {
                types.set(position - 1, condition.answerType());
            }
        }
        return types;
    }

    /** Questions a row takes: resolved via {@link BlockCounts#resolve}. */
    private static int rowCount(QuestionBlock block, ExamSection section) {
        Integer count = BlockCounts.resolve(section, null).of(block.id());
        return count == null ? 0 : count;
    }

    /** A group is the same row when it has the same type, child type and template group code. */
    private static String blockSignature(QuestionBlock block) {
        return block.questionType() + "|" + block.childAnswerType() + "|" + block.templateGroupCode();
    }

    /**
     * Groups are matched regardless of activation: id first, then template group code when it uniquely identifies
     * one template group and one current group. Only after matching do we report active counterparts. Ambiguous
     * codes match nothing; a row is never picked arbitrarily.
     */
    private Set<QuestionBlock> reenabledBlocks(ExamStructureDocument locked) {
        List<QuestionBlock> omitted = new ArrayList<>();
        Map<String, Integer> codes = new HashMap<>();
        Set<String> templateIds = new LinkedHashSet<>();
        for (QuestionBlock block : templateBlocks(locked)) {
            if (block.id() != null) templateIds.add(block.id());
            if (block.templateGroupCode() != null) codes.merge(block.templateGroupCode(), 1, Integer::sum);
            if (Boolean.TRUE.equals(block.omitted())) omitted.add(block);
        }
        List<QuestionBlock> current = new ArrayList<>();
        for (SectionContext context : sections.values()) current.addAll(context.section.blocks());
        Set<QuestionBlock> matched = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        List<QuestionBlock> open = new ArrayList<>();
        for (QuestionBlock block : omitted) {
            boolean byId = false;
            if (block.id() != null && !block.id().isBlank()) {
                for (QuestionBlock candidate : current) {
                    if (block.id().equals(candidate.id())) {
                        if (!Boolean.TRUE.equals(candidate.omitted())) matched.add(candidate);
                        byId = true;
                    }
                }
            }
            if (!byId) open.add(block);
        }
        for (QuestionBlock block : open) {
            String code = block.templateGroupCode();
            if (code == null || codes.getOrDefault(code, 0) != 1) continue;
            List<QuestionBlock> same = current.stream()
                    .filter(candidate -> code.equals(candidate.templateGroupCode())).toList();
            if (same.size() == 1) {
                QuestionBlock candidate = same.getFirst();
                if (!Boolean.TRUE.equals(candidate.omitted())
                        && (candidate.id() == null || !templateIds.contains(candidate.id()))) matched.add(candidate);
            }
        }
        return matched;
    }

    /** Every group of a template structure, whatever part, section, subject pool or option holds it. */
    private static List<QuestionBlock> templateBlocks(ExamStructureDocument locked) {
        List<QuestionBlock> result = new ArrayList<>();
        for (ExamPart part : locked.parts()) {
            for (ExamSection section : part.sections()) result.addAll(section.blocks());
            for (ExamSection section : part.subjectPool()) result.addAll(section.blocks());
            for (ExamPartOption option : part.options()) {
                for (ExamSection section : option.sections()) result.addAll(section.blocks());
                result.addAll(option.blocks());
            }
        }
        return result;
    }

    /**
     * A template section and the section of the exam it is paired with; either side is null when unmatched.
     * {@code part} is the exam's part, or the template's when the exam has none; {@code literature} marks a Ngữ văn
     * section whose rows are free ({@link #literatureRowsFree}).
     */
    private record SectionPair(ExamPart part, String optionId, ExamSection locked, ExamSection current,
                               boolean literature) { }

    /** Template sections paired with the exam's; groups in {@code ignored} do not take part in the pairing. */
    private List<SectionPair> sectionPairs(ExamStructureDocument locked, Set<QuestionBlock> ignored) {
        List<SectionPair> result = new ArrayList<>();
        for (Slot<ExamPart> slot : partPairs(locked.parts(), document.parts())) {
            ExamPart base = slot.locked();
            ExamPart part = slot.current();
            ExamPart owner = part == null ? base : part;
            sectionPairs(result, owner, null, base == null ? List.of() : base.sections(),
                    part == null ? List.of() : part.sections(), ignored);
            sectionPairs(result, owner, null, base == null ? List.of() : base.subjectPool(),
                    part == null ? List.of() : part.subjectPool(), ignored);
            for (Slot<ExamPartOption> optionSlot : pair(base == null ? List.<ExamPartOption>of() : base.options(),
                    part == null ? List.<ExamPartOption>of() : part.options(), ExamPartOption::id,
                    ExamCheckRules::optionSignature, null, option -> 0)) {
                ExamPartOption lockedOption = optionSlot.locked();
                ExamPartOption currentOption = optionSlot.current();
                String optionId = currentOption == null ? lockedOption.id() : currentOption.id();
                sectionPairs(result, owner, optionId, optionSections(lockedOption), optionSections(currentOption), ignored);
            }
        }
        return result;
    }

    private void sectionPairs(List<SectionPair> out, ExamPart part, String optionId,
                              List<ExamSection> expected, List<ExamSection> actual, Set<QuestionBlock> ignored) {
        for (Slot<ExamSection> slot : pair(expected, actual, ExamSection::id,
                section -> sectionSignature(section, ignored), section -> sectionLooseKey(section, ignored),
                section -> section.questionCount() != null ? section.questionCount() : groupTotal(section))) {
            out.add(new SectionPair(part, optionId, slot.locked(), slot.current(), literatureRowsFree(slot, expected, actual)));
        }
    }

    /** Sections of an option, with its direct groups as the synthetic section the rest of the checker uses. */
    private static List<ExamSection> optionSections(ExamPartOption option) {
        if (option == null) return List.of();
        List<ExamSection> result = new ArrayList<>(option.sections());
        if (!option.blocks().isEmpty()) {
            result.add(syntheticDirectSection(option));
        }
        return result;
    }

    static ExamSection syntheticDirectSection(ExamPartOption option) {
        ExamSection holder = new ExamSection(option.id() + ":blocks", option.code(), null,
                null, null, null, null, option.blocks());
        ResolvedCounts resolved = BlockCounts.resolve(holder, null);
        int count = resolved.allocated() != null ? resolved.allocated()
                : option.blocks().stream().mapToInt(block -> {
                    Integer n = resolved.of(block.id());
                    return n == null ? 0 : n;
                }).sum();
        return new ExamSection(option.id() + ":blocks", option.code(), count,
                null, null, null, null, option.blocks());
    }

    /**
     * The scale lies above the paper by exactly the points of the groups a part has omitted (H49): the scale counts
     * a part that is never graded. Only exams loaded from a template with {@code omitted_locked}; null otherwise.
     */
    private ObjectNode scaleIncludesExcludedPart(BigDecimal target, BigDecimal paperPoints) {
        if (template.omittedLockedTemplate() == null) return null;
        BigDecimal gap = target.subtract(paperPoints);
        for (ExamPart part : document.parts()) {
            BigDecimal excluded = BigDecimal.ZERO;
            List<ExamSection> all = new ArrayList<>(part.sections());
            all.addAll(part.subjectPool());
            for (ExamPartOption option : part.options()) all.addAll(optionSections(option));
            for (ExamSection section : all) for (QuestionBlock block : section.blocks()) {
                if (!Boolean.TRUE.equals(block.omitted()) || block.requiredPointsPerQuestion() == null) continue;
                Integer configured = BlockCounts.configured(block);
                int count = configured == null ? 0 : configured;
                excluded = excluded.add(block.requiredPointsPerQuestion().multiply(BigDecimal.valueOf(count)));
            }
            if (excluded.signum() > 0 && excluded.compareTo(gap) == 0) {
                ObjectNode issue = issue("SCALE_INCLUDES_EXCLUDED_PART", "POINTS", part, null, null);
                issue.put("excludedPoints", excluded);
                return issue;
            }
        }
        return null;
    }

    /**
     * Questions the groups of a section really take, resolved through {@link BlockCounts#resolve}.
     */
    static int groupTotal(ExamSection section) {
        ResolvedCounts resolved = BlockCounts.resolve(section, null);
        if (resolved.allocated() != null) {
            return resolved.allocated();
        }
        int sum = 0;
        for (QuestionBlock block : section.blocks()) {
            Integer count = resolved.of(block.id());
            if (count != null) sum += count;
        }
        return sum;
    }

    /**
     * A template element and the element of the exam that corresponds to it; either side is null when unmatched.
     * {@code loose} marks a pair matched only by the coarser key: its identity changed, its counts are not comparable.
     */
    private record Slot<T>(T locked, T current, int index, boolean loose) {
        String name(String id) { return id == null || id.isBlank() ? "#" + index : id; }
    }

    /**
     * Parts by id, then as {@link #pair}. The Ngữ văn parts of an exam all look alike and their counts are free (R-17),
     * so those of a copy with new ids are matched by the template groups they hold, and the rest in order.
     */
    private static List<Slot<ExamPart>> partPairs(List<ExamPart> locked, List<ExamPart> current) {
        Map<ExamPart, String> ids = new java.util.IdentityHashMap<>();
        List<ExamPart> openLocked = literatureParts(locked, current);
        List<ExamPart> openCurrent = literatureParts(current, locked);
        for (ExamPart part : List.copyOf(openLocked)) {
            Set<String> groups = groupCodes(part);
            openCurrent.stream().filter(candidate -> !java.util.Collections.disjoint(groups, groupCodes(candidate)))
                    .findFirst().ifPresent(match -> {
                        match(ids, part, match);
                        openLocked.removeIf(open -> open == part);
                        openCurrent.removeIf(open -> open == match);
                    });
        }
        if (openLocked.size() == openCurrent.size()) {
            for (int i = 0; i < openLocked.size(); i++) match(ids, openLocked.get(i), openCurrent.get(i));
        }
        return pair(locked, current, part -> ids.getOrDefault(part, part.id()), ExamCheckRules::partSignature, null,
                part -> part.questionCount() == null ? 0 : part.questionCount());
    }

    private static void match(Map<ExamPart, String> ids, ExamPart locked, ExamPart current) {
        String id = "literature:" + ids.size();
        ids.put(locked, id);
        ids.put(current, id);
    }

    /** The parts of Ngữ văn alone whose id is not among the {@code others}. */
    private static List<ExamPart> literatureParts(List<ExamPart> parts, List<ExamPart> others) {
        Set<String> ids = new LinkedHashSet<>();
        others.forEach(part -> ids.add(part.id()));
        return new ArrayList<>(parts.stream().filter(part -> (part.id() == null || !ids.contains(part.id()))
                && !part.sections().isEmpty() && part.sections().stream().allMatch(ExamCheckRules::isLiterature)
                && part.subjectPool().isEmpty() && part.options().isEmpty()).toList());
    }

    private static Set<String> groupCodes(ExamPart part) {
        Set<String> codes = new LinkedHashSet<>();
        part.sections().forEach(section -> section.blocks().forEach(block -> codes.add(block.templateGroupCode())));
        codes.remove(null);
        return codes;
    }

    /**
     * Pairs by id first, then by content signature among the elements not claimed by an id. Elements of one
     * signature pair by equal count; if one of each is left they pair as a count change. Elements still open pair
     * loosely when exactly one of each shares the coarser key (if given). Everything else becomes a one-sided slot.
     * No position is ever used.
     */
    private static <T> List<Slot<T>> pair(List<T> locked, List<T> current, Function<T, String> id,
                                          Function<T, String> signature, Function<T, String> looseKey,
                                          ToIntFunction<T> count) {
        Map<String, Integer> byId = new HashMap<>();
        for (int i = 0; i < current.size(); i++) {
            String key = id.apply(current.get(i));
            if (key != null && !key.isBlank()) byId.putIfAbsent(key, i);
        }
        Set<Integer> claimed = new LinkedHashSet<>();
        Integer[] match = new Integer[locked.size()];
        boolean[] loose = new boolean[locked.size()];
        for (int i = 0; i < locked.size(); i++) {
            String key = id.apply(locked.get(i));
            Integer found = key == null ? null : byId.get(key);
            if (found != null && claimed.add(found)) match[i] = found;
        }
        Map<String, List<Integer>> openLocked = new LinkedHashMap<>();
        for (int i = 0; i < locked.size(); i++) {
            if (match[i] == null) openLocked.computeIfAbsent(signature.apply(locked.get(i)), key -> new ArrayList<>()).add(i);
        }
        for (Map.Entry<String, List<Integer>> group : openLocked.entrySet()) {
            List<Integer> open = new ArrayList<>();
            for (int i = 0; i < current.size(); i++) {
                if (!claimed.contains(i) && group.getKey().equals(signature.apply(current.get(i)))) open.add(i);
            }
            List<Integer> left = new ArrayList<>();
            for (int l : group.getValue()) {
                Integer equal = open.stream().filter(c -> count.applyAsInt(current.get(c)) == count.applyAsInt(locked.get(l)))
                        .findFirst().orElse(null);
                if (equal == null) {
                    left.add(l);
                } else {
                    open.remove(equal);
                    claimed.add(equal);
                    match[l] = equal;
                }
            }
            if (left.size() == 1 && open.size() == 1) {
                match[left.getFirst()] = open.getFirst();
                claimed.add(open.getFirst());
            }
        }
        if (looseKey != null) {
            Map<String, List<Integer>> looseLocked = new LinkedHashMap<>();
            for (int i = 0; i < locked.size(); i++) {
                if (match[i] == null) looseLocked.computeIfAbsent(looseKey.apply(locked.get(i)), key -> new ArrayList<>()).add(i);
            }
            for (Map.Entry<String, List<Integer>> group : looseLocked.entrySet()) {
                List<Integer> open = new ArrayList<>();
                for (int i = 0; i < current.size(); i++) {
                    if (!claimed.contains(i) && group.getKey().equals(looseKey.apply(current.get(i)))) open.add(i);
                }
                if (group.getValue().size() == 1 && open.size() == 1) {
                    match[group.getValue().getFirst()] = open.getFirst();
                    loose[group.getValue().getFirst()] = true;
                    claimed.add(open.getFirst());
                }
            }
        }
        List<Slot<T>> result = new ArrayList<>();
        for (int i = 0; i < locked.size(); i++) {
            result.add(new Slot<>(locked.get(i), match[i] == null ? null : current.get(match[i]), i, loose[i]));
        }
        for (int i = 0; i < current.size(); i++) {
            if (!claimed.contains(i)) result.add(new Slot<>(null, current.get(i), i, false));
        }
        return result;
    }

    /**
     * What a locked section is, independent of its id, order and counts: its subject plus its competency codes (section,
     * group and slot scopes) and the template group codes of its groups. Tag refinements, difficulty, grade and topic
     * settings are left out: administrators and users may tune them inside a locked section (H27).
     */
    static String sectionSignature(ExamSection section) {
        return sectionSignature(section, Set.of());
    }

    /** As {@link #sectionSignature(ExamSection)}, leaving out the groups in {@code ignored} (compared by identity). */
    private static String sectionSignature(ExamSection section, Set<QuestionBlock> ignored) {
        Set<String> codes = new java.util.TreeSet<>();
        scopeCodes(codes, section.knowledgeScope());
        for (QuestionBlock block : section.blocks()) {
            if (Boolean.TRUE.equals(block.omitted()) || ignored.contains(block)) continue;
            if (block.templateGroupCode() != null) codes.add("g:" + block.templateGroupCode());
            scopeCodes(codes, block.knowledgeScope());
            block.slots().forEach(slot -> scopeCodes(codes, slot.knowledgeScope()));
        }
        return section.subjectCode() + "|" + codes;
    }

    /**
     * Coarser key of a section: subject plus template group codes, without competencies. Pairs a section whose
     * competency filter was edited with its template section when that correspondence is unique in its parent.
     */
    private static String sectionLooseKey(ExamSection section) {
        return sectionLooseKey(section, Set.of());
    }

    private static String sectionLooseKey(ExamSection section, Set<QuestionBlock> ignored) {
        Set<String> groups = new java.util.TreeSet<>();
        for (QuestionBlock block : section.blocks()) {
            if (!Boolean.TRUE.equals(block.omitted()) && !ignored.contains(block) && block.templateGroupCode() != null) {
                groups.add(block.templateGroupCode());
            }
        }
        return section.subjectCode() + "|" + groups;
    }

    private static void scopeCodes(Set<String> codes, vn.unicom.thi360.exam.domain.KnowledgeScope scope) {
        if (scope != null) scope.competencyCodes().forEach(code -> codes.add("c:" + code));
    }

    /**
     * A part is identified by its own code source, the subjects of its sections, subject pool and options, and the
     * kind and code of its options; never by the content of those sections, so a section-local edit stays local.
     */
    static String partSignature(ExamPart part) {
        Set<String> subjects = new java.util.TreeSet<>();
        part.sections().forEach(section -> subjects.add(String.valueOf(section.subjectCode())));
        part.subjectPool().forEach(section -> subjects.add("p:" + section.subjectCode()));
        List<String> options = new ArrayList<>();
        for (ExamPartOption option : part.options()) {
            options.add(optionSignature(option));
        }
        java.util.Collections.sort(options);
        String source = part.codeSource() == null ? "-" : part.codeSource().source() + "/" + part.codeSource().branch();
        return source + "|" + subjects + "|" + options;
    }

    /** An option is its kind, its code and the subjects of its sections. */
    private static String optionSignature(ExamPartOption option) {
        Set<String> subjects = new java.util.TreeSet<>();
        option.sections().forEach(section -> subjects.add(String.valueOf(section.subjectCode())));
        return option.kind() + "|" + option.code() + "|" + subjects;
    }

    /** Find catalog combination subjects absent from the part's code-sourced subject pool. */
    public List<ObjectNode> combinationIssues() {
        List<ObjectNode> found = new ArrayList<>();
        for (ExamPart part : document.parts()) {
            if (part.codeSource() == null) continue;
            Map<String, List<String>> combinations = combinationsByPart.getOrDefault(part.id(), Map.of());
            Set<String> available = new LinkedHashSet<>();
            part.subjectPool().forEach(section -> available.add(section.subjectCode()));
            Map<String, ObjectNode> missing = new LinkedHashMap<>();
            combinations.forEach((code, subjects) -> {
                for (String subject : subjects) {
                    if (available.contains(subject)) continue;
                    ObjectNode failure = missing.computeIfAbsent(subject, ignored -> {
                        ObjectNode value = issue("COMBINATION_SUBJECT_MISSING", "STRUCTURE", part, null, null);
                        value.put("subjectCode", subject);
                        value.put("key", value.path("key").asText() + "|" + subject);
                        return value;
                    });
                    ArrayNode codes = failure.withArray("affectedCodes");
                    boolean present = false;
                    for (var value : codes) if (code.equals(value.asText())) present = true;
                    if (!present) codes.add(code);
                }
            });
            found.addAll(missing.values());
        }
        return found;
    }

    /** Detect inputs that the solver's strict value records cannot represent, including old jsonb. */
    List<ObjectNode> unrepresentable() {
        List<ObjectNode> found = new ArrayList<>();
        found.addAll(combinationIssues());
        for (ExamPart part : document.parts()) {
            if (isChoice(part) && part.codeSource() == null && (part.participation().choose() == null || part.participation().choose() < 1
                    || part.participation().choose() > part.options().size())) {
                found.add(issue("OPTION_EMPTY", "STRUCTURE", part, null, null));
            }
            for (ExamPartOption option : part.options()) {
                if (!option.blocks().isEmpty() && option.kind() != OptionKind.SUBJECT) {
                    found.add(issue("OPTION_EMPTY", "STRUCTURE", part, option.id(), null));
                }
                if (!option.blocks().isEmpty() && option.kind() == OptionKind.SUBJECT
                        && option.blocks().stream().anyMatch(block -> BlockCounts.isRemainder(block)
                                || BlockCounts.rowForm(block) == RowForm.PERCENT)) {
                    found.add(issue("SECTION_TOTAL_MISMATCH", "STRUCTURE", part, option.id(), null));
                }
                if (option.kind() == OptionKind.SUBJECT_CHOICE) {
                    ObjectNode invalid = choiceIssue(part, option);
                    if (invalid != null) found.add(invalid);
                    if (invalid == null && option.countsByPick().stream().distinct().count() > 1) {
                        int fullCount = option.countsByPick().stream().mapToInt(Integer::intValue).max().orElse(0);
                        for (ExamSection section : option.sections()) {
                            int count = section.questionCount() == null ? fullCount : section.questionCount();
                            ResolvedCounts resolved = BlockCounts.resolve(section, count);
                            int singles = 0;
                            for (QuestionBlock block : section.blocks()) {
                                if (Boolean.TRUE.equals(block.omitted()) || isSet(block)) continue;
                                Integer rowCount = resolved.of(block.id());
                                if (rowCount != null) singles += rowCount;
                            }
                            if (singles < 2) {
                                ObjectNode failure = issue("SUBJECT_CHOICE_TRIM_IMPOSSIBLE", "STRUCTURE", part, option.id(), section);
                                failure.put("required", 2);
                                failure.put("available", singles);
                                found.add(failure);
                            }
                        }
                    }
                }
            }
        }
        for (SectionContext context : sections.values()) {
            ExamSection section = context.section;
            if (section.id() == null || section.subjectCode() == null) {
                found.add(issue("INFO_MISSING", "INFO", context.part, context.optionId, section));
            }
            long remainders = section.blocks().stream().filter(BlockCounts::isRemainder).count();
            if (remainders > 1) found.add(issue("SECTION_TOTAL_MISMATCH", "STRUCTURE", context.part, context.optionId, section));
            if (section.answerQuotas() != null) {
                checkAnswerQuotas(found, context, section.answerQuotas());
            }
            fractionalMatrix(found, context, null, section.matrix());
            // With a MAPID mode the rules are the source of truth: the legacy topic quotas are ignored (UNI-2758).
            if (section.mapidMode() == null) topicQuotas(found, context, null, section.topicQuotas());
            found.addAll(mapidConflicts(context));
            found.addAll(mapidGroupMissing(context));
            for (QuestionBlock block : section.blocks()) {
                if (Boolean.TRUE.equals(block.omitted())) continue;
                if (block.childConditions().stream().anyMatch(condition -> condition.from() == null || condition.to() == null
                        || condition.from() < 1 || condition.from() > condition.to()
                        || condition.to() > QuestionSourcePort.MAX_SET_CHILDREN)) {
                    ObjectNode invalid = sectionIssue("SECTION_INCOMPLETE", "STRUCTURE", context, null);
                    blockContext(invalid, block); found.add(issues.key(invalid));
                }
                if (block.id() == null) found.add(issue("OPTION_EMPTY", "STRUCTURE", context.part, context.optionId, section));
                if (isSet(block) && !(block.questionCount() != null && block.setCount() == null && block.setSize() == null)
                        && (block.setCount() == null || block.setCount() <= 0
                        || block.setSize() == null || block.setSize() <= 0)) {
                    ObjectNode invalid = sectionIssue("SET_SIZE_MISMATCH", "QUESTION_SET", context, null);
                    blockContext(invalid, block); found.add(issues.key(invalid));
                }
                if (section.mapidMode() == null) topicQuotas(found, context, block, block.topicQuotas());
                fractionalMatrix(found, context, block, block.matrix());
            }
        }
        return found;
    }

    /**
     * MAPID_RULE_GROUP_MISSING (UNI-2758): a saved rule of a MATRIX section names a group the section no longer has.
     * The compiler skips such a rule so check and preview still run; the error names the rule and blocks publish.
     */
    private List<ObjectNode> mapidGroupMissing(SectionContext context) {
        List<ObjectNode> found = new ArrayList<>();
        if (context.section.mapidMode() != vn.unicom.thi360.exam.domain.MapidMode.MATRIX) return found;
        for (var rule : context.section.mapidRules()) {
            if (rule.groupId() == null
                    || context.section.blocks().stream().anyMatch(block -> rule.groupId().equals(block.id()))) continue;
            ObjectNode failure = sectionIssue("MAPID_RULE_GROUP_MISSING", "MATRIX", context, null);
            failure.put("ruleId", rule.id());
            ArrayNode nodes = failure.putArray("nodeIds");
            rule.nodeIds().forEach(node -> nodes.add(node.toString()));
            issues.key(failure);
            failure.put("key", failure.path("key").asText() + "|" + rule.id());
            found.add(failure);
        }
        return found;
    }

    /** MAPID_RULE_CONFLICT (UNI-2758): one error per set of rules that cannot hold together; blocks publish. */
    private List<ObjectNode> mapidConflicts(SectionContext context) {
        List<ObjectNode> found = new ArrayList<>();
        for (MapidRuleConflicts.Conflict conflict : MapidRuleConflicts.find(context.section, topicParents)) {
            ObjectNode failure = sectionIssue("MAPID_RULE_CONFLICT", "MATRIX", context, null);
            if (conflict.blockId() != null) {
                for (QuestionBlock block : context.section.blocks()) {
                    if (conflict.blockId().equals(block.id())) blockContext(failure, block);
                }
            }
            failure.put("ruleId", conflict.ruleIds().getFirst());
            ArrayNode ruleIds = failure.putArray("ruleIds");
            conflict.ruleIds().forEach(ruleIds::add);
            failure.put("conflictKind", conflict.kind());
            if (conflict.required() != null) failure.put("required", conflict.required());
            if (conflict.available() != null) failure.put("available", conflict.available());
            issues.key(failure);
            failure.put("key", failure.path("key").asText() + "|" + conflict.kind() + "|" + String.join(",", conflict.ruleIds()));
            found.add(failure);
        }
        return found;
    }

    private void topicQuotas(List<ObjectNode> found, SectionContext context, QuestionBlock block,
                             List<TopicQuota> quotas) {
        for (TopicQuota quota : quotas) {
            if (quota.enforcement() != QuotaEnforcement.REFERENCE && quota.basis() != null
                    && quota.basis() != QuotaBasis.QUESTION) {
                ObjectNode failure = sectionIssue("REQUIRED_BASIS_UNSUPPORTED", "MATRIX", context, null);
                if (block != null) blockContext(failure, block);
                found.add(issues.key(failure));
            }
            if (quota.enforcement() != QuotaEnforcement.REFERENCE && quota.nodeIds().isEmpty()) {
                ObjectNode failure = sectionIssue("TOPIC_QUOTA_MAPPING_MISSING", "MATRIX", context, null);
                if (block != null) blockContext(failure, block);
                issues.key(failure);
                if (quota.id() != null) failure.put("key", failure.path("key").asText() + "|" + quota.id());
                found.add(failure);
            }
        }
        for (int i = 0; i < quotas.size(); i++) {
            for (int j = i + 1; j < quotas.size(); j++) {
                for (UUID first : quotas.get(i).nodeIds()) for (UUID second : quotas.get(j).nodeIds()) {
                    if (isAncestor(first, second) || isAncestor(second, first)) {
                        ObjectNode failure = sectionIssue("TOPIC_QUOTA_NESTED", "MATRIX", context, null);
                        if (block != null) blockContext(failure, block);
                        found.add(issues.key(failure));
                        return;
                    }
                }
            }
        }
    }

    private boolean isAncestor(UUID ancestor, UUID node) {
        Set<UUID> visited = new LinkedHashSet<>();
        UUID current = topicParents.get(node);
        while (current != null && visited.add(current)) {
            if (current.equals(ancestor)) return true;
            current = topicParents.get(current);
        }
        return false;
    }
    /** Identifies a selected question or group; affected codes must already be restricted to its path. */
    public record EvidenceLocation(String partId, String sectionId, String subjectCode, String blockId,
                                   Integer slotIndex, Integer childPosition, String pathId,
                                   List<String> affectedCodes) { }

    /**
     * Null fact means unavailable, not false. Facts must describe a question in the proved witness.
     * {@code statementPointsEven} is set only for a True/False question in a block that takes statements of equal points
     * (SP2E scored per statement, FU-BE9-2): false when its statements do not each carry those points.
     */
    public record WitnessFact(EvidenceLocation location, String questionCode, Boolean hasAnswerKey,
                              Boolean hasScoringRule, Boolean attachmentsReadable, Boolean statementPointsEven) {
        public WitnessFact(EvidenceLocation location, String questionCode, Boolean hasAnswerKey,
                           Boolean hasScoringRule, Boolean attachmentsReadable) {
            this(location, questionCode, hasAnswerKey, hasScoringRule, attachmentsReadable, null);
        }
    }

    public enum FilterKind { ITEM_SHAPE, ANSWER_FORMAT, CHILD_CONDITION, AUDIO, POINTS }

    /** Counts use the selection unit (individual questions or complete sets), with only this filter removed. */
    public record FilterEvidence(EvidenceLocation location, FilterKind kind, int required,
                                 long availableWithoutFilter, long availableWithFilter) { }

    public List<ObjectNode> witnessIssues(List<WitnessFact> facts) {
        List<ObjectNode> found = new ArrayList<>();
        for (WitnessFact fact : facts) {
            if (Boolean.FALSE.equals(fact.hasAnswerKey()) || Boolean.FALSE.equals(fact.hasScoringRule())) {
                found.add(witnessIssue("QUESTION_NOT_PLAYABLE", fact));
            }
            if (Boolean.FALSE.equals(fact.attachmentsReadable())) {
                found.add(witnessIssue("ATTACHMENT_MISSING", fact));
            }
            if (Boolean.FALSE.equals(fact.statementPointsEven())) {
                found.add(witnessIssue("STATEMENT_POINTS_UNEVEN", fact));
            }
        }
        return found;
    }

    public List<ObjectNode> filterIssues(List<FilterEvidence> evidence) {
        List<ObjectNode> found = new ArrayList<>();
        for (FilterEvidence item : evidence) {
            if (item.availableWithoutFilter() < item.required() || item.availableWithFilter() >= item.required()) continue;
            String code = switch (item.kind()) {
                case ITEM_SHAPE -> "ITEM_SHAPE_SHORTAGE";
                case ANSWER_FORMAT -> "ANSWER_FORMAT_SHORTAGE";
                case CHILD_CONDITION -> "CHILD_CONDITION_SHORTAGE";
                case AUDIO -> "AUDIO_SHORTAGE";
                case POINTS -> "POINTS_SHORTAGE";
            };
            ObjectNode failure = evidenceIssue(code, item.location());
            failure.put("required", item.required());
            failure.put("available", item.availableWithFilter());
            found.add(issues.key(failure));
        }
        return found;
    }

    /** Required-vs-available evidence for one declared topic quota (BE-4b supplies counts). */
    public record TopicQuotaEvidence(EvidenceLocation location, String quotaId, int required,
                                     long available) { }

    /** One combination's serving content: code, ordered subjects and branch (K13). */
    public record CombinationContent(String code, List<String> subjectCodes, String branch) {
        public CombinationContent {
            subjectCodes = subjectCodes == null ? List.of() : List.copyOf(subjectCodes);
        }
    }

    /** Topic quotas the source cannot satisfy (BE-4b wires the counts). */
    public List<ObjectNode> topicQuotaIssues(List<TopicQuotaEvidence> evidence) {
        List<ObjectNode> found = new ArrayList<>();
        for (TopicQuotaEvidence item : evidence) {
            if (item.available() >= item.required()) continue;
            ObjectNode failure = evidenceIssue("TOPIC_QUOTA_INFEASIBLE", item.location());
            failure.put("required", item.required());
            failure.put("available", item.available());
            issues.key(failure);
            if (item.quotaId() != null) failure.put("key", failure.path("key").asText() + "|" + item.quotaId());
            SectionContext context = sections.get(item.location().sectionId());
            // A compiled quota carries its MAPID rule's id: the shortage names the rule and its nodes (UNI-2758).
            if (context != null) MapidRuleNaming.name(failure, context.section, item.quotaId());
            found.add(failure);
        }
        return found;
    }

    /**
     * Warn when the combination list a published version was solved against differs from the
     * catalog's current list by content (code, ordered subjects, branch). BE-9 supplies both lists.
     */
    public List<ObjectNode> combinationListIssues(List<CombinationContent> served,
                                                List<CombinationContent> current) {
        Map<String, CombinationContent> before = new LinkedHashMap<>();
        served.forEach(item -> before.put(item.code(), item));
        Map<String, CombinationContent> after = new LinkedHashMap<>();
        current.forEach(item -> after.put(item.code(), item));
        List<String> changed = new ArrayList<>();
        for (var entry : before.entrySet()) {
            CombinationContent now = after.get(entry.getKey());
            if (now == null || !entry.getValue().equals(now)) changed.add(entry.getKey());
        }
        for (var entry : after.entrySet()) {
            if (!before.containsKey(entry.getKey())) changed.add(entry.getKey());
        }
        if (changed.isEmpty()) return List.of();
        ObjectNode warning = issues.create("COMBINATION_LIST_CHANGED", "STRUCTURE", "WARNING");
        issues.key(warning);
        ArrayNode codes = warning.withArray("affectedCodes");
        changed.forEach(codes::add);
        return List.of(warning);
    }

    private ObjectNode witnessIssue(String code, WitnessFact fact) {
        ObjectNode failure = evidenceIssue(code, fact.location());
        failure.putArray("questionCodes").add(fact.questionCode());
        issues.key(failure);
        failure.put("key", failure.path("key").asText() + "|" + fact.questionCode());
        return failure;
    }

    private ObjectNode evidenceIssue(String code, EvidenceLocation where) {
        ObjectNode failure = issues.create(code, "SOURCE", "ERROR");
        failure.put("partId", where.partId());
        failure.put("sectionId", where.sectionId());
        failure.put("subjectCode", where.subjectCode());
        failure.put("blockId", where.blockId());
        ObjectNode location = failure.putObject("location");
        if (where.slotIndex() != null) location.put("slotIndex", where.slotIndex());
        if (where.childPosition() != null) location.put("childPosition", where.childPosition());
        if (where.pathId() != null) location.put("pathId", where.pathId());
        ArrayNode affected = failure.withArray("affectedCodes");
        if (where.affectedCodes() != null) where.affectedCodes().forEach(affected::add);
        return failure;
    }

    /**
     * R-12 issues in saved code-source pool entries whose subject is on no evaluated path. {@code evaluatedSubjects}
     * maps a part to the subjects of the sections of its options that the solver actually received: a combination that
     * lacks a pool subject is a placeholder with no sections, so a subject kept only by such combinations is unused
     * too, although the active catalog lists it.
     */
    List<ObjectNode> unusedPoolLimits(Map<String, Set<String>> evaluatedSubjects) {
        List<ObjectNode> found = new ArrayList<>();
        for (ExamPart part : document.parts()) {
            if (part.codeSource() == null) continue;
            Set<String> used = evaluatedSubjects.getOrDefault(part.id(), Set.of());
            for (ExamSection section : part.subjectPool()) {
                if (used.contains(section.subjectCode())) continue;
                SectionContext context = sections.get(section.id());
                if (context == null) continue;
                int count = section.questionCount() == null ? 0 : section.questionCount();
                subjectFormLimits(found, context, count, BlockCounts.resolve(section, count));
            }
        }
        return dedupe(found);
    }

    List<ObjectNode> path(PathResult result) {
        List<ObjectNode> found = new ArrayList<>();
        for (var selected : result.path().chosen()) {
            ExamPartOption option = options.get(selected.optionId());
            ExamPart part = parts.get(selected.partId());
            // An option id is authored; a generated option ("partId:CODE") with the same id has no authored record.
            if (option == null || part == null || !part.options().contains(option)) continue;
            if (Boolean.FALSE.equals(option.expertConfirmed())) found.add(issue("OPTION_UNCONFIRMED", "STRUCTURE", part, option.id(), null));
            if (option.kind() == OptionKind.SUBJECT_CHOICE) {
                ObjectNode invalid = choiceIssue(part, option);
                if (invalid != null) found.add(invalid);
            }
        }
        Map<String, Set<Integer>> possible = new HashMap<>();
        for (var picks : result.path().picks()) for (SubjectPick pick : picks) {
            for (int i = 0; i < pick.sections().size(); i++) {
                possible.computeIfAbsent(pick.sections().get(i).sectionId(), ignored -> new LinkedHashSet<>()).add(pick.counts().get(i));
            }
        }
        for (SectionOnPath section : result.path().sections()) {
            int count = section.questionCount() == null ? 0 : section.questionCount();
            section(found, section.sectionId(), count, Set.of(count));
        }
        for (var entry : possible.entrySet()) for (int count : entry.getValue()) section(found, entry.getKey(), count, entry.getValue());
        totals(found, result);
        return dedupe(found);
    }

    private void totals(List<ObjectNode> found, PathResult result) {
        List<List<SubjectPick>> tuples = new ArrayList<>();
        product(result.path().picks(), 0, new ArrayList<>(), tuples);
        for (List<SubjectPick> tuple : tuples) {
            List<ObjectNode> tupleIssues = new ArrayList<>();
            totalsForTuple(tupleIssues, result, tuple);
            if (!tuple.isEmpty()) {
                for (ObjectNode issue : tupleIssues) {
                    var selection = issue.putArray("selection");
                    StringBuilder suffix = new StringBuilder();
                    for (SubjectPick pick : tuple) {
                        for (int i = 0; i < pick.sections().size(); i++) {
                            String id = pick.sections().get(i).sectionId();
                            int count = pick.counts().get(i);
                            var entry = selection.addObject();
                            entry.put("sectionId", id);
                            entry.put("count", count);
                            suffix.append('|').append(id.length()).append(':').append(id).append(':').append(count);
                        }
                    }
                    issue.put("key", issue.path("key").asText() + suffix);
                }
            }
            found.addAll(tupleIssues);
        }
    }

    private static void product(List<List<SubjectPick>> choices, int index, List<SubjectPick> prefix,
                                List<List<SubjectPick>> out) {
        if (index == choices.size()) { out.add(List.copyOf(prefix)); return; }
        for (SubjectPick pick : choices.get(index)) {
            prefix.add(pick);
            product(choices, index + 1, prefix, out);
            prefix.removeLast();
        }
    }

    private void totalsForTuple(List<ObjectNode> found, PathResult result, List<SubjectPick> tuple) {
        List<SectionOnPath> counted = new ArrayList<>(result.path().sections());
        for (SubjectPick pick : tuple) counted.addAll(pick.resolvedSections());
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, Integer> actualCounts = new LinkedHashMap<>();
        Map<String, BigDecimal> points = new LinkedHashMap<>();
        Set<String> missingPoints = new LinkedHashSet<>();
        Set<String> partsWithOmitted = new LinkedHashSet<>();
        Set<String> partsWithActiveBlocks = new LinkedHashSet<>();
        int total = 0;
        for (SectionOnPath section : counted) {
            SectionContext context = sections.get(section.sectionId());
            if (context == null) continue;
            int count = section.questionCount() == null ? 0 : section.questionCount();
            counts.merge(context.part.id(), count, Integer::sum);
            ExamPartOption option = context.optionId == null ? null : options.get(context.optionId);
            boolean subjectChoice = option != null && option.kind() == OptionKind.SUBJECT_CHOICE;
            if (subjectChoice) total += count;
            ResolvedCounts resolved = BlockCounts.resolve(context.section, count);
            for (QuestionBlock block : context.section.blocks()) {
                if (Boolean.TRUE.equals(block.omitted())) {
                    partsWithOmitted.add(context.part.id());
                    continue;
                }
                partsWithActiveBlocks.add(context.part.id());
                Integer resolvedCount = resolved.of(block.id());
                int groupCount = resolvedCount == null ? 0 : resolvedCount;
                actualCounts.merge(context.part.id(), groupCount, Integer::sum);
                if (!subjectChoice) total += groupCount;
                if (groupCount == 0) {
                    missingPoints.add(context.part.id());
                    continue;
                }
                if (block.requiredPointsPerQuestion() == null) {
                    missingPoints.add(context.part.id());
                    if (exam.getMaxScore() != null && !isReview()) {
                        ObjectNode issue = sectionIssue("POINTS_TOTAL_MISMATCH", "POINTS", context, null);
                        blockContext(issue, block);
                        found.add(issues.key(issue));
                    }
                } else {
                    points.merge(context.part.id(), block.requiredPointsPerQuestion()
                            .multiply(BigDecimal.valueOf(groupCount)), BigDecimal::add);
                }
            }
        }
        for (SubjectPick pick : tuple) {
            ExamPartOption option = options.get(pick.optionId());
            if (option == null || option.countsByPick() == null) continue;
            int drop = pick.totalCount() - option.countsByPick().stream().mapToInt(Integer::intValue).sum();
            if (drop <= 0) continue;
            SectionContext context = pick.sections().isEmpty() ? null : sections.get(pick.sections().getFirst().sectionId());
            if (context == null) continue;
            counts.merge(context.part.id(), -drop, Integer::sum);
            actualCounts.merge(context.part.id(), -drop, Integer::sum);
            total -= drop;
            long natural = pick.sections().stream().filter(section -> "NATURAL".equals(section.choiceGroup())).count();
            long social = pick.sections().stream().filter(section -> "SOCIAL".equals(section.choiceGroup())).count();
            String trimmedGroup = natural == 0 || social == 0 ? null : natural < social ? "NATURAL" : "SOCIAL";
            List<BigDecimal> singlePoints = pick.sections().stream()
                    .filter(section -> trimmedGroup == null || trimmedGroup.equals(section.choiceGroup()))
                    .map(section -> sections.get(section.sectionId()))
                    .filter(Objects::nonNull).flatMap(section -> section.section.blocks().stream())
                    .filter(block -> !Boolean.TRUE.equals(block.omitted()) && !isSet(block))
                    .map(QuestionBlock::requiredPointsPerQuestion).filter(Objects::nonNull).distinct().toList();
            if (singlePoints.size() == 1) {
                points.merge(context.part.id(), singlePoints.getFirst().multiply(BigDecimal.valueOf(-drop)), BigDecimal::add);
            }
        }
        BigDecimal totalPoints = BigDecimal.ZERO;
        for (ExamPart part : document.parts()) {
            int count = counts.getOrDefault(part.id(), 0);
            boolean intentionallyOmitted = count == 0 && partsWithOmitted.contains(part.id())
                    && !partsWithActiveBlocks.contains(part.id());
            if (actualCounts.getOrDefault(part.id(), 0) == 0 && !intentionallyOmitted) {
                found.add(issue("PART_EMPTY", "STRUCTURE", part, null, null));
            }
            if (part.questionCount() != null && part.questionCount() != count) {
                ObjectNode issue = issue("PART_TOTAL_MISMATCH", "STRUCTURE", part, null, null);
                issue.put("required", part.questionCount()); issue.put("available", count); found.add(issue);
            }
            BigDecimal actual = points.getOrDefault(part.id(), BigDecimal.ZERO);
            totalPoints = totalPoints.add(actual);
            if (part.maxPoints() != null && !missingPoints.contains(part.id()) && differs(actual, part.maxPoints())) {
                ObjectNode issue = issue("PART_POINTS_MISMATCH", "POINTS", part, null, null);
                issue.put("required", part.maxPoints()); issue.put("available", actual); found.add(issue);
            }
        }
        if (exam.getQuestionCount() != total) {
            ObjectNode issue = issue("PATH_TOTAL_MISMATCH", "STRUCTURE", null, null, null);
            issue.put("required", exam.getQuestionCount()); issue.put("available", total); found.add(issue);
        }
        BigDecimal target = pointsTarget(exam);
        if (target != null && !isReview() && missingPoints.isEmpty() && differs(totalPoints, target)) {
            ObjectNode issue = scaleIncludesExcludedPart(target, totalPoints);
            if (issue == null) issue = issue("POINTS_TOTAL_MISMATCH", "POINTS", null, null, null);
            issue.put("required", target); issue.put("available", totalPoints); found.add(issue);
        }
    }

    /**
     * A review exam (BE spec D11) scores LINEAR against the raw maximum of its own paper, so its check never
     * requires a fixed raw total: no POINTS_TOTAL_MISMATCH, neither per block nor for the total.
     */
    private boolean isReview() {
        return "REVIEW".equals(exam.getBuildMode());
    }

    /** The scale the points of a paper must add up to; null when the exam has none. */
    static BigDecimal pointsTarget(Exam exam) {
        return "LINEAR".equals(exam.getPracticeScoring()) ? exam.getReferenceMax() : exam.getMaxScore();
    }

    static boolean differs(BigDecimal left, BigDecimal right) {
        return left.subtract(right).abs().compareTo(new BigDecimal("0.000001")) > 0;
    }

    private void section(List<ObjectNode> found, String id, int count, Set<Integer> possible) {
        SectionContext context = sections.get(id);
        if (context == null) return;
        ExamSection section = context.section;
        boolean varies = possible.size() > 1;
        int min = possible.stream().mapToInt(Integer::intValue).min().orElse(count);
        ResolvedCounts resolved = BlockCounts.resolve(section, count);
        subjectFormLimits(found, context, count, resolved);
        List<QuestionBlock> remaining = section.blocks().stream().filter(BlockCounts::isRemainder).toList();
        if (!remaining.isEmpty()) {
            ResolvedCounts atMin = min == count ? resolved : BlockCounts.resolve(section, min);
            int fixedAtMin = sumResolved(section, atMin, false);
            if (remaining.size() > 1 || fixedAtMin > min) {
                ObjectNode issue = sectionIssue("SECTION_TOTAL_MISMATCH", "STRUCTURE", context, varies ? count : null);
                issue.put("required", min); issue.put("available", fixedAtMin); found.add(issues.key(issue));
            }
        } else {
            Integer allocated = resolved.allocated();
            int actualTotal = allocated != null ? allocated : sumResolved(section, resolved, true);
            if (allocated == null || actualTotal != count) {
                ObjectNode issue = sectionIssue("SECTION_TOTAL_MISMATCH", "STRUCTURE", context, varies ? count : null);
                issue.put("required", count); issue.put("available", actualTotal); found.add(issues.key(issue));
            }
        }
        // A standard exam must name an answer type per block. A review exam's "Bất kỳ" (questionType null, no answer
        // quotas) means any type, which SolverInputBuilder already generates, so the rule does not apply to it.
        if (!isReview() && section.answerQuotas() == null) for (QuestionBlock block : section.blocks()) {
            if (Boolean.TRUE.equals(block.omitted())) continue;
            if (block.questionType() == null && !isSet(block)) {
                ObjectNode issue = sectionIssue("GROUP_ANSWER_TYPE_MISSING", "STRUCTURE", context, varies ? count : null);
                blockContext(issue, block); found.add(issues.key(issue));
            }
        }
        boolean countVaries = varies && ((section.answerQuotas() != null && section.answerQuotas().unit() == MatrixUnit.COUNT)
                || (section.matrix() != null && section.matrix().unit() == MatrixUnit.COUNT));
        if (section.answerQuotas() != null
                && !AnswerQuotaRoute.of(section.answerQuotas(), structureRules()).needsNewResolution()) {
            values(found, context, null, section.answerQuotas().items().stream().map(value -> value.value()).toList(),
                    section.answerQuotas().unit(), count, null, "ANSWER_QUOTA_TOTAL_MISMATCH", countVaries, varies ? count : null);
        }
        matrix(found, context, null, section.matrix(), count, "SUBJECT_MATRIX_TOTAL_MISMATCH", countVaries, varies ? count : null);
        for (QuestionBlock block : section.blocks()) {
            if (Boolean.TRUE.equals(block.omitted())) continue;
            Integer groupCount = resolved.of(block.id());
            if (isSet(block) && block.questionCount() != null
                    && !(block.setCount() == null && block.setSize() == null)
                    && (block.setCount() == null || block.setSize() == null || block.setCount() * block.setSize() != block.questionCount())) {
                ObjectNode issue = sectionIssue("SET_SIZE_MISMATCH", "QUESTION_SET", context, varies ? count : null);
                blockContext(issue, block); issue.put("required", block.questionCount());
                issue.put("available", (block.setCount() == null ? 0 : block.setCount()) * (block.setSize() == null ? 0 : block.setSize()));
                found.add(issues.key(issue));
            }
            if (groupCount != null) {
                matrix(found, context, block, block.matrix(), groupCount, "MATRIX_TOTAL_MISMATCH", false, varies ? count : null);
            }
        }
        rowDifficulty(found, context);
    }

    private static int sumResolved(ExamSection section, ResolvedCounts resolved, boolean includeRemainders) {
        int sum = 0;
        for (QuestionBlock block : section.blocks()) {
            if (!includeRemainders && BlockCounts.isRemainder(block)) continue;
            Integer count = resolved.of(block.id());
            if (count != null) sum += count;
        }
        return sum;
    }

    /** FTM R-16, one error per level at the subject; a review exam keeps its own shape. */
    private void rowDifficulty(List<ObjectNode> found, SectionContext context) {
        if (isReview() || context.directBlocks()) return;
        for (var mismatch : SectionRowDifficulty.find(context.section, options.get(context.optionId))) {
            ObjectNode failure = sectionIssue(SectionRowDifficulty.CODE, "MATRIX", context, null);
            failure.put("dimension", "DIFFICULTY");
            failure.put("difficultyCode", mismatch.difficultyCode());
            failure.put("required", mismatch.subject());
            failure.put("available", mismatch.rows());
            found.add(issues.key(failure));
        }
    }

    /**
     * FTM R-12: the set count and set size of the science subjects of HSA and QDA, and the short-answer minimum of
     * Lý, Hóa, Sinh. Standard exams only; a review exam keeps its own shape. Located at the subject, not at a block.
     * The rule reads the sections of {@code sections}, {@code subjectPool} and {@code options[].sections}; the blocks
     * a SUBJECT option holds directly ({@code options[].blocks}) carry no stored {@code subjectCode}, so the holder this
     * class builds for them ({@code SectionContext.directBlocks}) is no subject section here, and
     * {@link ExamCheckValidity#rulesChanged} reads the same three arrays.
     */
    private void subjectFormLimits(List<ObjectNode> found, SectionContext context, int count, ResolvedCounts resolved) {
        if (isReview() || context.directBlocks()) return;
        ExamSection section = context.section;
        SubjectFormLimits.Limit limit = SubjectFormLimits.of(kindCode, section.subjectCode()).orElse(null);
        if (limit == null) return;
        int sets = 0;
        boolean unknownSets = false;
        boolean badSize = false;
        Integer wrongSize = null;
        for (QuestionBlock block : section.blocks()) {
            if (Boolean.TRUE.equals(block.omitted()) || block.questionType() != QuestionType.QUESTION_SET) continue;
            // A flexible-size set (no setCount, no setSize) cannot promise sets of the required size.
            if (block.setCount() == null) unknownSets = true;
            else sets += Math.max(0, block.setCount());
            if (block.setSize() != null && block.setSize() != limit.setSize() && wrongSize == null) wrongSize = block.setSize();
            if (block.setCount() == null || block.setSize() == null || block.setSize() != limit.setSize()) badSize = true;
        }
        boolean outOfRange = sets < limit.setCountMin() || sets > limit.setCountMax();
        if (outOfRange || badSize) {
            ObjectNode failure = sectionIssue("SECTION_SET_COUNT_RANGE", "QUESTION_SET", context, null);
            failure.put("required", outOfRange ? Math.max(limit.setCountMin(), Math.min(limit.setCountMax(), sets)) : limit.setSize());
            // Not a number when the section does not say: a flexible set leaves its count or its size undetermined.
            Integer available = outOfRange ? (unknownSets ? null : Integer.valueOf(sets)) : wrongSize;
            if (available == null) failure.putNull("available"); else failure.put("available", available);
            found.add(issues.key(failure));
        }
        Integer shortAnswers = shortAnswerCount(section, count, resolved);
        if (shortAnswers != null && shortAnswers < limit.shortAnswerMin()) {
            ObjectNode failure = sectionIssue("SHORT_ANSWER_MIN", "STRUCTURE", context, null);
            failure.put("required", limit.shortAnswerMin());
            failure.put("available", shortAnswers);
            found.add(issues.key(failure));
        }
    }

    /**
     * Questions of the short-answer type that the section requires: by block type, or by the answer-type quota, resolved
     * with the solver's own quota conversion ({@link ExamCheckQuantities#rows}). Null when the quota cannot be resolved
     * (missing or fractional value, PERCENT not adding up to 100); the answer-quota rules report that case.
     */
    private static Integer shortAnswerCount(ExamSection section, int count, ResolvedCounts resolved) {
        if (section.answerQuotas() != null) {
            var items = section.answerQuotas().items();
            int[] rows = ExamCheckQuantities.rows(items.stream().map(item -> item.value()).toList(), section.answerQuotas().unit(), count);
            if (rows == null) return null;
            int total = 0;
            for (int i = 0; i < rows.length; i++) if (items.get(i).answerType() == QuestionType.SHORT_ANSWER) total += rows[i];
            return total;
        }
        int total = 0;
        for (QuestionBlock block : section.blocks()) {
            if (Boolean.TRUE.equals(block.omitted()) || block.questionType() != QuestionType.SHORT_ANSWER) continue;
            Integer rowCount = resolved.of(block.id());
            if (rowCount != null) total += rowCount;
        }
        return total;
    }

    private void matrix(List<ObjectNode> found, SectionContext context, QuestionBlock block, BlockMatrix matrix,
                        int count, String countCode, boolean countVaries, Integer subjectCount) {
        if (matrix == null) return;
        if (matrix.mode() == MatrixMode.COMBINED) {
            values(found, context, block, matrix.cells().stream().map(cell -> cell.value()).toList(), matrix.unit(), count,
                    null, countCode, countVaries || matrix.gradeEnforcement() == QuotaEnforcement.REFERENCE, subjectCount);
        } else {
            values(found, context, block, matrix.byGrade().stream().map(value -> value.value()).toList(), matrix.unit(), count,
                    "GRADE", countCode, countVaries || matrix.gradeEnforcement() == QuotaEnforcement.REFERENCE, subjectCount);
            values(found, context, block, matrix.byDifficulty().stream().map(value -> value.value()).toList(), matrix.unit(), count,
                    "DIFFICULTY", countCode, countVaries || matrix.difficultyEnforcement() == QuotaEnforcement.REFERENCE, subjectCount);
        }
        if (!matrix.byCompetency().isEmpty()) values(found, context, block,
                matrix.byCompetency().stream().map(value -> value.value()).toList(), matrix.unit(), count,
                "COMPETENCY", countCode, countVaries, subjectCount);
    }

    private void values(List<ObjectNode> found, SectionContext context, QuestionBlock block, List<BigDecimal> values,
                        MatrixUnit unit, int count, String dimension, String countCode, boolean countVaries, Integer subjectCount) {
        if (values.isEmpty()) return;
        if (values.stream().anyMatch(Objects::isNull)) return; // handled before solver construction
        BigDecimal minimum = values.stream().min(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
        BigDecimal sum = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        String code = minimum.signum() < 0 ? "MATRIX_NEGATIVE"
                : unit == MatrixUnit.PERCENT && sum.compareTo(BigDecimal.valueOf(100)) != 0 ? "PERCENT_TOTAL_INVALID"
                : unit != MatrixUnit.PERCENT && sum.compareTo(BigDecimal.valueOf(count)) != 0 && !countVaries ? countCode : null;
        if (code == null) return;
        ObjectNode issue = sectionIssue(code, "MATRIX", context, subjectCount);
        if (block != null) blockContext(issue, block);
        issue.put("dimension", dimension);
        issue.put("required", code.equals("MATRIX_NEGATIVE") ? 0 : unit == MatrixUnit.PERCENT ? 100 : count);
        issue.put("available", code.equals("MATRIX_NEGATIVE") ? minimum : sum);
        found.add(issues.key(issue));
    }

    private ObjectNode choiceIssue(ExamPart part, ExamPartOption option) {
        int choose = option.chooseSubjects() == null ? 0 : option.chooseSubjects();
        List<Integer> counts = option.countsByPick() == null ? List.of() : option.countsByPick();
        int common = part.sections().stream().mapToInt(section -> section.questionCount() == null ? 0 : section.questionCount()).sum();
        int target = (part.questionCount() == null ? 0 : part.questionCount()) - common;
        boolean invalid = choose < 1 || option.sections().size() < 2
                || choose > option.sections().size() || option.sections().size() > 8
                || counts.size() != choose || counts.stream().anyMatch(value -> value == null || value <= 0)
                || option.sections().stream().anyMatch(section -> section.choiceGroup() == null);
        // With one selected option it must fill the remainder after the common sections.
        // Multiple selected options are checked together by the path-total rule instead.
        if (!invalid && part.participation() != null
                && Integer.valueOf(1).equals(part.participation().choose())
                && part.questionCount() != null) {
            invalid = counts.stream().mapToLong(Integer::longValue).sum() != target;
        }
        if (!invalid) invalid = !allocationsMatch(option, choose, counts);
        if (!invalid) return null;
        ObjectNode issue = issue("SUBJECT_CHOICE_COUNTS_INVALID", "STRUCTURE", part, option.id(), null);
        issue.put("required", target); issue.put("available", counts.stream().filter(Objects::nonNull).mapToInt(Integer::intValue).sum());
        return issue;
    }

    private static boolean allocationsMatch(ExamPartOption option, int choose, List<Integer> counts) {
        int natural = (int) option.sections().stream().filter(section -> section.choiceGroup().name().equals("NATURAL")).count();
        int social = option.sections().size() - natural;
        int high = counts.stream().mapToInt(Integer::intValue).max().orElseThrow();
        int low = counts.stream().mapToInt(Integer::intValue).min().orElseThrow();
        List<Integer> expected = counts.stream().sorted().toList();
        for (int n = Math.max(0, choose - social); n <= Math.min(choose, natural); n++) {
            int s = choose - n;
            if (n > 0 && s > 0 && (n == s || choose != 3)) return false;
            int lows = n == 0 || s == 0 ? 1 : Math.min(n, s);
            List<Integer> actual = new ArrayList<>(choose);
            for (int i = 0; i < choose; i++) actual.add(i < lows ? low : high);
            if (!actual.stream().sorted().toList().equals(expected)) return false;
        }
        return true;
    }

    private void checkAnswerQuotas(List<ObjectNode> found, SectionContext context, AnswerQuotas quotas) {
        ExamSection section = context.section;
        AnswerQuotaRoute route = AnswerQuotaRoute.of(quotas, structureRules());
        boolean oneDecimalAllowed = allowsOneDecimalPercent(quotas.unit(), QuotaBasis.QUESTION);
        boolean itemInvalid = false;
        Set<QuestionType> seenTypes = route.hasTerms() ? null : new LinkedHashSet<>();
        List<AnswerQuota> items = quotas.items();
        for (int i = 0; i < items.size(); i++) {
            AnswerQuota value = items.get(i);
            if (value.answerType() == null) {
                found.add(issue("INFO_MISSING", "INFO", context.part, context.optionId, section));
                itemInvalid = true;
            } else if (route.hasTerms()) {
                for (int j = 0; j < i; j++) {
                    AnswerQuota earlier = items.get(j);
                    if (earlier.answerType() != null && AnswerQuotaPlan.overlap(earlier, value)) {
                        ObjectNode duplicate = sectionIssue("ANSWER_QUOTA_DUPLICATE", "MATRIX", context, null);
                        duplicate.put("answerType", value.answerType().name());
                        found.add(issues.key(duplicate));
                        itemInvalid = true;
                        break;
                    }
                }
            } else if (!seenTypes.add(value.answerType())) {
                ObjectNode duplicate = sectionIssue("ANSWER_QUOTA_DUPLICATE", "MATRIX", context, null);
                duplicate.put("answerType", value.answerType().name());
                found.add(issues.key(duplicate));
                itemInvalid = true;
            }
            if (value.value() != null && value.value().signum() < 0) {
                found.add(negative(context, null, value.value(), null));
                itemInvalid = true;
            }
            if (notAllowedNumber(value.value(), oneDecimalAllowed)) {
                found.add(nonInteger(context, null, value.value(), null));
                itemInvalid = true;
            }
        }
        if (route.needsNewResolution() && !itemInvalid) {
            resolveQuotasPreCheck(found, context, section, quotas);
        }
    }

    /**
     * The list is resolved at every count the subject can take: each count of a subject-choice option (the solver
     * ignores the section count there), else the section count. No count at all is an incomplete section.
     */
    private void resolveQuotasPreCheck(List<ObjectNode> found, SectionContext context,
            ExamSection section, AnswerQuotas quotas) {
        ExamPartOption option = context.optionId == null ? null : options.get(context.optionId);
        if (option != null && option.kind() == OptionKind.SUBJECT_CHOICE) {
            if (option.countsByPick() == null || option.countsByPick().isEmpty()
                    || option.countsByPick().stream().anyMatch(count -> count == null || count < 0)) {
                found.add(sectionIssue("SECTION_INCOMPLETE", "STRUCTURE", context, null));
                return;
            }
            for (Integer pickCount : option.countsByPick().stream().distinct().toList()) {
                addResolvedQuotaError(found, context, quotas, pickCount, pickCount);
            }
            return;
        }
        if (section.questionCount() == null || section.questionCount() < 0) {
            found.add(sectionIssue("SECTION_INCOMPLETE", "STRUCTURE", context, null));
            return;
        }
        addResolvedQuotaError(found, context, quotas, section.questionCount(), null);
    }

    private void addResolvedQuotaError(List<ObjectNode> found, SectionContext context,
            AnswerQuotas quotas, int targetCount, Integer subjectCount) {
        AnswerQuotaPlan.Result resolved = AnswerQuotaPlan.resolve(quotas.items(), quotas.unit(), targetCount);
        if (resolved.error() == null) return;
        ObjectNode failure = sectionIssue(resolved.error().code(), "MATRIX", context, subjectCount);
        if (resolved.error().required() != null) failure.put("required", resolved.error().required());
        if (resolved.error().available() != null) failure.put("available", resolved.error().available());
        found.add(issues.key(failure));
    }

    private void fractionalMatrix(List<ObjectNode> found, SectionContext context, QuestionBlock block, BlockMatrix matrix) {
        if (matrix == null) return;
        boolean required = (!matrix.cells().isEmpty() && matrix.gradeEnforcement() == QuotaEnforcement.REQUIRED)
                || (!matrix.byGrade().isEmpty() && matrix.gradeEnforcement() == QuotaEnforcement.REQUIRED)
                || (!matrix.byDifficulty().isEmpty() && matrix.difficultyEnforcement() == QuotaEnforcement.REQUIRED)
                || !matrix.byCompetency().isEmpty();
        if (matrix.basis() != QuotaBasis.QUESTION && required) {
            ObjectNode issue = sectionIssue("REQUIRED_BASIS_UNSUPPORTED", "MATRIX", context, null);
            if (block != null) blockContext(issue, block);
            found.add(issues.key(issue));
        }
        if (matrix.mode() == null) {
            ObjectNode issue = sectionIssue("MATRIX_INCOMPLETE", "MATRIX", context, null);
            if (block != null) blockContext(issue, block);
            found.add(issues.key(issue));
        }
        boolean pointBasis = matrix.basis() == QuotaBasis.POINTS;
        boolean oneDecimalAllowed = allowsOneDecimalPercent(matrix.unit(), matrix.basis());
        matrix.cells().forEach(value -> invalidValue(found, context, block, value.value(), null,
                pointBasis && matrix.gradeEnforcement() == QuotaEnforcement.REFERENCE, oneDecimalAllowed));
        matrix.byGrade().forEach(value -> invalidValue(found, context, block, value.value(), "GRADE",
                pointBasis && matrix.gradeEnforcement() == QuotaEnforcement.REFERENCE, oneDecimalAllowed));
        matrix.byDifficulty().forEach(value -> invalidValue(found, context, block, value.value(), "DIFFICULTY",
                pointBasis && matrix.difficultyEnforcement() == QuotaEnforcement.REFERENCE, oneDecimalAllowed));
        matrix.byCompetency().forEach(value -> invalidValue(found, context, block, value.value(), "COMPETENCY",
                false, oneDecimalAllowed));
    }

    private boolean allowsOneDecimalPercent(MatrixUnit unit, QuotaBasis basis) {
        return structureRules() != null && unit == MatrixUnit.PERCENT && basis == QuotaBasis.QUESTION;
    }

    private void invalidValue(List<ObjectNode> found, SectionContext context, QuestionBlock block, BigDecimal value,
                              String dimension, boolean decimalAllowed, boolean oneDecimalAllowed) {
        if (value == null || (!decimalAllowed && notAllowedNumber(value, oneDecimalAllowed))) {
            found.add(nonInteger(context, block, value, dimension));
        } else if (value.signum() < 0) {
            found.add(negative(context, block, value, dimension));
        }
    }

    private static boolean notAllowedNumber(BigDecimal value, boolean oneDecimalAllowed) {
        if (value == null) return true;
        return oneDecimalAllowed ? value.stripTrailingZeros().scale() > 1 : notInteger(value);
    }

    private ObjectNode negative(SectionContext context, QuestionBlock block, BigDecimal value, String dimension) {
        ObjectNode issue = sectionIssue("MATRIX_NEGATIVE", "MATRIX", context, null);
        if (block != null) blockContext(issue, block);
        issue.put("dimension", dimension); issue.put("required", 0); issue.put("available", value);
        return issues.key(issue);
    }

    private ObjectNode nonInteger(SectionContext context, QuestionBlock block, BigDecimal value, String dimension) {
        ObjectNode issue = sectionIssue("MATRIX_NON_INTEGER", "MATRIX", context, null);
        if (block != null) blockContext(issue, block);
        issue.put("dimension", dimension); if (value != null) issue.put("available", value);
        return issues.key(issue);
    }

    private static boolean notInteger(BigDecimal value) {
        if (value == null) return true;
        try { value.intValueExact(); return false; } catch (ArithmeticException e) { return true; }
    }

    private ObjectNode sectionIssue(String code, String group, SectionContext context, Integer subjectCount) {
        ObjectNode issue = issue(code, group, context.part, context.optionId, context.section);
        if (subjectCount != null) issue.put("subjectCount", subjectCount);
        return issue;
    }

    private ObjectNode issue(String code, String group, ExamPart part, String optionId, ExamSection section) {
        ObjectNode issue = issues.create(code, group, "ERROR");
        if (part != null) { issue.put("partId", part.id()); issue.put("partName", part.name()); }
        issue.put("optionId", optionId);
        if (section != null) { issue.put("sectionId", section.id()); issue.put("subjectCode", section.subjectCode()); }
        return issues.key(issue);
    }

    private static void blockContext(ObjectNode issue, QuestionBlock block) { issue.put("blockId", block.id()); issue.put("blockName", block.name()); }
    private static boolean isChoice(ExamPart part) { return part.participation() != null && part.participation().mode() == ParticipationMode.CHOICE; }
    private static boolean isSet(QuestionBlock block) { return BlockCounts.isSet(block); }
    private static List<ObjectNode> dedupe(List<ObjectNode> found) {
        Map<String, ObjectNode> result = new LinkedHashMap<>();
        found.forEach(issue -> result.putIfAbsent(issue.path("key").asText(), issue));
        return List.copyOf(result.values());
    }
    /**
     * {@code directBlocks} is the provenance of the section: true only for the holder this class builds for the blocks a
     * SUBJECT option holds directly, which is no persisted section. The id never says so; a stored section may carry any id.
     */
    private record SectionContext(ExamPart part, String optionId, ExamSection section, boolean directBlocks) { }
}
