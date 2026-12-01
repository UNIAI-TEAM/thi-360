package vn.unicom.thi360.exam.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Percent to question-count conversions (spec R-3 "Nhập theo tỷ lệ", D-27), exact on decimal percents. With whole
 * percents {@link #apportion} gives what {@code LargestRemainderApportioner} gives.
 */
public final class Percentages {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private Percentages() {
    }

    /**
     * Largest remainder: whole part of {@code percent x total / 100} per item, then the missing questions to the largest
     * fractions, ties to the earlier item. As the solver's apportioner, the target is the rounded theoretical sum, so a
     * list that does not add up to 100 is not padded to {@code total}.
     */
    public static int[] apportion(List<BigDecimal> percents, int total) {
        Objects.requireNonNull(percents, "percents must not be null");
        int n = percents.size();
        BigDecimal[] theoretical = new BigDecimal[n];
        int[] counts = new int[n];
        BigDecimal sum = BigDecimal.ZERO;
        long floors = 0;
        for (int i = 0; i < n; i++) {
            theoretical[i] = share(Objects.requireNonNull(percents.get(i), "percent must not be null"), total);
            counts[i] = theoretical[i].setScale(0, RoundingMode.FLOOR).intValueExact();
            sum = sum.add(theoretical[i]);
            floors += counts[i];
        }
        long missing = Math.max(0, sum.setScale(0, RoundingMode.HALF_UP).longValueExact() - floors);
        List<Integer> ranked = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            ranked.add(i);
        }
        ranked.sort(Comparator.<Integer, BigDecimal>comparing(i -> fraction(theoretical[i])).reversed()
                .thenComparing(Comparator.naturalOrder()));
        for (int k = 0; k < missing && k < n; k++) {
            counts[ranked.get(k)]++;
        }
        return counts;
    }

    /** {@code ceil(percent x total / 100)}: the count of an "at least" item. */
    public static int ceil(BigDecimal percent, int total) {
        return share(Objects.requireNonNull(percent, "percent must not be null"), total)
                .setScale(0, RoundingMode.CEILING).intValueExact();
    }

    /**
     * A list mixing exact and "at least" items (D-27): the exact items and a hidden free item of
     * {@code 100 - sum(exact)} placed last share {@code total} by {@link #apportion}; each "at least" item is
     * {@link #ceil}. Counts come back in the order of {@code shares}, without the free item.
     *
     * @throws IllegalArgumentException when the exact items add up to more than 100
     */
    public static int[] mixed(List<Share> shares, int total) {
        Objects.requireNonNull(shares, "shares must not be null");
        List<BigDecimal> exact = new ArrayList<>();
        for (Share share : shares) {
            if (!share.atLeast()) {
                exact.add(share.percent());
            }
        }
        BigDecimal free = HUNDRED.subtract(exact.stream().reduce(BigDecimal.ZERO, BigDecimal::add));
        if (free.signum() < 0) {
            throw new IllegalArgumentException("exact percents exceed 100");
        }
        exact.add(free);
        int[] exactCounts = apportion(exact, total);
        int[] counts = new int[shares.size()];
        int next = 0;
        for (int i = 0; i < shares.size(); i++) {
            Share share = shares.get(i);
            counts[i] = share.atLeast() ? ceil(share.percent(), total) : exactCounts[next++];
        }
        return counts;
    }

    private static BigDecimal share(BigDecimal percent, int total) {
        return percent.multiply(BigDecimal.valueOf(total)).divide(HUNDRED);
    }

    private static BigDecimal fraction(BigDecimal value) {
        return value.subtract(value.setScale(0, RoundingMode.FLOOR));
    }

    /** One item of a mixed list. */
    public record Share(BigDecimal percent, boolean atLeast) {
        public Share {
            Objects.requireNonNull(percent, "percent must not be null");
        }
    }
}
