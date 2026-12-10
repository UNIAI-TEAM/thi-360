package vn.unicom.thi360.attempt.analysis.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class CompetencyLevelTest {

    @Test
    void ac80_classifiesExactBoundariesOnUnroundedRatios() {
        assertThat(CompetencyLevel.of(0, 0)).isEmpty();
        assertThat(CompetencyLevel.of(10, 10)).contains(CompetencyLevel.EXCELLENT);
        assertThat(CompetencyLevel.of(9000, 10_000)).contains(CompetencyLevel.EXCELLENT);
        assertThat(CompetencyLevel.of(8999, 10_000)).contains(CompetencyLevel.GOOD);
        assertThat(CompetencyLevel.of(8000, 10_000)).contains(CompetencyLevel.GOOD);
        assertThat(CompetencyLevel.of(7999, 10_000)).contains(CompetencyLevel.FAIR);
        assertThat(CompetencyLevel.of(6500, 10_000)).contains(CompetencyLevel.FAIR);
        assertThat(CompetencyLevel.of(6499, 10_000)).contains(CompetencyLevel.AVERAGE);
        assertThat(CompetencyLevel.of(5000, 10_000)).contains(CompetencyLevel.AVERAGE);
        assertThat(CompetencyLevel.of(4999, 10_000)).contains(CompetencyLevel.WEAK);
        assertThat(CompetencyLevel.of(3000, 10_000)).contains(CompetencyLevel.WEAK);
        assertThat(CompetencyLevel.of(2999, 10_000)).contains(CompetencyLevel.VERY_WEAK);
        assertThat(CompetencyLevel.of(0, 10)).contains(CompetencyLevel.VERY_WEAK);

        // Exact fractions that could suffer binary floating-point drift if compared via naive doubles
        assertThat(CompetencyLevel.of(9, 10)).contains(CompetencyLevel.EXCELLENT);
        assertThat(CompetencyLevel.of(13, 20)).contains(CompetencyLevel.FAIR);
        assertThat(CompetencyLevel.of(3, 10)).contains(CompetencyLevel.WEAK);
        assertThat(CompetencyLevel.of(39, 130)).contains(CompetencyLevel.WEAK);
    }

    @Test
    void ac81_topic18Of25IsFairWithCorrectOnlyWilsonIntervalAndNeutralLabel() {
        assertThat(CompetencyLevel.of(18, 25)).contains(CompetencyLevel.FAIR);
        assertThat(Wilson.lower(18, 25)).isCloseTo(0.5242339465222645, within(1e-12));
        assertThat(Wilson.upper(18, 25)).isCloseTo(0.8571614622631634, within(1e-12));

        Label label = LabelRules.evaluateTopic(2, 25, 2, 18, 0);
        assertThat(label).isInstanceOf(Label.Neutral.class);

        Label notEnough = LabelRules.evaluateTopic(2, 24, 2, 18, 0);
        assertThat(notEnough).isInstanceOf(Label.NotEnough.class);
    }

    @Test
    void rejectsInvalidCounts() {
        assertThatThrownBy(() -> CompetencyLevel.of(-1, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CompetencyLevel.of(11, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CompetencyLevel.of(0, -1)).isInstanceOf(IllegalArgumentException.class);
    }
}
