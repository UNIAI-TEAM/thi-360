package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import vn.unicom.thi360.exam.application.PaperGenerationPlan.Plan;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.OptionKind;
import vn.unicom.thi360.exam.domain.PartParticipation;
import vn.unicom.thi360.exam.domain.ParticipationMode;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.solver.PathResult;
import vn.unicom.thi360.exam.domain.solver.QuotaRef;
import vn.unicom.thi360.exam.domain.solver.SectionOnPath;
import vn.unicom.thi360.exam.domain.solver.SolvePath;
import vn.unicom.thi360.exam.domain.solver.SolveReason;
import vn.unicom.thi360.exam.domain.solver.SolveStatus;
import vn.unicom.thi360.exam.domain.solver.SubjectPick;
import vn.unicom.thi360.exam.domain.solver.SubjectQuota;
import vn.unicom.thi360.exam.spi.PaperGenerationException.Label;
import vn.unicom.thi360.exam.spi.PaperGenerationException.Shortage;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class ShortageLabelTest {

    private static final SolvePath DUMMY_PATH = SolvePath.of(0L, List.of());
    private static final Function<String, String> SUBJECT_NAMES = code -> switch (code) {
        case "TOAN" -> "Toán học";
        case "VAN" -> "Đọc hiểu";
        case "LY" -> "Vật lí";
        case "HOA" -> "Hóa học";
        case "SINH" -> "Sinh học";
        default -> code;
    };

    @Test
    void position26Of40PositionRowsReportsPositionAndRowWithoutSubjectName() {
        Plan plan = singlePartPlan(math40Part());
        PathResult result = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "TOAN", "pos-26", List.of(), List.of(), null);

        Optional<Shortage> shortage = PaperGenerationPlan.shortage(plan, result, SUBJECT_NAMES);

        assertThat(shortage).contains(new Shortage(
                0, "sec-toan", "pos-26", new Label("Tư duy Toán học", null, 26, 26)));
    }

    @Test
    void slotSuffixIsStrippedForPositionRowAndQuestionSetRow() {
        Plan mathPlan = singlePartPlan(math40Part());
        PathResult mathSlotResult = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "TOAN", "pos-26:slot:2", List.of(), List.of(), null);

        assertThat(PaperGenerationPlan.shortage(mathPlan, mathSlotResult, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-toan", "pos-26", new Label("Tư duy Toán học", null, 26, 26)));

        Plan sciencePlan = singlePartPlan(scienceThreeSubjectPart());
        PathResult setSlotResult = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "HOA", "hoa-set:slot:1", List.of(), List.of(), null);

        assertThat(PaperGenerationPlan.shortage(sciencePlan, setSlotResult, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-hoa", "hoa-set", new Label("Tư duy Khoa học", "Hóa học", 2, null)));
    }

    @Test
    void questionSetInThreeSubjectSciencePartReportsPartSubjectNameAndRowWithoutPosition() {
        Plan plan = singlePartPlan(scienceThreeSubjectPart());
        PathResult result = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.NO_JOINT_SOLUTION,
                "HOA", "hoa-set", List.of(), List.of(), null);

        Optional<Shortage> shortage = PaperGenerationPlan.shortage(plan, result, SUBJECT_NAMES);

        assertThat(shortage).contains(new Shortage(
                0, "sec-hoa", "hoa-set", new Label("Tư duy Khoa học", "Hóa học", 2, null)));
    }

    @Test
    void topicCellAndTopicCapPinOnlyToSubjectLevelWithoutRowOrPosition() {
        Plan plan = singlePartPlan(scienceThreeSubjectPart());

        PathResult topicCell = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.SUBJECT_QUOTA_INFEASIBLE,
                "HOA", "hoa-set", List.of(), List.of(),
                new QuotaRef("HOA", "sec-hoa", "TOPIC_CELL", "cell-1"));
        assertThat(PaperGenerationPlan.shortage(plan, topicCell, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-hoa", null, new Label("Tư duy Khoa học", "Hóa học", null, null)));

        PathResult topicCap = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.SUBJECT_QUOTA_INFEASIBLE,
                "SINH", "sinh-set", List.of(), List.of(),
                new QuotaRef("SINH", "sec-sinh", "TOPIC_CAP", "cap-1"));
        assertThat(PaperGenerationPlan.shortage(plan, topicCap, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-sinh", null, new Label("Tư duy Khoa học", "Sinh học", null, null)));
    }

    @Test
    void unknownGroupIdFallsBackToSubjectLevel() {
        Plan sciencePlan = singlePartPlan(scienceThreeSubjectPart());
        PathResult result = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "LY", "unknown-group-99", List.of(), List.of(), null);

        assertThat(PaperGenerationPlan.shortage(sciencePlan, result, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-ly", null, new Label("Tư duy Khoa học", "Vật lí", null, null)));
    }

    @Test
    void singleSubjectPartNeverIncludesSubjectNameEvenForSubjectLevelShortage() {
        Plan mathPlan = singlePartPlan(math40Part());
        PathResult subjectShortage = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.SUBJECT_QUOTA_INFEASIBLE,
                "TOAN", null, List.of(), List.of(),
                new QuotaRef("TOAN", "sec-toan", "TOPIC_CELL", "tc-math"));

        assertThat(PaperGenerationPlan.shortage(mathPlan, subjectShortage, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-toan", null, new Label("Tư duy Toán học", null, null, null)));
    }

    @Test
    void unlocatableResultReturnsEmpty() {
        Plan plan = singlePartPlan(scienceThreeSubjectPart());

        PathResult blankFailure = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.NO_JOINT_SOLUTION,
                null, null, List.of(), List.of(), null);
        assertThat(PaperGenerationPlan.shortage(plan, blankFailure, SUBJECT_NAMES)).isEmpty();

        PathResult unknownSubject = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "DIALY", null, List.of(), List.of(), null);
        assertThat(PaperGenerationPlan.shortage(plan, unknownSubject, SUBJECT_NAMES)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "UNCONFIRMED, INSUFFICIENT_SOURCE",
        "UNCONFIRMED, CANDIDATE_LIMIT_EXCEEDED",
        "UNCONFIRMED, DEADLINE_EXCEEDED",
        "INVALID, DEADLINE_EXCEEDED",
        "INVALID, CANDIDATE_LIMIT_EXCEEDED",
        "INVALID, DUPLICATE_GROUP_ID",
        "INVALID, PATH_LIMIT_EXCEEDED",
        "INVALID, CHOICE_SUBJECT_LIMIT_EXCEEDED"
    })
    void nonSourceShortageStatusesAndReasonsReturnEmpty(SolveStatus status, SolveReason reason) {
        Plan plan = singlePartPlan(math40Part());
        PathResult result = new PathResult(
                DUMMY_PATH, status, reason, "TOAN", "pos-26", List.of(), List.of(), null);

        assertThat(PaperGenerationPlan.shortage(plan, result, SUBJECT_NAMES)).isEmpty();
    }

    @Test
    void validStatusReturnsEmpty() {
        Plan plan = singlePartPlan(math40Part());
        PathResult valid = new PathResult(
                DUMMY_PATH, SolveStatus.VALID, null, null, null, List.of(), List.of(), null);

        assertThat(PaperGenerationPlan.shortage(plan, valid, SUBJECT_NAMES)).isEmpty();
    }

    @Test
    void partIndexMatchesRequestedPartsOrderAndResolvesSectionFromOptionsAndFailingSelections() {
        ExamPart math = math40Part();
        ExamPart reading = readingPart();
        ExamPart scienceChoice = scienceOptionPart();

        Plan fullThreePartPlan = new Plan(
                new ExamStructureDocument(List.of(math, reading, scienceChoice)),
                List.of("p-math", "p-read", "p-sci"),
                "opt-sci",
                Map.of("opt-sci", List.of("LY", "HOA", "SINH")));

        PathResult mathRes = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "TOAN", "pos-26", List.of(), List.of(), null);
        assertThat(PaperGenerationPlan.shortage(fullThreePartPlan, mathRes, SUBJECT_NAMES))
                .hasValueSatisfying(s -> {
                    assertThat(s.partIndex()).isZero();
                    assertThat(s.label().partName()).isEqualTo("Tư duy Toán học");
                });

        PathResult readRes = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "VAN", "van-set", List.of(), List.of(), null);
        assertThat(PaperGenerationPlan.shortage(fullThreePartPlan, readRes, SUBJECT_NAMES))
                .contains(new Shortage(1, "sec-van", "van-set", new Label("Tư duy Đọc hiểu", null, 1, null)));

        SubjectPick failingPick = new SubjectPick(
                "opt-sci",
                List.of(new SectionOnPath("HOA", "sec-hoa-opt", null, SubjectQuota.NONE, List.of())),
                List.of(13));
        PathResult sciFromOption = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "HOA", "hoa-opt-set", List.of(), List.of(failingPick), null);
        assertThat(PaperGenerationPlan.shortage(fullThreePartPlan, sciFromOption, SUBJECT_NAMES))
                .contains(new Shortage(2, "sec-hoa-opt", "hoa-opt-set", new Label("Tư duy Khoa học", "Hóa học", 1, null)));

        Plan twoPartPlan = new Plan(
                new ExamStructureDocument(List.of(reading, scienceChoice)),
                List.of("p-read", "p-sci"),
                "opt-sci",
                Map.of("opt-sci", List.of("LY", "HOA", "SINH")));
        assertThat(PaperGenerationPlan.shortage(twoPartPlan, sciFromOption, SUBJECT_NAMES))
                .hasValueSatisfying(s -> assertThat(s.partIndex()).isEqualTo(1));
    }

    @Test
    void omittedRowBeforePositionRowDoesNotShiftPosition() {
        ExamSection math = new ExamSection("sec-toan", "TOAN", 4, null, null, null, null, List.of(
                singleBlock("b-1", "Dòng 1", 3),
                omittedBlock("b-omit", "Dòng bỏ qua", 5),
                positionRow("b-pos", "Vị trí 4")));
        Plan plan = singlePartPlan(partOf("p-math", "Tư duy Toán học", 4, List.of(math), List.of()));
        PathResult result = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "TOAN", "b-pos", List.of(), List.of(), null);

        assertThat(PaperGenerationPlan.shortage(plan, result, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-toan", "b-pos", new Label("Tư duy Toán học", null, 3, 4)));
    }

    @Test
    void questionSetWithoutQuestionCountBeforePositionRowCountsSetProduct() {
        ExamSection math = new ExamSection("sec-toan", "TOAN", 11, null, null, null, null, List.of(
                setBlockWithoutQuestionCount("b-set", "Chùm không ghi questionCount", 2, 5),
                positionRow("b-pos", "Vị trí 11")));
        Plan plan = singlePartPlan(partOf("p-math", "Tư duy Toán học", 11, List.of(math), List.of()));
        PathResult result = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "TOAN", "b-pos", List.of(), List.of(), null);

        assertThat(PaperGenerationPlan.shortage(plan, result, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-toan", "b-pos", new Label("Tư duy Toán học", null, 2, 11)));
    }

    @Test
    void positionRowAfterMultiQuestionRowsSeparatesRowNoFromPosition() {
        ExamSection math = new ExamSection("sec-toan", "TOAN", 9, null, null, null, null, List.of(
                singleBlock("b-1", "Khối 5", 5),
                singleBlock("b-2", "Khối 3", 3),
                positionRow("b-pos", "Vị trí 9")));
        Plan plan = singlePartPlan(partOf("p-math", "Tư duy Toán học", 9, List.of(math), List.of()));
        PathResult result = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "TOAN", "b-pos", List.of(), List.of(), null);

        assertThat(PaperGenerationPlan.shortage(plan, result, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-toan", "b-pos", new Label("Tư duy Toán học", null, 3, 9)));
    }

    @Test
    void twoSubjectsInPartSectionsAccumulatePositionAcrossPriorSubject() {
        ExamSection ly = new ExamSection("sec-ly", "LY", 6, null, null, null, null, List.of(
                singleBlock("ly-1", "Lí 6", 6)));
        ExamSection toan = new ExamSection("sec-toan", "TOAN", 4, null, null, null, null, List.of(
                singleBlock("toan-1", "Toán 3", 3),
                positionRow("toan-pos", "Vị trí 10")));
        Plan plan = singlePartPlan(partOf("p-multi", "Phần nhiều môn", 10, List.of(ly, toan), List.of()));
        PathResult result = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "TOAN", "toan-pos", List.of(), List.of(), null);

        assertThat(PaperGenerationPlan.shortage(plan, result, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-toan", "toan-pos", new Label("Phần nhiều môn", "Toán học", 2, 10)));
    }

    @Test
    void mixBlocksSectionOmitsPositionButKeepsRowNo() {
        ExamSection mixed = new ExamSection(
                "sec-mix", "TOAN", 11, null, null, null, null,
                List.of(singleBlock("b-1", "Khối 10", 10), positionRow("b-pos", "Vị trí xáo")),
                List.of(), null, null, List.of(), Boolean.TRUE);
        Plan plan = singlePartPlan(partOf("p-math", "Tư duy Toán học", 11, List.of(mixed), List.of()));
        PathResult result = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "TOAN", "b-pos", List.of(), List.of(), null);

        assertThat(PaperGenerationPlan.shortage(plan, result, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-mix", "b-pos", new Label("Tư duy Toán học", null, 2, null)));
    }

    @Test
    void positionRowInChoiceOptionAndSubjectChoiceOptionOmitsPosition() {
        ExamSection common = new ExamSection("sec-toan-common", "TOAN", 10, null, null, null, null,
                List.of(singleBlock("b-common", "Chung 10", 10)));
        ExamSection optLySec = new ExamSection("sec-ly-opt", "LY", 1, null, null, null, null,
                List.of(positionRow("b-ly-pos", "Vị trí Lí")));
        ExamPartOption choiceOpt = new ExamPartOption(
                "opt-ly", OptionKind.SUBJECT, "LY", "Vật lí",
                null, null, List.of(optLySec), List.of(), null);
        ExamPart choicePart = new ExamPart(
                "p-choice", 1, "Phần Tự chọn", 30, 11, 11, 11,
                new PartParticipation(ParticipationMode.CHOICE, 1), BigDecimal.valueOf(11),
                List.of(common), List.of(choiceOpt));
        Plan choicePlan = new Plan(
                new ExamStructureDocument(List.of(choicePart)), List.of("p-choice"), "opt-ly", Map.of());
        PathResult choiceResult = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "LY", "b-ly-pos", List.of(), List.of(), null);

        assertThat(PaperGenerationPlan.shortage(choicePlan, choiceResult, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-ly-opt", "b-ly-pos", new Label("Phần Tự chọn", "Vật lí", 1, null)));

        ExamSection poolLy = new ExamSection("sec-ly-sc", "LY", 14, null, null, null, null,
                List.of(singleBlock("ly-1", "Lí", 14)));
        ExamSection poolToan = new ExamSection("sec-toan-sc", "TOAN", 1, null, null, null, null,
                List.of(positionRow("toan-pos", "Vị trí Toán")));
        ExamPartOption subjectChoiceOpt = new ExamPartOption(
                "opt-sci", OptionKind.SUBJECT_CHOICE, "SCIENCE", "Lựa chọn",
                1, List.of(1), List.of(poolLy, poolToan), List.of(), null);
        ExamPart subjectChoicePart = new ExamPart(
                "p-sc", 1, "Phần Lựa chọn", 30, 1, 1, 1,
                new PartParticipation(ParticipationMode.CHOICE, 1), BigDecimal.ONE,
                List.of(), List.of(subjectChoiceOpt));
        Plan subjectChoicePlan = new Plan(
                new ExamStructureDocument(List.of(subjectChoicePart)),
                List.of("p-sc"), "opt-sci", Map.of("opt-sci", List.of("TOAN")));
        PathResult subjectChoiceResult = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "TOAN", "toan-pos", List.of(), List.of(), null);

        assertThat(PaperGenerationPlan.shortage(subjectChoicePlan, subjectChoiceResult, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-toan-sc", "toan-pos", new Label("Phần Lựa chọn", "Toán học", 1, null)));
    }

    @Test
    void blankOrNullPartNameReturnsEmptyAndLabelRejectsBlankPartName() {
        ExamSection sec = new ExamSection("sec-toan", "TOAN", 1, null, null, null, null,
                List.of(positionRow("pos-1", "Vị trí 1")));
        PathResult result = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "TOAN", "pos-1", List.of(), List.of(), null);

        for (String unnamed : Arrays.asList(null, "   ")) {
            Plan plan = singlePartPlan(partOf("p-unnamed", unnamed, 1, List.of(sec), List.of()));
            assertThat(PaperGenerationPlan.shortage(plan, result, SUBJECT_NAMES)).isEmpty();
            assertThatThrownBy(() -> new Label(unnamed, null, 1, 1))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void unmatchedQuotaSectionIdFallsBackToSubjectCode() {
        Plan plan = singlePartPlan(scienceThreeSubjectPart());

        PathResult answerQuota = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.SUBJECT_QUOTA_INFEASIBLE,
                "HOA", null, List.of(), List.of(),
                new QuotaRef("HOA", "merged-sec-hoa", "ANSWER", "SHORT_ANSWER"));
        assertThat(PaperGenerationPlan.shortage(plan, answerQuota, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-hoa", null, new Label("Tư duy Khoa học", "Hóa học", null, null)));

        PathResult withBlock = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "HOA", "hoa-set", List.of(), List.of(),
                new QuotaRef("HOA", "merged-sec-hoa", "SET_TOTAL", "2-3"));
        assertThat(PaperGenerationPlan.shortage(plan, withBlock, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-hoa", null, new Label("Tư duy Khoa học", "Hóa học", null, null)));
    }

    @Test
    void setTotalAndAnswerAtLeastQuotasPinToSubjectLevel() {
        Plan plan = singlePartPlan(scienceThreeSubjectPart());

        PathResult setTotal = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.SUBJECT_QUOTA_INFEASIBLE,
                "HOA", null, List.of(), List.of(),
                new QuotaRef("HOA", "sec-hoa", "SET_TOTAL", "2-3"));
        assertThat(PaperGenerationPlan.shortage(plan, setTotal, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-hoa", null, new Label("Tư duy Khoa học", "Hóa học", null, null)));

        PathResult answerAtLeast = new PathResult(
                DUMMY_PATH, SolveStatus.INVALID, SolveReason.INSUFFICIENT_SOURCE,
                "LY", null, List.of(), List.of(),
                new QuotaRef("LY", "sec-ly", "ANSWER_AT_LEAST", "SHORT_ANSWER"));
        assertThat(PaperGenerationPlan.shortage(plan, answerAtLeast, SUBJECT_NAMES))
                .contains(new Shortage(0, "sec-ly", null, new Label("Tư duy Khoa học", "Vật lí", null, null)));
    }

    private static ExamPart partOf(
            String id, String name, int questionCount, List<ExamSection> sections, List<ExamPartOption> options) {
        return new ExamPart(
                id, 1, name, 60, questionCount, questionCount, questionCount,
                new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(questionCount),
                sections, options);
    }

    private static Plan singlePartPlan(ExamPart part) {
        return new Plan(new ExamStructureDocument(List.of(part)), List.of(part.id()), "default", Map.of());
    }

    private static ExamPart math40Part() {
        List<QuestionBlock> blocks = new ArrayList<>(40);
        for (int i = 1; i <= 40; i++) {
            blocks.add(positionRow("pos-" + i, "Vị trí " + i));
        }
        ExamSection math = new ExamSection("sec-toan", "TOAN", 40, null, null, null, null, blocks);
        return new ExamPart(
                "p-math", 1, "Tư duy Toán học", 60, 40, 40, 40,
                new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(40),
                List.of(math), List.of());
    }

    private static ExamPart readingPart() {
        QuestionBlock vanSet = setBlock("van-set", "Đọc hiểu", 2, 10);
        ExamSection van = new ExamSection("sec-van", "VAN", 20, null, null, null, null, List.of(vanSet));
        return new ExamPart(
                "p-read", 2, "Tư duy Đọc hiểu", 30, 20, 20, 20,
                new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(20),
                List.of(van), List.of());
    }

    private static ExamPart scienceThreeSubjectPart() {
        ExamSection ly = new ExamSection("sec-ly", "LY", 14, null, null, null, null,
                List.of(setBlock("ly-set", "Chùm Lí", 3, 4)));
        ExamSection hoa = new ExamSection("sec-hoa", "HOA", 13, null, null, null, null,
                List.of(
                        singleBlock("hoa-sc", "Đơn Hóa", 4),
                        setBlock("hoa-set", "Chùm Hóa", 2, 4)));
        ExamSection sinh = new ExamSection("sec-sinh", "SINH", 13, null, null, null, null,
                List.of(setBlock("sinh-set", "Chùm Sinh", 3, 4)));
        return new ExamPart(
                "p-sci", 3, "Tư duy Khoa học", 60, 40, 40, 40,
                new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(40),
                List.of(ly, hoa, sinh), List.of());
    }

    private static ExamPart scienceOptionPart() {
        ExamSection ly = new ExamSection("sec-ly-opt", "LY", 14, null, null, null, null,
                List.of(setBlock("ly-opt-set", "Chùm Lí", 3, 4)));
        ExamSection hoa = new ExamSection("sec-hoa-opt", "HOA", 13, null, null, null, null,
                List.of(setBlock("hoa-opt-set", "Chùm Hóa", 3, 4)));
        ExamSection sinh = new ExamSection("sec-sinh-opt", "SINH", 13, null, null, null, null,
                List.of(setBlock("sinh-opt-set", "Chùm Sinh", 3, 4)));
        ExamPartOption option = new ExamPartOption(
                "opt-sci", OptionKind.SUBJECT_CHOICE, "SCIENCE", "Khoa học",
                3, List.of(14, 13, 13), List.of(ly, hoa, sinh), List.of(), null);
        return new ExamPart(
                "p-sci", 3, "Tư duy Khoa học", 60, 40, 40, 40,
                new PartParticipation(ParticipationMode.CHOICE, 1), BigDecimal.valueOf(40),
                List.of(), List.of(option));
    }

    private static QuestionBlock positionRow(String id, String name) {
        return new QuestionBlock(
                id, name, QuestionType.SINGLE_CHOICE, 1, null, null, null, null, null, null, null,
                BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, Boolean.TRUE, null);
    }

    private static QuestionBlock singleBlock(String id, String name, int count) {
        return new QuestionBlock(
                id, name, QuestionType.SINGLE_CHOICE, count, null, null, null, null, null, null, null,
                BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static QuestionBlock setBlock(String id, String name, int setCount, int setSize) {
        return new QuestionBlock(
                id, name, QuestionType.QUESTION_SET, setCount * setSize, setCount, setSize, null, null, null,
                null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static QuestionBlock setBlockWithoutQuestionCount(String id, String name, int setCount, int setSize) {
        return new QuestionBlock(
                id, name, QuestionType.QUESTION_SET, null, setCount, setSize, null, null, null,
                null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static QuestionBlock omittedBlock(String id, String name, int count) {
        return new QuestionBlock(
                id, name, QuestionType.SINGLE_CHOICE, count, null, null, null, null, null, null, null,
                BigDecimal.ONE, null, null, null, null, null, null, null, null, Boolean.TRUE, null, null);
    }
}
