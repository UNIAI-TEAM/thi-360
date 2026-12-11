package vn.unicom.thi360.attempt.domain.grading;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Converts relative essay rubric weights into per-criterion maximum points using exact integer
 * largest-remainder allocation so {@code sum(max) == pointsMax} (R-6, E-17, A-14).
 */
public final class RubricScale {

    public static final BigDecimal UNIT_HUNDREDTH = new BigDecimal("0.01");
    public static final BigDecimal UNIT_TEN_THOUSANDTH = new BigDecimal("0.0001");

    private RubricScale() {}

    public record Weight(BigDecimal value) {
        public Weight {
            Objects.requireNonNull(value, "weight must not be null");
            if (value.signum() <= 0) {
                throw new IllegalArgumentException("weight must be positive");
            }
        }
    }

    public record Scale(BigDecimal unit, List<BigDecimal> max) {
        public Scale {
            Objects.requireNonNull(unit, "unit must not be null");
            Objects.requireNonNull(max, "max must not be null");
            max = List.copyOf(max);
        }
    }

    public static Scale of(BigDecimal pointsMax, List<Weight> weights) {
        Objects.requireNonNull(pointsMax, "pointsMax must not be null");
        Objects.requireNonNull(weights, "weights must not be null");
        if (pointsMax.signum() < 0) {
            throw new IllegalArgumentException("pointsMax must not be negative");
        }
        if (!isMultipleOf(pointsMax, UNIT_TEN_THOUSANDTH)) {
            throw new IllegalArgumentException("pointsMax must be a multiple of 0.0001");
        }

        boolean hundredth = isMultipleOf(pointsMax, UNIT_HUNDREDTH);
        BigDecimal unit = hundredth ? UNIT_HUNDREDTH : UNIT_TEN_THOUSANDTH;
        if (weights.isEmpty()) {
            return new Scale(unit, List.of());
        }

        int unitScale = hundredth ? 2 : 4;
        BigInteger totalUnits = pointsMax.movePointRight(unitScale).toBigIntegerExact();

        int n = weights.size();
        int maxWeightScale = 0;
        for (Weight weight : weights) {
            Objects.requireNonNull(weight, "weight must not be null");
            int scale = Math.max(0, weight.value().stripTrailingZeros().scale());
            if (scale > maxWeightScale) {
                maxWeightScale = scale;
            }
        }

        BigInteger[] scaledWeights = new BigInteger[n];
        BigInteger weightSum = BigInteger.ZERO;
        for (int i = 0; i < n; i++) {
            BigInteger scaled = weights.get(i).value().movePointRight(maxWeightScale).toBigIntegerExact();
            scaledWeights[i] = scaled;
            weightSum = weightSum.add(scaled);
        }

        BigInteger[] floorUnits = new BigInteger[n];
        BigInteger[] remainders = new BigInteger[n];
        BigInteger sumFloorUnits = BigInteger.ZERO;
        for (int i = 0; i < n; i++) {
            BigInteger[] qr = totalUnits.multiply(scaledWeights[i]).divideAndRemainder(weightSum);
            floorUnits[i] = qr[0];
            remainders[i] = qr[1];
            sumFloorUnits = sumFloorUnits.add(qr[0]);
        }

        // All remainders share the positive denominator weightSum, so comparing numerators ranks exact r_i.
        int k = totalUnits.subtract(sumFloorUnits).intValueExact();
        if (k > 0) {
            Integer[] order = new Integer[n];
            for (int i = 0; i < n; i++) {
                order[i] = i;
            }
            Arrays.sort(order, (a, b) -> {
                int cmp = remainders[b].compareTo(remainders[a]);
                return cmp != 0 ? cmp : Integer.compare(a, b);
            });
            for (int i = 0; i < k; i++) {
                int idx = order[i];
                floorUnits[idx] = floorUnits[idx].add(BigInteger.ONE);
            }
        }

        List<BigDecimal> max = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            max.add(normalize(new BigDecimal(floorUnits[i], unitScale)));
        }
        return new Scale(unit, max);
    }

    static boolean isMultipleOf(BigDecimal value, BigDecimal unit) {
        return value.remainder(unit).signum() == 0;
    }

    private static BigDecimal normalize(BigDecimal value) {
        if (value.signum() == 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
