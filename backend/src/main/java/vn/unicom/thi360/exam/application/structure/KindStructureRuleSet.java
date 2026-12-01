package vn.unicom.thi360.exam.application.structure;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaPlan;
import vn.unicom.thi360.exam.domain.AnswerQuotaRoute;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.BlockCounts;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ChildCondition;
import vn.unicom.thi360.exam.domain.CountRange;
import vn.unicom.thi360.exam.domain.ExamContext;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules.SectionRules;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixCell;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.Percentages;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.ResolvedCounts;
import vn.unicom.thi360.exam.domain.RowForm;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.domain.SetForm;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * The structure rules of a kind that declares {@link ExamKindStructureRules} (plan T6, spec TSA R-3 to R-9). Having
 * rules decides whether a list is checked; {@link AnswerQuotaRoute} only decides how its counts are resolved (D-49).
 */
public final class KindStructureRuleSet {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final Set<AnswerFormat> NUMERIC =
            Set.of(AnswerFormat.INTEGER, AnswerFormat.DECIMAL, AnswerFormat.FRACTION);
    private static final CountRange ANY_SETS = new CountRange(1, 20);
    private static final CountRange ANY_SIZE = new CountRange(2, 20);

    private final ExamContext ctx;
    private final ExamKindStructureRules rules;
    private final Function<UUID, UUID> parentOf;
    private final List<KindRuleViolation> found = new ArrayList<>();

    private KindStructureRuleSet(ExamContext ctx, ExamKindStructureRules rules, Function<UUID, UUID> parentOf) {
        this.ctx = ctx;
        this.rules = rules;
        this.parentOf = parentOf;
    }

    /** {@code parentOf} gives the parent of a knowledge node, null for a root or an unknown node. */
    public static List<KindRuleViolation> check(ExamContext ctx, ExamKindStructureRules rules,
            ExamStructureDocument stored, ExamStructureDocument doc, Function<UUID, UUID> parentOf) {
        KindStructureRuleSet run = new KindStructureRuleSet(ctx, rules, parentOf);
        if ("SUBJECT".equals(ctx.scope()) && missingDuration(ctx, doc)) {
            run.found.add(new KindRuleViolation("EXAM_DURATION_REQUIRED", KindRuleViolation.Severity.CHECK,
                    new KindRuleViolation.Target(null, null, null, null, "durationMinutes")));
        }
        List<KindSections.Located> before = stored == null ? List.of() : KindSections.of(stored);
        List<KindSections.Located> after = KindSections.of(doc);
        boolean gate = rules.rowDifficultyGateOnSave() && stored != doc;
        KindSections.Located[] paired = gate ? pair(before, after) : null;
        Map<String, Set<String>> storedBySubject = new HashMap<>();
        Map<String, Set<String>> droppedBySubject = new HashMap<>();
        if (gate) {
            subjectDifficultyChanges(before, after, paired, storedBySubject, droppedBySubject);
        }
        for (int i = 0; i < after.size(); i++) {
            KindSections.Located located = after.get(i);
            run.section(located);
            if (gate) {
                String subject = located.section().subjectCode();
                run.rowDifficulty(paired[i], located,
                        subject == null ? Set.of() : droppedBySubject.getOrDefault(subject, Set.of()),
                        subject == null ? Set.of() : storedBySubject.getOrDefault(subject, Set.of()));
            }
        }
        return List.copyOf(run.found);
    }

    private static void subjectDifficultyChanges(List<KindSections.Located> before, List<KindSections.Located> after,
            KindSections.Located[] paired, Map<String, Set<String>> storedBySubject,
            Map<String, Set<String>> droppedBySubject) {
        Map<KindSections.Located, KindSections.Located> pairedAfter = new IdentityHashMap<>();
        for (int i = 0; i < after.size(); i++) {
            if (paired[i] != null) {
                pairedAfter.put(paired[i], after.get(i));
            }
        }
        for (KindSections.Located prev : before) {
            String subject = prev.section().subjectCode();
            if (subject == null) continue;
            Set<String> prevEntered = RowDifficultyGate.entered(prev);
            if (prevEntered.isEmpty()) continue;
            storedBySubject.computeIfAbsent(subject, unused -> new HashSet<>()).addAll(prevEntered);
            KindSections.Located matchedAfter = pairedAfter.get(prev);
            Set<String> kept = matchedAfter == null ? Set.of() : RowDifficultyGate.entered(matchedAfter);
            for (String code : prevEntered) {
                if (!kept.contains(code)) {
                    droppedBySubject.computeIfAbsent(subject, unused -> new HashSet<>()).add(code);
                }
            }
        }
    }

