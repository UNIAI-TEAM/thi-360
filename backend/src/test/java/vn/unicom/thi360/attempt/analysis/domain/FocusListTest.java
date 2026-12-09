package vn.unicom.thi360.attempt.analysis.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.analysis.domain.FocusList.EvaluatedSubject;
import vn.unicom.thi360.attempt.analysis.domain.FocusList.EvaluatedTopic;

class FocusListTest {

    private static final UUID TOAN = UUID.fromString("00000000-0000-7000-8200-000000000201");
    private static final UUID VAN = UUID.fromString("00000000-0000-7000-8200-000000000202");

    @Test
    void ac47e_topicNeedsWorkUnderNeutralSubjectAndStrongSubjectInStrengths() {
        UUID cscId = UUID.randomUUID();
        EvaluatedTopic csc = topic(TOAN, "TOAN", "Toán", cscId, "Cấp số cộng",
                new Label.NeedsWork(0.20, 0.55), 25);
        EvaluatedSubject math = subject(TOAN, "TOAN", "Toán", new Label.Neutral(0.55, 0.78), 50, List.of(csc));
        EvaluatedSubject lit = subject(VAN, "VAN", "Văn", new Label.Strength(0.76, 0.92), 50, List.of());

        FocusList.Result result = FocusList.buildWholeExam(List.of(math, lit));
        assertThat(result.crossSubjectPriorityEnabled()).isTrue();
        assertThat(result.focusItems()).hasSize(1);
        FocusList.FocusItem focus = result.focusItems().getFirst();
        assertThat(focus.kind()).isEqualTo(FocusList.TargetKind.TOPIC);
        assertThat(focus.subjectItemId()).isEqualTo(TOAN);
        assertThat(focus.subjectLabelCode()).isEqualTo(Label.Code.NEUTRAL);
        assertThat(focus.topicItemId()).isEqualTo(cscId);
        assertThat(focus.topicNameVi()).isEqualTo("Cấp số cộng");

        assertThat(result.strengthItems()).hasSize(1);
        assertThat(result.strengthItems().getFirst().kind()).isEqualTo(FocusList.TargetKind.SUBJECT);
        assertThat(result.strengthItems().getFirst().subjectItemId()).isEqualTo(VAN);
    }

