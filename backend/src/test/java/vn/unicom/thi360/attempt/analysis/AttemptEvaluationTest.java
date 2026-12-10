package vn.unicom.thi360.attempt.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.analysis.domain.AttemptEvaluation;
import vn.unicom.thi360.attempt.analysis.domain.AttemptEvaluation.DifficultyRow;
import vn.unicom.thi360.attempt.analysis.domain.AttemptEvaluation.EvaluationItem;
import vn.unicom.thi360.attempt.analysis.domain.AttemptEvaluation.QuestionTypeRow;
import vn.unicom.thi360.attempt.api.AttemptResultResponse;
import vn.unicom.thi360.attempt.api.AttemptResultResponse.AttemptDifficultyStatView;
import vn.unicom.thi360.attempt.api.AttemptResultResponse.AttemptEvaluationView;
import vn.unicom.thi360.attempt.api.AttemptResultResponse.AttemptQuestionTypeStatView;

class AttemptEvaluationTest {

    private static final UUID NB_ID = UUID.fromString("00000000-0000-7000-8400-000000000001");
    private static final UUID TH_ID = UUID.fromString("00000000-0000-7000-8400-000000000002");
    private static final UUID VD_ID = UUID.fromString("00000000-0000-7000-8400-000000000003");
    private static final UUID VDC_ID = UUID.fromString("00000000-0000-7000-8400-000000000004");
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    @Test
    void rushBAttemptMatchesFullFixtureAndOmitsWilsonBounds() throws IOException {
        List<EvaluationItem> items = new ArrayList<>(50);
        addItems(items, 2, "SINGLE_CHOICE", "CORRECT", "TH", TH_ID, "Thông hiểu", "Comprehension");
        addItems(items, 4, "SINGLE_CHOICE", "WRONG", "TH", TH_ID, "Thông hiểu", "Comprehension");
        addItems(items, 14, "SINGLE_CHOICE", "BLANK", "TH", TH_ID, "Thông hiểu", "Comprehension");
        addItems(items, 2, "SINGLE_CHOICE", "WRONG", "VD", VD_ID, "Vận dụng", "Application");
        addItems(items, 11, "SINGLE_CHOICE", "BLANK", "VD", VD_ID, "Vận dụng", "Application");
        addItems(items, 1, "SINGLE_CHOICE", "WRONG", null, null, null, null);
        addItems(items, 7, "SINGLE_CHOICE", "BLANK", null, null, null, null);
        addItems(items, 1, "SHORT_ANSWER", "CORRECT", "VD", VD_ID, "Vận dụng", "Application");
        addItems(items, 2, "SHORT_ANSWER", "WRONG", "VD", VD_ID, "Vận dụng", "Application");
        addItems(items, 6, "SHORT_ANSWER", "BLANK", "VD", VD_ID, "Vận dụng", "Application");

        AttemptEvaluation eval = AttemptEvaluation.compute(items);
        assertThat(eval).isNotNull();

        AttemptEvaluationView expected = loadFixture("result-evaluation-full.json").evaluation();
        assertMatchesFixture(eval, expected);
    }