    private static boolean missingDuration(ExamContext ctx, ExamStructureDocument doc) {
        if ("PER_PART".equals(ctx.timing())) {
            return doc.parts().isEmpty()
                    || doc.parts().stream().anyMatch(part -> part == null || part.durationMinutes() == null
                            || part.durationMinutes() <= 0);
        }
        return ctx.durationMinutes() == null || ctx.durationMinutes() <= 0;
    }

    /** One-to-one pairing: equal id and subject first, then when exactly one unmatched section of the subject remains on both sides. */
    private static KindSections.Located[] pair(List<KindSections.Located> before, List<KindSections.Located> after) {
        KindSections.Located[] paired = new KindSections.Located[after.size()];
        boolean[] used = new boolean[before.size()];
        for (int i = 0; i < after.size(); i++) {
            String id = after.get(i).section().id();
            if (id == null) continue;
            for (int j = 0; j < before.size(); j++) {
                if (!used[j] && id.equals(before.get(j).section().id())
                        && Objects.equals(after.get(i).section().subjectCode(), before.get(j).section().subjectCode())) {
                    paired[i] = before.get(j);
                    used[j] = true;
                    break;
                }
            }
        }
        for (int i = 0; i < after.size(); i++) {
            if (paired[i] != null) continue;
            String subject = after.get(i).section().subjectCode();
            if (subject == null) continue;
            int afterMatches = 0;
            for (int k = 0; k < after.size(); k++) {
                if (paired[k] == null && subject.equals(after.get(k).section().subjectCode())) {
                    afterMatches++;
                }
            }
            if (afterMatches != 1) continue;
            int match = -1;
            int beforeMatches = 0;
            for (int j = 0; j < before.size(); j++) {
                if (!used[j] && subject.equals(before.get(j).section().subjectCode())) {
                    match = j;
                    beforeMatches++;
                }
            }
            if (beforeMatches == 1) {
                paired[i] = before.get(match);
                used[match] = true;
            }
        }
        return paired;
    }

    private void section(KindSections.Located located) {
        ExamSection section = located.section();
        SectionRules limits = section.subjectCode() == null ? null : rules.sections().get(section.subjectCode());
        matrix(section, null, section.matrix());
        for (QuestionBlock block : section.blocks()) {
            answerTypes(section, block);
            points(section, block);
            matrix(section, block, block.matrix());
            childConditions(section, block);
            if (!Boolean.TRUE.equals(block.omitted())) ranges(section, block, limits);
        }
        percentRows(located);
        answerQuotas(located, limits);
        if (limits != null) sectionLimits(section, limits);
        topicMatrix(section);
    }

    private void answerTypes(ExamSection section, QuestionBlock block) {
        if (block.questionType() != null && block.questionType() != QuestionType.QUESTION_SET
                && !rules.answerTypes().contains(block.questionType())) {
            save("KIND_ANSWER_TYPE_NOT_ALLOWED", section, block, "questionType", block.questionType().name());
        }
        if (block.childAnswerType() != null && !rules.answerTypes().contains(block.childAnswerType())) {
            save("KIND_ANSWER_TYPE_NOT_ALLOWED", section, block, "childAnswerType", block.childAnswerType().name());
        }
        for (ChildCondition condition : block.childConditions()) {
            if (condition.answerType() != null && !rules.answerTypes().contains(condition.answerType())) {
                found.add(new KindRuleViolation("KIND_ANSWER_TYPE_NOT_ALLOWED", KindRuleViolation.Severity.SAVE,
                        new KindRuleViolation.Target(section.id(), block.id(), null, condition.from(),
                                "childConditions.answerType"), List.of(condition.answerType().name())));
            }
        }
    }

