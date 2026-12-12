package vn.unicom.thi360.commerce.pricing;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Objects;

public final class Apportion {

    private Apportion() {
    }

    public static long[] largestRemainder(long amount, long[] weights) {
        Objects.requireNonNull(weights, "weights");
        if (amount < 0L) {
            throw new IllegalArgumentException("amount must be >= 0");
        }
        int n = weights.length;
        long[] shares = new long[n];
        BigInteger totalWeight = BigInteger.ZERO;
        for (int i = 0; i < n; i++) {
            if (weights[i] < 0L) {
                throw new IllegalArgumentException("weight must be >= 0 at index " + i);
            }
            totalWeight = totalWeight.add(BigInteger.valueOf(weights[i]));
        }
        if (n == 0 || amount == 0L || totalWeight.signum() == 0) {
            return shares;
        }

        BigInteger amountBig = BigInteger.valueOf(amount);
        BigInteger[] remainders = new BigInteger[n];
        long distributed = 0L;
        for (int i = 0; i < n; i++) {
            if (weights[i] == 0L) {
                remainders[i] = BigInteger.ZERO;
                continue;
            }
            BigInteger[] qr = amountBig.multiply(BigInteger.valueOf(weights[i])).divideAndRemainder(totalWeight);
            shares[i] = qr[0].longValueExact();
            remainders[i] = qr[1];
            distributed += shares[i];
        }

        long leftover = amount - distributed;
        if (leftover == 0L) {
            return shares;
        }

        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
        }
        Arrays.sort(order, (a, b) -> {
            int cmp = remainders[b].compareTo(remainders[a]);
            return cmp != 0 ? cmp : Integer.compare(a, b);
        });
        for (int k = 0; k < leftover; k++) {
            shares[order[k]] += 1L;
        }
        return shares;
    }
}
