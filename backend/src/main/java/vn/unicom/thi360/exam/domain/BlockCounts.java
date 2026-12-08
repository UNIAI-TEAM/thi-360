package vn.unicom.thi360.exam.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * The one rule for how many questions a group takes, shared by the checker, the structure summary, the check
 * presenter and the solver input (FU-BE15-R6-1). A set with a set shape takes {@code setCount x setSize} whatever
 * its {@code questionCount} says, because that is what the solver draws; a group that declares no count at all is a
 * "take the remainder" group and takes what the section count leaves.
 */
public final class BlockCounts {
    private BlockCounts() {
    }

    public static boolean isSet(QuestionBlock block) {
        return block.questionType() == QuestionType.QUESTION_SET || block.questionType() == QuestionType.CLOZE;
    }

    /** A "take the remainder" group: not omitted, not a set, and without its own question count or percent. */
    public static boolean isRemainder(QuestionBlock block) {
        return !Boolean.TRUE.equals(block.omitted()) && !isSet(block) && block.questionCount() == null
                && block.questionPercent() == null;
    }

    /** Form of a single-question row; a row with both a count and a percent (rejected on save) reads as a percent. */
    public static RowForm rowForm(QuestionBlock block) {
        return block.questionPercent() != null ? RowForm.PERCENT
                : block.questionCount() != null ? RowForm.COUNT : RowForm.REMAINDER;
    }

    public static SetForm setForm(QuestionBlock block) {
        return block.setCount() != null || block.setSize() != null ? SetForm.FIXED
                : block.setCountRange() != null || block.setSizeRange() != null ? SetForm.RANGED : SetForm.FLEXIBLE;
    }

    /**
     * Questions the group is configured with, whether or not it is omitted: {@code setCount x setSize} for a set that
     * has a set shape, else its question count. Null when the configuration states none, or an incomplete or
     * unrepresentable set shape.
     */
    public static Integer configured(QuestionBlock block) {
        if (isSet(block) && (block.setCount() != null || block.setSize() != null)) {
            if (block.setCount() == null || block.setSize() == null) return null;
            long product = (long) block.setCount() * block.setSize();
            return product < Integer.MIN_VALUE || product > Integer.MAX_VALUE ? null : (int) product;
        }
        return block.questionCount();
    }

    /** Questions the group takes by its own declaration: zero when omitted; null for a remainder group. */
    public static Integer declared(QuestionBlock block) {
        return Boolean.TRUE.equals(block.omitted()) ? Integer.valueOf(0) : configured(block);
    }

    /**
     * Count of the single remainder group of a section: the section count minus what the other groups declare. Null
     * when the section has no count, does not have exactly one remainder group, another group's count is undetermined,
     * or the result is negative.
     */
    public static Integer remainder(ExamSection section) {
        return remainder(section, section.questionCount());
    }

    /**
     * Questions every group of the section takes, out of {@code countOverride} or else the section count: zero when
     * omitted; a set by {@link #configured} (a ranged set by its total); percent rows share the target by
     * {@link Percentages#apportion} once their percents add up to 100; a count row its count; the remainder row what
     * the others leave. Literature rows keep their own count ({@code LiteratureScale}, plan P-16).
     */
    public static ResolvedCounts resolve(ExamSection section, Integer countOverride) {
        Integer total = countOverride != null ? countOverride : section.questionCount();
        List<BigDecimal> percents = new ArrayList<>();
        boolean remainderRow = false;
        for (QuestionBlock block : section.blocks()) {
            if (block == null || Boolean.TRUE.equals(block.omitted()) || isSet(block)) continue;
            RowForm form = rowForm(block);
            if (form == RowForm.PERCENT) percents.add(block.questionPercent());
            if (form == RowForm.REMAINDER) remainderRow = true;
        }
        RowForm form = !percents.isEmpty() ? RowForm.PERCENT : remainderRow ? RowForm.REMAINDER : RowForm.COUNT;
        ResolvedCounts.PercentState percentState = form != RowForm.PERCENT ? null
                : new ResolvedCounts.PercentState(percents.stream().reduce(BigDecimal.ZERO, BigDecimal::add));
        int[] shares = percentState != null && percentState.complete() && total != null
                ? Percentages.apportion(percents, total) : null;
        Integer remainder = remainder(section, total);
        Map<String, Integer> counts = new LinkedHashMap<>();
        long allocated = 0;
        boolean known = true;
        int share = 0;
        for (QuestionBlock block : section.blocks()) {
            if (block == null) continue;
            Integer count;
            if (Boolean.TRUE.equals(block.omitted())) {
                count = 0;
            } else if (isSet(block)) {
                count = configured(block);
            } else {
                count = switch (rowForm(block)) {
                    case PERCENT -> shares == null ? null : shares[share++];
                    case COUNT -> block.questionCount();
                    case REMAINDER -> remainder;
                };
            }
            counts.put(block.id(), count);
            if (count == null) {
                known = false;
            } else {
                allocated += count;
            }
        }
        Integer sum = known && allocated <= Integer.MAX_VALUE ? Integer.valueOf((int) allocated) : null;
        return new ResolvedCounts(counts, sum, form, percentState);
    }