    private void points(ExamSection section, QuestionBlock block) {
        BigDecimal points = block.requiredPointsPerQuestion();
        if (rules.pointsPerQuestion() != null && points != null
                && points.compareTo(BigDecimal.valueOf(rules.pointsPerQuestion())) != 0) {
            save("KIND_POINTS_FIXED", section, block, "requiredPointsPerQuestion", rules.pointsPerQuestion().toString());
        }
    }

    /** Every percent dimension with a value adds up to 100 % (B9 L8). */
    private void matrix(ExamSection section, QuestionBlock block, BlockMatrix matrix) {
        if (matrix == null || matrix.unit() != MatrixUnit.PERCENT) return;
        percentTotal(section, block, "matrix.cells", matrix.cells().stream().map(MatrixCell::value));
        percentTotal(section, block, "matrix.byGrade", matrix.byGrade().stream().map(MatrixDimensionValue::value));
        percentTotal(section, block, "matrix.byDifficulty",
                matrix.byDifficulty().stream().map(MatrixDimensionValue::value));
        percentTotal(section, block, "matrix.byCompetency",
                matrix.byCompetency().stream().map(MatrixDimensionValue::value));
    }

    private void percentTotal(ExamSection section, QuestionBlock block, String field, Stream<BigDecimal> values) {
        BigDecimal sum = values.reduce(BigDecimal.ZERO, BigDecimal::add);
        if (sum.signum() != 0 && sum.compareTo(HUNDRED) != 0) {
            save("PERCENT_TOTAL_INVALID", section, block, field, "100", sum.toPlainString());
        }
    }

    /** Positions stay within a fixed set size; type and difficulty each cover every position by themselves. */
    private void childConditions(ExamSection section, QuestionBlock block) {
        if (block.childConditions().isEmpty()) return;
        Integer size = block.setSize();
        if (size == null) {
            save("CHILD_CONDITION_SIZE_FIXED", section, block, "childConditions");
            return;
        }
        int last = block.childConditions().stream().flatMap(c -> Stream.of(c.from(), c.to()))
                .filter(Objects::nonNull).max(Integer::compare).orElse(0);
        if (last > size) {
            save("CHILD_CONDITION_OUT_OF_SET", section, block, "setSize", positions(size + 1L, last));
        }
        if (!rules.childDifficultyFullCoverage()) return;
        coverage(section, block, size, "CHILD_TYPE_COVERAGE", "childConditions.answerType",
                condition -> condition.answerType() != null);
        coverage(section, block, size, "CHILD_DIFFICULTY_COVERAGE", "childConditions.difficultyCode",
                condition -> condition.difficultyCode() != null);
    }

    /** Conditions of one dimension cover every position exactly once; a position condition of a MAPID only has none. */
    private void coverage(ExamSection section, QuestionBlock block, int size, String code, String field,
            Predicate<ChildCondition> dimension) {
        List<ChildCondition> declared = block.childConditions().stream().filter(dimension).toList();
        if (declared.isEmpty()) return;
        List<String> wrong = notCoveredOnce(declared, size);
        if (!wrong.isEmpty()) {
            save(code, section, block, field, String.join(", ", wrong));
        }
    }

    private static String positions(long first, long last) {
        return first == last ? String.valueOf(first) : first + "–" + last;
    }

    /** Position ranges of 1..size that not exactly one condition covers; by range ends, so the size may be any int. */
    private static List<String> notCoveredOnce(List<ChildCondition> conditions, int size) {
        TreeSet<Long> starts = new TreeSet<>(List.of(1L, size + 1L));
        List<ChildCondition> ranges = conditions.stream().filter(c -> c.from() != null && c.to() != null).toList();
        for (ChildCondition range : ranges) {
            starts.add((long) range.from());
            starts.add(range.to() + 1L);
        }
        List<String> wrong = new ArrayList<>();
        Long open = null;
        for (long start : starts) {
            boolean once = start > size || ranges.stream().filter(c -> c.from() <= start && start <= c.to()).count() == 1;
            if (!once && open == null) open = start;
            if (once && open != null) {
                wrong.add(positions(open, start - 1));
                open = null;
            }
        }
        return wrong;
    }

