package vn.unicom.thi360.attempt.analysis.domain;

public final class Wilson {

    public static final double Z_95 = 1.959964;
    private static final double Z2 = Z_95 * Z_95;

    private Wilson() {}

    public static double lower(int k, int n) {
        validate(k, n);
        double p = (double) k / n;
        double denom = 1.0 + Z2 / n;
        double center = (p + Z2 / (2.0 * n)) / denom;
        double margin = (Z_95 * Math.sqrt((p * (1.0 - p)) / n + Z2 / (4.0 * n * n))) / denom;
        return Math.max(0.0, center - margin);
    }

    public static double upper(int k, int n) {
        validate(k, n);
        double p = (double) k / n;
        double denom = 1.0 + Z2 / n;
        double center = (p + Z2 / (2.0 * n)) / denom;
        double margin = (Z_95 * Math.sqrt((p * (1.0 - p)) / n + Z2 / (4.0 * n * n))) / denom;
        return Math.min(1.0, center + margin);
    }

    private static void validate(int k, int n) {
        if (n <= 0) {
            throw new IllegalArgumentException("n must be positive: " + n);
        }
        if (k < 0 || k > n) {
            throw new IllegalArgumentException("k must be in [0, n]: k=" + k + ", n=" + n);
        }
    }
}
