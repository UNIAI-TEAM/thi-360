package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.application.structure.KindCheckRules;
import vn.unicom.thi360.exam.domain.BlockCounts;
import vn.unicom.thi360.exam.domain.ChildCondition;
import vn.unicom.thi360.exam.domain.CountRange;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamContext;
import vn.unicom.thi360.exam.domain.ExamKindProfile;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.OptionKind;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.ResolvedCounts;
import vn.unicom.thi360.exam.domain.solver.ChosenOption;
import vn.unicom.thi360.exam.domain.solver.PathResult;
import vn.unicom.thi360.exam.domain.solver.SolveOption;
import vn.unicom.thi360.exam.domain.solver.SolveOutcome;
import vn.unicom.thi360.exam.domain.solver.SolvePart;
import vn.unicom.thi360.exam.domain.solver.SolveReason;
import vn.unicom.thi360.exam.domain.solver.SolveStats;
import vn.unicom.thi360.exam.domain.solver.SolveStatus;
import vn.unicom.thi360.exam.domain.solver.SolverLimits;
import vn.unicom.thi360.exam.infrastructure.ExamKindProfileRepository;
import vn.unicom.thi360.questionbank.spi.QuestionAttachmentPort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** Runs exact configuration checks and the shared solver without holding a database transaction. */
@Service
public class DefaultExamChecker implements ExamChecker {
    private final SolverInputBuilder builder;
    private final SolverLimits limits;
    private final Clock clock;
    private final ObjectMapper mapper;
    private final CatalogLookup catalog;
    private final QuestionSourcePort source;
    private final QuestionAttachmentPort attachments;
    private final ExamCheckUnitEngine units;
    private final ExamCheckTemplateFacts templateFacts;
    private final KindCheckRules kindCheckRules;
    private final ExamKindProfileRepository profiles;
    private final MessageSource messages;

    public DefaultExamChecker(SolverInputBuilder builder, SolverLimits limits,
            Clock clock, ObjectMapper mapper, CatalogLookup catalog, QuestionSourcePort source,
            QuestionAttachmentPort attachments, ExamCheckUnitEngine units, ExamCheckTemplateFacts templateFacts) {
        this(builder, limits, clock, mapper, catalog, source, attachments, units, templateFacts, null, null, null);
    }

    /** {@code kindCheckRules} null runs the check without the kind check rules; {@code messages} null writes no TSA message. */
    @Autowired
    public DefaultExamChecker(SolverInputBuilder builder, SolverLimits limits,
            Clock clock, ObjectMapper mapper, CatalogLookup catalog, QuestionSourcePort source,
            QuestionAttachmentPort attachments, ExamCheckUnitEngine units, ExamCheckTemplateFacts templateFacts,
            KindCheckRules kindCheckRules, ExamKindProfileRepository profiles, MessageSource messages) {
        this.kindCheckRules = kindCheckRules;
        this.profiles = profiles;
        this.messages = messages;
        this.builder = builder;
        this.limits = limits;
        this.clock = clock;
        this.mapper = mapper;
        this.catalog = catalog;
        this.source = source;
        this.attachments = attachments;
        this.units = units;
        this.templateFacts = templateFacts;
    }

    private ExamCheckRules.KindHook kindHook(Exam exam, String kindCode) {
        if (kindCheckRules == null) return null;
        String subjectCode = exam.getSubjectItemId() == null ? null
                : catalog.findItem(exam.getSubjectItemId()).map(CatalogItemView::code).orElse(null);
        return new ExamCheckRules.KindHook(kindCheckRules, ExamContext.of(exam, kindCode, subjectCode),
                structureRules(exam));
    }

    /** Structure rules of the exam's kind; null for a kind without them or a checker built without profiles. */
    private ExamKindStructureRules structureRules(Exam exam) {
        return profiles == null || exam.getKindItemId() == null ? null
                : profiles.findById(exam.getKindItemId()).map(ExamKindProfile::getStructureRules).orElse(null);
    }

    @Override
    public Evaluation check(ExamCheckSnapshotReader.Snapshot snapshot, Instant deadline, Duration budget, ExamCheckScope scope) {
        ExamKindStructureRules kindRules = structureRules(snapshot.exam());
        Evaluation evaluation = evaluate(snapshot, deadline, budget, scope, kindRules);
        if (kindRules != null && messages != null) {
            new TsaMessages(messages, catalog, snapshot.structure(), kindRules).describe(evaluation.result());
        }
        return evaluation;
    }

