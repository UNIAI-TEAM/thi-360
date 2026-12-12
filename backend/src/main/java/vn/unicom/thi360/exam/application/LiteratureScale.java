package vn.unicom.thi360.exam.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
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
     * it, so it follows the loaded rows; a scale that never moved stays.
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

    /** Points the edit adds to the common Ngữ văn rows; zero when a side cannot be told. */
    private static BigDecimal moved(ExamStructureDocument before, ExamStructureDocument after) {
        BigDecimal old = literature(before);
        BigDecimal now = literature(after);
        return old == null || now == null ? BigDecimal.ZERO : now.subtract(old);
    }

    private static List<ExamSection> sections(ExamStructureDocument document) {
        return document.parts().stream().flatMap(part -> part.sections().stream())
                .filter(section -> SUBJECT.equals(section.subjectCode())).toList();
    }

    private static Integer count(ExamSection section, QuestionBlock row) {
        if (BlockCounts.isRemainder(row)) return BlockCounts.remainder(section);
        return BlockCounts.declared(row);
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
        BigDecimal total = BigDecimal.ZERO;
        for (ExamSection section : sections) {
            for (QuestionBlock block : section.blocks()) {
                Integer count = count(section, block);
                if (count == null || count == 0 || block.requiredPointsPerQuestion() == null) return null;
                total = total.add(block.requiredPointsPerQuestion().multiply(BigDecimal.valueOf(count)));
            }
        }
        return total;
    }
}
