package vn.unicom.thi360.attempt.analysis.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class LabelRulesTest {

    @Test
    void ac35_topicWilsonLabelsAndThresholds() {
        Label strong = LabelRules.evaluateTopic(2, 25, 2, 22, 0);
        assertThat(strong).isInstanceOf(Label.Strength.class);
        assertThat(((Label.Strength) strong).wilsonLower()).isGreaterThanOrEqualTo(0.70);

        Label neutralHigh = LabelRules.evaluateTopic(2, 25, 2, 20, 0);
        assertThat(neutralHigh).isInstanceOf(Label.Neutral.class);

        Label needsWork = LabelRules.evaluateTopic(2, 25, 2, 10, 0);
        assertThat(needsWork).isInstanceOf(Label.NeedsWork.class);
        assertThat(((Label.NeedsWork) needsWork).wilsonUpper()).isLessThanOrEqualTo(0.60);

        Label withPartial = LabelRules.evaluateTopic(2, 25, 2, 10, 10);
        assertThat(withPartial).isInstanceOf(Label.Neutral.class);

        Label singleAttempt = LabelRules.evaluateTopic(1, 25, 1, 25, 0);
        assertThat(singleAttempt).isInstanceOf(Label.NotEnough.class);
        Label.MissingReason missing = ((Label.NotEnough) singleAttempt).missing();
        assertThat(missing.missingQuestions()).isZero();
        assertThat(missing.missingAttempts()).isEqualTo(1);
    }

    @Test
    void ac36_topicMissingQuestionCountReported() {
        Label label = LabelRules.evaluateTopic(2, 18, 2, 15, 0);
        assertThat(label).isInstanceOf(Label.NotEnough.class);
        Label.MissingReason missing = ((Label.NotEnough) label).missing();
        assertThat(missing.sampleQuestions()).isEqualTo(18);
        assertThat(missing.requiredQuestions()).isEqualTo(25);
        assertThat(missing.sampleAttempts()).isEqualTo(2);
        assertThat(missing.missingQuestions()).isEqualTo(7);
        assertThat(missing.missingAttempts()).isZero();
    }

    @Test
    void wilsonIntervalUsesExactZ95Unrounded() {
        assertThat(Wilson.lower(22, 25)).isCloseTo(0.70044, within(0.0002));
        assertThat(Wilson.lower(20, 25)).isCloseTo(0.60869, within(0.0002));
        assertThat(Wilson.upper(10, 25)).isCloseTo(0.59261, within(0.0002));
        assertThat(Wilson.upper(20, 25)).isCloseTo(0.91139, within(0.0002));
    }

    @Test
    void subjectRequiresQuestionsAttemptsAndStrandCoverage() {
        Strand s1 = new Strand("k1", "Đại số", Strand.Source.REQUIRED_GROUP, Set.of(UUID.randomUUID()), 20, 5);
        Strand s2 = new Strand("k2", "Hình học", Strand.Source.REQUIRED_GROUP, Set.of(UUID.randomUUID()), 25, 5);
        Strand weakStrand = new Strand("k3", "Xác suất", Strand.Source.REQUIRED_GROUP, Set.of(UUID.randomUUID()), 3, 5);

        assertThat(LabelRules.evaluateSubject(0, 0, 0, 0, 0, List.of(), false))
                .isInstanceOf(Label.NoData.class);

        Label missingStrand = LabelRules.evaluateSubject(3, 45, 3, 40, 0, List.of(s1, weakStrand), false);
        assertThat(missingStrand).isInstanceOf(Label.NotEnough.class);
        Label.MissingReason reason = ((Label.NotEnough) missingStrand).missing();
        assertThat(reason.missingQuestions()).isZero();
        assertThat(reason.missingAttempts()).isZero();
        assertThat(reason.missingStrands()).hasSize(1);
        assertThat(reason.missingStrands().getFirst().name()).isEqualTo("Xác suất");
        assertThat(reason.missingStrands().getFirst().missingCount()).isEqualTo(2);

        Label unknownCoverage = LabelRules.evaluateSubject(3, 45, 3, 40, 0, List.of(), true);
        assertThat(unknownCoverage).isInstanceOf(Label.NotEnough.class);
        assertThat(((Label.NotEnough) unknownCoverage).missing().coverageUnknown()).isTrue();

        Label eligibleStrong = LabelRules.evaluateSubject(3, 45, 3, 39, 0, List.of(s1, s2), false);
        assertThat(eligibleStrong).isInstanceOf(Label.Strength.class);

        Label eligibleNeedsWork = LabelRules.evaluateSubject(3, 45, 3, 18, 0, List.of(s1, s2), false);
        assertThat(eligibleNeedsWork).isInstanceOf(Label.NeedsWork.class);
    }

    @Test
    void ac7_d27_tenOverlappingStrandsWith45DistinctQuestionsAcross3AttemptsIsEligible() {
        UUID sharedNode = UUID.randomUUID();
        List<Strand> tenStrands = IntStream.range(0, 10)
                .mapToObj(i -> new Strand(
                        "s-" + i,
                        "Mạch " + i,
                        Strand.Source.REQUIRED_GROUP,
                        Set.of(sharedNode, UUID.randomUUID()),
                        5,
                        5))
                .toList();

        // D-27: subject threshold remains 45 distinct questions (not Max(45, 5*m)=50) when each strand has >= 5.
        Label label = LabelRules.evaluateSubject(3, 45, 3, 32, 0, tenStrands, false);
        assertThat(label.isEligible()).isTrue();
        assertThat(label).isInstanceOf(Label.Neutral.class);
        assertThat(LabelRules.RULE_VERSION).isEqualTo(2);
    }
}