    private Evaluation evaluate(ExamCheckSnapshotReader.Snapshot snapshot, Instant deadline, Duration budget,
            ExamCheckScope scope, ExamKindStructureRules kindRules) {
        var combinations = ExamCheckUnitCombinations.forStructure(catalog, snapshot.exam().getKindItemId(), snapshot.structure());
        String templateKind = templateFacts.kindCode(snapshot.exam());
        var rules = new ExamCheckRules(mapper, snapshot.exam(), snapshot.structure(), combinations,
                ExamCheckUnitCombinations.topicParents(catalog, snapshot.structure()),
                templateFacts.of(snapshot.exam()), templateKind, kindHook(snapshot.exam(), templateKind));
        Set<String> requested = scope.sections(snapshot.structure());
        List<ObjectNode> common = new ArrayList<>(rules.common().stream()
                .filter(issue -> inScope(issue, scope, requested)).toList());
        var assembler = new ExamCheckAssembler(mapper, clock, limits, kindRules);
        // ADV:CR-4:21: a stored node id equal to the "{option}:blocks" holder name of any option makes the draft
        // ambiguous. Nothing is certifiable then, whatever the scope: one exam-level blocking structure error, no
        // solving, no unit proof read or written, and (assembled without proofs) no rules stamp.
        var collision = ExamStoredIdCollision.find(snapshot.structure());
        if (collision.isPresent()) {
            common.add(ExamStoredIdCollision.issue(mapper, collision.get()));
            return assembler.assemble(snapshot.exam(), snapshot.structure(), null,
                    new SolveOutcome(SolveStatus.INVALID, null, List.of(), SolveStats.EMPTY),
                    deadline, budget, common, rules::path);
        }
        if (scope.kind() == ExamCheckScope.Kind.EXAM && snapshot.servingCombinations() != null
                && snapshot.servingCombinations().isArray()) {
            List<ExamCheckRules.CombinationContent> served = new ArrayList<>();
            for (var item : snapshot.servingCombinations()) {
                List<String> subjects = new ArrayList<>();
                var ordered = new ArrayList<com.fasterxml.jackson.databind.JsonNode>();
                item.path("subjects").forEach(ordered::add);
                ordered.sort(java.util.Comparator.comparingInt(subject -> subject.path("position").asInt()));
                ordered.forEach(subject -> subjects.add(subject.path("code").asText()));
                served.add(new ExamCheckRules.CombinationContent(item.path("code").asText(), subjects,
                        item.path("branch").asText(null)));
            }
            var definitions = catalog.listCombinations(snapshot.exam().getKindItemId());
            List<ExamCheckRules.CombinationContent> current = new ArrayList<>();
            for (var definition : definitions) {
                boolean relevant = snapshot.structure().parts().stream().anyMatch(part -> part.codeSource() != null
                        && (part.codeSource().branch() == null || definition.branch() != null
                        && part.codeSource().branch().equals(definition.branch().name())));
                if (relevant) current.add(new ExamCheckRules.CombinationContent(definition.itemCode(),
                        definition.subjectCodes(), definition.branch() == null ? null : definition.branch().name()));
            }
            Map<String, ExamCheckRules.CombinationContent> currentByCode = new LinkedHashMap<>();
            current.forEach(item -> currentByCode.put(item.code(), item));
            Map<String, ExamCheckRules.CombinationContent> servedByCode = new LinkedHashMap<>();
            for (var item : served) {
                var prior = servedByCode.get(item.code());
                if (prior == null || java.util.Objects.equals(prior, currentByCode.get(item.code()))) {
                    servedByCode.put(item.code(), item);
                }
            }
            common.addAll(rules.combinationListIssues(List.copyOf(servedByCode.values()), current));
        }
        List<ObjectNode> allInvalid = withSiblingLocks(rules.unrepresentable(), rules, scope, requested);
        // The kind's save rule and the pre-check resolve the same answer-quota list (AnswerQuotaPlan): one issue, the
        // pre-check's, which carries the counts.
        common.removeIf(issue -> "answerQuotas".equals(issue.path("field").asText()) && allInvalid.stream().anyMatch(
                other -> other.path("code").equals(issue.path("code")) && other.path("sectionId").equals(issue.path("sectionId"))));
        if (kindRules != null) {
            // After the collision and the unrepresentable rules: only sections in scope whose structure the solver reads.
            Set<String> unreadable = new java.util.HashSet<>();
            allInvalid.forEach(issue -> { if (issue.hasNonNull("sectionId")) unreadable.add(issue.path("sectionId").asText()); });
            common.addAll(setRejections(snapshot, deadline, sectionId -> !unreadable.contains(sectionId)
                    && (scope.kind() == ExamCheckScope.Kind.EXAM || requested.contains(sectionId))));
        }
        List<ObjectNode> invalid = allInvalid.stream()
                .filter(issue -> inScope(issue, scope, requested)).toList();
        if (scope.kind() == ExamCheckScope.Kind.PART && requested.isEmpty()) {
            ExamPart part = snapshot.structure().parts().stream()
                    .filter(candidate -> scope.targetId().equals(candidate.id())).findFirst().orElseThrow();
            if (part.codeSource() == null && part.options().isEmpty()) {
                var issueFactory = new ExamCheckIssues(mapper);
                var empty = issueFactory.create("PART_EMPTY", "STRUCTURE", "ERROR");
                empty.put("partId", part.id());
                empty.put("partName", part.name());
                common.add(issueFactory.key(empty));
                return invalidResult(snapshot, scope, allInvalid, common, assembler, rules, deadline, budget);
            }
        }
        // Option-scoped errors are keyed by (partId, optionId): a generated option in another part may share the
        // optionId of a flagged authored option and must not inherit its error (R4-2).
        Map<ChosenOption, List<ObjectNode>> invalidOptions = new LinkedHashMap<>();
        Map<String, Set<String>> missingCodes = new LinkedHashMap<>();
        boolean commonInvalid = false;
        for (ObjectNode issue : invalid) {
            if (scope.kind() == ExamCheckScope.Kind.EXAM
                    && "COMBINATION_SUBJECT_MISSING".equals(issue.path("code").asText())) {
                String partId = issue.path("partId").asText();
                for (var code : issue.path("affectedCodes")) {
                    missingCodes.computeIfAbsent(partId, ignored -> new java.util.LinkedHashSet<>()).add(code.asText());
                    invalidOptions.computeIfAbsent(new ChosenOption(partId, partId + ":" + code.asText()),
                            ignored -> new ArrayList<>()).add(issue);
                }
                continue;
            }
            String optionId = issue.path("optionId").asText(null);
            if (optionId == null) commonInvalid = true;
            else invalidOptions.computeIfAbsent(new ChosenOption(issue.path("partId").asText(), optionId),
                    ignored -> new ArrayList<>()).add(issue);
        }
        if (commonInvalid || scope.kind() != ExamCheckScope.Kind.EXAM && !invalid.isEmpty()) {
            common.addAll(invalid);
            return invalidResult(snapshot, scope, allInvalid, common, assembler, rules, deadline, budget);
        }
        Map<Long, List<ObjectNode>> witnessIssues = new LinkedHashMap<>();
        Function<PathResult, List<ObjectNode>> pathIssues = path -> {
            List<ObjectNode> found = new ArrayList<>(rules.path(path));
            if (scope.kind() != ExamCheckScope.Kind.EXAM) {
                Set<String> solvedSections = path.path().sections().stream().map(section -> section.sectionId())
                        .collect(java.util.stream.Collectors.toSet());
                for (var picks : path.path().picks()) for (var pick : picks)
                    for (var section : pick.sections()) solvedSections.add(section.sectionId());
                found.removeIf(issue -> !inScope(issue, scope, solvedSections));
            }
            found.addAll(witnessIssues.getOrDefault(path.path().pathIndex(), List.of()));
            path.path().chosen().forEach(choice ->
                    found.addAll(invalidOptions.getOrDefault(choice, List.of())));
            return found;
        };
        if (!clock.instant().isBefore(deadline)) {
            common.addAll(invalid);
            return assembler.assemble(snapshot.exam(), snapshot.structure(), null,
                    new SolveOutcome(SolveStatus.UNCONFIRMED, SolveReason.DEADLINE_EXCEEDED, List.of(), SolveStats.EMPTY),
                    deadline, budget, common, rules::path);
        }
        Set<String> maskedSections = new java.util.HashSet<>();
        Set<ChosenOption> maskedOptions = new java.util.HashSet<>(invalidOptions.keySet());
        Set<String> ignoredParts = new java.util.HashSet<>();
        Set<String> requestedSubjects = new java.util.HashSet<>();
        if (scope.kind() != ExamCheckScope.Kind.EXAM) {
            var sourceSections = ExamCheckUnitEngine.sections(snapshot.structure());
            for (String id : requested) {
                var section = sourceSections.get(id);
                if (section != null && section.subjectCode() != null) requestedSubjects.add(section.subjectCode());
            }
        }
        if (scope.kind() != ExamCheckScope.Kind.EXAM) {
            for (ObjectNode issue : allInvalid) {
                String sectionId = issue.path("sectionId").asText(null);
                String optionId = issue.path("optionId").asText(null);
                if (sectionId != null) {
                    maskedSections.add(sectionId);
                } else if (optionId != null) {
                    String partId = issue.path("partId").asText(null);
                    if (optionContains(snapshot.structure(), partId, optionId, requested)
                            || optionSharesSubjectOnPath(snapshot.structure(), partId, optionId, requested, requestedSubjects)) {
                        common.add(issue);
                        return invalidResult(snapshot, scope, allInvalid, common, assembler, rules, deadline, budget);
                    }
                    maskedOptions.add(new ChosenOption(partId, optionId));
                } else {
                    String partId = issue.path("partId").asText(null);
                    var part = snapshot.structure().parts().stream().filter(p -> p.id().equals(partId)).findFirst().orElse(null);
                    Set<String> subjects = part == null ? Set.of() : ExamCheckDraftInputs.subjects(part);
                    boolean sameSubject = subjects.stream().anyMatch(requestedSubjects::contains)
                            || requestedSubjects.contains(issue.path("subjectCode").asText(null));
                    if (part == null || scope.kind() == ExamCheckScope.Kind.PART && partId.equals(scope.targetId()) || sameSubject) {
                        common.add(issue);
                        return invalidResult(snapshot, scope, allInvalid, common, assembler, rules, deadline, budget);
                    }
                    ignoredParts.add(partId);
                }
            }
        }
        ExamStructureDocument solverDocument = ExamCheckDraftInputs.withoutParts(
                maskInvalidOptions(ExamCheckDraftInputs.maskSections(snapshot.structure(), maskedSections), maskedOptions),
                ignoredParts);
        SolverInputBuilder.SolverInput input = missingCodes.isEmpty()
                ? builder.build(snapshot.exam().getKindItemId(), solverDocument)
                : buildWithMissingCodes(snapshot, solverDocument, missingCodes, catalog, source, limits);
        if (!maskedSections.isEmpty()) {
            try {
                var plan = ExamCheckUnitPlanner.plan(input.parts(), limits.maxPaths(), limits.maxChoiceSubjects());
                Set<String> selected = new java.util.HashSet<>();
                for (var unit : plan.units()) {
                    if (unit.key().sectionIds().stream().anyMatch(requested::contains)) {
                        selected.addAll(unit.key().sectionIds());
                    }
                }
                var related = allInvalid.stream().filter(issue ->
                        selected.contains(issue.path("sectionId").asText(null))).toList();
                if (!related.isEmpty()) {
                    common.addAll(related);
                    var evaluation = assembler.assemble(snapshot.exam(), snapshot.structure(), null,
                            new SolveOutcome(SolveStatus.INVALID, null, List.of(), SolveStats.EMPTY),
                            deadline, budget, common, rules::path);
                    return evaluation.withUnits(units.invalidUnits(snapshot, input, scope, related));
                }
            } catch (ExamCheckUnitPlanner.TooManyPaths | ExamCheckUnitPlanner.TooManyChoiceSubjects ignored) {
                // The unit engine reports the solver limit without attempting these units.
            }
        }
        var computed = units.solve(snapshot, input, rules, deadline, budget, scope);
        SolveOutcome outcome = computed.outcome();
        // A witnessed fact belongs to the unit proof that holds its question; units sharing a section differ in it.
        Map<ObjectNode, vn.unicom.thi360.exam.domain.solver.SubjectWitness> owners = new java.util.IdentityHashMap<>();
        String kindCode = snapshot.exam().getKindItemId() == null ? null
                : catalog.findItem(snapshot.exam().getKindItemId()).map(vn.unicom.thi360.catalog.spi.CatalogItemView::code).orElse(null);
        ExamCheckUnitEvidence.ownedWitnessFacts(source, attachments, snapshot.structure(), outcome.results(), combinations, kindCode)
                .forEach((path, owned) -> {
                    List<ObjectNode> found = new ArrayList<>();
                    for (var item : owned) for (ObjectNode issue : rules.witnessIssues(List.of(item.fact()))) {
                        found.add(issue);
                        owners.put(issue, item.witness());
                    }
                    witnessIssues.put(path, found);
                });
        Map<String, List<SolverInputBuilder.SolverCandidates.FilterCount>> filterCounts = new LinkedHashMap<>();
        boolean topicCutShort = false;
        for (var path : outcome.results()) {
            if (path.status() != SolveStatus.INVALID) continue;
            var evidence = filterEvidence(path, snapshot.structure(), input.candidates(), combinations, filterCounts,
                    () -> !clock.instant().isBefore(deadline));
            var specific = rules.filterIssues(evidence).stream()
                    .filter(issue -> inScope(issue, scope, requested)).toList();
            if (!specific.isEmpty()) {
                witnessIssues.computeIfAbsent(path.path().pathIndex(), ignored -> new ArrayList<>()).addAll(specific);
            }
            var topic = ExamCheckUnitTopicEvidence.issues(path, snapshot.structure(), input.candidates(),
                    rules, clock, deadline, limits.maxCandidatesPerBlock());
            topicCutShort |= topic.cutShort();
            if (!topic.issues().isEmpty()) {
                witnessIssues.computeIfAbsent(path.path().pathIndex(), ignored -> new ArrayList<>()).addAll(topic.issues());
            }
        }
        if (kindRules != null) {
            // TSA AC 51: every subject that fails is reported, not only the one its path verdict keeps.
            for (var path : outcome.results()) {
                Set<String> onPath = new java.util.HashSet<>();
                path.path().sections().forEach(section -> onPath.add(section.sectionId()));
                path.path().picks().forEach(tuple -> tuple.forEach(pick ->
                        pick.resolvedSections().forEach(section -> onPath.add(section.sectionId()))));
                List<ObjectNode> failures = computed.failures().stream()
                        .filter(issue -> onPath.contains(issue.path("sectionId").asText())).map(ObjectNode::deepCopy).toList();
                if (!failures.isEmpty()) {
                    witnessIssues.computeIfAbsent(path.path().pathIndex(), ignored -> new ArrayList<>()).addAll(failures);
                }
            }
        }
        // The result vouches for the rules only when every unit proof is terminal AND its assembly was not cut short
        // by the deadline or a limit (pool and scoring reads of the renderer, topic evidence reads above).
        var assembled = assembler.assemble(snapshot.exam(), snapshot.structure(), input, outcome, deadline, budget, common, pathIssues)
                .withProofsTerminal(computed.complete());
        var evaluation = topicCutShort ? assembled.withAssemblyCutShort() : assembled;
        if (scope.kind() == ExamCheckScope.Kind.EXAM && evaluation.rulesEvaluated()) {
            // Pool entries whose subject is on no evaluated path belong to the saved structure, but not to any serving
            // path (a subject kept only by combinations that lack another pool subject is on none).
            // Report their R-12 errors at the whole-exam level without making unrelated paths ineligible.
            for (ObjectNode issue : rules.unusedPoolLimits(evaluatedSubjects(input))) {
                for (var group : evaluation.result().withArray("groups")) {
                    if (!issue.path("group").asText().equals(group.path("group").asText())) continue;
                    ((ObjectNode) group).withArray("issues").add(issue);
                    ((ObjectNode) group).put("status", "FAIL");
                    evaluation.result().put("issueCount", evaluation.result().path("issueCount").asInt() + 1);
                    evaluation.result().put("status", "INVALID");
                    break;
                }
            }
        }
        var completed = evaluation.withUnits(markWitnessFailures(computed.changed(), computed.reused(), witnessIssues, owners));
        // Include time spent outside deadline-aware pool reads and in final assembly: an expired run cannot stamp.
        return clock.instant().isBefore(deadline) ? completed : completed.withAssemblyCutShort();
    }