    @Test
    void pendingReviewAttemptMatchesPendingFixtureThenUpdatesWhenGradedAndReturnsNullWhenAllPending()
            throws IOException {
        List<EvaluationItem> items = new ArrayList<>(20);
        addItems(items, 8, "SINGLE_CHOICE", "CORRECT", "TH", TH_ID, "Thông hiểu", "Comprehension");
        addItems(items, 2, "SINGLE_CHOICE", "WRONG", "TH", TH_ID, "Thông hiểu", "Comprehension");
        addItems(items, 1, "SHORT_ANSWER", "CORRECT", "TH", TH_ID, "Thông hiểu", "Comprehension");
        addItems(items, 1, "SHORT_ANSWER", "WRONG", "TH", TH_ID, "Thông hiểu", "Comprehension");
        addItems(items, 3, "SHORT_ANSWER", "CORRECT", "VD", VD_ID, "Vận dụng", "Application");
        addItems(items, 3, "SHORT_ANSWER", "WRONG", "VD", VD_ID, "Vận dụng", "Application");
        addItems(items, 2, "ESSAY", "PENDING_REVIEW", "VD", VD_ID, "Vận dụng", "Application");

        AttemptEvaluation pending = AttemptEvaluation.compute(items);
        assertThat(pending).isNotNull();
        AttemptEvaluationView expectedPending = loadFixture("result-evaluation-pending.json").evaluation();
        assertMatchesFixture(pending, expectedPending);

        List<EvaluationItem> afterGrading = new ArrayList<>(items.subList(0, 18));
        afterGrading.add(new EvaluationItem("ESSAY", "CORRECT", "VD", VD_ID, "Vận dụng", "Application"));
        afterGrading.add(new EvaluationItem("ESSAY", "WRONG", "VD", VD_ID, "Vận dụng", "Application"));

        AttemptEvaluation graded = AttemptEvaluation.compute(afterGrading);
        assertThat(graded).isNotNull();
        assertThat(graded.rate()).isEqualTo(13.0 / 20.0);
        assertThat(graded.level().code()).isEqualTo("FAIR");
        assertThat(graded.level().rate()).isEqualTo(13.0 / 20.0);
        assertThat(graded.level().wilsonLower()).isNull();
        assertThat(graded.level().wilsonUpper()).isNull();
        assertThat(graded.correct()).isEqualTo(13);
        assertThat(graded.wrong()).isEqualTo(7);
        assertThat(graded.pendingReview()).isZero();
        assertThat(graded.questionTypeStats())
                .extracting(QuestionTypeRow::questionType, QuestionTypeRow::total, QuestionTypeRow::correct, QuestionTypeRow::wrong)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("SINGLE_CHOICE", 10, 8, 2),
                        org.assertj.core.groups.Tuple.tuple("SHORT_ANSWER", 8, 4, 4),
                        org.assertj.core.groups.Tuple.tuple("ESSAY", 2, 1, 1));
        assertThat(graded.questionTypeStats().get(2).level().code()).isEqualTo("NOT_ENOUGH");
        assertThat(graded.questionTypeStats().get(2).level().rate()).isNull();

