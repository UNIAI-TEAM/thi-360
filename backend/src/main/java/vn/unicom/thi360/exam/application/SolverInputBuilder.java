package vn.unicom.thi360.exam.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotaPlan;
import vn.unicom.thi360.exam.domain.AnswerQuotaRoute;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.AudioRequirement;
import vn.unicom.thi360.exam.domain.BlockCounts;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.BlockSlot;
import vn.unicom.thi360.exam.domain.CountRange;
import vn.unicom.thi360.exam.domain.ExamKindProfile;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.KnowledgeScope;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MatrixCell;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.OptionKind;
import vn.unicom.thi360.exam.domain.ParticipationMode;
import vn.unicom.thi360.exam.domain.Percentages;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.ResolvedCounts;
import vn.unicom.thi360.exam.domain.RowForm;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.exam.domain.solver.AnswerTerm;
import vn.unicom.thi360.exam.domain.solver.CandidateSource;
import vn.unicom.thi360.exam.domain.solver.CellQuota;
import vn.unicom.thi360.exam.domain.solver.CompetencyQuota;
import vn.unicom.thi360.exam.domain.solver.CountingUnit;
import vn.unicom.thi360.exam.domain.solver.DimensionQuota;
import vn.unicom.thi360.exam.domain.solver.ExamDimensionQuota;
import vn.unicom.thi360.exam.domain.solver.GroupQuota;
import vn.unicom.thi360.exam.domain.solver.MatrixQuota;
import vn.unicom.thi360.exam.domain.solver.PathCandidate;
import vn.unicom.thi360.exam.domain.solver.QuotaUnit;
import vn.unicom.thi360.exam.domain.solver.SectionOnPath;
import vn.unicom.thi360.exam.domain.solver.SlotParentQuota;
import vn.unicom.thi360.exam.domain.solver.SolveOption;
import vn.unicom.thi360.exam.domain.solver.SolvePart;
import vn.unicom.thi360.exam.domain.solver.SolverLimits;
import vn.unicom.thi360.exam.domain.solver.SubjectChoice;
import vn.unicom.thi360.exam.domain.solver.SubjectQuota;
import vn.unicom.thi360.exam.domain.solver.TopicCap;
import vn.unicom.thi360.exam.domain.solver.TopicCell;
import vn.unicom.thi360.exam.domain.solver.TopicQuota;
import vn.unicom.thi360.exam.infrastructure.ExamKindProfileRepository;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** Translates a working exam structure into the shared checker/preview solver input. */
@Component
public class SolverInputBuilder {
    private final CatalogLookup catalog;
    private final QuestionSourcePort source;
    private final SolverLimits limits;
    private final ExamKindProfileRepository profiles;

    @Autowired
    public SolverInputBuilder(CatalogLookup catalog, QuestionSourcePort source, SolverLimits limits,
            ExamKindProfileRepository profiles) {
        this.catalog = catalog;
        this.source = source;
        this.limits = limits;
        this.profiles = profiles;
    }

    /** Without kind structure rules: every kind builds as one without a profile rule. */
    public SolverInputBuilder(CatalogLookup catalog, QuestionSourcePort source, SolverLimits limits) {
        this(catalog, source, limits, null);
    }

    /**
     * {@code mapid}: compiled MAPID rules by section id, only for sections that have a {@code mapidMode}. The caps
     * and exclusions in it are data only until the solver and the source filter read them.
     */
    public record SolverInput(List<SolvePart> parts, SolverCandidates candidates,
            Map<String, CompiledMapidRules> mapid) {
        public SolverInput {
            parts = List.copyOf(parts);
            mapid = Map.copyOf(mapid);
        }

        public SolverInput(List<SolvePart> parts, SolverCandidates candidates) {
            this(parts, candidates, Map.of());
        }

        /** The same candidates and compiled rules over other parts. */
        public SolverInput withParts(List<SolvePart> other) {
            return new SolverInput(other, candidates, mapid);
        }
    }

    /** Per-solve source; selected candidates remain available for preview materialization. */
    public static final class SolverCandidates implements CandidateSource {
        private final QuestionSourcePort source;
        private final Map<GroupQuota, QuestionSourcePort.Filter> filters;
        private final java.util.Set<GroupQuota> setRowGroups;
        private final int fetchLimit;
        private final Map<GroupQuota, List<PathCandidate>> cache = new HashMap<>();
        private final Map<QuestionSourcePort.Filter, List<QuestionSourcePort.Candidate>> rawCache = new HashMap<>();
        private final Map<QuestionSourcePort.VersionKey, QuestionSourcePort.Candidate> loaded = new LinkedHashMap<>();

        private SolverCandidates(QuestionSourcePort source, Map<GroupQuota, QuestionSourcePort.Filter> filters,
                java.util.Set<GroupQuota> setRowGroups, int fetchLimit) {
            this.source = source;
            this.filters = Map.copyOf(filters);
            this.setRowGroups = java.util.Set.copyOf(setRowGroups);
            this.fetchLimit = fetchLimit;
        }

        @Override
        public List<PathCandidate> candidatesFor(GroupQuota group) {
            return cache.computeIfAbsent(group, this::fetch);
        }

        private List<QuestionSourcePort.Candidate> rawCandidates(QuestionSourcePort.Filter filter) {
            return rawCache.computeIfAbsent(filter, f -> List.copyOf(source.findCandidates(f, fetchLimit)));
        }

        private List<PathCandidate> fetch(GroupQuota group) {
            var filter = filters.get(group);
            if (filter == null || filter.subjectId() == null) return List.of();
            List<QuestionSourcePort.Candidate> candidates = rawCandidates(filter);
            List<PathCandidate> result = new ArrayList<>(candidates.size());
            boolean setRow = setRowGroups.contains(group);
            for (var candidate : candidates) {
                loaded.putIfAbsent(new QuestionSourcePort.VersionKey(candidate.questionId(), candidate.versionNo()), candidate);
                result.add(toPathCandidate(candidate, setRow));
            }
            return List.copyOf(result);
        }