    /** The subjects of the sections the solver received for the options of each part: placeholder options hold none. */
    private static Map<String, Set<String>> evaluatedSubjects(SolverInputBuilder.SolverInput input) {
        Map<String, Set<String>> subjects = new LinkedHashMap<>();
        for (SolvePart part : input.parts()) {
            if (!(part instanceof SolvePart.Choice choice)) continue;
            for (SolveOption option : choice.options()) {
                if (!(option instanceof SolveOption.Sections sections)) continue;
                sections.sections().forEach(section -> subjects
                        .computeIfAbsent(choice.partId(), ignored -> new java.util.LinkedHashSet<>()).add(section.subjectCode()));
            }
        }
        return subjects;
    }

    private static List<ExamCheckRules.FilterEvidence> filterEvidence(PathResult result, ExamStructureDocument document,
            SolverInputBuilder.SolverCandidates candidates, Map<String, Map<String, List<String>>> combinations,
            Map<String, List<SolverInputBuilder.SolverCandidates.FilterCount>> cache,
            java.util.function.BooleanSupplier stop) {
        List<ExamCheckRules.FilterEvidence> evidence = new ArrayList<>();
        List<vn.unicom.thi360.exam.domain.solver.SectionOnPath> sections = new ArrayList<>(result.path().sections());
        for (var picks : result.path().picks()) for (var pick : picks) sections.addAll(pick.resolvedSections());
        String pathId = result.path().chosen().isEmpty() ? "default"
                : String.join("+", result.path().chosen().stream().map(choice -> choice.optionId()).toList());
        Set<String> seen = new java.util.HashSet<>();
        for (var section : sections) {
            ExamPart part = document.parts().stream().filter(candidate ->
                    java.util.stream.Stream.concat(java.util.stream.Stream.concat(candidate.sections().stream(),
                            candidate.subjectPool().stream()), candidate.options().stream().flatMap(option -> option.sections().stream()))
                            .anyMatch(item -> item.id().equals(section.sectionId()))
                    || candidate.options().stream().anyMatch(option -> (option.id() + ":blocks").equals(section.sectionId())))
                    .findFirst().orElse(null);
            if (part == null) continue;
            ExamSection declaredSection = declaredSection(part, section);
            ResolvedCounts resolved = declaredSection == null ? null
                    : BlockCounts.resolve(declaredSection, section.questionCount());
            int fixed = section.groups().stream().mapToInt(group -> group.kind() == vn.unicom.thi360.exam.domain.solver.GroupQuota.GroupKind.SET
                    ? group.setCount() * group.setSize() : group.questionCount() == null ? 0 : group.questionCount()).sum();
            for (var group : section.groups()) {
                if (!seen.add(section.sectionId() + "|" + group.groupId())) continue;
                String blockId = group.groupId();
                Integer slot = null;
                int marker = blockId.lastIndexOf(":slot:");
                if (marker >= 0) {
                    slot = Integer.valueOf(blockId.substring(marker + 6));
                    blockId = blockId.substring(0, marker);
                }
                Integer resolvedRequired = slot == null && resolved != null ? resolved.of(blockId) : null;
                int required = group.kind() == vn.unicom.thi360.exam.domain.solver.GroupQuota.GroupKind.SET
                        ? group.setCount()
                        : resolvedRequired != null ? resolvedRequired
                        : group.questionCount() != null ? group.questionCount()
                        : section.questionCount() == null ? 0 : Math.max(0, section.questionCount() - fixed);
                String cacheKey = section.sectionId() + "|" + group.groupId() + "|" + required;
                var counts = cache.computeIfAbsent(cacheKey, ignored -> candidates.filterCounts(group, required, stop));
                if (counts.isEmpty()) continue;
                String sourceBlockId = blockId;
                var declaredBlock = declaredSection == null ? null
                        : declaredSection.blocks().stream().filter(block -> sourceBlockId.equals(block.id()))
                                .findFirst().orElse(null);
                List<String> affected = new ArrayList<>();
                for (var choice : result.path().chosen()) {
                    String prefix = choice.partId() + ":";
                    if (choice.partId().equals(part.id()) && choice.optionId().startsWith(prefix)) {
                        String code = choice.optionId().substring(prefix.length());
                        if (combinations.getOrDefault(part.id(), Map.of()).getOrDefault(code, List.of())
                                .contains(section.subjectCode())) affected.add(code);
                    }
                }
                for (var count : counts) {
                    Integer childPosition = count.dimension() == SolverInputBuilder.SolverCandidates.FilterDimension.CHILD_CONDITION
                            && declaredBlock != null && declaredBlock.childConditions().size() == 1
                            && java.util.Objects.equals(declaredBlock.childConditions().getFirst().from(),
                                    declaredBlock.childConditions().getFirst().to())
                            ? declaredBlock.childConditions().getFirst().from() : null;
                    var where = new ExamCheckRules.EvidenceLocation(part.id(), section.sectionId(), section.subjectCode(),
                            blockId, slot, childPosition, pathId, affected);
                    evidence.add(new ExamCheckRules.FilterEvidence(where,
                            ExamCheckRules.FilterKind.valueOf(count.dimension().name()), count.required(),
                            count.withoutFilter(), count.withFilter()));
                }
            }
        }
        return evidence;
    }

