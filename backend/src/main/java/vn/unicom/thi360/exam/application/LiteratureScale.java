package vn.unicom.thi360.exam.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.domain.BlockCounts;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.OptionKind;
import vn.unicom.thi360.exam.domain.ParticipationMode;
import vn.unicom.thi360.exam.domain.QuestionBlock;

/**
 * FTM R-17: rows of Ngữ văn are added and removed at their own points, so the scale of the exam follows the points of
 * its common Ngữ văn sections; turning a row off or on is no such edit (ES-D-10). Only when every path matched the scale
 * before the edit, as POINTS_TOTAL_MISMATCH counts it; a scale that was off, a total that cannot be told, or a scale
 * that would end up at zero is left to step 1.
 */
final class LiteratureScale {
    static final String SUBJECT = "VAN";
    private static final Set<String> KINDS = Set.of("HSA", "QDA", "BCA", "SPT", "SP2E", "THPTQG", "HSCA", "VSAT");

    private LiteratureScale() { }

    /** Whether the Ngữ văn rows of the exam come and go. */
    static boolean applies(Exam exam, String kindCode) {
        return kindCode != null && KINDS.contains(kindCode) && !"REVIEW".equals(exam.getBuildMode());
    }

    /** What the edit adds to the scale; zero when the scale stays. */
    static BigDecimal change(Exam exam, String kindCode, ExamStructureDocument before, ExamStructureDocument after,
            CatalogLookup catalog) {
        BigDecimal scale = ExamCheckRules.pointsTarget(exam);
        if (before == null || scale == null || !applies(exam, kindCode)) return BigDecimal.ZERO;
        BigDecimal change = moved(before, after);
        return change.signum() != 0 && scale.add(change).signum() > 0
                && matches(scale, exam, before, catalog) ? change : BigDecimal.ZERO;
    }

    /**
     * What loading a template adds to a scale the load itself leaves alone: rows edited since {@code baseline} had moved
     * it, so it follows the loaded rows; a scale that never moved stays. A scale that matches its rows follows them; one
     * that does not, because a row is omitted or turned back on (ES-D-10), has moved by what {@link #moved} says.
     */
    static BigDecimal reload(Exam exam, String kindCode, ExamStructureDocument baseline, ExamStructureDocument current,
            ExamStructureDocument loaded, CatalogLookup catalog) {
        BigDecimal scale = ExamCheckRules.pointsTarget(exam);
        BigDecimal old = literature(baseline);
        BigDecimal target = literature(loaded);
        if (scale == null || !applies(exam, kindCode) || old == null || target == null) return BigDecimal.ZERO;
        BigDecimal now = literature(current);
        BigDecimal moved = moved(baseline, current);
        BigDecimal change = BigDecimal.ZERO;
        if (matches(scale, exam, current, catalog)) {
            if (now != null && old.compareTo(now) != 0) change = target.subtract(now);
        } else if (moved.signum() != 0 && matches(scale.subtract(moved), exam, baseline, catalog)) {
            change = target.subtract(old).subtract(moved);
        }
        return scale.add(change).signum() > 0 ? change : BigDecimal.ZERO;
    }

    /**
     * Whether the points of a part are no more than what its rows made of those of the template: the same number, the
     * number the added and removed rows moved it to, or the points of its rows now when the part matches them (R2-13).
     */
    static boolean followsRows(ExamPart part, ExamPart template) {
        BigDecimal points = part.maxPoints();
        BigDecimal base = template.maxPoints();
        if (points.compareTo(base) == 0
                || points.compareTo(base.add(moved(document(template), document(part)))) == 0) return true;
        return matchesRows(part)
                && points.subtract(literature(part)).compareTo(base.subtract(literature(template))) == 0;
    }

    static boolean matchesRows(ExamPart part) {
        return part.maxPoints() != null && matches(part.maxPoints(), document(part), Map.of());
    }

