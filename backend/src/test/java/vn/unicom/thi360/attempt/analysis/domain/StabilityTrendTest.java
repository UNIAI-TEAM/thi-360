package vn.unicom.thi360.attempt.analysis.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StabilityTrendTest {

    private static final Instant T0 = Instant.parse("2026-12-01T03:00:00Z");

    @Test
    void ac93_fourAttempts40_50_60_70IsVariableAndImproving() {
        StabilityTrendCalculator.Result res = StabilityTrendCalculator.computeFromPercentagePoints(40, 50, 60, 70);

        assertThat(res.stability().code()).isEqualTo("VARIABLE");
        assertThat(res.stability().stdDevPoints()).isEqualTo(11.2);
        assertThat(res.stability().attemptCount()).isEqualTo(4);

        assertThat(res.trend().code()).isEqualTo("IMPROVING");
        assertThat(res.trend().deltaPoints()).isEqualTo(20.0);
        assertThat(res.trend().attemptCount()).isEqualTo(4);
    }

    @Test
    void ac94_fiveAttempts70_72_10_71_69DropsMiddleForTrendAndCountsAllFiveForStability() {
        StabilityTrendCalculator.Result res = StabilityTrendCalculator.computeFromPercentagePoints(70, 72, 10, 71, 69);

        assertThat(res.stability().code()).isEqualTo("ERRATIC");
        assertThat(res.stability().stdDevPoints()).isEqualTo(24.2);
        assertThat(res.stability().attemptCount()).isEqualTo(5);

        assertThat(res.trend().code()).isEqualTo("FLAT");
        assertThat(res.trend().deltaPoints()).isEqualTo(-1.0);
        assertThat(res.trend().attemptCount()).isEqualTo(5);
    }

    @Test
    void ac95_blankOnlyAttemptIsExcludedFromBothStabilityAndTrend() {
        List<ProgressPoint> points = List.of(
                point(15, 9, T0),
                point(15, 10, T0.plusSeconds(86400)),
                blankPoint(T0.plusSeconds(172800)),
                point(15, 10, T0.plusSeconds(259200)));

        StabilityTrendCalculator.Result res = StabilityTrendCalculator.compute(points);

        assertThat(res.stability().code()).isEqualTo("STEADY");
        assertThat(res.stability().stdDevPoints()).isEqualTo(3.1);
        assertThat(res.stability().attemptCount()).isEqualTo(3);

        assertThat(res.trend().code()).isEqualTo("NOT_ENOUGH");
        assertThat(res.trend().deltaPoints()).isNull();
        assertThat(res.trend().attemptCount()).isEqualTo(3);
    }

    @Test
    void ac99a_exactBoundaries10_20_plus5_minus5AndUnroundedClassification() {
        // Exact stdDev = 10.0 -> STEADY
        StabilityTrendCalculator.Result std10 = StabilityTrendCalculator.computeFromPercentagePoints(40, 60, 40, 60);
        assertThat(std10.stability().code()).isEqualTo("STEADY");
        assertThat(std10.stability().stdDevPoints()).isEqualTo(10.0);

        // Just above 10 (stdDev ~ 10.01) -> VARIABLE even though rounds to 10.0
        StabilityTrendCalculator.Result justOver10 = StabilityTrendCalculator.computeFromPercentagePoints(39.99, 60.01, 39.99, 60.01);
        assertThat(justOver10.stability().code()).isEqualTo("VARIABLE");
        assertThat(justOver10.stability().stdDevPoints()).isEqualTo(10.0);

        // Exact stdDev = 20.0 -> VARIABLE
        StabilityTrendCalculator.Result std20 = StabilityTrendCalculator.computeFromPercentagePoints(30, 70, 30, 70);
        assertThat(std20.stability().code()).isEqualTo("VARIABLE");
        assertThat(std20.stability().stdDevPoints()).isEqualTo(20.0);

        // Just above 20 -> ERRATIC
        StabilityTrendCalculator.Result justOver20 = StabilityTrendCalculator.computeFromPercentagePoints(29.99, 70.01, 29.99, 70.01);
        assertThat(justOver20.stability().code()).isEqualTo("ERRATIC");

        // Exact delta = +5.0 -> IMPROVING
        StabilityTrendCalculator.Result plus5 = StabilityTrendCalculator.computeFromPercentagePoints(50, 50, 55, 55);
        assertThat(plus5.trend().code()).isEqualTo("IMPROVING");
        assertThat(plus5.trend().deltaPoints()).isEqualTo(5.0);

        // Just under +5.0 -> FLAT even if rounds to 5.0
        StabilityTrendCalculator.Result underPlus5 = StabilityTrendCalculator.computeFromPercentagePoints(50, 50, 54.99, 54.99);
        assertThat(underPlus5.trend().code()).isEqualTo("FLAT");
        assertThat(underPlus5.trend().deltaPoints()).isEqualTo(5.0);

        // Exact delta = -5.0 -> DECLINING
        StabilityTrendCalculator.Result minus5 = StabilityTrendCalculator.computeFromPercentagePoints(55, 55, 50, 50);
        assertThat(minus5.trend().code()).isEqualTo("DECLINING");
        assertThat(minus5.trend().deltaPoints()).isEqualTo(-5.0);
    }

    @Test
    void extremeDecline100_100_0_0GivesStdDev50AndDeltaMinus100() {
        StabilityTrendCalculator.Result res = StabilityTrendCalculator.computeFromPercentagePoints(100, 100, 0, 0);

        assertThat(res.stability().code()).isEqualTo("ERRATIC");
        assertThat(res.stability().stdDevPoints()).isEqualTo(50.0);
        assertThat(res.stability().attemptCount()).isEqualTo(4);

        assertThat(res.trend().code()).isEqualTo("DECLINING");
        assertThat(res.trend().deltaPoints()).isEqualTo(-100.0);
        assertThat(res.trend().attemptCount()).isEqualTo(4);
    }

    @Test
    void fewerThanThreeAttemptsReturnsNotEnoughWithNullNumbers() {
        StabilityTrendCalculator.Result two = StabilityTrendCalculator.computeFromPercentagePoints(60, 80);
        assertThat(two.stability().code()).isEqualTo("NOT_ENOUGH");
        assertThat(two.stability().stdDevPoints()).isNull();
        assertThat(two.stability().attemptCount()).isEqualTo(2);
        assertThat(two.trend().code()).isEqualTo("NOT_ENOUGH");
        assertThat(two.trend().deltaPoints()).isNull();
        assertThat(two.trend().attemptCount()).isEqualTo(2);
    }

    private static ProgressPoint point(int answered, int correct, Instant finishedAt) {
        return new ProgressPoint(
                UUID.randomUUID(), UUID.randomUUID(), "Exam", "SUBJECT", finishedAt,
                answered, answered, correct, 0, answered - correct, 0,
                1.0, (double) correct / answered, false, null, null, List.of(), List.of());
    }

    private static ProgressPoint blankPoint(Instant finishedAt) {
        return new ProgressPoint(
                UUID.randomUUID(), UUID.randomUUID(), "Exam", "SUBJECT", finishedAt,
                10, 0, 0, 0, 0, 10,
                0.0, null, true, null, null, List.of(), List.of());
    }
}