    /**
     * Exact set count for a set block whose set count is fixed up front (UNI-1790): {@code setCount} for a complete
     * fixed set ({@code setCount x setSize}), {@code setCountRange.min} for a ranged set with {@code min == max}, or
     * null for flexible sets, variable-ranged sets ({@code min != max}), and incomplete fixed sets.
     */
    private static Integer setUnitCount(QuestionBlock block) {
        if (block.setCount() != null || block.setSize() != null) {
            return block.setCount() != null && block.setSize() != null ? block.setCount() : null;
        }
        if (block.setCountRange() != null && block.setCountRange().min() != null
                && block.setCountRange().min().equals(block.setCountRange().max())) {
            return block.setCountRange().min();
        }
        return null;
    }

    /**
     * MAPID units of one block (UNI-1790): 0 when omitted; for a fixed-count set block ({@code setCount x setSize} or
     * {@code setCountRange} with {@code min == max}), the number of sets (1 per set); for a flexible or variable-ranged
     * set block, its configured child question count; for a single-question block, its resolved question count.
     */
    public static Integer mapidUnits(ExamSection section, QuestionBlock block) {
        return mapidUnits(section, block, resolve(section, null));
    }

    /** Overload reusing an already-resolved {@link ResolvedCounts} for {@code section}. */
    public static Integer mapidUnits(ExamSection section, QuestionBlock block, ResolvedCounts resolved) {
        if (block == null) return null;
        if (Boolean.TRUE.equals(block.omitted())) return 0;
        if (isSet(block)) {
            Integer fixedSets = setUnitCount(block);
            return fixedSets != null ? fixedSets : configured(block);
        }
        return resolved.of(block.id());
    }

    /**
     * MAPID units of the whole section (UNI-1790): section question count minus the extra child questions of each
     * non-omitted fixed-count set block ({@code children - sets}), so every fixed set counts as 1 unit while flexible
     * and variable-ranged sets keep counting by child question (0 excess). Returns null when the section count is
     * unknown, any non-omitted fixed-count set block is incomplete, or the difference is negative.
     */
    public static Integer mapidUnits(ExamSection section) {
        return mapidUnits(section, (Integer) null);
    }

    public static Integer mapidUnits(ExamSection section, Integer countOverride) {
        Integer total = countOverride != null ? countOverride : section.questionCount();
        if (total == null) return null;
        long excess = 0;
        for (QuestionBlock block : section.blocks()) {
            if (block == null || Boolean.TRUE.equals(block.omitted()) || !isSet(block)) continue;
            Integer sets = setUnitCount(block);
            if (sets == null) {
                if (setForm(block) == SetForm.FIXED) return null;
                continue;
            }
            Integer children = configured(block);
            if (children == null) return null;
            excess += (long) children - sets;
        }
        long units = total - excess;
        return units < 0 || units > Integer.MAX_VALUE ? null : Integer.valueOf((int) units);
    }

    /**
     * Safe upper bound on MAPID units of a section for save-time validation (UNI-1790): subtracts the extra child
     * questions of known fixed/exact-ranged sets, keeps flexible and variable-ranged sets counted by child, and does
     * not reject drafts whose blocks temporarily exceed {@code total} or are incomplete.
     */
    public static Integer mapidMaxUnits(ExamSection section, Integer choiceUnits) {
        Integer total = section.questionCount() != null ? section.questionCount() : choiceUnits;
        if (total == null) return null;
        long excess = 0;
        for (QuestionBlock block : section.blocks()) {
            if (block == null || Boolean.TRUE.equals(block.omitted()) || !isSet(block)) continue;
            Integer sets = setUnitCount(block);
            Integer children = configured(block);
            if (sets == null || children == null) continue;
            excess += (long) children - sets;
        }
        long units = total - excess;
        if (units < 0) return total;
        return units > Integer.MAX_VALUE ? null : Integer.valueOf((int) units);
    }

    private static Integer remainder(ExamSection section, Integer total) {
        if (total == null || section.blocks().stream().filter(BlockCounts::isRemainder).count() != 1) {
            return null;
        }
        long fixed = 0;
        for (QuestionBlock other : section.blocks()) {
            if (isRemainder(other)) continue;
            Integer count = declared(other);
            if (count == null) return null;
            fixed += count;
            if (fixed > Integer.MAX_VALUE) return null;
        }
        long left = total - fixed;
        return left < 0 || left > Integer.MAX_VALUE ? null : Integer.valueOf((int) left);
    }
}