        public Map<QuestionSourcePort.VersionKey, QuestionSourcePort.Candidate> loadedCandidates() {
            return Map.copyOf(loaded);
        }

        /**
         * Single questions of the subject that match the source nodes of {@code group} (the group's own knowledge
         * scope and exclusions, no other condition): what the admin has when the group needs whole sets and
         * only scattered questions carry the code (UNI-2758). -1 when the pool is truncated and so unknown.
         */
        public long singlesFor(GroupQuota group) {
            var filter = filters.get(group);
            if (filter == null || filter.subjectId() == null) return -1;
            var singles = new QuestionSourcePort.Filter(filter.subjectId(), filter.knowledgeGroups(), List.of(), null,
                    null, null, List.of(), List.of(), null, null, List.of(), List.of(), List.of(),
                    filter.additionalKnowledgeGroups(), List.of(), null, filter.additionalEveryChildInScope(),
                    QuestionSourcePort.AudioRequirement.ANY, filter.excludedKnowledge(), null,
                    filter.additionalEveryChildSameNode());
            var found = source.findCandidates(singles, fetchLimit);
            if (found.size() >= fetchLimit) return -1;
            return found.stream().filter(candidate -> candidate.setId() == null).count();
        }

        public enum FilterDimension { ITEM_SHAPE, ANSWER_FORMAT, CHILD_CONDITION, AUDIO, POINTS }

        /** Source counts in selection units, with one declared filter removed at a time. */
        public record FilterCount(FilterDimension dimension, int required, long withoutFilter, long withFilter) { }

        /** Raised inside the optional counting when the check deadline has passed; the base shortage is kept (FU-BE12-1). */
        private static final class DiagnosticStopped extends RuntimeException {
            DiagnosticStopped() {
                super(null, null, false, false);
            }
        }

        /**
         * The optional filter-shortage diagnostic: it only explains a shortage the solver already reported, so it stops
         * at the check deadline ({@code stop}) and answers nothing, leaving the base shortage as it is (FU-BE12-1).
         */
        public List<FilterCount> filterCounts(GroupQuota group, int required, java.util.function.BooleanSupplier stop) {
            var filter = filters.get(group);
            if (filter == null || filter.subjectId() == null || required <= 0) return List.of();
            List<FilterDimension> dimensions = new ArrayList<>();
            if (filter.itemShape() != null) dimensions.add(FilterDimension.ITEM_SHAPE);
            if (!filter.answerFormats().isEmpty()) dimensions.add(FilterDimension.ANSWER_FORMAT);
            if (!filter.childConditions().isEmpty()) dimensions.add(FilterDimension.CHILD_CONDITION);
            if (filter.audioRequirement() != QuestionSourcePort.AudioRequirement.ANY) dimensions.add(FilterDimension.AUDIO);
            if (filter.requiredPointsPerQuestion() != null || filter.statementPoints() != null) {
                dimensions.add(FilterDimension.POINTS);
            }
            if (dimensions.isEmpty()) return List.of();
            try {
                if (stop.getAsBoolean()) return List.of();
                var filtered = source.findCandidates(filter, fetchLimit);
                // If the source was truncated, it cannot establish the exact shortfall.
                if (filtered.size() >= fetchLimit) return List.of();
                long available = eligibleUnits(group, filtered, required, true, stop);
                if (available >= required) return List.of();
                List<FilterCount> counts = new ArrayList<>();
                for (var dimension : dimensions) {
                    if (stop.getAsBoolean()) return List.of();
                    var relaxed = relaxed(filter, dimension);
                    long without = eligibleUnits(group, source.findCandidates(relaxed, fetchLimit), required,
                            dimension != FilterDimension.POINTS, stop);
                    if (without >= required) counts.add(new FilterCount(dimension, required, without, available));
                }
                return List.copyOf(counts);
            } catch (DiagnosticStopped stopped) {
                return List.of();
            }
        }

        /** The same filter with one declared dimension removed. */
        private static QuestionSourcePort.Filter relaxed(QuestionSourcePort.Filter filter, FilterDimension dimension) {
            return new QuestionSourcePort.Filter(filter.subjectId(), filter.knowledgeGroups(),
                    filter.answerTypes(), filter.questionType(), filter.taskTypeCode(), filter.childAnswerType(),
                    filter.tagCodes(), filter.competencyCodes(),
                    dimension == FilterDimension.POINTS ? null : filter.requiredPointsPerQuestion(),
                    dimension == FilterDimension.ITEM_SHAPE ? null : filter.itemShape(),
                    dimension == FilterDimension.ANSWER_FORMAT ? List.of() : filter.answerFormats(),
                    dimension == FilterDimension.CHILD_CONDITION ? List.of() : filter.childConditions(),
                    filter.additionalTagGroups(), filter.additionalKnowledgeGroups(),
                    filter.additionalCompetencyGroups(), filter.everyChildInScope(),
                    filter.additionalEveryChildInScope(),
                    dimension == FilterDimension.AUDIO ? QuestionSourcePort.AudioRequirement.ANY
                            : filter.audioRequirement(),
                    filter.excludedKnowledge(), filter.everyChildSameNode(),
                    filter.additionalEveryChildSameNode(),
                    dimension == FilterDimension.POINTS ? null : filter.statementPoints(), filter.unitRules());
        }

