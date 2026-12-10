package vn.unicom.thi360.attempt.analysis.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

public final class StabilityTrendCalculator {

    public static final int STABILITY_MIN_ATTEMPTS = 3;
    public static final double STABILITY_STEADY_MAX = 10.0;
    public static final double STABILITY_VARIABLE_MAX = 20.0;

    public static final int TREND_MIN_ATTEMPTS = 4;
    public static final double TREND_DELTA_THRESHOLD = 5.0;

    public static final String NOT_ENOUGH = "NOT_ENOUGH";
    public static final String STEADY = "STEADY";
    public static final String VARIABLE = "VARIABLE";
    public static final String ERRATIC = "ERRATIC";

    public static final String IMPROVING = "IMPROVING";
    public static final String DECLINING = "DECLINING";
    public static final String FLAT = "FLAT";

    public record Result(Stability stability, Trend trend) {}

    private StabilityTrendCalculator() {}

    public static Result compute(List<ProgressPoint> progressPoints) {
        if (progressPoints == null || progressPoints.isEmpty()) {
            return empty();
        }
        double[] validRates = new double[progressPoints.size()];
        int count = 0;
        for (ProgressPoint point : progressPoints) {
            if (point.noAnsweredItems() || point.accuracyRate() == null) {
                continue;
            }
            validRates[count++] = point.answeredCount() > 0
                    ? (point.correctCount() * 100.0) / point.answeredCount()
                    : point.accuracyRate() * 100.0;
        }
        return computeFromPercentagePoints(validRates, count);
    }

    public static Result computeFromPercentagePoints(double... ratePoints) {
        if (ratePoints == null || ratePoints.length == 0) {
            return empty();
        }
        return computeFromPercentagePoints(ratePoints, ratePoints.length);
    }

    public static Result empty() {
        return new Result(new Stability(NOT_ENOUGH, null, 0), new Trend(NOT_ENOUGH, null, 0));
    }

    private static Result computeFromPercentagePoints(double[] rates, int n) {
        Stability stability = computeStability(rates, n);
        Trend trend = computeTrend(rates, n);
        return new Result(stability, trend);
    }

    private static Stability computeStability(double[] rates, int n) {
        if (n < STABILITY_MIN_ATTEMPTS) {
            return new Stability(NOT_ENOUGH, null, n);
        }
        double sum = 0.0;
        for (int i = 0; i < n; i++) {
            sum += rates[i];
        }
        double mean = sum / n;
        double sumSq = 0.0;
        for (int i = 0; i < n; i++) {
            double diff = rates[i] - mean;
            sumSq += diff * diff;
        }
        double stdDev = Math.sqrt(sumSq / n);
        String code;
        if (stdDev <= STABILITY_STEADY_MAX) {
            code = STEADY;
        } else if (stdDev <= STABILITY_VARIABLE_MAX) {
            code = VARIABLE;
        } else {
            code = ERRATIC;
        }
        return new Stability(code, round1(stdDev), n);
    }

    private static Trend computeTrend(double[] rates, int n) {
        if (n < TREND_MIN_ATTEMPTS) {
            return new Trend(NOT_ENOUGH, null, n);
        }
        int half = n / 2;
        double firstSum = 0.0;
        for (int i = 0; i < half; i++) {
            firstSum += rates[i];
        }
        double secondSum = 0.0;
        for (int i = n - half; i < n; i++) {
            secondSum += rates[i];
        }
        double delta = (secondSum / half) - (firstSum / half);
        String code;
        if (delta >= TREND_DELTA_THRESHOLD) {
            code = IMPROVING;
        } else if (delta <= -TREND_DELTA_THRESHOLD) {
            code = DECLINING;
        } else {
            code = FLAT;
        }
        return new Trend(code, round1(delta), n);
    }

    private static double round1(double value) {
        double rounded = BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).doubleValue();
        return rounded == 0.0 ? 0.0 : rounded;
    }
}
