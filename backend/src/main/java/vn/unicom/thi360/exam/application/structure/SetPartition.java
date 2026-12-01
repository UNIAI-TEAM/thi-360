package vn.unicom.thi360.exam.application.structure;

import vn.unicom.thi360.exam.domain.CountRange;

/** Ways to split {@code total} children into whole sets (spec R-5): the set counts k with k·min ≤ total ≤ k·max. */
final class SetPartition {
    private SetPartition() {
    }

    /**
     * The set counts of {@code sets} that split {@code total} into sets of {@code size}, or null when there is none.
     * They are always consecutive, so the counts several rows can reach together are the sums of the bounds.
     */
    static CountRange counts(CountRange sets, CountRange size, int total) {
        int min = Math.max(sets.min(), (int) Math.ceilDiv((long) total, size.max()));
        int max = Math.min(sets.max(), total / size.min());
        return min > max ? null : new CountRange(min, max);
    }
}