        /**
         * Eligible supply in the units the checker compares: candidate roots for SINGLE and SET
         * groups, counting units for FLEXIBLE_SET and RANGED_SET. A flexible pool only counts the largest subset
         * sum of whole set sizes up to {@code required}, so a shortage is attributed to a filter
         * only when the relaxed pool can actually compose the target.
         */
        private static long eligibleUnits(GroupQuota group, List<QuestionSourcePort.Candidate> candidates,
                int required, boolean checkPoints, java.util.function.BooleanSupplier stop) {
            if (stop.getAsBoolean()) throw new DiagnosticStopped();
            if (group.kind() != GroupQuota.GroupKind.FLEXIBLE_SET && group.kind() != GroupQuota.GroupKind.RANGED_SET) {
                return candidates.stream().filter(candidate -> eligible(group, candidate, checkPoints)).count();
            }
            long supply = 0;
            for (var candidate : candidates) {
                if (eligible(group, candidate, checkPoints)) supply += candidate.units().size();
            }
            if (supply == 0) return 0;
            // The target can never be composed beyond the supply, so bound the state by it.
            int limit = (int) Math.min(required, supply);
            boolean[] reachable = new boolean[limit + 1];
            reachable[0] = true;
            for (var candidate : candidates) {
                if (stop.getAsBoolean()) throw new DiagnosticStopped();
                if (!eligible(group, candidate, checkPoints)) continue;
                int size = candidate.units().size();
                for (int sum = limit; sum >= size; sum--) {
                    reachable[sum] |= reachable[sum - size];
                }
            }
            for (int sum = limit; sum > 0; sum--) {
                if (reachable[sum]) return sum;
            }
            return 0;
        }

        private static boolean eligible(GroupQuota group, QuestionSourcePort.Candidate candidate, boolean checkPoints) {
            var units = candidate.units();
            if (units.isEmpty()) return false;
            if (group.kind() == GroupQuota.GroupKind.SET && units.size() != group.setSize()) return false;
            if (group.kind() == GroupQuota.GroupKind.SINGLE && units.size() != 1) return false;
            if (group.kind() == GroupQuota.GroupKind.RANGED_SET && (units.size() < group.setRange().minSize()
                    || units.size() > group.setRange().maxSize())) return false;
            if (group.expectedScoringRule() != null
                    && !group.expectedScoringRule().equals(candidate.scoringRule())) return false;
            for (var unit : units) {
                if (group.childAnswerType() != null && !group.childAnswerType().equals(unit.answerType().name())) return false;
                if (group.answerType() != null && !group.answerType().equals(unit.answerType().name())) return false;
                if (checkPoints && group.requiredPointsPerUnit() != null && (unit.points() == null
                        || group.requiredPointsPerUnit().compareTo(unit.points()) != 0)) return false;
            }
            return true;
        }
    }

    /** Build all paths without reading candidates. Invalid draft structures may throw IllegalArgumentException. */
    public SolverInput build(UUID examKindId, ExamStructureDocument document) {
        return build(examKindId, document, limits);
    }

    /** As {@link #build(UUID, ExamStructureDocument)}, with the candidate fetch limit of {@code buildLimits}. */
    public SolverInput build(UUID examKindId, ExamStructureDocument document, SolverLimits buildLimits) {
        return build(examKindId, kindRules(examKindId), document, buildLimits);
    }

