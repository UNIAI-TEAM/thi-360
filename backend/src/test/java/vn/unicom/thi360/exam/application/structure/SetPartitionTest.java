package vn.unicom.thi360.exam.application.structure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.domain.CountRange;

class SetPartitionTest {
    private static final int MAX_TOTAL = 20;

    @Test
    void countsMatchesBruteForceEnumerationOfRealSetSizes() {
        for (int a = 1; a <= 6; a++) {
            for (int b = a; b <= 6; b++) {
                for (int c = 2; c <= 7; c++) {
                    for (int d = c; d <= 7; d++) {
                        for (int total = 0; total <= MAX_TOTAL; total++) {
                            List<Integer> realizableKs = new ArrayList<>();
                            for (int k = a; k <= b; k++) {
                                int[] witness = findRealSetSizes(k, c, d, total);
                                if (witness != null) {
                                    verifyWitness(witness, k, c, d, total);
                                    realizableKs.add(k);
                                }
                            }
                            CountRange actual = SetPartition.counts(new CountRange(a, b), new CountRange(c, d), total);
                            if (realizableKs.isEmpty()) {
                                assertThat(actual).as("(%d..%d, %d..%d, total=%d)", a, b, c, d, total).isNull();
                            } else {
                                int minK = realizableKs.getFirst();
                                int maxK = realizableKs.getLast();
                                assertThat(actual).as("(%d..%d, %d..%d, total=%d)", a, b, c, d, total)
                                        .isEqualTo(new CountRange(minK, maxK));
                                assertThat(realizableKs).hasSize(maxK - minK + 1);
                            }
                        }
                    }
                }
            }
        }
        assertThat(SetPartition.counts(new CountRange(1, 3), new CountRange(3, 5), Integer.MAX_VALUE)).isNull();
    }

    @Test
    void existsChoiceInTwoToThreeMatchesBruteForceOverCombinationsOfAtMostThreeRows() {
        List<RowSpec> scienceSpecs = buildRowSpecs(1, 3, 3, 5);
        verifyMultiRowCombinations(scienceSpecs);

        List<RowSpec> widerSubsets = buildRowSpecs(1, 4, 2, 6);
        verifyOneAndTwoRowCombinations(widerSubsets);
    }

    private void verifyMultiRowCombinations(List<RowSpec> specs) {
        int n = specs.size();
        for (int i = 0; i < n; i++) {
            RowSpec r1 = specs.get(i);
            assertAgrees(r1.mask(), r1.formula());

            for (int j = i; j < n; j++) {
                RowSpec r2 = specs.get(j);
                int mask2 = combineMasks(r1.mask(), r2.mask());
                CountRange range2 = combineRanges(r1.formula(), r2.formula());
                assertAgrees(mask2, range2);

                for (int k = j; k < n; k++) {
                    RowSpec r3 = specs.get(k);
                    int mask3 = combineMasks(mask2, r3.mask());
                    CountRange range3 = combineRanges(range2, r3.formula());
                    assertAgrees(mask3, range3);
                }
            }
        }
    }

    private void verifyOneAndTwoRowCombinations(List<RowSpec> specs) {
        int n = specs.size();
        for (int i = 0; i < n; i++) {
            RowSpec r1 = specs.get(i);
            assertAgrees(r1.mask(), r1.formula());
            for (int j = i; j < n; j++) {
                RowSpec r2 = specs.get(j);
                assertAgrees(combineMasks(r1.mask(), r2.mask()), combineRanges(r1.formula(), r2.formula()));
            }
        }
    }

    private static void assertAgrees(int sumMask, CountRange formulaSum) {
        boolean bruteForce = (sumMask & ((1 << 2) | (1 << 3))) != 0;
        boolean formula = formulaSum != null && formulaSum.min() <= 3 && formulaSum.max() >= 2;
        assertThat(formula).isEqualTo(bruteForce);
    }

    private static List<RowSpec> buildRowSpecs(int minSet, int maxSet, int minSize, int maxSize) {
        List<RowSpec> specs = new ArrayList<>();
        for (int a = minSet; a <= maxSet; a++) {
            for (int b = a; b <= maxSet; b++) {
                for (int c = minSize; c <= maxSize; c++) {
                    for (int d = c; d <= maxSize; d++) {
                        for (int total = 1; total <= MAX_TOTAL; total++) {
                            int mask = 0;
                            for (int k = a; k <= b; k++) {
                                int[] witness = findRealSetSizes(k, c, d, total);
                                if (witness != null) {
                                    verifyWitness(witness, k, c, d, total);
                                    mask |= (1 << k);
                                }
                            }
                            CountRange formula = SetPartition.counts(new CountRange(a, b), new CountRange(c, d), total);
                            specs.add(new RowSpec(mask, formula));
                        }
                    }
                }
            }
        }
        return specs;
    }

    /** Bitwise convolution of realizable sum masks without overflowing bit 15. */
    private static int combineMasks(int leftMask, int rightMask) {
        if (leftMask == 0 || rightMask == 0) return 0;
        int combined = 0;
        int m = rightMask;
        while (m != 0) {
            int k = Integer.numberOfTrailingZeros(m);
            combined |= (leftMask << k);
            m &= m - 1;
        }
        return combined;
    }

    private static CountRange combineRanges(CountRange left, CountRange right) {
        if (left == null || right == null) return null;
        return new CountRange(left.min() + right.min(), left.max() + right.max());
    }

    /** Enumerates actual non-decreasing set sizes {@code minSize <= s_0 <= ... <= s_{k-1} <= maxSize} summing to {@code total}. */
    private static int[] findRealSetSizes(int k, int minSize, int maxSize, int total) {
        int[] chosen = new int[k];
        return searchSizes(chosen, 0, minSize, maxSize, total) ? chosen : null;
    }

    private static boolean searchSizes(int[] chosen, int index, int minNext, int maxSize, int remaining) {
        if (index == chosen.length) {
            return remaining == 0;
        }
        for (int size = minNext; size <= maxSize && size <= remaining; size++) {
            chosen[index] = size;
            if (searchSizes(chosen, index + 1, size, maxSize, remaining - size)) {
                return true;
            }
        }
        return false;
    }

    private static void verifyWitness(int[] witness, int k, int minSize, int maxSize, int total) {
        assertThat(witness).hasSize(k);
        int sum = 0;
        for (int size : witness) {
            assertThat(size).isBetween(minSize, maxSize);
            sum += size;
        }
        assertThat(sum).isEqualTo(total);
    }

    private record RowSpec(int mask, CountRange formula) {
    }
}
