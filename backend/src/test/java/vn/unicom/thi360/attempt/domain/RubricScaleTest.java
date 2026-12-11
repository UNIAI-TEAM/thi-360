package vn.unicom.thi360.attempt.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import vn.unicom.thi360.attempt.domain.grading.ExactRational;
import vn.unicom.thi360.attempt.domain.grading.RubricScale;
import vn.unicom.thi360.attempt.domain.grading.RubricScale.Scale;
import vn.unicom.thi360.attempt.domain.grading.RubricScale.Weight;

class RubricScaleTest {

    private static List<Weight> weights(String... values) {
        List<Weight> result = new ArrayList<>(values.length);
        for (String value : values) {
            result.add(new Weight(new BigDecimal(value)));
        }
        return result;
    }

    private static List<BigDecimal> decimals(String... values) {
        List<BigDecimal> result = new ArrayList<>(values.length);
        for (String value : values) {
            result.add(new BigDecimal(value));
        }
        return result;
    }

    private static BigDecimal sum(List<BigDecimal> values) {
        return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    static Stream<Arguments> specAndEdgeCases() {
        return Stream.of(
                // 5 ca ĐT 28
                Arguments.of("10", weights("1", "1", "1"), "0.01", decimals("3.34", "3.33", "3.33")),
                Arguments.of("10", weights("3", "4"), "0.01", decimals("4.29", "5.71")),
                Arguments.of("1", weights("1", "1", "1"), "0.01", decimals("0.34", "0.33", "0.33")),
                Arguments.of("30", weights("2", "3", "5"), "0.01", decimals("6", "9", "15")),
                Arguments.of("0.125", weights("1", "2"), "0.0001", decimals("0.0417", "0.0833")),
                // Ca biên AC-1
                Arguments.of("0", weights("1", "2"), "0.01", decimals("0", "0")),
                Arguments.of("0.0001", weights("1", "1", "1"), "0.0001", decimals("0.0001", "0", "0")),
                Arguments.of("0.01", weights("1", "1", "1"), "0.01", decimals("0.01", "0", "0")),
                Arguments.of(
                        "999999.9999",
                        weights("1", "1", "1"),
                        "0.0001",
                        decimals("333333.3333", "333333.3333", "333333.3333")),
                Arguments.of("10.0000", weights("1", "1", "1"), "0.01", decimals("3.34", "3.33", "3.33")),
                Arguments.of("10", weights("1", "9999.9999"), "0.01", decimals("0", "10")),
                Arguments.of("0.125", weights("1", "9999.9999"), "0.0001", decimals("0", "0.125")));
    }

    @ParameterizedTest(name = "P={0} → unit={2}, max={3}")
    @MethodSource("specAndEdgeCases")
    void scalesExactLargestRemainderForSpecAndEdgeCases(
            String pointsMaxText,
            List<Weight> weights,
            String expectedUnit,
            List<BigDecimal> expectedMax) {
        BigDecimal pointsMax = new BigDecimal(pointsMaxText);
        Scale scale = RubricScale.of(pointsMax, weights);

        assertEquals(0, new BigDecimal(expectedUnit).compareTo(scale.unit()));
        assertEquals(expectedMax, scale.max(), () -> "expected " + expectedMax + " but was " + scale.max());
        assertEquals(0, pointsMax.compareTo(sum(scale.max())));
    }

    @Test
    void emptyWeightsProducesEmptyMaxListWithResolvedUnit() {
        Scale hundredth = RubricScale.of(new BigDecimal("10.0000"), List.of());
        assertEquals(0, RubricScale.UNIT_HUNDREDTH.compareTo(hundredth.unit()));
        assertTrue(hundredth.max().isEmpty());

        Scale tenThousandth = RubricScale.of(new BigDecimal("0.125"), List.of());
        assertEquals(0, RubricScale.UNIT_TEN_THOUSANDTH.compareTo(tenThousandth.unit()));
        assertTrue(tenThousandth.max().isEmpty());
    }

    @Test
    void breaksRemainderTiesByCriterionOrder() {
        Scale scale = RubricScale.of(
                new BigDecimal("10"),
                weights("1", "1", "1", "1", "1", "1", "1"));
        List<BigDecimal> expected = decimals("1.43", "1.43", "1.43", "1.43", "1.43", "1.43", "1.42");
        assertEquals(expected, scale.max(), () -> "expected " + expected + " but was " + scale.max());
        assertEquals(0, new BigDecimal("10").compareTo(sum(scale.max())));
    }

    @Test
    void rejectsInvalidPointsMaxOrWeight() {
        assertThrows(IllegalArgumentException.class, () -> RubricScale.of(new BigDecimal("-1"), weights("1")));
        assertThrows(IllegalArgumentException.class, () -> RubricScale.of(new BigDecimal("0.00001"), weights("1")));
        assertThrows(IllegalArgumentException.class, () -> new Weight(BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new Weight(new BigDecimal("-0.5")));
    }

    @Test
    void propertyTest2000DeterministicCasesSatisfySumCountAndErrorBound() {
        Random rng = new Random(3260L);
        for (int trial = 0; trial < 2_000; trial++) {
            int trialIndex = trial;
            BigDecimal pointsMax = randomPointsMax(rng, trial);
            int n = 1 + rng.nextInt(12);
            List<Weight> weightList = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                weightList.add(new Weight(randomWeight(rng)));
            }

            Scale scale = RubricScale.of(pointsMax, weightList);
            BigDecimal unit = scale.unit();
            assertEquals(n, scale.max().size());
            assertEquals(0, pointsMax.compareTo(sum(scale.max())), () -> "sum mismatch on trial " + trialIndex);

            ExactRational pRat = ExactRational.of(pointsMax);
            ExactRational unitRat = ExactRational.of(unit);
            ExactRational wSum = ExactRational.ZERO;
            List<ExactRational> wRats = new ArrayList<>(n);
            for (Weight w : weightList) {
                ExactRational r = ExactRational.of(w.value());
                wRats.add(r);
                wSum = wSum.add(r);
            }

            int bumpedCount = 0;
            for (int i = 0; i < n; i++) {
                BigDecimal maxI = scale.max().get(i);
                assertTrue(maxI.signum() >= 0, () -> "negative max on trial " + trialIndex);
                assertEquals(0, maxI.remainder(unit).signum(), () -> "not multiple of unit on trial " + trialIndex);

                ExactRational exactQuota = pRat.multiply(wRats.get(i)).divide(wSum);
                ExactRational unitsQuota = exactQuota.divide(unitRat);
                BigInteger floorUnits = unitsQuota.numerator().divide(unitsQuota.denominator());
                BigDecimal floorVal = new BigDecimal(floorUnits).multiply(unit);

                if (maxI.compareTo(floorVal) > 0) {
                    assertEquals(0, floorVal.add(unit).compareTo(maxI));
                    bumpedCount++;
                } else {
                    assertEquals(0, floorVal.compareTo(maxI));
                }

                ExactRational maxRat = ExactRational.of(maxI);
                ExactRational diff = maxRat.compareTo(exactQuota) >= 0
                        ? maxRat.subtract(exactQuota)
                        : exactQuota.subtract(maxRat);
                assertTrue(diff.compareTo(unitRat) < 0, () -> "error >= unit on trial " + trialIndex);
            }
            assertTrue(bumpedCount >= 0 && bumpedCount < n, () -> "k out of [0, n) on trial " + trialIndex);
        }
    }

    private static BigDecimal randomPointsMax(Random rng, int trial) {
        int bucket = trial % 5;
        return switch (bucket) {
            case 0 -> BigDecimal.valueOf(rng.nextInt(10_000), 2);
            case 1 -> BigDecimal.valueOf(rng.nextInt(100_000), 4);
            case 2 -> BigDecimal.valueOf(1 + rng.nextInt(100)).setScale(4);
            case 3 -> BigDecimal.valueOf(rng.nextInt(5), 4);
            default -> BigDecimal.valueOf(1 + rng.nextInt(999_999_999), 4);
        };
    }

    private static BigDecimal randomWeight(Random rng) {
        int scale = rng.nextInt(5);
        long unscaled = 1L + rng.nextInt(scale == 4 ? 99_999_999 : 10_000);
        return BigDecimal.valueOf(unscaled, scale);
    }
}