    private void ranges(ExamSection section, QuestionBlock block, SectionRules limits) {
        if (block.setCountRange() == null && block.setSizeRange() == null) return;
        if (!BlockCounts.isSet(block) || block.setCount() != null || block.setSize() != null) {
            save("SET_SHAPE_MIXED", section, block, "setCountRange");
            return;
        }
        boolean limited = limits != null && limits.sets() != null;
        if (!within(block.setCountRange(), limited ? null : ANY_SETS)) {
            save("SET_RANGE_INVALID", section, block, "setCountRange", "1", "20");
        } else if (!within(block.setSizeRange(), limited ? null : ANY_SIZE)) {
            save("SET_RANGE_INVALID", section, block, "setSizeRange", "2", "20");
        } else if (block.questionCount() == null || block.questionCount() < 1
                || SetPartition.counts(block.setCountRange(), block.setSizeRange(), block.questionCount()) == null) {
            save("SET_TOTAL_UNSPLITTABLE", section, block, "questionCount", String.valueOf(block.questionCount()),
                    text(block.setCountRange()), text(block.setSizeRange()));
        }
    }

    /** Both ends present, positive and in order; inside {@code bound} when there is one. */
    private static boolean within(CountRange range, CountRange bound) {
        return range != null && range.min() != null && range.max() != null && range.min() >= 1
                && range.min() <= range.max()
                && (bound == null || range.min() >= bound.min() && range.max() <= bound.max());
    }

    private static String text(CountRange range) {
        return range.min().equals(range.max()) ? range.min().toString() : range.min() + "–" + range.max();
    }

    private void percentRows(KindSections.Located located) {
        ExamSection section = located.section();
        List<QuestionBlock> percent = section.blocks().stream().filter(b -> b.questionPercent() != null).toList();
        if (percent.isEmpty()) return;
        for (QuestionBlock block : percent) {
            if (BlockCounts.isSet(block) || Boolean.TRUE.equals(block.omitted()) || block.questionCount() != null
                    || !rules.rowPercentSubjects().contains(String.valueOf(section.subjectCode()))
                    || section.layoutMode() != SectionLayout.CUSTOM) {
                save("ROW_PERCENT_NOT_ALLOWED", section, block, "questionPercent");
                return;
            }
        }
        ResolvedCounts counts = BlockCounts.resolve(section, located.count());
        for (QuestionBlock block : section.blocks()) {
            if (!Boolean.TRUE.equals(block.omitted()) && !BlockCounts.isSet(block)
                    && BlockCounts.rowForm(block) != RowForm.PERCENT) {
                save("ROW_FORM_MIXED", section, block, "questionPercent");
                return;
            }
        }
        if (!counts.percentState().complete()) {
            BigDecimal sum = percent.stream().map(QuestionBlock::questionPercent).reduce(BigDecimal.ZERO, BigDecimal::add);
            save("PERCENT_TOTAL_INVALID", section, null, "blocks.questionPercent", "100", sum.toPlainString());
            return;
        }
        for (QuestionBlock block : percent) {
            Integer count = counts.of(block.id());
            if (block.questionPercent().signum() == 0 || (count != null && count == 0)) {
                if (located.count() == null) {
                    save("ROW_COUNT_NOT_POSITIVE", section, block, "questionPercent");
                } else {
                    save("ROW_COUNT_NOT_POSITIVE", section, block, "questionPercent", String.valueOf(located.count()));
                }
            }
        }
    }