    private static ExamSection declaredSection(ExamPart part, vn.unicom.thi360.exam.domain.solver.SectionOnPath section) {
        for (ExamSection item : part.sections()) {
            if (item.id().equals(section.sectionId())) return item;
        }
        for (ExamSection item : part.subjectPool()) {
            if (item.id().equals(section.sectionId())) return item;
        }
        for (ExamPartOption option : part.options()) {
            for (ExamSection item : option.sections()) {
                if (item.id().equals(section.sectionId())) return item;
            }
            if ((option.id() + ":blocks").equals(section.sectionId())) {
                return new ExamSection(section.sectionId(), option.code(), section.questionCount(),
                        null, null, null, null, option.blocks());
            }
        }
        return null;
    }

    static SolverInputBuilder.SolverInput buildWithMissingCodes(ExamCheckSnapshotReader.Snapshot snapshot,
            ExamStructureDocument document, Map<String, Set<String>> missingCodes, CatalogLookup catalog,
            QuestionSourcePort source, SolverLimits limits) {
        List<Set<String>> exclusions = document.parts().stream()
                .sorted(java.util.Comparator.comparing(ExamPart::order,
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .filter(part -> part.codeSource() != null)
                .map(part -> missingCodes.getOrDefault(part.id(), Set.of())).toList();
        var filtered = new ExamCheckUnitCatalog(catalog, exclusions);
        var input = new SolverInputBuilder(filtered, source, limits).build(snapshot.exam().getKindItemId(), document);
        List<vn.unicom.thi360.exam.domain.solver.SolvePart> parts = new ArrayList<>();
        for (var part : input.parts()) {
            if (part instanceof vn.unicom.thi360.exam.domain.solver.SolvePart.Choice choice
                    && missingCodes.containsKey(choice.partId())) {
                var options = new ArrayList<>(choice.options());
                for (String code : missingCodes.get(choice.partId())) {
                    options.add(new vn.unicom.thi360.exam.domain.solver.SolveOption.Sections(
                            choice.partId() + ":" + code, List.of()));
                }
                parts.add(new vn.unicom.thi360.exam.domain.solver.SolvePart.Choice(
                        choice.partId(), choice.commonSections(), options, choice.choose()));
            } else {
                parts.add(part);
            }
        }
        return input.withParts(parts);
    }

    private Evaluation invalidResult(ExamCheckSnapshotReader.Snapshot snapshot, ExamCheckScope scope,
            List<ObjectNode> allInvalid, List<ObjectNode> common, ExamCheckAssembler assembler,
            ExamCheckRules rules, Instant deadline, Duration budget) {
        var evaluation = assembler.assemble(snapshot.exam(), snapshot.structure(), null,
                new SolveOutcome(SolveStatus.INVALID, null, List.of(), SolveStats.EMPTY),
                deadline, budget, common, rules::path);
        if (scope.kind() == ExamCheckScope.Kind.EXAM) return evaluation;
        Set<String> sections = new java.util.HashSet<>();
        Set<ChosenOption> options = new java.util.HashSet<>();
        Set<String> parts = new java.util.HashSet<>();
        for (var issue : allInvalid) {
            if (issue.hasNonNull("sectionId")) sections.add(issue.path("sectionId").asText());
            else if (issue.hasNonNull("optionId")) {
                options.add(new ChosenOption(issue.path("partId").asText(), issue.path("optionId").asText()));
            } else if (issue.hasNonNull("partId")) parts.add(issue.path("partId").asText());
        }
        var document = ExamCheckDraftInputs.withoutParts(
                maskInvalidOptions(ExamCheckDraftInputs.maskSections(snapshot.structure(), sections), options), parts);
        try {
            var input = builder.build(snapshot.exam().getKindItemId(), document);
            return evaluation.withUnits(units.invalidUnits(snapshot, input, scope, common));
        } catch (IllegalArgumentException | ExamCheckUnitPlanner.TooManyPaths
                | ExamCheckUnitPlanner.TooManyChoiceSubjects ex) {
            // A draft without a representable unit is reflected directly by structural section states.
            return evaluation;
        }
    }

    /**
     * A scoped check solves every section of the selected unit, so a locked count (H27) of a sibling section outside
     * the requested scope still makes the unit incomplete; it joins the pre-solve issues like any other section error.
     * Issues inside the scope already come with {@code rules.common()}.
     */
    private static List<ObjectNode> withSiblingLocks(List<ObjectNode> invalid, ExamCheckRules rules,
                                                    ExamCheckScope scope, Set<String> requested) {
        if (scope.kind() == ExamCheckScope.Kind.EXAM) return invalid;
        List<ObjectNode> siblings = rules.templateIssues().stream()
                .filter(issue -> "ERROR".equals(issue.path("severity").asText()) && issue.hasNonNull("sectionId")
                        && !requested.contains(issue.path("sectionId").asText()))
                .toList();
        if (siblings.isEmpty()) return invalid;
        List<ObjectNode> all = new ArrayList<>(invalid);
        all.addAll(siblings);
        return all;
    }

    private static boolean inScope(ObjectNode issue, ExamCheckScope scope, Set<String> sections) {
        if (scope.kind() == ExamCheckScope.Kind.EXAM) return true;
        if (issue.hasNonNull("sectionId")) return sections.contains(issue.path("sectionId").asText());
        return scope.kind() == ExamCheckScope.Kind.PART
                && scope.targetId().equals(issue.path("partId").asText());
    }

    private static boolean optionContains(ExamStructureDocument document, String partId, String optionId,
                                          Set<String> requested) {
        for (ExamPart part : document.parts()) for (ExamPartOption option : part.options()) {
            if (!part.id().equals(partId) || !optionId.equals(option.id())) continue;
            if (requested.contains(option.id() + ":blocks")) return true;
            return option.sections().stream().anyMatch(section -> requested.contains(section.id()));
        }
        return false;
    }

    static boolean optionSharesSubjectOnPath(ExamStructureDocument document, String partId, String optionId,
                                                      Set<String> requested, Set<String> subjects) {
        for (ExamPart part : document.parts()) for (ExamPartOption option : part.options()) {
            if (!part.id().equals(partId) || !optionId.equals(option.id())) continue;
            boolean sharesSubject = subjects.contains(option.code()) || option.sections().stream()
                    .anyMatch(section -> subjects.contains(section.subjectCode()));
            if (!sharesSubject) return false;
            if (part.participation() != null
                    && part.participation().mode() == vn.unicom.thi360.exam.domain.ParticipationMode.CHOICE
                    && Integer.valueOf(1).equals(part.participation().choose())) {
                for (ExamPartOption alternative : part.options()) {
                    if (alternative.id().equals(optionId)) continue;
                    if (requested.contains(alternative.id() + ":blocks")
                            || alternative.sections().stream().anyMatch(section -> requested.contains(section.id()))) {
                        return false;
                    }
                }
            }
            return true;
        }
        return false;
    }

    private List<ExamCheckUnitStore.Unit> markWitnessFailures(List<ExamCheckUnitStore.Unit> changed,
            List<ExamCheckUnitStore.Unit> reused, Map<Long, List<ObjectNode>> byPath,
            Map<ObjectNode, vn.unicom.thi360.exam.domain.solver.SubjectWitness> owners) {
        List<ExamCheckUnitStore.Unit> result = new ArrayList<>(changed.size() + reused.size());
        for (var unit : changed) {
            result.add(withWitnessFailures(unit, byPath, owners));
        }
        for (var unit : reused) {
            var updated = withWitnessFailures(unit, byPath, owners);
            if (updated != unit) result.add(updated);
        }
        return result;
    }

    /**
     * Adds the errors the unit's own proof produced. A fact-based issue is the unit's only when the subject witness
     * that holds its question is the unit's witness; any other error is matched by the section it names.
     */
    private ExamCheckUnitStore.Unit withWitnessFailures(ExamCheckUnitStore.Unit unit,
            Map<Long, List<ObjectNode>> byPath, Map<ObjectNode, vn.unicom.thi360.exam.domain.solver.SubjectWitness> owners) {
        com.fasterxml.jackson.databind.node.ArrayNode issues = null;
        WitnessKey proved = null;
        boolean provedKnown = false;
        for (var pathIssues : byPath.values()) for (var issue : pathIssues) {
            if (!"ERROR".equals(issue.path("severity").asText())) continue;
            var owner = owners.get(issue);
            boolean mine;
            if (owner == null) {
                mine = unit.sectionIds().contains(issue.path("sectionId").asText());
            } else {
                if (!provedKnown) {
                    proved = firstWitnessKey(unit);
                    provedKnown = true;
                }
                mine = proved != null && proved.equals(key(owner));
            }
            if (mine) {
                if (issues == null) issues = (com.fasterxml.jackson.databind.node.ArrayNode) unit.issues().deepCopy();
                issues.add(issue);
            }
        }
        return issues != null ? new ExamCheckUnitStore.Unit(unit.key(), unit.sectionIds(), unit.fingerprint(),
                unit.sourceRevision(), "INVALID", issues, unit.witness(), unit.checkedAt(), unit.durationMs()) : unit;
    }

    private WitnessKey firstWitnessKey(ExamCheckUnitStore.Unit unit) {
        if (unit.witness() == null || unit.witness().isNull()) return null;
        var proof = mapper.convertValue(unit.witness(), ExamCheckUnitEngine.Proof.class);
        return proof.witnesses().isEmpty() ? null : key(proof.witnesses().getFirst());
    }

    /** Subject, groups and chosen questions: groups belong to one section, so units that differ cannot collide. */
    record WitnessKey(String subjectCode, List<GroupKey> groups) {}

    record GroupKey(String groupId, List<PickKey> picks) {}

    record PickKey(String questionId, int versionNo) {}

    static WitnessKey key(vn.unicom.thi360.exam.domain.solver.SubjectWitness witness) {
        return new WitnessKey(witness.subjectCode(), witness.groups().stream()
                .map(group -> new GroupKey(group.groupId(), group.picks().stream()
                        .map(pick -> new PickKey(pick.questionId(), pick.versionNo())).toList()))
                .toList());
    }

    /** Keep each invalid option's path identifiable while solving unrelated valid options normally. */
    static ExamStructureDocument maskInvalidOptions(ExamStructureDocument document, Set<ChosenOption> invalid) {
        if (invalid.isEmpty()) return document;
        List<ExamPart> parts = new ArrayList<>(document.parts().size());
        for (ExamPart part : document.parts()) {
            List<ExamPartOption> options = new ArrayList<>(part.options().size());
            for (ExamPartOption option : part.options()) {
                options.add(invalid.contains(new ChosenOption(part.id(), option.id()))
                        ? new ExamPartOption(option.id(), OptionKind.SUBJECT, option.code(), option.name(),
                                null, null, List.of(), List.of(), option.expertConfirmed())
                        : option);
            }
            parts.add(new ExamPart(part.id(), part.order(), part.name(), part.durationMinutes(), part.questionCount(),
                    part.questionCountOnPaper(), part.questionCountRequired(), part.participation(),
                    part.maxPoints(), part.sections(), options, part.subjectPool(), part.codeSource(),
                    part.displaySegments()));
        }
        return new ExamStructureDocument(parts, document.examQuotas());
    }

    /** Near-miss sets a set row names at most; a bank holds many unrelated passages that miss most positions. */
    private static final int MAX_REJECTED_SETS = 20;

    /**
     * SET_REJECTED_AT_POSITION (TSA AC 17): a warning per READY near-miss set of a set row with child conditions, so
     * the author sees why a set never comes up even while the check passes. A near miss fails at one position only; a
     * set that fails several positions is another passage, not a candidate gone wrong. Kinds with structure rules only.
     */
    private List<ObjectNode> setRejections(ExamCheckSnapshotReader.Snapshot snapshot, Instant deadline,
            java.util.function.Predicate<String> readable) {
        ExamCheckIssues factory = new ExamCheckIssues(mapper);
        List<ObjectNode> found = new ArrayList<>();
        SolverInputBuilder.SourceFilters filters = null;
        for (ExamPart part : snapshot.structure().parts()) {
            List<ExamSection> sections = new ArrayList<>(part.sections());
            sections.addAll(part.subjectPool());
            part.options().forEach(option -> sections.addAll(option.sections()));
            for (ExamSection section : sections) {
                if (!readable.test(section.id())) continue;
                for (QuestionBlock block : section.blocks()) {
                    if (!clock.instant().isBefore(deadline)) return found;
                    if (Boolean.TRUE.equals(block.omitted()) || block.childConditions().isEmpty()
                            || block.questionType() != QuestionType.QUESTION_SET) continue;
                    var subject = catalog.findActiveItem("SUBJECT", section.subjectCode());
                    if (subject.isEmpty()) continue;
                    if (filters == null) filters = builder.sourceFilters(snapshot.exam().getKindItemId());
                    Map<String, List<QuestionSourcePort.SetRejection>> bySet = new LinkedHashMap<>();
                    for (var filter : filters.of(section, block, subject.get().id())) {
                        for (var rejection : source.explainSets(filter, limits.maxCandidatesPerBlock())) {
                            bySet.computeIfAbsent(rejection.code(), ignored -> new ArrayList<>()).add(rejection);
                        }
                    }
                    int named = 0;
                    for (var rejections : bySet.values()) {
                        if (named == MAX_REJECTED_SETS) break;
                        if (rejections.stream().map(QuestionSourcePort.SetRejection::position).distinct().count() != 1) continue;
                        var rejection = rejections.getFirst();
                        ObjectNode issue = factory.create("SET_REJECTED_AT_POSITION", "QUESTION_SET", "WARNING");
                        issue.put("partId", part.id());
                        issue.put("partName", part.name());
                        issue.put("sectionId", section.id());
                        issue.put("subjectCode", section.subjectCode());
                        issue.put("blockId", block.id());
                        issue.put("blockName", block.name());
                        issue.putArray("questionCodes").add(rejection.code());
                        issue.put("dimension", rejection.dimension().name());
                        issue.put("expected", rejection.expected());
                        if (rejection.actual() != null) issue.put("actual", rejection.actual());
                        factory.key(issue);
                        issue.put("key", issue.path("key").asText() + "|set:" + rejection.code() + "|pos:" + rejection.position());
                        found.add(factory.target(issue, rejection.position()));
                        named++;
                    }
                }
            }
        }
        return found;
    }

    /**
     * Writes {@code message: {vi, en}} on every TSA issue of a check result (plan T11, spec R-13: "phần · vị trí/dòng +
     * điều cần + điều đang có"). The result is stored and read without a request locale, so both languages are written.
     */
    private static final class TsaMessages {
        private static final Locale VI = Locale.of("vi");
        private static final Set<String> CODES = Set.of("ROW_SHORTAGE", "SHARED_SOURCE_SHORTAGE",
                "SET_REJECTED_AT_POSITION", "SET_TOTAL_SHORTAGE", "ANSWER_AT_LEAST_SHORTAGE", "TOPIC_CELL_SHORTAGE",
                "MAPID_PENDING");
        private static final Set<String> NUMERIC = Set.of("DECIMAL", "FRACTION", "INTEGER");
        private final MessageSource messages;
        private final CatalogLookup catalog;
        private final ExamKindStructureRules rules;
        private final Map<String, ExamSection> sections = new LinkedHashMap<>();

        TsaMessages(MessageSource messages, CatalogLookup catalog, ExamStructureDocument document,
                ExamKindStructureRules rules) {
            this.messages = messages;
            this.catalog = catalog;
            this.rules = rules;
            for (ExamPart part : document.parts()) {
                part.sections().forEach(section -> sections.put(section.id(), section));
                part.subjectPool().forEach(section -> sections.put(section.id(), section));
                part.options().forEach(option -> option.sections().forEach(section -> sections.put(section.id(), section)));
            }
        }

        void describe(com.fasterxml.jackson.databind.JsonNode node) {
            if (node instanceof ObjectNode object && CODES.contains(object.path("code").asText())
                    && object.has("severity") && !object.has("message")) {
                ExamSection section = sections.get(object.path("sectionId").asText());
                if (section != null) {
                    ObjectNode message = object.putObject("message");
                    message.put("vi", text(object, section, VI));
                    message.put("en", text(object, section, Locale.ENGLISH));
                }
            }
            node.forEach(this::describe);
        }

        private String text(ObjectNode issue, ExamSection section, Locale locale) {
            String subject = subject(section.subjectCode(), locale);
            QuestionBlock block = block(section, issue.path("blockId").asText(null));
            String required = issue.path("required").asText("");
            String available = issue.path("available").asText("");
            return switch (issue.path("code").asText()) {
                case "ROW_SHORTAGE" -> rowShortage(issue, section, block, subject, locale);
                case "SHARED_SOURCE_SHORTAGE" -> {
                    List<QuestionBlock> rows = new ArrayList<>();
                    issue.path("blockIds").forEach(id -> {
                        QuestionBlock row = block(section, id.asText());
                        if (row != null) rows.add(row);
                    });
                    boolean positions = !rows.isEmpty() && rows.stream().allMatch(row -> Boolean.TRUE.equals(row.positionRow()));
                    yield message("SHARED_SOURCE_SHORTAGE." + (positions ? "position" : "row"), locale, subject,
                            String.join(", ", rows.stream().map(row -> ordinal(section, row)).toList()), available);
                }
                case "SET_REJECTED_AT_POSITION" -> {
                    int position = issue.path("target").path("position").asInt();
                    String label = block == null ? null : block.childConditions().stream()
                            .filter(condition -> condition.from() != null && condition.to() != null
                                    && condition.from() <= position && position <= condition.to()
                                    && condition.label() != null && !condition.label().isBlank())
                            .map(ChildCondition::label).findFirst().orElse(null);
                    String dimension = issue.path("dimension").asText();
                    yield message("SET_REJECTED_AT_POSITION", locale, subject,
                            issue.path("questionCodes").path(0).asText(),
                            label == null ? String.valueOf(position) : position + " – " + label,
                            value(dimension, issue.path("expected").asText(null), locale),
                            value(dimension, issue.path("actual").asText(null), locale));
                }
                case "SET_TOTAL_SHORTAGE" -> {
                    var limits = rules.sections().get(section.subjectCode());
                    yield message("SET_TOTAL_SHORTAGE", locale, subject,
                            limits == null ? "" : range(limits.sets()), limits == null ? "" : range(limits.setSize()), required);
                }
                case "ANSWER_AT_LEAST_SHORTAGE" -> message("ANSWER_AT_LEAST_SHORTAGE", locale, subject,
                        String.valueOf(section.questionCount()), required, answerLabel(issue.path("answerType").asText(), locale));
                case "TOPIC_CELL_SHORTAGE" -> {
                    List<String> names = new ArrayList<>();
                    issue.path("rowIds").forEach(id -> names.add(rowName(section, id.asText())));
                    if (names.isEmpty()) names.add(rowName(section, issue.path("rowId").asText()));
                    yield message("TOPIC_CELL_SHORTAGE" + uncounted(issue), locale, subject, String.join(" + ", names),
                            required, name("QUESTION_LEVEL", issue.path("difficultyCode").asText(), locale), available);
                }
                default -> pending(issue, section, block, subject, locale);
            };
        }

        private String rowShortage(ObjectNode issue, ExamSection section, QuestionBlock block, String subject, Locale locale) {
            String required = issue.path("required").asText("");
            String available = issue.path("available").asText("");
            if (block == null) return message("ROW_SHORTAGE.row" + uncounted(issue), locale, subject, "", required, available);
            if (Boolean.TRUE.equals(block.positionRow())) {
                StringBuilder details = new StringBuilder();
                String grade = single(block.matrix() == null ? List.of() : block.matrix().byGrade());
                String difficulty = single(block.matrix() == null ? List.of() : block.matrix().byDifficulty());
                if (grade != null) details.append(message("detail.grade", locale, lowerFirst(name("GRADE", grade, locale), locale)));
                if (difficulty != null) details.append(message("detail.difficulty", locale, name("QUESTION_LEVEL", difficulty, locale)));
                if (block.topicLabel() != null && !block.topicLabel().isBlank()) {
                    details.append(message("detail.topic", locale, block.topicLabel()));
                }
                return message("ROW_SHORTAGE.position", locale, subject, ordinal(section, block),
                        lowerFirst(type(block.questionType().name(), locale), locale), details.toString());
            }
            if (block.setCountRange() != null || block.setSizeRange() != null) {
                Integer total = vn.unicom.thi360.exam.domain.BlockCounts.resolve(section, section.questionCount()).of(block.id());
                return message("ROW_SHORTAGE.sets", locale, subject, range(block.setCountRange()),
                        range(block.setSizeRange()), total == null ? "" : String.valueOf(total));
            }
            if (!block.childConditions().isEmpty() && block.setCount() != null && block.setSize() != null) {
                return message("ROW_SHORTAGE.passage" + uncounted(issue), locale, subject, String.valueOf(block.setCount()),
                        String.valueOf(block.setSize()), available);
            }
            return message("ROW_SHORTAGE.row" + uncounted(issue), locale, subject, ordinal(section, block), required, available);
        }

        /** A shortage without the count of what is there: enough on its own terms, short with the other quotas. */
        private static String uncounted(ObjectNode issue) {
            return issue.has("available") ? "" : ".uncounted";
        }

        private String pending(ObjectNode issue, ExamSection section, QuestionBlock block, String subject, Locale locale) {
            if (issue.hasNonNull("rowId")) {
                var row = section.topicMatrix().stream().filter(item -> item.id().equals(issue.path("rowId").asText()))
                        .findFirst().orElse(null);
                if (row == null) return "";
                return message("MAPID_PENDING.topic", locale, subject, row.name(), String.valueOf(row.unresolved().size()),
                        String.valueOf(row.unresolved().size() + row.nodeIds().size()));
            }
            String groupId = block == null ? null : block.id();
            int waiting = 0;
            int total = 0;
            for (var rule : section.mapidRules()) {
                if (!java.util.Objects.equals(rule.groupId(), groupId)) continue;
                waiting += rule.unresolved().size();
                total += rule.unresolved().size() + rule.nodeIds().size();
            }
            if (block == null) {
                return message("MAPID_PENDING.section", locale, subject, String.valueOf(waiting), String.valueOf(total));
            }
            return message("MAPID_PENDING." + (Boolean.TRUE.equals(block.positionRow()) ? "position" : "row"), locale,
                    subject, ordinal(section, block), String.valueOf(waiting), String.valueOf(total));
        }

        private String message(String key, Locale locale, String... args) {
            return messages.getMessage("exams.tsa.check." + key, args, locale);
        }

        private String subject(String code, Locale locale) {
            String own = messages.getMessage("exams.tsa.check.subject." + code, null, null, locale);
            return own != null ? own : name("SUBJECT", code, locale);
        }

        /** The kind's own label of an answer type, else the question type's name: never the raw code. */
        private String type(String code, Locale locale) {
            String own = messages.getMessage("exams.tsa.check.type." + code, null, null, locale);
            if (own != null) return own;
            try {
                QuestionType type = QuestionType.valueOf(code);
                return Locale.ENGLISH.equals(locale) ? type.defaultNameEn() : type.defaultNameVi();
            } catch (IllegalArgumentException unknown) {
                return code;
            }
        }

        private String name(String group, String code, Locale locale) {
            return catalog.findActiveItem(group, code)
                    .map(item -> Locale.ENGLISH.equals(locale) ? item.nameEn() : item.nameVi()).orElse(code);
        }

        /** A raw rejection value in words: an answer type or a difficulty by its label, anything else as it is. */
        private String value(String dimension, String value, Locale locale) {
            if (value == null) return message("value.none", locale);
            return switch (dimension) {
                case "ANSWER_TYPE", "UNIT_TYPE" -> String.join(", ", java.util.Arrays.stream(value.split(","))
                        .map(code -> type(code.trim(), locale)).toList());
                case "DIFFICULTY" -> name("QUESTION_LEVEL", value, locale);
                default -> value;
            };
        }

        /** The label of an answer-quota item from its key: numeric answers by name, else the answer type. */
        private String answerLabel(String key, Locale locale) {
            int brace = key.indexOf('{');
            String type = brace < 0 ? key : key.substring(0, brace);
            Set<String> formats = brace < 0 ? Set.of() : Set.of(key.substring(brace + 1, key.length() - 1).split(","));
            if (formats.equals(NUMERIC)) return message("answer.numeric", locale);
            String label = lowerFirst(type(type, locale), locale);
            return formats.isEmpty() ? label : label + " " + key.substring(brace);
        }

        private static QuestionBlock block(ExamSection section, String id) {
            if (id == null) return null;
            return section.blocks().stream().filter(block -> id.equals(block.id())).findFirst().orElse(null);
        }

        private static String ordinal(ExamSection section, QuestionBlock block) {
            return String.valueOf(section.blocks().indexOf(block) + 1);
        }

        private static String rowName(ExamSection section, String id) {
            return section.topicMatrix().stream().filter(row -> row.id().equals(id)).map(row -> row.name())
                    .findFirst().orElse(id);
        }

        /** The one code with a positive value of a position row's dimension, else null. */
        private static String single(List<MatrixDimensionValue> values) {
            List<String> codes = values.stream().filter(value -> value.value() != null && value.value().signum() > 0)
                    .map(MatrixDimensionValue::code).toList();
            return codes.size() == 1 ? codes.getFirst() : null;
        }

        private static String range(CountRange range) {
            if (range == null) return "";
            return range.min().equals(range.max()) ? String.valueOf(range.min()) : range.min() + "–" + range.max();
        }

        private static String range(List<Integer> bounds) {
            if (bounds == null || bounds.size() != 2) return "";
            return bounds.get(0).equals(bounds.get(1)) ? String.valueOf(bounds.get(0)) : bounds.get(0) + "–" + bounds.get(1);
        }

        private static String lowerFirst(String text, Locale locale) {
            return text == null || text.isEmpty() ? "" : text.substring(0, 1).toLowerCase(locale) + text.substring(1);
        }
    }
}