        List<EvaluationItem> onlyPending = List.of(
                new EvaluationItem("ESSAY", "PENDING_REVIEW", "TH", TH_ID, "Thông hiểu", "Comprehension"),
                new EvaluationItem("ESSAY", "PENDING_REVIEW", "VD", VD_ID, "Vận dụng", "Application"));
        assertThat(AttemptEvaluation.compute(onlyPending)).isNull();
        assertThat(AttemptEvaluation.compute(List.of())).isNull();
        assertThat(AttemptEvaluation.compute(null)).isNull();
    }

    @Test
    void nineVsTenThresholdExcludesQuestionSetCountsPartialAndBlankAndOrdersDeterministically() {
        List<EvaluationItem> items = new ArrayList<>();
        addItems(items, 8, "SINGLE_CHOICE", "CORRECT", "VDC", VDC_ID, "Vận dụng cao", "High application");
        addItems(items, 1, "SINGLE_CHOICE", "BLANK", "VDC", VDC_ID, "Vận dụng cao", "High application");
        addItems(items, 6, "SHORT_ANSWER", "CORRECT", "NB", NB_ID, "Nhận biết", "Remember");
        addItems(items, 2, "SHORT_ANSWER", "PARTIAL", "NB", NB_ID, "Nhận biết", "Remember");
        addItems(items, 1, "SHORT_ANSWER", "WRONG", "NB", NB_ID, "Nhận biết", "Remember");
        addItems(items, 1, "SHORT_ANSWER", "BLANK", "NB", NB_ID, "Nhận biết", "Remember");
        items.add(new EvaluationItem("QUESTION_SET", "CORRECT", "TH", TH_ID, "Thông hiểu", "Comprehension"));
        items.add(new EvaluationItem("QUESTION_SET", "PENDING_REVIEW", "TH", TH_ID, "Thông hiểu", "Comprehension"));

        AttemptEvaluation eval = AttemptEvaluation.compute(items);
        assertThat(eval).isNotNull();
        assertThat(eval.correct()).isEqualTo(14);
        assertThat(eval.partial()).isEqualTo(2);
        assertThat(eval.wrong()).isEqualTo(1);
        assertThat(eval.blank()).isEqualTo(2);
        assertThat(eval.pendingReview()).isZero();
        assertThat(eval.rate()).isEqualTo(14.0 / 19.0);
        assertThat(eval.level().code()).isEqualTo("FAIR");

        assertThat(eval.questionTypeStats()).hasSize(2);
        QuestionTypeRow sa = eval.questionTypeStats().get(0);
        assertThat(sa.questionType()).isEqualTo("SHORT_ANSWER");
        assertThat(sa.total()).isEqualTo(10);
        assertThat(sa.correct()).isEqualTo(6);
        assertThat(sa.partial()).isEqualTo(2);
        assertThat(sa.wrong()).isEqualTo(1);
        assertThat(sa.blank()).isEqualTo(1);
        assertThat(sa.rate()).isEqualTo(0.6);
        assertThat(sa.level().code()).isEqualTo("AVERAGE");
        assertThat(sa.level().rate()).isEqualTo(0.6);
        assertThat(sa.level().wilsonLower()).isNull();
        assertThat(sa.level().wilsonUpper()).isNull();

        QuestionTypeRow sc = eval.questionTypeStats().get(1);
        assertThat(sc.questionType()).isEqualTo("SINGLE_CHOICE");
        assertThat(sc.total()).isEqualTo(9);
        assertThat(sc.rate()).isEqualTo(8.0 / 9.0);
        assertThat(sc.level().code()).isEqualTo("NOT_ENOUGH");
        assertThat(sc.level().rate()).isNull();

        assertThat(eval.difficultyStats()).hasSize(2);
        DifficultyRow nb = eval.difficultyStats().get(0);
        assertThat(nb.levelCode()).isEqualTo("NB");
        assertThat(nb.total()).isEqualTo(10);
        assertThat(nb.level().code()).isEqualTo("AVERAGE");
        assertThat(nb.level().rate()).isEqualTo(0.6);
        assertThat(nb.level().wilsonLower()).isNull();
        assertThat(nb.level().wilsonUpper()).isNull();

        DifficultyRow vdc = eval.difficultyStats().get(1);
        assertThat(vdc.levelCode()).isEqualTo("VDC");
        assertThat(vdc.total()).isEqualTo(9);
        assertThat(vdc.rate()).isEqualTo(8.0 / 9.0);
        assertThat(vdc.level().code()).isEqualTo("NOT_ENOUGH");
        assertThat(vdc.level().rate()).isNull();
    }

    @Test
    void questionTypeTieBreakAndDifficultyOrderFollowSpec() {
        List<EvaluationItem> items = List.of(
                new EvaluationItem("ESSAY", "CORRECT", "UNKNOWN_CODE", UUID.randomUUID(), "Khác", "Other"),
                new EvaluationItem("MATCHING", "WRONG", "VDC", VDC_ID, "Vận dụng cao", "High application"),
                new EvaluationItem("CLOZE", "PARTIAL", "VD", VD_ID, "Vận dụng", "Application"),
                new EvaluationItem("SHORT_ANSWER", "BLANK", "TH", TH_ID, "Thông hiểu", "Comprehension"),
                new EvaluationItem("TRUE_FALSE", "CORRECT", "NB", NB_ID, "Nhận biết", "Remember"),
                new EvaluationItem("MULTIPLE_CHOICE", "CORRECT", null, null, null, null),
                new EvaluationItem("SINGLE_CHOICE", "CORRECT", " ", null, null, null));

        AttemptEvaluation eval = AttemptEvaluation.compute(items);
        assertThat(eval).isNotNull();
        assertThat(eval.questionTypeStats())
                .extracting(QuestionTypeRow::questionType)
                .containsExactly(
                        "SINGLE_CHOICE",
                        "MULTIPLE_CHOICE",
                        "TRUE_FALSE",
                        "SHORT_ANSWER",
                        "CLOZE",
                        "MATCHING",
                        "ESSAY");
        assertThat(eval.difficultyStats())
                .extracting(DifficultyRow::levelCode)
                .containsExactly("NB", "TH", "VD", "VDC", "UNASSIGNED");
        DifficultyRow unassigned = eval.difficultyStats().getLast();
        assertThat(unassigned.levelItemId()).isNull();
        assertThat(unassigned.nameVi()).isEqualTo("Chưa gán mức độ");
        assertThat(unassigned.nameEn()).isEqualTo("Unassigned");
        assertThat(unassigned.total()).isEqualTo(3);
    }

    private static void addItems(
            List<EvaluationItem> target,
            int count,
            String questionType,
            String outcome,
            String levelCode,
            UUID levelItemId,
            String nameVi,
            String nameEn) {
        for (int i = 0; i < count; i++) {
            target.add(new EvaluationItem(questionType, outcome, levelCode, levelItemId, nameVi, nameEn));
        }
    }

    private static void assertMatchesFixture(AttemptEvaluation actual, AttemptEvaluationView expected) {
        assertThat(actual.level().code()).isEqualTo(expected.level().code());
        assertThat(actual.level().rate()).isEqualTo(expected.level().rate());
        assertThat(actual.level().wilsonLower()).isNull();
        assertThat(actual.level().wilsonUpper()).isNull();
        assertThat(actual.rate()).isEqualTo(expected.rate());
        assertThat(actual.correct()).isEqualTo(expected.correct());
        assertThat(actual.partial()).isEqualTo(expected.partial());
        assertThat(actual.wrong()).isEqualTo(expected.wrong());
        assertThat(actual.blank()).isEqualTo(expected.blank());
        assertThat(actual.pendingReview()).isEqualTo(expected.pendingReview());

        assertThat(actual.questionTypeStats()).hasSize(expected.questionTypeStats().size());
        for (int i = 0; i < expected.questionTypeStats().size(); i++) {
            QuestionTypeRow a = actual.questionTypeStats().get(i);
            AttemptQuestionTypeStatView e = expected.questionTypeStats().get(i);
            assertThat(a.questionType()).isEqualTo(e.questionType());
            assertThat(a.total()).isEqualTo(e.total());
            assertThat(a.correct()).isEqualTo(e.correct());
            assertThat(a.partial()).isEqualTo(e.partial());
            assertThat(a.wrong()).isEqualTo(e.wrong());
            assertThat(a.blank()).isEqualTo(e.blank());
            assertThat(a.rate()).isEqualTo(e.rate());
            assertThat(a.level().code()).isEqualTo(e.level().code());
            assertThat(a.level().rate()).isEqualTo(e.level().rate());
            assertThat(a.level().wilsonLower()).isNull();
            assertThat(a.level().wilsonUpper()).isNull();
        }

        assertThat(actual.difficultyStats()).hasSize(expected.difficultyStats().size());
        for (int i = 0; i < expected.difficultyStats().size(); i++) {
            DifficultyRow a = actual.difficultyStats().get(i);
            AttemptDifficultyStatView e = expected.difficultyStats().get(i);
            assertThat(a.levelCode()).isEqualTo(e.levelCode());
            assertThat(a.levelItemId()).isEqualTo(e.levelItemId());
            assertThat(a.nameVi()).isEqualTo(e.nameVi());
            assertThat(a.nameEn()).isEqualTo(e.nameEn());
            assertThat(a.total()).isEqualTo(e.total());
            assertThat(a.correct()).isEqualTo(e.correct());
            assertThat(a.partial()).isEqualTo(e.partial());
            assertThat(a.wrong()).isEqualTo(e.wrong());
            assertThat(a.blank()).isEqualTo(e.blank());
            assertThat(a.rate()).isEqualTo(e.rate());
            assertThat(a.level().code()).isEqualTo(e.level().code());
            assertThat(a.level().rate()).isEqualTo(e.level().rate());
            assertThat(a.level().wilsonLower()).isNull();
            assertThat(a.level().wilsonUpper()).isNull();
        }
    }

    private static AttemptResultResponse loadFixture(String fileName) throws IOException {
        Path current = Path.of("").toAbsolutePath().normalize();
        while (current != null && !Files.isDirectory(current.resolve("contracts/fixtures/cr1"))) {
            current = current.getParent();
        }
        assertThat(current).isNotNull();
        String raw = Files.readString(current.resolve("contracts/fixtures/cr1").resolve(fileName), StandardCharsets.UTF_8);
        return MAPPER.readValue(raw, AttemptResultResponse.class);
    }
}