    private void answerQuotas(KindSections.Located located, SectionRules limits) {
        ExamSection section = located.section();
        AnswerQuotas quotas = section.answerQuotas();
        List<AnswerQuota> items = quotas == null ? List.of() : quotas.items();
        for (AnswerQuota item : items) {
            if (!rules.answerTypes().contains(item.answerType())) {
                save("KIND_ANSWER_TYPE_NOT_ALLOWED", section, null, "answerQuotas", item.answerType().name());
                return;
            }
        }
        if (!items.isEmpty()) {
            AnswerQuotaPlan.Error error = AnswerQuotaRoute.of(quotas, rules).needsNewResolution()
                    ? resolveAnswerQuotas(items, quotas.unit(), located.count())
                    : exactError(quotas, located.count());
            if (error != null) {
                save(error.code(), section, null, "answerQuotas", error.required() == null ? List.of()
                        : List.of(error.required().toString(), error.available().toPlainString()));
                return;
            }
        }
        if (limits != null && limits.numericAnswerMin() != null
                && items.stream().noneMatch(item -> numeric(item, quotas.unit(), located.count(), limits))) {
            save("NUMERIC_ANSWER_REQUIRED", section, null, "answerQuotas", limits.numericAnswerMin().toString());
        }
    }

    private static AnswerQuotaPlan.Error resolveAnswerQuotas(List<AnswerQuota> items, MatrixUnit unit, Integer count) {
        AnswerQuotaPlan.Error error = AnswerQuotaPlan.resolve(items, unit, count == null ? 0 : count).error();
        return count == null && error != null && AnswerQuotaPlan.TOTAL_MISMATCH.equals(error.code()) ? null : error;
    }

    /** A list of whole exact items, checked without the answer-quota plan (D-49). */
    private static AnswerQuotaPlan.Error exactError(AnswerQuotas quotas, Integer count) {
        List<AnswerQuota> items = quotas.items();
        if (items.stream().map(AnswerQuota::answerType).distinct().count() != items.size()) {
            return new AnswerQuotaPlan.Error(AnswerQuotaPlan.DUPLICATE, null, null);
        }
        BigDecimal sum = items.stream().map(AnswerQuota::value).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (quotas.unit() == MatrixUnit.PERCENT) {
            return sum.compareTo(HUNDRED) == 0 ? null
                    : new AnswerQuotaPlan.Error(AnswerQuotaPlan.PERCENT_TOTAL_INVALID, 100, sum);
        }
        return count == null || sum.compareTo(BigDecimal.valueOf(count)) == 0 ? null
                : new AnswerQuotaPlan.Error(AnswerQuotaPlan.TOTAL_MISMATCH, count, sum);
    }

    private static boolean numeric(AnswerQuota item, MatrixUnit unit, Integer count, SectionRules limits) {
        if (item.answerType() != QuestionType.SHORT_ANSWER || !item.atLeast() || item.answerFormats().isEmpty()
                || !NUMERIC.containsAll(item.answerFormats())) {
            return false;
        }
        if (unit == MatrixUnit.PERCENT && count == null) {
            return item.value().signum() > 0;
        }
        BigDecimal resolved = unit == MatrixUnit.PERCENT
                ? BigDecimal.valueOf(Percentages.ceil(item.value(), count)) : item.value();
        return resolved.compareTo(BigDecimal.valueOf(limits.numericAnswerMin())) >= 0;
    }