    @Test
    void ac51_capsAtThreeWeakestAndRespectsZeroOneTwoEligibleSubjects() {
        UUID t1 = UUID.randomUUID();
        UUID t2 = UUID.randomUUID();
        UUID t3 = UUID.randomUUID();
        UUID t4 = UUID.randomUUID();
        // t2 and t3 tie on wilsonUpper=0.50 -> t3 has more questions (35 vs 25) so t3 comes first.
        List<EvaluatedTopic> fourWeak = List.of(
                topic(TOAN, "TOAN", "Toán", t1, "T1", new Label.NeedsWork(0.10, 0.40), 25),
                topic(TOAN, "TOAN", "Toán", t2, "T2", new Label.NeedsWork(0.15, 0.50), 25),
                topic(TOAN, "TOAN", "Toán", t3, "T3", new Label.NeedsWork(0.15, 0.50), 35),
                topic(TOAN, "TOAN", "Toán", t4, "T4", new Label.NeedsWork(0.20, 0.58), 40));

        EvaluatedSubject mathNeutral = subject(TOAN, "TOAN", "Toán", new Label.Neutral(0.50, 0.72), 60, fourWeak);
        FocusList.Result singleSubject = FocusList.buildSingleSubject(mathNeutral);
        assertThat(singleSubject.focusItems()).extracting(FocusList.FocusItem::topicItemId)
                .containsExactly(t1, t3, t2);

        // 0 eligible subjects -> no cross-subject ranking on Whole Exam
        Label notEnough = new Label.NotEnough(new Label.MissingReason(30, 45, 2, 3, List.of(), false));
        EvaluatedSubject mathNotEnough = subject(TOAN, "TOAN", "Toán", notEnough, 30, List.of(fourWeak.getFirst()));
        EvaluatedSubject vanNotEnough = subject(VAN, "VAN", "Văn", notEnough, 30,
                List.of(topic(VAN, "VAN", "Văn", UUID.randomUUID(), "Đọc hiểu", new Label.NeedsWork(0.1, 0.3), 25)));
        FocusList.Result zeroEligible = FocusList.buildWholeExam(List.of(mathNotEnough, vanNotEnough));
        assertThat(zeroEligible.crossSubjectPriorityEnabled()).isFalse();
        assertThat(zeroEligible.focusItems()).isEmpty();

        // 1 eligible subject -> only suggests within that eligible subject
        FocusList.Result oneEligible = FocusList.buildWholeExam(List.of(mathNeutral, vanNotEnough));
        assertThat(oneEligible.crossSubjectPriorityEnabled()).isFalse();
        assertThat(oneEligible.focusItems()).hasSize(3);
        assertThat(oneEligible.focusItems()).allSatisfy(i -> assertThat(i.subjectItemId()).isEqualTo(TOAN));

        // 2 eligible subjects -> cross-subject priority enabled
        EvaluatedSubject vanNeedsWork = subject(VAN, "VAN", "Văn", new Label.NeedsWork(0.10, 0.35), 50, List.of());
        FocusList.Result twoEligible = FocusList.buildWholeExam(List.of(mathNeutral, vanNeedsWork));
        assertThat(twoEligible.crossSubjectPriorityEnabled()).isTrue();
        assertThat(twoEligible.focusItems()).hasSize(3);
        assertThat(twoEligible.focusItems().getFirst().kind()).isEqualTo(FocusList.TargetKind.SUBJECT);
        assertThat(twoEligible.focusItems().getFirst().subjectItemId()).isEqualTo(VAN);
    }

    @Test
    void ac60_subjectNeedsWorkWithoutEligibleTopicProducesSubjectLevelFocusItem() {
        Label topicNotEnough = new Label.NotEnough(new Label.MissingReason(15, 25, 2, 2, List.of(), false));
        EvaluatedTopic smallTopic = topic(TOAN, "TOAN", "Toán", UUID.randomUUID(), "Bài nhỏ", topicNotEnough, 15);
        EvaluatedSubject mathWeak = subject(TOAN, "TOAN", "Toán", new Label.NeedsWork(0.20, 0.52), 45, List.of(smallTopic));

        FocusList.Result whole = FocusList.buildWholeExam(List.of(mathWeak));
        assertThat(whole.focusItems()).hasSize(1);
        assertThat(whole.focusItems().getFirst().kind()).isEqualTo(FocusList.TargetKind.SUBJECT);
        assertThat(whole.focusItems().getFirst().subjectItemId()).isEqualTo(TOAN);

        FocusList.Result subjectPage = FocusList.buildSingleSubject(mathWeak);
        assertThat(subjectPage.focusItems()).hasSize(1);
        assertThat(subjectPage.focusItems().getFirst().kind()).isEqualTo(FocusList.TargetKind.SUBJECT);
        assertThat(subjectPage.focusItems().getFirst().subjectItemId()).isEqualTo(TOAN);
    }

    private static EvaluatedTopic topic(
            UUID subjectId, String subjectCode, String subjectName, UUID topicId, String topicName, Label label, int n) {
        return new EvaluatedTopic(subjectId, subjectCode, subjectName, subjectName, topicId, topicName, topicName,
                topicName, label, n, 2, 10, 0, n - 10, List.of());
    }

    private static EvaluatedSubject subject(
            UUID subjectId, String code, String name, Label label, int n, List<EvaluatedTopic> topics) {
        return new EvaluatedSubject(subjectId, code, name, name, label, n, 3, 20, 0, n - 20, List.of(), topics);
    }
}
