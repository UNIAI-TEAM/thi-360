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