    private void sectionLimits(ExamSection section, SectionRules limits) {
        Integer locked = limits.lockedCount() == null ? null : limits.lockedCount().get(String.valueOf(ctx.scope()));
        if (locked != null && !locked.equals(section.questionCount())) {
            save("KIND_SECTION_COUNT_LOCKED", section, null, "questionCount", locked.toString());
        }
        if (limits.sets() == null || limits.setSize() == null) return;
        CountRange allowed = new CountRange(limits.sets().get(0), limits.sets().get(1));
        CountRange allowedSize = new CountRange(limits.setSize().get(0), limits.setSize().get(1));
        long min = 0;
        long max = 0;
        for (QuestionBlock block : section.blocks()) {
            if (!BlockCounts.isSet(block) || Boolean.TRUE.equals(block.omitted())) continue;
            SetForm form = BlockCounts.setForm(block);
            if (form == SetForm.FLEXIBLE) {
                save("SET_SHAPE_REQUIRED", section, block, "questionCount");
                return;
            }
            boolean fixed = form == SetForm.FIXED;
            CountRange sets = fixed ? new CountRange(block.setCount(), block.setCount()) : block.setCountRange();
            CountRange size = fixed ? new CountRange(block.setSize(), block.setSize()) : block.setSizeRange();
            if (!within(sets, null)) {
                if (fixed) save("KIND_SET_COUNT", section, block, "setCount", text(allowed));
                return;
            }
            if (!within(size, allowedSize)) {
                save("KIND_SET_SIZE", section, block, fixed ? "setSize" : "setSizeRange", text(allowedSize));
                return;
            }
            if (sets.max() > allowed.max()) {
                save("KIND_SET_COUNT", section, block, fixed ? "setCount" : "setCountRange", text(allowed));
                return;
            }
            Integer total = BlockCounts.configured(block);
            CountRange counts = total == null ? null : SetPartition.counts(sets, size, total);
            if (counts == null) return; // the range rule already named the row
            min += counts.min();
            max += counts.max();
        }
        if (min > allowed.max() || max < allowed.min()) {
            save("KIND_SET_COUNT", section, null, "blocks", text(allowed));
        }
    }

    private void topicMatrix(ExamSection section) {
        List<TopicMatrixRow> rows = section.topicMatrix();
        if (rules.topicMatrixMaxRows() != null && rows.size() > rules.topicMatrixMaxRows()) {
            save("TOPIC_MATRIX_LIMIT", section, null, "topicMatrix", rules.topicMatrixMaxRows().toString());
        }
        if (rows.stream().anyMatch(Objects::isNull)) {
            save("STRUCTURE_FIELD_INVALID", section, null, "topicMatrix", "topicMatrix");
            return;
        }
        if (section.mapidMode() != MapidMode.MATRIX) return;
        List<MapidRule> sources = section.mapidRules().stream().filter(rule -> rule.type() == MapidRuleType.SOURCE
                && rule.groupId() == null && !rule.nodeIds().isEmpty()).toList();
        if (sources.isEmpty()) return;
        for (TopicMatrixRow row : rows) {
            if (row.enforcement() == QuotaEnforcement.REFERENCE || row.nodeIds().isEmpty()) continue;
            boolean meets = row.nodeIds().stream().anyMatch(node -> sources.stream().allMatch(source ->
                    source.nodeIds().stream().anyMatch(root -> under(node, root) || under(root, node))));
            if (!meets) {
                found.add(new KindRuleViolation("TOPIC_MATRIX_SOURCE_CONFLICT", KindRuleViolation.Severity.CHECK,
                        new KindRuleViolation.Target(section.id(), null, row.id(), null, "topicMatrix"),
                        List.of(String.valueOf(row.name()))));
            }
        }
    }

    private boolean under(UUID node, UUID ancestor) {
        Set<UUID> seen = new HashSet<>();
        for (UUID at = node; at != null && seen.add(at); at = parentOf.apply(at)) {
            if (at.equals(ancestor)) return true;
        }
        return false;
    }

    private void rowDifficulty(KindSections.Located stored, KindSections.Located effective,
            Set<String> subjectDropped, Set<String> subjectStored) {
        for (RowDifficultyGate.Breach breach : RowDifficultyGate.find(stored, effective, subjectDropped, subjectStored)) {
            save("SECTION_ROW_DIFFICULTY_MISMATCH", effective.section(), null, "matrix.byDifficulty",
                    breach.difficultyCode(), String.valueOf(breach.cap()), String.valueOf(breach.rows()));
        }
    }

    private void save(String code, ExamSection section, QuestionBlock block, String field, String... args) {
        save(code, section, block, field, List.of(args));
    }

    private void save(String code, ExamSection section, QuestionBlock block, String field, List<String> args) {
        found.add(new KindRuleViolation(code, KindRuleViolation.Severity.SAVE,
                new KindRuleViolation.Target(section.id(), block == null ? null : block.id(), null, null, field), args));
    }
}