    /**
     * As {@link #build(UUID, ExamStructureDocument, SolverLimits)}, under the structure rules of the exam kind
     * ({@code null}: a kind without them, which builds exactly as before plan B1).
     */
    public SolverInput build(UUID examKindId, ExamKindStructureRules rules, ExamStructureDocument document,
            SolverLimits buildLimits) {
        Sources sources = new Sources(kindCode(examKindId), rules, catalog.listActiveGroupItems("KNOWLEDGE"));
        Map<String, UUID> subjects = new HashMap<>();
        Map<GroupQuota, QuestionSourcePort.Filter> filters = new LinkedHashMap<>();
        Set<GroupQuota> setRowGroups = new HashSet<>();
        List<SolvePart> parts = new ArrayList<>();
        Map<String, CompiledMapidRules> mapid = new LinkedHashMap<>();
        Map<String, List<ExamDimensionQuota>> examQuotas = new HashMap<>();
        for (var quota : document.examQuotas()) {
            if (quota.enforcement() != QuotaEnforcement.REQUIRED || quota.subjectCodes().size() != 1) continue;
            String subject = quota.subjectCodes().getFirst();
            if (quota.excludeSubjectCodes().contains(subject)) continue;
            var converted = new ExamDimensionQuota(quota.id(),
                    ExamDimensionQuota.Dimension.valueOf(quota.dimension().name()),
                    quota.buckets().stream().map(b -> new ExamDimensionQuota.Bucket(
                            b.codes(), b.count(), b.percent())).toList());
            examQuotas.computeIfAbsent(subject, ignored -> new ArrayList<>()).add(converted);
        }
        SectionReader reader = new SectionReader(sources, subjects, examQuotas, filters, setRowGroups, mapid);
        for (ExamPart part : document.parts().stream()
                .sorted(Comparator.comparing(ExamPart::order, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList()) {
            List<SectionOnPath> common = reader.sections(part.sections(), false);
            if (part.codeSource() != null) {
                Map<String, SectionOnPath> pool = new LinkedHashMap<>();
                for (SectionOnPath section : reader.sections(part.subjectPool(), false)) {
                    pool.put(section.subjectCode(), section);
                }
                List<SolveOption> codeOptions = new ArrayList<>();
                for (var combination : catalog.listCombinations(examKindId)) {
                    String branch = part.codeSource().branch();
                    if (branch != null && (combination.branch() == null || !branch.equals(combination.branch().name()))) continue;
                    List<SectionOnPath> ordered = new ArrayList<>();
                    for (String code : combination.subjectCodes()) {
                        SectionOnPath section = pool.get(code);
                        if (section == null) throw new IllegalArgumentException("Combination subject missing: " + code);
                        ordered.add(section);
                    }
                    codeOptions.add(new SolveOption.Sections(part.id() + ":" + combination.itemCode(), ordered));
                }
                parts.add(new SolvePart.Choice(part.id(), common, codeOptions, 1));
                continue;
            }
            if (part.participation() == null || part.participation().mode() != ParticipationMode.CHOICE) {
                parts.add(new SolvePart.Fixed(part.id(), common));
                continue;
            }
            List<SolveOption> options = new ArrayList<>();
            for (ExamPartOption option : part.options()) {
                boolean choice = option.kind() == OptionKind.SUBJECT_CHOICE;
                List<SectionOnPath> optionSections = new ArrayList<>(reader.sections(option.sections(), choice));
                if (!option.blocks().isEmpty()) {
                    if (choice || option.kind() != OptionKind.SUBJECT) {
                        throw new IllegalArgumentException("Option-level blocks require a subject option");
                    }
                    optionSections.addAll(reader.sections(List.of(optionSection(option)), false));
                }
                if (choice) {
                    if (option.chooseSubjects() == null || option.countsByPick() == null) {
                        throw new IllegalArgumentException("Subject choice is incomplete");
                    }
                    options.add(new SubjectChoice(option.id(), optionSections, option.chooseSubjects(),
                            option.countsByPick()));
                } else {
                    options.add(new SolveOption.Sections(option.id(), optionSections));
                }
            }
            Integer choose = part.participation().choose();
            if (choose == null) throw new IllegalArgumentException("Choice count is missing");
            parts.add(new SolvePart.Choice(part.id(), common, options, choose));
        }
        int limit = buildLimits.maxCandidatesPerBlock();
        return new SolverInput(parts, new SolverCandidates(source, filters, setRowGroups,
                limit == Integer.MAX_VALUE ? limit : limit + 1), mapid);
    }

    /**
     * The source filters generation applies under the rules of one exam kind, for a reader of the question usage
     * index ({@link ExamQuestionUsageProvider}) that must select exactly what generation selects.
     */
    public SourceFilters sourceFilters(UUID examKindId) {
        return new SourceFilters(new Sources(kindCode(examKindId), kindRules(examKindId),
                catalog.listActiveGroupItems("KNOWLEDGE")));
    }

    /** The source filters of one exam kind; see {@link #sourceFilters}. */
    public static final class SourceFilters {
        private final Sources sources;

        private SourceFilters(Sources sources) {
            this.sources = sources;
        }

        /**
         * The distinct filters {@link #build} hands to the source for the groups of {@code block}, subject
         * {@code subjectId}: one per declared slot (first declaration of an index wins) and the block's own when an
         * index is undeclared, never sized by the nominal set count. Throws IllegalArgumentException where
         * {@link #build} rejects the section.
         */
        public List<QuestionSourcePort.Filter> of(ExamSection section, QuestionBlock block, UUID subjectId) {
            CompiledMapidRules compiled = MapidRuleCompiler.compile(section);
            ExamSection effective = compiled.effectiveSection();
            QuestionBlock effectiveBlock = effective.blocks().stream()
                    .filter(candidate -> Objects.equals(candidate.id(), block.id())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Block is not in its section: " + block.id()));
            List<QuestionSourcePort.Filter> result = new ArrayList<>();
            for (BlockSlot slot : effectiveSlots(effectiveBlock)) {
                result.add(sources.filter(effective, compiled, effectiveBlock, slot, subjectId));
            }
            return List.copyOf(result);
        }

        private static List<BlockSlot> effectiveSlots(QuestionBlock block) {
            if (block.slots().isEmpty()) return Collections.singletonList(null);
            if (block.setCount() == null) return block.slots();
            Map<Integer, BlockSlot> declared = new LinkedHashMap<>();
            for (BlockSlot slot : block.slots()) {
                if (slot.index() != null && slot.index() >= 1 && slot.index() <= block.setCount()) {
                    declared.putIfAbsent(slot.index(), slot);
                }
            }
            List<BlockSlot> result = new ArrayList<>(declared.values());
            if (declared.size() < block.setCount()) result.add(null);
            return result;
        }
    }

    /** The section {@link #build} reads for the blocks declared directly on a subject option. */
    public static ExamSection optionSection(ExamPartOption option) {
        int count = option.blocks().stream().mapToInt(SolverInputBuilder::fixedBlockCount).sum();
        return new ExamSection(option.id() + ":blocks", option.code(), count, null, null, null, null, option.blocks());
    }

    /**
     * The answer types an open group (no {@code questionType}) may draw: the types of the subject's answer quota when
     * every item is EXACT. A list with an AT_LEAST item locks no type (plan B1): a question outside the declared items
     * may still fill the free share.
     */
    static List<QuestionType> lockedAnswerTypes(ExamSection section) {
        if (section == null || section.answerQuotas() == null
                || section.answerQuotas().items().stream().anyMatch(AnswerQuota::atLeast)) return List.of();
        return section.answerQuotas().items().stream().map(AnswerQuota::answerType).filter(Objects::nonNull).toList();
    }

    private String kindCode(UUID examKindId) {
        return examKindId == null ? null : catalog.findItem(examKindId).map(CatalogItemView::code).orElse(null);
    }

    private ExamKindStructureRules kindRules(UUID examKindId) {
        return examKindId == null || profiles == null ? null
                : profiles.findById(examKindId).map(ExamKindProfile::getStructureRules).orElse(null);
    }

    /** Solver groups of a block: one per set slot index when the block has slots, else one. */
    private static int groupsOf(QuestionBlock block) {
        if (block.slots().isEmpty()) return 1;
        if (block.setCount() == null) throw new IllegalArgumentException("Set slots need a set count");
        return block.setCount();
    }

    private static BlockSlot slot(QuestionBlock block, int index) {
        return block.slots().stream().filter(s -> s.index() != null && s.index() == index).findFirst().orElse(null);
    }

    /** Reads the sections of one build into solver sections, collecting their source filters. */
    private final class SectionReader {
        private final Sources sources;
        private final Map<String, UUID> subjects;
        private final Map<String, List<ExamDimensionQuota>> examQuotas;
        private final Map<GroupQuota, QuestionSourcePort.Filter> filters;
        private final Set<GroupQuota> setRowGroups;
        private final Map<String, CompiledMapidRules> mapid;

        SectionReader(Sources sources, Map<String, UUID> subjects, Map<String, List<ExamDimensionQuota>> examQuotas,
                Map<GroupQuota, QuestionSourcePort.Filter> filters, Set<GroupQuota> setRowGroups,
                Map<String, CompiledMapidRules> mapid) {
            this.sources = sources;
            this.subjects = subjects;
            this.examQuotas = examQuotas;
            this.filters = filters;
            this.setRowGroups = setRowGroups;
            this.mapid = mapid;
        }

        List<SectionOnPath> sections(List<ExamSection> sections, boolean choice) {
            List<SectionOnPath> result = new ArrayList<>();
            for (ExamSection declared : sections) {
                CompiledMapidRules compiled = MapidRuleCompiler.compile(declared);
                if (declared.mapidMode() != null) mapid.put(declared.id(), compiled);
                ExamSection section = compiled.effectiveSection();
                boolean matrix = section.mapidMode() == MapidMode.MATRIX;
                UUID subject = subjects.computeIfAbsent(section.subjectCode(), code ->
                        catalog.findActiveItem("SUBJECT", code).map(CatalogItemView::id).orElse(null));
                ResolvedCounts counts = BlockCounts.resolve(section, null);
                List<GroupQuota> groups = new ArrayList<>();
                for (QuestionBlock block : section.blocks()) {
                    if (Boolean.TRUE.equals(block.omitted())) continue;
                    GroupQuota parent = sources.group(block, counts, matrix);
                    SlotParentQuota shared = block.slots().isEmpty() ? null
                            : new SlotParentQuota(block.id(), parent.matrix(), parent.competencies(),
                                    parent.mapidGroups(), parent.topicQuotas());
                    for (int index = 1; index <= groupsOf(block); index++) {
                        GroupQuota group = shared == null ? parent : new GroupQuota(
                                block.id() + ":slot:" + index, GroupQuota.GroupKind.SET, null, null,
                                1, parent.setSize(), parent.childAnswerType(), null, List.of(), List.of(),
                                parent.requiredPointsPerUnit(), null, shared);
                        if (AnswerQuotaCounting.countsInSetRow(section, block)) setRowGroups.add(group);
                        filters.put(group, sources.filter(section, compiled, block, slot(block, index), subject));
                        groups.add(group);
                    }
                }
                result.add(new SectionOnPath(section.subjectCode(), section.id(),
                        choice ? null : section.questionCount(),
                        sources.subjectQuota(section, examQuotas.getOrDefault(section.subjectCode(), List.of()),
                                compiled.caps(), matrix),
                        groups, section.choiceGroup() == null ? null : section.choiceGroup().name(),
                        sources.setTotal(section)));
            }
            return result;
        }
    }

    /** The knowledge catalog and the kind rules one build (or one usage lookup) reads its source conditions with. */
    private static final class Sources {
        private final String kindCode;
        private final ExamKindStructureRules rules;
        private final QuestionSourcePort.UnitRules unitRules;
        private final List<CatalogItemView> knowledge;
        private final Map<UUID, CatalogItemView> knowledgeById = new HashMap<>();
        private final Map<UUID, List<UUID>> descendants = new HashMap<>();

        Sources(String kindCode, ExamKindStructureRules rules, List<CatalogItemView> knowledge) {
            this.kindCode = kindCode;
            this.rules = rules;
            this.unitRules = unitRules(rules);
            this.knowledge = knowledge;
            for (var item : knowledge) knowledgeById.put(item.id(), item);
        }

        QuestionSourcePort.Filter filter(ExamSection section, CompiledMapidRules compiled, QuestionBlock block,
                BlockSlot slot, UUID subject) {
            KnowledgeScope scope = EffectiveKnowledgeScope.of(block.knowledgeScope(), section.knowledgeScope());
            // SOURCE rules (BA 3, "chỉ lấy"): every rule of the subject and of the group must match, A|B|C inside
            // one rule stays an OR. The first rule rides in knowledgeGroups, the others in additional groups.
            List<List<UUID>> allSources = compiled.sourcesOf(block.id());
            List<List<UUID>> subtrees = allSources.isEmpty()
                    ? subtrees(scope == null ? List.of() : scope.nodeIds())
                    : sourceGroup(allSources.getFirst());
            List<List<List<UUID>>> slotScopes = slot == null || slot.knowledgeScope() == null
                    || slot.knowledgeScope().nodeIds().isEmpty() ? List.of()
                    : List.of(subtrees(slot.knowledgeScope().nodeIds()));
            List<List<String>> slotTags = slot == null || slot.tagCodes().isEmpty()
                    ? List.of() : List.of(slot.tagCodes());
            List<List<String>> slotCompetencies = slot == null || slot.knowledgeScope() == null
                    || slot.knowledgeScope().competencyCodes().isEmpty() ? List.of()
                    : List.of(slot.knowledgeScope().competencyCodes());
            List<List<List<UUID>>> additionalKnowledge = new ArrayList<>(slotScopes);
            List<Boolean> additionalEvery = new ArrayList<>(slotScopes.isEmpty() ? List.of()
                    : List.of(Boolean.TRUE.equals(slot.knowledgeScope().everyChildInScope())));
            List<Boolean> additionalSameNode = new ArrayList<>(Collections.nCopies(slotScopes.size(), Boolean.FALSE));
            for (int s = 1; s < allSources.size(); s++) {
                additionalKnowledge.add(sourceGroup(allSources.get(s)));
                additionalEvery.add(Boolean.TRUE);
                additionalSameNode.add(Boolean.TRUE);
            }
            List<UUID> excluded = withDescendants(compiled.exclusions().getOrDefault(block.id(), List.of()));
            return new QuestionSourcePort.Filter(subject, subtrees,
                    block.questionType() == null ? lockedAnswerTypes(section) : List.of(), block.questionType(), null,
                    block.childAnswerType(), block.tagCodes(), scope == null ? List.of() : scope.competencyCodes(),
                    points(block), shape(block.itemShape()), answerFormats(block), childConditions(block),
                    slotTags, additionalKnowledge, slotCompetencies, scope == null ? null : scope.everyChildInScope(),
                    additionalEvery, audio(section.audioRequirement()), excluded,
                    // BA 5: a set counts for a SOURCE rule when all its children carry the SAME code of it.
                    allSources.isEmpty() ? null : Boolean.TRUE, additionalSameNode,
                    evenStatementPoints(kindCode, block) ? SP2E_STATEMENT_POINTS : null, unitRules);
        }

        /** Points every numbered unit of the group must carry: the block's own, else 1 on a kind with pointsPerQuestion (P-6). */
        private BigDecimal points(QuestionBlock block) {
            if (block.requiredPointsPerQuestion() != null) return block.requiredPointsPerQuestion();
            return rules == null || rules.pointsPerQuestion() == null ? null
                    : BigDecimal.valueOf(rules.pointsPerQuestion());
        }

        GroupQuota group(QuestionBlock block, ResolvedCounts counts, boolean mapid) {
            // expectedScoring is NOT a source filter: SCORING_MISMATCH is a warning, it never blocks solve/preview.
            Integer count = counts.of(block.id());
            Matrix matrix = Matrix.of(block.matrix(), count, true);
            List<TopicQuota> topics = topics(block.topicQuotas(), mapid);
            if (!BlockCounts.isSet(block)) {
                if (BlockCounts.rowForm(block) == RowForm.PERCENT && count == null) {
                    throw new IllegalArgumentException("Row percents do not resolve to a count: " + block.id());
                }
                return new GroupQuota(block.id(), GroupQuota.GroupKind.SINGLE,
                        BlockCounts.rowForm(block) == RowForm.REMAINDER ? null : count,
                        block.questionType() == null ? null : block.questionType().name(), null, null, null,
                        matrix.quota(), matrix.competencies(), List.of(), points(block), null, null, topics);
            }
            String childType = block.childAnswerType() == null ? null : block.childAnswerType().name();
            return switch (BlockCounts.setForm(block)) {
                case FIXED -> new GroupQuota(block.id(), GroupQuota.GroupKind.SET, null, null, block.setCount(),
                        block.setSize(), childType, matrix.quota(), matrix.competencies(), List.of(), points(block),
                        null, null, topics);
                case FLEXIBLE -> new GroupQuota(block.id(), GroupQuota.GroupKind.FLEXIBLE_SET, count, null, null,
                        null, childType, matrix.quota(), matrix.competencies(), List.of(), points(block), null, null,
                        topics);
                case RANGED -> new GroupQuota(block.id(), GroupQuota.GroupKind.RANGED_SET, count, null, null, null,
                        childType, matrix.quota(), matrix.competencies(), List.of(), points(block), null, null,
                        topics, setRange(block));
            };
        }

        SubjectQuota subjectQuota(ExamSection section, List<ExamDimensionQuota> examQuotas,
                List<CompiledMapidRules.Cap> caps, boolean mapid) {
            return new SubjectQuota(answerQuotas(section), Matrix.of(section.matrix(), section.questionCount(), false).quota(),
                    topics(section.topicQuotas(), mapid), examQuotas,
                    caps.stream().map(cap -> new TopicCap(cap.ruleId(),
                            cap.scope() == CompiledMapidRules.Cap.Scope.GROUP ? cap.groupId() : null,
                            withDescendants(cap.nodeIds()).stream().map(UUID::toString).toList(), cap.max())).toList(),
                    mapid, topicCells(section));
        }

        /**
         * The answer-type quota by its route (plan B1): a list without a flag goes exactly as before; a list that
         * {@code needsNewResolution} is resolved by {@link AnswerQuotaPlan} to counts on the subject count, with
         * {@code terms} only when it {@code hasTerms}.
         */
        private SubjectQuota.AnswerQuotas answerQuotas(ExamSection section) {
            AnswerQuotas declared = section.answerQuotas();
            if (declared == null) return null;
            AnswerQuotaRoute route = AnswerQuotaRoute.of(declared, rules);
            if (!route.needsNewResolution()) {
                return new SubjectQuota.AnswerQuotas(declared.items().stream()
                        .map(a -> new DimensionQuota(a.answerType().name(), integer(a.value()))).toList(),
                        declared.unit() == null ? QuotaUnit.COUNT : QuotaUnit.valueOf(declared.unit().name()));
            }
            if (section.questionCount() == null) {
                throw new IllegalArgumentException("Answer quotas need the subject question count: " + section.id());
            }
            var plan = AnswerQuotaPlan.resolve(declared.items(), declared.unit(), section.questionCount());
            if (plan.error() != null) {
                throw new IllegalArgumentException("Answer quotas do not resolve: " + plan.error().code());
            }
            List<DimensionQuota> items = plan.items().stream()
                    .map(item -> new DimensionQuota(item.answerType().name(), item.required())).toList();
            if (!route.hasTerms()) return new SubjectQuota.AnswerQuotas(items, QuotaUnit.COUNT);
            return new SubjectQuota.AnswerQuotas(items, QuotaUnit.COUNT, plan.items().stream()
                    .map(item -> new AnswerTerm(item.formats().stream().map(Enum::name).collect(Collectors.toSet()),
                            item.operator() == AnswerQuotaOperator.AT_LEAST)).toList());
        }

        /** The kind's limit on the sets of the whole subject (spec R-5), null when the kind sets none. */
        SectionOnPath.SetTotal setTotal(ExamSection section) {
            if (rules == null) return null;
            var subject = rules.sections().get(section.subjectCode());
            if (subject == null || subject.sets() == null || subject.sets().size() != 2) return null;
            return new SectionOnPath.SetTotal(subject.sets().get(0), subject.sets().get(1));
        }

        /** One cell per positive count of a required topic row (spec R-5, D-16); a reference row is no constraint. */
        private List<TopicCell> topicCells(ExamSection section) {
            List<TopicCell> cells = new ArrayList<>();
            for (TopicMatrixRow row : section.topicMatrix()) {
                if (row.enforcement() == QuotaEnforcement.REFERENCE) continue;
                Set<String> nodes = withDescendants(row.nodeIds()).stream().map(UUID::toString)
                        .collect(Collectors.toSet());
                for (TopicMatrixRow.Cell cell : row.cells()) {
                    if (cell.count() == null || cell.count() <= 0) continue;
                    cells.add(new TopicCell(row.id(), nodes, row.gradeCode(), cell.difficultyCode(), cell.count()));
                }
            }
            return cells;
        }

        private List<TopicQuota> topics(List<vn.unicom.thi360.exam.domain.TopicQuota> quotas, boolean mapid) {
            return quotas.stream().filter(q -> q.enforcement() != QuotaEnforcement.REFERENCE)
                    .map(q -> new TopicQuota(q.id(),
                            withDescendants(q.nodeIds()).stream().map(UUID::toString).toList(),
                            q.count(), q.gradeCodes(), q.difficultyCodes(), q.groupIds(), mapid)).toList();
        }

        /** One subtree (the node and its descendants) per node; an unknown node is an empty subtree. */
        private List<List<UUID>> subtrees(List<UUID> nodes) {
            return nodes.stream().map(this::subtree).toList();
        }

        /**
         * One OR-group of a SOURCE rule. A rule left with unresolved codes only has no node and matches no question
         * (plan P-5): it is one empty subtree, never an absent condition.
         */
        private List<List<UUID>> sourceGroup(List<UUID> nodes) {
            return nodes.isEmpty() ? List.of(List.of()) : subtrees(nodes);
        }

        /** The nodes and every descendant of each, without duplicates; unknown nodes stay out, as for topic quotas. */
        private List<UUID> withDescendants(List<UUID> nodes) {
            return nodes.stream().flatMap(id -> subtree(id).stream()).distinct().toList();
        }

        private List<UUID> subtree(UUID id) {
            return descendants.computeIfAbsent(id, key -> {
                CatalogItemView root = knowledgeById.get(key);
                if (root == null) return List.of();
                return knowledge.stream().filter(node -> node.path().startsWith(root.path()))
                        .map(CatalogItemView::id).toList();
            });
        }

        private static QuestionSourcePort.UnitRules unitRules(ExamKindStructureRules rules) {
            if (rules == null) return null;
            var choice = rules.unitShapes().get(QuestionType.SINGLE_CHOICE);
            var trueFalse = rules.unitShapes().get(QuestionType.TRUE_FALSE);
            return new QuestionSourcePort.UnitRules(rules.answerTypes(), choice == null ? null : choice.options(),
                    trueFalse == null ? null : trueFalse.statements());
        }

        private static GroupQuota.SetRange setRange(QuestionBlock block) {
            CountRange sets = block.setCountRange();
            CountRange sizes = block.setSizeRange();
            if (sets == null || sizes == null || sets.min() == null || sets.max() == null || sizes.min() == null
                    || sizes.max() == null) {
                throw new IllegalArgumentException("Ranged set needs both ranges: " + block.id());
            }
            return new GroupQuota.SetRange(sets.min(), sets.max(), sizes.min(), sizes.max());
        }
    }

    /**
     * The solver form of one grade x difficulty matrix with the competencies it carries (a block's; a section reads none). The unit is decided per
     * matrix (plan P8-3): a PERCENT matrix with a fractional value in any required dimension goes to the solver as
     * COUNT, every required dimension apportioned on the same {@code denominator}; a whole-number one keeps PERCENT
     * and its values, as for every legacy kind.
     */
    private record Matrix(MatrixQuota quota, List<CompetencyQuota> competencies) {
        static Matrix of(BlockMatrix matrix, Integer denominator, boolean withCompetencies) {
            if (matrix == null) return new Matrix(null, List.of());
            boolean gradeRequired = matrix.gradeEnforcement() == QuotaEnforcement.REQUIRED;
            boolean difficultyRequired = matrix.difficultyEnforcement() == QuotaEnforcement.REQUIRED;
            boolean combined = matrix.mode() != null && matrix.mode().name().equals("COMBINED");
            List<MatrixDimensionValue> declaredCompetencies = withCompetencies ? matrix.byCompetency() : List.of();
            List<BigDecimal> read = new ArrayList<>(declaredCompetencies.stream().map(MatrixDimensionValue::value).toList());
            if (combined && gradeRequired && difficultyRequired) {
                read.addAll(matrix.cells().stream().map(MatrixCell::value).toList());
            }
            if (!combined && gradeRequired) read.addAll(matrix.byGrade().stream().map(MatrixDimensionValue::value).toList());
            if (!combined && difficultyRequired) {
                read.addAll(matrix.byDifficulty().stream().map(MatrixDimensionValue::value).toList());
            }
            boolean counts = matrix.unit() == MatrixUnit.PERCENT
                    && read.stream().anyMatch(value -> value != null && value.stripTrailingZeros().scale() > 0);
            if (counts && denominator == null) {
                throw new IllegalArgumentException("A fractional percent matrix needs a question count");
            }
            QuotaUnit unit = counts ? QuotaUnit.COUNT
                    : matrix.unit() == null ? QuotaUnit.COUNT : QuotaUnit.valueOf(matrix.unit().name());
            java.util.function.Function<List<BigDecimal>, int[]> values = list -> {
                if (list.contains(null)) throw new IllegalArgumentException("Quota value is missing");
                return counts ? Percentages.apportion(list, denominator)
                        : list.stream().mapToInt(SolverInputBuilder::integer).toArray();
            };
            int[] competency = values.apply(declaredCompetencies.stream().map(MatrixDimensionValue::value).toList());
            List<CompetencyQuota> competencies = new ArrayList<>();
            for (int i = 0; i < competency.length; i++) {
                competencies.add(new CompetencyQuota(declaredCompetencies.get(i).code(), competency[i], unit));
            }
            if (!gradeRequired && !difficultyRequired) return new Matrix(null, competencies);
            if (matrix.mode() == null) throw new IllegalArgumentException("Matrix mode is missing");
            if (combined) {
                if (!gradeRequired || !difficultyRequired) {
                    throw new IllegalArgumentException("Combined matrix enforcement must match");
                }
                int[] cells = values.apply(matrix.cells().stream().map(MatrixCell::value).toList());
                List<CellQuota> quotas = new ArrayList<>();
                for (int i = 0; i < cells.length; i++) {
                    MatrixCell cell = matrix.cells().get(i);
                    quotas.add(new CellQuota(cell.gradeCode(), cell.difficultyCode(), cells[i]));
                }
                return new Matrix(new MatrixQuota.Combined(quotas, unit), competencies);
            }
            return new Matrix(new MatrixQuota.Separate(
                    gradeRequired ? dimension(matrix.byGrade(), values) : List.of(),
                    difficultyRequired ? dimension(matrix.byDifficulty(), values) : List.of(), unit), competencies);
        }

        private static List<DimensionQuota> dimension(List<MatrixDimensionValue> declared,
                java.util.function.Function<List<BigDecimal>, int[]> values) {
            int[] counts = values.apply(declared.stream().map(MatrixDimensionValue::value).toList());
            List<DimensionQuota> result = new ArrayList<>();
            for (int i = 0; i < counts.length; i++) result.add(new DimensionQuota(declared.get(i).code(), counts[i]));
            return result;
        }
    }

    /** SP2E scores a True/False question 0.2 a statement (UNI-2700, FU-BE9-2): the points each statement must carry. */
    static final BigDecimal SP2E_STATEMENT_POINTS = new BigDecimal("0.2");

    /**
     * Whether the group takes only True/False questions that split their points evenly, 0.2 a statement: the exam kind
     * is SP2E and the block itself is scored per statement. Both conditions are read: the kind alone does not decide
     * (a COUNT_TABLE block of an SP2E exam keeps the approved table), and the scoring method alone does not either
     * (the same question stays usable in THPTQG). Applied by the source filter and by the check.
     */
    static boolean evenStatementPoints(String kindCode, QuestionBlock block) {
        return "SP2E".equals(kindCode) && block.questionType() == QuestionType.TRUE_FALSE
                && block.expectedScoring() != null && "PER_STATEMENT".equals(block.expectedScoring().trueFalseMethod());
    }

    /** The ids of the blocks of a draft that take statements of equal points (see {@link #evenStatementPoints}); empty off SP2E. */
    static Set<String> evenStatementBlockIds(String kindCode, ExamStructureDocument document) {
        Set<String> ids = new HashSet<>();
        if (!"SP2E".equals(kindCode)) return ids;
        for (ExamPart part : document.parts()) {
            List<ExamSection> sections = new ArrayList<>(part.sections());
            sections.addAll(part.subjectPool());
            for (ExamPartOption option : part.options()) {
                sections.addAll(option.sections());
                for (QuestionBlock block : option.blocks()) {
                    if (evenStatementPoints(kindCode, block)) ids.add(block.id());
                }
            }
            for (ExamSection section : sections) {
                for (QuestionBlock block : section.blocks()) {
                    if (evenStatementPoints(kindCode, block)) ids.add(block.id());
                }
            }
        }
        return ids;
    }

    static QuestionSourcePort.ItemShape shape(vn.unicom.thi360.exam.domain.ItemShape shape) {
        return shape == null ? null : new QuestionSourcePort.ItemShape(shape.statements(), shape.leftItems(),
                shape.rightItems(), shape.options(), shape.statementsIn(), shape.optionsIn());
    }

    /** Positional child conditions of a block as the source filter states them. */
    static List<QuestionSourcePort.ChildCondition> childConditions(QuestionBlock block) {
        return block.childConditions().stream().map(c -> {
            if (c.from() == null || c.to() == null) {
                throw new IllegalArgumentException("Child condition requires both from and to bounds");
            }
            return new QuestionSourcePort.ChildCondition(c.from(), c.to(), c.nodeIds(), c.answerType(),
                    shape(c.itemShape()), c.difficultyCode());
        }).toList();
    }

    static List<AnswerFormat> answerFormats(QuestionBlock block) {
        return block.answerFormats().stream().map(AnswerFormat::valueOf).toList();
    }

    /** An unset requirement is {@code ANY}; every group of a section inherits the section's requirement. */
    static QuestionSourcePort.AudioRequirement audio(AudioRequirement requirement) {
        return requirement == null ? QuestionSourcePort.AudioRequirement.ANY
                : QuestionSourcePort.AudioRequirement.valueOf(requirement.name());
    }

    private static int integer(BigDecimal value) {
        if (value == null) throw new IllegalArgumentException("Quota value is missing");
        try {
            return value.intValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Quota value must be an integer", e);
        }
    }

    private static int fixedBlockCount(QuestionBlock block) {
        Integer count = BlockCounts.declared(block);
        if (count == null) {
            throw new IllegalArgumentException(BlockCounts.isSet(block) ? "Set size is missing" : "Group count is missing");
        }
        return count;
    }

    /**
     * {@code setRow}: the group belongs to a subject whose answer quota has a QUESTION_SET row, so every child unit
     * counts toward that row. The unit keeps its real answer type for the group filters, and its own answer format,
     * grade and difficulty for the answer terms and the topic table (plan B1).
     */
    private static PathCandidate toPathCandidate(QuestionSourcePort.Candidate candidate, boolean setRow) {
        List<CountingUnit> units = new ArrayList<>(candidate.units().size());
        for (var item : candidate.units()) {
            String child = null;
            if (candidate.setId() != null) {
                if (item.questionId() != null && !item.questionId().equals(candidate.questionId())) child = item.questionId().toString();
                else if (item.reference() != null) child = candidate.questionId() + ":" + item.reference();
            }
            units.add(new CountingUnit(child, item.answerType().name(), item.gradeCode(), item.difficultyCode(),
                    item.mapidIds() == null ? List.of() : item.mapidIds().stream().map(UUID::toString).toList(),
                    item.competencyCodes(), item.points(), setRow ? AnswerQuotaCounting.QUESTION_SET : null,
                    item.answerFormat() == null ? null : item.answerFormat().name(), item.ownGradeCode(),
                    item.ownDifficultyCode()));
        }
        return new PathCandidate(candidate.questionId().toString(), candidate.versionNo(),
                candidate.setId() == null ? null : candidate.setId().toString(),
                candidate.scoringRule(), units);
    }
}
