package vn.unicom.thi360.commerce.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ApportionTest {

    @Test
    void largestRemainderMatchesAc30AndBreaksTiesByAscendingIndex() {
        long[] shares = Apportion.largestRemainder(30_000L, new long[] {80_000L, 80_000L, 300_000L});
        assertThat(shares).containsExactly(5_218L, 5_217L, 19_565L);
        assertThat(Arrays.stream(shares).sum()).isEqualTo(30_000L);
    }

    @Test
    void equalWeightsTieBreakDistributesRemainderToEarliestIndices() {
        long[] shares = Apportion.largestRemainder(10L, new long[] {1L, 1L, 1L});
        assertThat(shares).containsExactly(4L, 3L, 3L);

        long[] twoLeftover = Apportion.largestRemainder(11L, new long[] {100L, 100L, 100L});
        assertThat(twoLeftover).containsExactly(4L, 4L, 3L);
    }

    @Test
    void zeroWeightsReturnAllZeros() {
        assertThat(Apportion.largestRemainder(50_000L, new long[] {0L, 0L, 0L})).containsExactly(0L, 0L, 0L);
        assertThat(Apportion.largestRemainder(0L, new long[] {0L, 0L})).containsExactly(0L, 0L);
        assertThat(Apportion.largestRemainder(10_000L, new long[0])).isEmpty();
    }

    @Test
    void zeroAmountReturnsAllZerosAndZeroWeightSlotsNeverReceiveRemainder() {
        assertThat(Apportion.largestRemainder(0L, new long[] {80_000L, 300_000L})).containsExactly(0L, 0L);

        long[] mixed = Apportion.largestRemainder(10L, new long[] {0L, 1L, 0L, 1L, 1L});
        assertThat(mixed).containsExactly(0L, 4L, 0L, 3L, 3L);
        assertThat(Arrays.stream(mixed).sum()).isEqualTo(10L);
    }

    @Test
    void handlesLargeValuesWithoutOverflowAndPreservesSumAcrossRandomInputs() {
        long[] large = Apportion.largestRemainder(1_000_000_000_000L, new long[] {1_000_000_000_000L, 2_000_000_000_000L});
        assertThat(large).containsExactly(333_333_333_333L, 666_666_666_667L);
        assertThat(Arrays.stream(large).sum()).isEqualTo(1_000_000_000_000L);

        Random rng = new Random(20261211L);
        for (int trial = 0; trial < 200; trial++) {
            int n = 1 + rng.nextInt(30);
            long[] weights = new long[n];
            long totalWeight = 0L;
            for (int i = 0; i < n; i++) {
                weights[i] = rng.nextInt(5) == 0 ? 0L : rng.nextInt(2_000_001);
                totalWeight += weights[i];
            }
            long amount = totalWeight == 0L ? rng.nextInt(50_000) : rng.nextLong(totalWeight + 1L);
            long[] shares = Apportion.largestRemainder(amount, weights);
            assertThat(shares).hasSize(n);
            if (totalWeight == 0L) {
                assertThat(Arrays.stream(shares).sum()).isZero();
            } else {
                assertThat(Arrays.stream(shares).sum()).isEqualTo(amount);
                for (int i = 0; i < n; i++) {
                    assertThat(shares[i]).isBetween(0L, weights[i]);
                }
            }
        }
    }

    @Test
    void rejectsNegativeAmountOrWeight() {
        assertThatThrownBy(() -> Apportion.largestRemainder(-1L, new long[] {100L}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Apportion.largestRemainder(100L, new long[] {100L, -5L}))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