    /**
     * Points the edit adds to the common Ngữ văn rows. A row that is omitted on either side is left out of both, so
     * turning one off or back on adds nothing (ES-D-10); zero when a side cannot be told. A row that takes the remainder
     * counts what it takes on each side: the section count follows the switch, so it takes the same (ES-D-11). Omitted
     * itself it still counts, as the section keeps its questions (R2-21); saved with none kept it is left out as others.
     */
    private static BigDecimal moved(ExamStructureDocument before, ExamStructureDocument after) {
        if (literature(before) == null) return BigDecimal.ZERO;
        List<QuestionBlock> left = rows(before);
        List<QuestionBlock> right = rows(after);
        Set<QuestionBlock> skipped = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<QuestionBlock> held = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ExamSection section : sections(before)) {
            for (QuestionBlock row : section.blocks()) if (isHeld(section, row)) held.add(row);
        }
        skip(left, right, skipped, held::contains);
        skip(right, left, skipped, LiteratureScale::isRest);
        BigDecimal old = sum(sections(before), row -> !skipped.contains(row));
        BigDecimal now = sum(sections(after), row -> !skipped.contains(row));
        return old == null || now == null ? BigDecimal.ZERO : now.subtract(old);
    }

    /** The omitted rows but the kept ones, and their counterparts: the same id, else the only row of the same template group. */
    private static void skip(List<QuestionBlock> rows, List<QuestionBlock> others, Set<QuestionBlock> skipped,
            Predicate<QuestionBlock> kept) {
        for (QuestionBlock row : rows) {
            if (!Boolean.TRUE.equals(row.omitted()) || kept.test(row)) continue;
            skipped.add(row);
            List<QuestionBlock> same = others.stream()
                    .filter(other -> row.id() != null && row.id().equals(other.id())).toList();
            if (same.isEmpty() && row.templateGroupCode() != null && rows.stream()
                    .filter(other -> row.templateGroupCode().equals(other.templateGroupCode())).count() == 1) {
                same = others.stream().filter(other -> row.templateGroupCode().equals(other.templateGroupCode())).toList();
            }
            if (same.size() == 1) skipped.add(same.getFirst());
        }
    }

    private static List<ExamSection> sections(ExamStructureDocument document) {
        return document.parts().stream().flatMap(part -> part.sections().stream())
                .filter(section -> SUBJECT.equals(section.subjectCode())).toList();
    }

    private static List<QuestionBlock> rows(ExamStructureDocument document) {
        return sections(document).stream().flatMap(section -> section.blocks().stream()).toList();
    }

    /** A row that takes the remainder, omitted or not. */
    private static boolean isRest(QuestionBlock row) {
        return !BlockCounts.isSet(row) && row.questionCount() == null;
    }

    private static boolean isHeld(ExamSection section, QuestionBlock row) {
        Integer count = isRest(row) ? count(section, row) : null;
        return count != null && count > 0 && row.requiredPointsPerQuestion() != null;
    }

    /** Questions a row takes, or would take were it not omitted when it is the one that takes the remainder. */
    private static Integer count(ExamSection section, QuestionBlock row) {
        if (BlockCounts.isRemainder(row)) return BlockCounts.remainder(section);
        if (!isRest(row)) return BlockCounts.declared(row);
        if (section.questionCount() == null) return null;
        long left = section.questionCount();
        for (QuestionBlock other : section.blocks()) {
            Integer count = BlockCounts.declared(other);
            if (count == null) return null;
            left -= count;
        }
        return left < 0 ? null : Integer.valueOf((int) left);
    }

    private static ExamStructureDocument document(ExamPart part) {
        return new ExamStructureDocument(List.of(part));
    }

    private static boolean matches(BigDecimal scale, Exam exam, ExamStructureDocument document, CatalogLookup catalog) {
        return matches(scale, document, ExamCheckUnitCombinations.forStructure(catalog, exam.getKindItemId(), document));
    }

    private static boolean matches(BigDecimal points, ExamStructureDocument document,
            Map<String, Map<String, List<String>>> combinationsByPart) {
        Set<BigDecimal> totals = totals(document, combinationsByPart);
        return !totals.isEmpty() && totals.stream().noneMatch(total -> ExamCheckRules.differs(total, points));
    }

    /** Points of the common Ngữ văn rows of a part; a total that cannot be told counts as none. */
    static BigDecimal literature(ExamPart part) {
        BigDecimal points = literature(document(part));
        return points == null ? BigDecimal.ZERO : points;
    }

    private static BigDecimal literature(ExamStructureDocument document) {
        return sum(sections(document));
    }

    /** The distinct totals of the paths; empty when one cannot be told. */
    private static Set<BigDecimal> totals(ExamStructureDocument document,
            Map<String, Map<String, List<String>>> combinationsByPart) {
        Set<BigDecimal> totals = new TreeSet<>(List.of(BigDecimal.ZERO));
        for (ExamPart part : document.parts()) {
            BigDecimal common = sum(part.sections());
            List<BigDecimal> choices = choices(part, combinationsByPart.getOrDefault(part.id(), Map.of()));
            if (common == null || choices.contains(null)) return Set.of();
            Set<BigDecimal> next = new TreeSet<>();
            for (BigDecimal total : totals) for (BigDecimal choice : choices) next.add(total.add(common).add(choice));
            totals = next;
        }
        return totals;
    }

    private static List<BigDecimal> choices(ExamPart part, Map<String, List<String>> combinations) {
        List<BigDecimal> choices = new ArrayList<>();
        if (part.codeSource() != null) {
            for (List<String> subjects : combinations.values()) {
                choices.add(sum(part.subjectPool().stream()
                        .filter(section -> subjects.contains(section.subjectCode())).toList()));
            }
        } else if (part.participation() != null && part.participation().mode() == ParticipationMode.CHOICE) {
            if (!Integer.valueOf(1).equals(part.participation().choose())) choices.add(null);
            for (ExamPartOption option : part.options()) choices.add(option(option));
        } else {
            choices.add(BigDecimal.ZERO);
        }
        return choices;
    }

    private static BigDecimal option(ExamPartOption option) {
        if (option.kind() == OptionKind.SUBJECT_CHOICE) {
            List<BigDecimal> each = option.sections().stream().flatMap(section -> section.blocks().stream())
                    .filter(block -> !Boolean.TRUE.equals(block.omitted()))
                    .map(QuestionBlock::requiredPointsPerQuestion)
                    .map(points -> points == null ? null : points.stripTrailingZeros()).distinct().toList();
            if (each.size() != 1 || each.getFirst() == null || option.countsByPick() == null
                    || option.countsByPick().contains(null)) return null;
            return each.getFirst().multiply(BigDecimal.valueOf(
                    option.countsByPick().stream().mapToInt(Integer::intValue).sum()));
        }
        BigDecimal sections = sum(option.sections());
        BigDecimal direct = sum(List.of(new ExamSection(option.id(), option.code(), 0, null, null, null, null, option.blocks())));
        return sections == null || direct == null ? null : sections.add(direct);
    }

    /** Points of the counted rows; null when a row has no points or takes no question. */
    private static BigDecimal sum(List<ExamSection> sections) {
        return sum(sections, row -> !Boolean.TRUE.equals(row.omitted()));
    }

    private static BigDecimal sum(List<ExamSection> sections, Predicate<QuestionBlock> counted) {
        BigDecimal total = BigDecimal.ZERO;
        for (ExamSection section : sections) {
            for (QuestionBlock block : section.blocks()) {
                if (!counted.test(block)) continue;
                Integer count = count(section, block);
                if (count == null || count == 0 || block.requiredPointsPerQuestion() == null) return null;
                total = total.add(block.requiredPointsPerQuestion().multiply(BigDecimal.valueOf(count)));
            }
        }
        return total;
    }
}
