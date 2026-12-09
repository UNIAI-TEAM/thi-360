package vn.unicom.thi360.exam.domain.scoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.spi.ScoringMode;
import vn.unicom.thi360.exam.spi.ScoringRule;
import vn.unicom.thi360.exam.spi.ScoringRules;
import vn.unicom.thi360.exam.spi.ScoringSettings;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * UNI-1744 v2: kiểm thử toàn bộ yêu cầu của đặc tả mới (mục 3, 4, 6, 7, 8 + các quyết định chốt của Lead) và các tình
 * huống 01–12 còn áp dụng.
 */
class ScoringScenariosTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final ScoringCatalog STANDARD = ScoringCatalog.standard();

    private static ExamStructureDocument doc(String blocksJson) {
        return doc(blocksJson, "");
    }

    private static ExamStructureDocument doc(String blocksJson, String extraParts) {
        String json = "{\"parts\":[{\"id\":\"p1\",\"order\":1,\"name\":\"P1\",\"sections\":[{\"id\":\"s1\","
                + "\"subjectCode\":\"TOAN\",\"blocks\":[" + blocksJson + "]}]}" + extraParts + "]}";
        return new ExamStructureCodec(MAPPER).read(json);
    }

    private static ExamScoringSheet.Source source(String kind, String template) {
        return new ExamScoringSheet.Source(template, kind, "SUBJECT", null, null, null, null);
    }

    private static BigDecimal dec(String value) {
        return new BigDecimal(value);
    }

    // Mục 6: Ví dụ THPTQG môn Toán (3,00 + 4,00 + 3,00 = 10,00 với ghi đè TLN 0,5; Vật lí không cần ghi đè).
    @Test
    void section6_thptqgMathExampleWithShortAnswerOverrideAndPhysicsWithoutOverride() {
        String mathJson = "{\"parts\":["
                + "{\"id\":\"p1\",\"order\":1,\"name\":\"Phần I · Trắc nghiệm\",\"maxPoints\":3,"
                + "\"sections\":[{\"id\":\"s1\",\"subjectCode\":\"TOAN\",\"blocks\":[{\"id\":\"b1\","
                + "\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":12,\"requiredPointsPerQuestion\":0.25}]}]},"
                + "{\"id\":\"p2\",\"order\":2,\"name\":\"Phần II · Đúng/Sai\",\"maxPoints\":4,"
                + "\"sections\":[{\"id\":\"s2\",\"subjectCode\":\"TOAN\",\"blocks\":[{\"id\":\"b2\","
                + "\"questionType\":\"TRUE_FALSE\",\"questionCount\":4,\"itemShape\":{\"statements\":4},"
                + "\"requiredPointsPerQuestion\":1,\"expectedScoring\":{\"trueFalseMethod\":\"COUNT_TABLE\","
                + "\"trueFalseTable\":[0.1,0.25,0.5,1]}}]}]},"
                + "{\"id\":\"p3\",\"order\":3,\"name\":\"Phần III · Trả lời ngắn\",\"maxPoints\":3,"
                + "\"sections\":[{\"id\":\"s3\",\"subjectCode\":\"TOAN\",\"blocks\":[{\"id\":\"b3\","
                + "\"questionType\":\"SHORT_ANSWER\",\"questionCount\":6,\"requiredPointsPerQuestion\":0.5}]}]}]}";
        ExamStructureDocument mathDoc = new ExamStructureCodec(MAPPER).read(mathJson);
        ExamScoringSheet mathSheet = ScoringDefaults.fromTemplate(source("THPTQG", "THPTQG_MATH_2025"),
                mathDoc, STANDARD);

        // Chỉ có đúng 1 ghi đè cho Phần III · Trả lời ngắn (0,5 thay vì mặc định 0,25).
        assertThat(mathSheet.overrides()).hasSize(1);
        assertThat(mathSheet.overrides().getFirst().partId()).isEqualTo("p3");
        assertThat(mathSheet.overrides().getFirst().questionType()).isEqualTo(QuestionType.SHORT_ANSWER);

        ScoringEvaluation.Result eval = ScoringEvaluation.evaluate(mathDoc, mathSheet, STANDARD,
                ScoringEvaluation.Context.of("THPTQG", "STANDARD", "SUBJECT", dec("10")));
        assertThat(eval.cells()).hasSize(3);
        // Phần I: Kế thừa 0,25 → 3,00
        assertThat(eval.cells().get(0).level()).isEqualTo(ScoringEvaluation.Level.KIND_DEFAULT);
        assertThat(eval.cells().get(0).cellMax()).isEqualByComparingTo("3");
        // Phần II: Kế thừa bậc thang BGD 2025 → 4,00
        assertThat(eval.cells().get(1).level()).isEqualTo(ScoringEvaluation.Level.KIND_DEFAULT);
        assertThat(eval.cells().get(1).ruleTemplateCode()).isEqualTo(ScoringCatalog.TEMPLATE_TF_BGD_2025);
        assertThat(eval.cells().get(1).cellMax()).isEqualByComparingTo("4");
        // Phần III: Ghi đè 0,5 → 3,00
        assertThat(eval.cells().get(2).level()).isEqualTo(ScoringEvaluation.Level.PART_OVERRIDE);
        assertThat(eval.cells().get(2).maxPerQuestion()).isEqualByComparingTo("0.5");
        assertThat(eval.cells().get(2).cellMax()).isEqualByComparingTo("3");
        // Tổng 10,00 khớp thang 10,00
        assertThat(eval.examTotal()).isEqualByComparingTo("10");
        assertThat(eval.checks().scaleMatched()).isTrue();
        assertThat(eval.checks().canCompleteStep3()).isTrue();
        assertThat(eval.blocking()).isFalse();

        // Bỏ ghi đè Phần III → quay về mặc định 0,25 → tổng 8,5/10 → lệch thang, khóa hoàn tất bước 3!
        ExamScoringSheet noOverride = mathSheet.withOverrides(List.of());
        ScoringEvaluation.Result mismatch = ScoringEvaluation.evaluate(mathDoc, noOverride, STANDARD,
                ScoringEvaluation.Context.of("THPTQG", "STANDARD", "SUBJECT", dec("10")));
        assertThat(mismatch.examTotal()).isEqualByComparingTo("8.5");
        assertThat(mismatch.checks().scaleMatched()).isFalse();
        assertThat(mismatch.checks().mismatchedUnitIds()).containsExactly("TOAN");
        assertThat(mismatch.checks().canCompleteStep3()).isFalse();

        // Vật lí THPTQG (18 TN × 0,25 + 4 Đ/S × 1 + 6 TLN × 0,25 = 10): 0 ghi đè!
        String physicsJson = "{\"parts\":["
                + "{\"id\":\"p1\",\"order\":1,\"name\":\"Phần I\",\"maxPoints\":4.5,\"sections\":[{\"id\":\"s1\","
                + "\"subjectCode\":\"LY\",\"blocks\":[{\"id\":\"b1\",\"questionType\":\"SINGLE_CHOICE\","
                + "\"questionCount\":18,\"requiredPointsPerQuestion\":0.25}]}]},"
                + "{\"id\":\"p2\",\"order\":2,\"name\":\"Phần II\",\"maxPoints\":4,\"sections\":[{\"id\":\"s2\","
                + "\"subjectCode\":\"LY\",\"blocks\":[{\"id\":\"b2\",\"questionType\":\"TRUE_FALSE\","
                + "\"questionCount\":4,\"itemShape\":{\"statements\":4},\"requiredPointsPerQuestion\":1}]}]},"
                + "{\"id\":\"p3\",\"order\":3,\"name\":\"Phần III\",\"maxPoints\":1.5,\"sections\":[{\"id\":\"s3\","
                + "\"subjectCode\":\"LY\",\"blocks\":[{\"id\":\"b3\",\"questionType\":\"SHORT_ANSWER\","
                + "\"questionCount\":6,\"requiredPointsPerQuestion\":0.25}]}]}]}";
        ExamStructureDocument physicsDoc = new ExamStructureCodec(MAPPER).read(physicsJson);
        ExamScoringSheet physicsSheet = ScoringDefaults.fromTemplate(source("THPTQG", "THPTQG_PHYSICS_2025"),
                physicsDoc, STANDARD);
        assertThat(physicsSheet.overrides()).isEmpty();
        ScoringEvaluation.Result phyEval = ScoringEvaluation.evaluate(physicsDoc, physicsSheet, STANDARD,
                ScoringEvaluation.Context.of("THPTQG", "STANDARD", "SUBJECT", dec("10")));
        assertThat(phyEval.examTotal()).isEqualByComparingTo("10");
        assertThat(phyEval.checks().canCompleteStep3()).isTrue();
    }

    // Mục 3: Bảng ví dụ nhiều đáp án (đáp án đúng A, B; tối đa 0,25; trừ 0,125/sai; 5 tổ hợp × 2 cách xử lý, luôn chặn dưới 0).
    @Test
    void section3_multiAnswerExampleTableAlwaysNonNegativeAndPenaltyBounds() {
        Map<Integer, List<BigDecimal>> tables = Map.of(
                2, List.of(dec("0.125"), dec("0.25")),
                3, List.of(dec("0.0833"), dec("0.1667"), dec("0.25")),
                4, List.of(dec("0.0625"), dec("0.125"), dec("0.1875"), dec("0.25")));
        ScoringRule deduct = ScoringRule.multiAnswer(dec("0.25"),
                new ScoringRule.MultiAnswerConfig(tables, ScoringRule.WrongSelectionPolicy.DEDUCT_PER_WRONG,
                        dec("0.125")));
        ScoringRule zero = ScoringRule.multiAnswer(dec("0.25"),
                new ScoringRule.MultiAnswerConfig(tables, ScoringRule.WrongSelectionPolicy.ZERO_QUESTION, null));

        // 1. Chọn A (1 đúng, 0 sai)
        var tA = ScoringRules.Tally.choices(1, 0, 2);
        assertThat(ScoringRules.apply(deduct, tA).earned()).isEqualByComparingTo("0.125");
        assertThat(ScoringRules.apply(zero, tA).earned()).isEqualByComparingTo("0.125");

        // 2. Chọn A, B (2 đúng, 0 sai)
        var tAB = ScoringRules.Tally.choices(2, 0, 2);
        assertThat(ScoringRules.apply(deduct, tAB).earned()).isEqualByComparingTo("0.25");
        assertThat(ScoringRules.apply(zero, tAB).earned()).isEqualByComparingTo("0.25");

        // 3. Chọn A, C (1 đúng, 1 sai)
        var tAC = ScoringRules.Tally.choices(1, 1, 2);
        assertThat(ScoringRules.apply(deduct, tAC).earned()).isEqualByComparingTo("0");
        assertThat(ScoringRules.apply(zero, tAC).earned()).isEqualByComparingTo("0");

        // 4. Chọn A, B, C (2 đúng, 1 sai — chọn thừa tính là sai)
        var tABC = ScoringRules.Tally.choices(2, 1, 2);
        assertThat(ScoringRules.apply(deduct, tABC).earned()).isEqualByComparingTo("0.125");
        assertThat(ScoringRules.apply(zero, tABC).earned()).isEqualByComparingTo("0");

        // 5. Chọn C (0 đúng, 1 sai) — điểm câu luôn không âm (chặn dưới 0 cố định)
        var tC = ScoringRules.Tally.choices(0, 1, 2);
        assertThat(ScoringRules.apply(deduct, tC).earned()).isEqualByComparingTo("0");
        assertThat(ScoringRules.apply(zero, tC).earned()).isEqualByComparingTo("0");

        // Chia đều theo tỷ lệ cho 2/3/4 đáp án đúng
        Map<Integer, List<BigDecimal>> prop = ScoringRule.MultiAnswerConfig.proportionalTables(dec("0.25"));
        assertThat(prop.get(2)).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(dec("0.125"), dec("0.25"));
        assertThat(prop.get(4)).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(dec("0.0625"), dec("0.125"), dec("0.1875"), dec("0.25"));

        // Kiểm tra biên điểm trừ X: X <= 0 và X > max đều chặn trong ScoringEvaluation
        ExamStructureDocument mcDoc = doc("{\"id\":\"b1\",\"questionType\":\"MULTIPLE_CHOICE\",\"questionCount\":4}");
        ExamScoringSheet badZeroPenalty = new ExamScoringSheet(source("SP2E", null), null,
                List.of(new ExamScoringSheet.Override(ExamScoringSheet.OverrideScope.PART, "p1", "TOAN",
                        QuestionType.MULTIPLE_CHOICE,
                        ScoringRule.multiAnswer(dec("0.25"), new ScoringRule.MultiAnswerConfig(
                                tables, ScoringRule.WrongSelectionPolicy.DEDUCT_PER_WRONG, BigDecimal.ZERO)),
                        null, ExamScoringSheet.InputMode.PER_QUESTION, null, ScoringStatus.OFFICIAL, "bad 0")),
                List.of(), ScoringSettings.defaults());
        assertThat(ScoringEvaluation.evaluate(mcDoc, badZeroPenalty, STANDARD, ScoringEvaluation.Context.minimal("SP2E"))
                .allIssues()).extracting(ScoringEvaluation.Issue::code)
                .contains("SCORING_MULTI_PENALTY_NOT_POSITIVE");

        ExamScoringSheet badHighPenalty = new ExamScoringSheet(source("SP2E", null), null,
                List.of(new ExamScoringSheet.Override(ExamScoringSheet.OverrideScope.PART, "p1", "TOAN",
                        QuestionType.MULTIPLE_CHOICE,
                        ScoringRule.multiAnswer(dec("0.25"), new ScoringRule.MultiAnswerConfig(
                                tables, ScoringRule.WrongSelectionPolicy.DEDUCT_PER_WRONG, dec("0.5"))),
                        null, ExamScoringSheet.InputMode.PER_QUESTION, null, ScoringStatus.OFFICIAL, "bad > max")),
                List.of(), ScoringSettings.defaults());
        assertThat(ScoringEvaluation.evaluate(mcDoc, badHighPenalty, STANDARD, ScoringEvaluation.Context.minimal("SP2E"))
                .allIssues()).extracting(ScoringEvaluation.Issue::code)
                .contains("SCORING_MULTI_PENALTY_EXCEEDS_MAX");
    }

    // Mục 4 & 8: Kế thừa phần > môn > mặc định loại đề + mẫu dùng lại cập nhật một chỗ đổi cả SPT và THPTQG.
    @Test
    void section4_inheritanceOrderAndReusableTemplatePropagation() {
        ExamStructureDocument multiPartDoc = doc("{\"id\":\"b1\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":10}",
                ",{\"id\":\"p2\",\"order\":2,\"name\":\"P2\",\"sections\":[{\"id\":\"s2\",\"subjectCode\":\"TOAN\","
                        + "\"blocks\":[{\"id\":\"b2\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":10}]}]}");

        // Mặc định THPTQG: cả 2 phần đều 0,25
        ExamScoringSheet inherit = new ExamScoringSheet(source("THPTQG", null), null, List.of(), List.of(),
                ScoringSettings.defaults());
        ScoringEvaluation.Result r1 = ScoringEvaluation.evaluate(multiPartDoc, inherit, STANDARD,
                ScoringEvaluation.Context.minimal("THPTQG"));
        assertThat(r1.cells()).extracting(ScoringEvaluation.EvaluatedCell::level)
                .containsExactly(ScoringEvaluation.Level.KIND_DEFAULT, ScoringEvaluation.Level.KIND_DEFAULT);
        assertThat(r1.cells()).extracting(ScoringEvaluation.EvaluatedCell::maxPerQuestion)
                .usingElementComparator(BigDecimal::compareTo).containsExactly(dec("0.25"), dec("0.25"));

        // Ghi đè cấp môn TOAN = 0,4 + ghi đè cấp phần p2 = 0,5 → p1 hưởng môn (0,4), p2 hưởng phần (0,5)
        ExamScoringSheet layered = new ExamScoringSheet(source("THPTQG", null), null, List.of(
                new ExamScoringSheet.Override(ExamScoringSheet.OverrideScope.SUBJECT, null, "TOAN",
                        QuestionType.SINGLE_CHOICE, ScoringRule.fixed(dec("0.4")), null,
                        ExamScoringSheet.InputMode.PER_QUESTION, null, ScoringStatus.CONVENTION, "Ghi đè môn"),
                new ExamScoringSheet.Override(ExamScoringSheet.OverrideScope.PART, "p2", "TOAN",
                        QuestionType.SINGLE_CHOICE, ScoringRule.fixed(dec("0.5")), null,
                        ExamScoringSheet.InputMode.PER_QUESTION, null, ScoringStatus.CONVENTION, "Ghi đè phần")),
                List.of(), ScoringSettings.defaults());
        ScoringEvaluation.Result r2 = ScoringEvaluation.evaluate(multiPartDoc, layered, STANDARD,
                ScoringEvaluation.Context.minimal("THPTQG"));
        assertThat(r2.cells()).extracting(ScoringEvaluation.EvaluatedCell::level)
                .containsExactly(ScoringEvaluation.Level.SUBJECT_OVERRIDE, ScoringEvaluation.Level.PART_OVERRIDE);
        assertThat(r2.cells()).extracting(ScoringEvaluation.EvaluatedCell::maxPerQuestion)
                .usingElementComparator(BigDecimal::compareTo).containsExactly(dec("0.4"), dec("0.5"));

        // Mẫu dùng lại TF_STAIRCASE_BGD_2025: sửa một chỗ → cả SPT lẫn THPTQG đổi theo!
        ScoringCatalog updatedCatalog = new ScoringCatalog(
                List.of(new ScoringCatalog.TemplateEntry(ScoringCatalog.TEMPLATE_TF_BGD_2025,
                        "Đúng/Sai bậc thang BGD 2025", "MOET 2025", QuestionType.TRUE_FALSE,
                        ScoringRule.countTable(List.of(dec("0"), dec("0.2"), dec("0.4"), dec("0.6"), dec("1"))),
                        ScoringStatus.OFFICIAL, "BGD mới")),
                List.of(
                        new ScoringCatalog.DefaultEntry("THPTQG", QuestionType.TRUE_FALSE,
                                ScoringCatalog.TEMPLATE_TF_BGD_2025, null, ScoringStatus.OFFICIAL, "BGD"),
                        new ScoringCatalog.DefaultEntry("SPT", QuestionType.TRUE_FALSE,
                                ScoringCatalog.TEMPLATE_TF_BGD_2025, null, ScoringStatus.OFFICIAL, "SPT")));
        assertThat(ScoringRules.apply(updatedCatalog.resolve("THPTQG", QuestionType.TRUE_FALSE).rule(),
                ScoringRules.Tally.units(4, 3, false)).earned()).isEqualByComparingTo("0.6");
        assertThat(ScoringRules.apply(updatedCatalog.resolve("SPT", QuestionType.TRUE_FALSE).rule(),
                ScoringRules.Tally.units(4, 3, false)).earned()).isEqualByComparingTo("0.6");
    }

    // 01 & 02: Cùng câu Đ/S, đúng 3/4 ý: THPTQG 0,5; V-SAT 3 điểm thô; TSA 0 (đúng hết mới được điểm); SP2E Toán 0,75.
    @Test
    void scenario01_sameTrueFalseAnswerScoresByEachKindsDefault() {
        ScoringRules.Tally threeOfFour = ScoringRules.Tally.units(4, 3, false);
        assertThat(ScoringRules.apply(STANDARD.resolve("THPTQG", QuestionType.TRUE_FALSE).rule(), threeOfFour).earned())
                .isEqualByComparingTo("0.5");
        assertThat(ScoringRules.apply(STANDARD.resolve("VSAT", QuestionType.TRUE_FALSE).rule(), threeOfFour).earned())
                .isEqualByComparingTo("3");
        assertThat(STANDARD.resolve("TSA", QuestionType.TRUE_FALSE).rule().mode()).isEqualTo(ScoringMode.ALL_OR_NOTHING);
        assertThat(ScoringRules.apply(STANDARD.resolve("TSA", QuestionType.TRUE_FALSE).rule(), threeOfFour).earned())
                .isEqualByComparingTo("0");
        assertThat(ScoringRules.apply(STANDARD.resolve("SP2E", QuestionType.TRUE_FALSE).rule(), threeOfFour).earned())
                .isEqualByComparingTo("0.75");
    }

    // 03: H-SCA nhiều đáp án (Lead #4) + SP2E Toán nhiều đáp án (Lead #5) + SP2E GDKT&PL Đúng/Sai 0,8.
    @Test
    void scenario03_hscaOfficialMultiAnswerAndSp2eUndefinedAndEconLaw() {
        ScoringCatalog.ResolvedDefault hsca = STANDARD.resolve("HSCA", QuestionType.MULTIPLE_CHOICE);
        assertThat(hsca.status()).isEqualTo(ScoringStatus.OFFICIAL);
        ScoringRule hscaRule = hsca.rule();
        assertThat(ScoringRules.apply(hscaRule, ScoringRules.Tally.choices(1, 0, 3)).earned())
                .isEqualByComparingTo("0.125");
        assertThat(ScoringRules.apply(hscaRule, ScoringRules.Tally.choices(2, 0, 3)).earned())
                .isEqualByComparingTo("0");
        assertThat(ScoringRules.apply(hscaRule, ScoringRules.Tally.choices(3, 0, 3)).earned())
                .isEqualByComparingTo("0.25");
        assertThat(ScoringRules.apply(hscaRule, ScoringRules.Tally.choices(1, 1, 3)).earned())
                .isEqualByComparingTo("0");

        // SP2E Toán nhiều đáp án: Chưa xác định (UNDEFINED), chặn công bố cho tới khi nhập
        ExamStructureDocument sp2eDoc = doc("{\"id\":\"b1\",\"questionType\":\"MULTIPLE_CHOICE\",\"questionCount\":5,"
                + "\"requiredPointsPerQuestion\":0.25}");
        ExamScoringSheet sp2eSheet = ScoringDefaults.fromTemplate(source("SP2E", "SP2E_MATH_2026"), sp2eDoc, STANDARD);
        ScoringEvaluation.Result sp2eEval = ScoringEvaluation.evaluate(sp2eDoc, sp2eSheet, STANDARD,
                ScoringEvaluation.Context.minimal("SP2E"));
        assertThat(sp2eEval.cells().getFirst().status()).isEqualTo(ScoringStatus.UNDEFINED);
        assertThat(sp2eEval.blocking()).isTrue();
        assertThat(sp2eEval.checks().undefinedRuleCount()).isEqualTo(1);

        // SP2E GDKT&PL Đúng/Sai: mẫu TF_STAIRCASE_SP2E_08 (0 / 0,08 / 0,2 / 0,4 / 0,8)
        ExamStructureDocument econDoc = doc("{\"id\":\"b1\",\"questionType\":\"TRUE_FALSE\",\"questionCount\":6,"
                + "\"itemShape\":{\"statements\":4},\"requiredPointsPerQuestion\":0.8,"
                + "\"expectedScoring\":{\"trueFalseMethod\":\"COUNT_TABLE\",\"trueFalseTable\":[0.1,0.25,0.5,1]}}");
        ExamScoringSheet econSheet = ScoringDefaults.fromTemplate(source("SP2E", "SP2E_ECON_LAW_2026"),
                econDoc, STANDARD);
        ScoringEvaluation.Result econEval = ScoringEvaluation.evaluate(econDoc, econSheet, STANDARD,
                ScoringEvaluation.Context.minimal("SP2E"));
        assertThat(econEval.cells().getFirst().ruleTemplateCode()).isEqualTo(ScoringCatalog.TEMPLATE_TF_SP2E_08);
        assertThat(econEval.cells().getFirst().cellMax()).isEqualByComparingTo("4.8");
        assertThat(econEval.blocking()).isFalse();
    }

    // Lead #2: SPT giữ thang tính từ cấu trúc (7 điểm phần tự động), không quy về 10.
    @Test
    void sptKeepsScaleCalculatedFromStructureWithoutForcing10() {
        ExamStructureDocument sptDoc = doc("{\"id\":\"b1\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":16,"
                + "\"requiredPointsPerQuestion\":0.25},"
                + "{\"id\":\"b2\",\"questionType\":\"TRUE_FALSE\",\"questionCount\":2,\"itemShape\":{\"statements\":4},"
                + "\"requiredPointsPerQuestion\":1},"
                + "{\"id\":\"b3\",\"questionType\":\"SHORT_ANSWER\",\"questionCount\":4,\"requiredPointsPerQuestion\":0.25},"
                + "{\"id\":\"b4\",\"questionType\":\"ESSAY\",\"questionCount\":3,\"requiredPointsPerQuestion\":1,\"omitted\":true}");
        ExamScoringSheet sptSheet = ScoringDefaults.fromTemplate(source("SPT", "SPT_MATH_2025"), sptDoc, STANDARD);
        ScoringEvaluation.Result eval = ScoringEvaluation.evaluate(sptDoc, sptSheet, STANDARD,
                new ScoringEvaluation.Context("SPT", "STANDARD", "SUBJECT", dec("10"), sptSheet));
        assertThat(eval.units().getFirst().actualTotal()).isEqualByComparingTo("7");
        assertThat(eval.units().getFirst().targetScale()).isEqualByComparingTo("7");
        assertThat(eval.units().getFirst().scaleMatch()).isTrue();
        assertThat(eval.checks().canCompleteStep3()).isTrue();
    }

    // V-ACT dùng điểm cố định 10 điểm/câu theo thang đã có (600 + 300 = 900).
    @Test
    void vactUsesFixedPointsTenPerQuestionMatchingScale() {
        String vactJson = "{\"parts\":["
                + "{\"id\":\"p1\",\"order\":1,\"name\":\"Phần 1 · Ngôn ngữ\",\"maxPoints\":600,\"sections\":["
                + "{\"id\":\"s1\",\"subjectCode\":\"VIETNAMESE\",\"blocks\":[{\"id\":\"b1\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":30,\"requiredPointsPerQuestion\":10}]},"
                + "{\"id\":\"s2\",\"subjectCode\":\"ANH\",\"blocks\":[{\"id\":\"b2\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":30,\"requiredPointsPerQuestion\":10}]}]},"
                + "{\"id\":\"p2\",\"order\":2,\"name\":\"Phần 2 · Toán\",\"maxPoints\":300,\"sections\":["
                + "{\"id\":\"s3\",\"subjectCode\":\"TOAN\",\"blocks\":[{\"id\":\"b3\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":30,\"requiredPointsPerQuestion\":10}]}]}]}";
        ExamStructureDocument vactDoc = new ExamStructureCodec(MAPPER).read(vactJson);
        ExamScoringSheet vactSheet = ScoringDefaults.fromTemplate(source("VACT", "VACT_FULL"), vactDoc, STANDARD);
        assertThat(vactSheet.overrides()).isEmpty();

        ScoringEvaluation.Result eval = ScoringEvaluation.evaluate(vactDoc, vactSheet, STANDARD,
                ScoringEvaluation.Context.of("VACT", "STANDARD", "FULL", dec("900")));
        assertThat(eval.setupMode()).isEqualTo(ScoringEvaluation.SetupMode.BY_PART);
        assertThat(eval.units().get(0).actualTotal()).isEqualByComparingTo("600");
        assertThat(eval.units().get(0).targetScale()).isEqualByComparingTo("600");
        assertThat(eval.units().get(1).actualTotal()).isEqualByComparingTo("300");
        assertThat(eval.units().get(1).targetScale()).isEqualByComparingTo("300");
        assertThat(eval.examTotal()).isEqualByComparingTo("900");
        assertThat(eval.checks().scaleMatched()).isTrue();
        assertThat(eval.checks().canCompleteStep3()).isTrue();
        assertThat(eval.pointsByBlock().values()).allSatisfy(v -> assertThat(v).isEqualByComparingTo("10"));

        ScoringRule vactRule = eval.rulesByBlock().get("b1");
        assertThat(vactRule.mode()).isEqualTo(ScoringMode.FIXED_POINTS);
        assertThat(ScoringRules.apply(vactRule, ScoringRules.Tally.single(false, true)).earned())
                .isEqualByComparingTo("10");
        assertThat(ScoringRules.apply(vactRule, ScoringRules.Tally.single(false, false)).earned())
                .isEqualByComparingTo("0");
    }

    @Test
    void reconcileDropsOverridesForRemovedQuestionTypesAndKeepsRemaining() {
        ExamStructureDocument before = doc("{\"id\":\"b1\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":10},"
                + "{\"id\":\"b2\",\"questionType\":\"SHORT_ANSWER\",\"questionCount\":5}");
        ExamStructureDocument after = doc("{\"id\":\"b1\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":10}");

        ExamScoringSheet sheet = new ExamScoringSheet(source("THPTQG", null), null, List.of(
                new ExamScoringSheet.Override(ExamScoringSheet.OverrideScope.PART, "p1", "TOAN",
                        QuestionType.SINGLE_CHOICE, ScoringRule.fixed(dec("0.5")), null,
                        ExamScoringSheet.InputMode.PER_QUESTION, null, ScoringStatus.CONVENTION, "SC"),
                new ExamScoringSheet.Override(ExamScoringSheet.OverrideScope.PART, "p1", "TOAN",
                        QuestionType.SHORT_ANSWER, ScoringRule.fixed(dec("1")), null,
                        ExamScoringSheet.InputMode.PER_QUESTION, null, ScoringStatus.CONVENTION, "SA"),
                new ExamScoringSheet.Override(ExamScoringSheet.OverrideScope.SUBJECT, null, "TOAN",
                        QuestionType.SHORT_ANSWER, ScoringRule.fixed(dec("1")), null,
                        ExamScoringSheet.InputMode.PER_QUESTION, null, ScoringStatus.CONVENTION, "SA-SUB")),
                List.of(), ScoringSettings.defaults());

        ExamScoringSheet reconciled = ScoringSync.reconcile(sheet, after);
        assertThat(reconciled.overrides()).hasSize(1);
        assertThat(reconciled.overrides().getFirst().questionType()).isEqualTo(QuestionType.SINGLE_CHOICE);
        assertThat(reconciled.tracks()).extracting(ExamScoringSheet.ReviewTrack::questionType)
                .containsExactly(QuestionType.SINGLE_CHOICE);

        // Tắt tạm (omitted=true) mọi khối của một loại câu vẫn giữ ghi đè đã lưu; khi bật lại thì áp dụng lại.
        ExamStructureDocument temporarilyOmitted = doc("{\"id\":\"b1\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":10},"
                + "{\"id\":\"b2\",\"questionType\":\"SHORT_ANSWER\",\"questionCount\":5,\"omitted\":true}");
        ExamScoringSheet whileOmitted = ScoringSync.reconcile(sheet, temporarilyOmitted);
        assertThat(whileOmitted.overrides()).hasSize(3);
        ScoringEvaluation.Result evalOmitted = ScoringEvaluation.evaluate(temporarilyOmitted, whileOmitted, STANDARD,
                ScoringEvaluation.Context.minimal("THPTQG"));
        assertThat(evalOmitted.blocking()).isFalse();
        assertThat(evalOmitted.cells().get(1).cellMax()).isNull();

        ExamScoringSheet reEnabled = ScoringSync.reconcile(whileOmitted, before);
        ScoringEvaluation.Result evalBack = ScoringEvaluation.evaluate(before, reEnabled, STANDARD,
                ScoringEvaluation.Context.minimal("THPTQG"));
        assertThat(evalBack.cells().get(1).isOverridden()).isTrue();
        assertThat(evalBack.cells().get(1).maxPerQuestion()).isEqualByComparingTo("1");
    }

    // Mục 7: Câu tự chọn (Tin học 2 Đ/S chung + nhánh CS 2 Đ/S / ICT 2 Đ/S = 4 câu phải làm trên 6 câu in đề).
    @Test
    void optionalBranchQuestionsCountOnlyRequiredQuestionsInTotal() {
        String tinJson = "{\"parts\":["
                + "{\"id\":\"p1\",\"order\":1,\"name\":\"Phần I\",\"questionCountRequired\":24,\"maxPoints\":6,"
                + "\"sections\":[{\"id\":\"s1\",\"subjectCode\":\"INFORMATICS\",\"blocks\":[{\"id\":\"b1\","
                + "\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":24,\"requiredPointsPerQuestion\":0.25}]}]},"
                + "{\"id\":\"p2\",\"order\":2,\"name\":\"Phần II\",\"questionCountOnPaper\":6,\"questionCountRequired\":4,\"maxPoints\":4,"
                + "\"sections\":[{\"id\":\"s2\",\"subjectCode\":\"INFORMATICS\",\"blocks\":[{\"id\":\"b2\","
                + "\"questionType\":\"TRUE_FALSE\",\"questionCount\":2,\"itemShape\":{\"statements\":4},\"requiredPointsPerQuestion\":1}]}],"
                + "\"options\":["
                + "{\"id\":\"o-cs\",\"kind\":\"BRANCH\",\"code\":\"CS\",\"name\":\"CS\",\"sections\":[{\"id\":\"s-cs\",\"subjectCode\":\"INFORMATICS\","
                + "\"blocks\":[{\"id\":\"b-cs\",\"questionType\":\"TRUE_FALSE\",\"questionCount\":2,\"itemShape\":{\"statements\":4},\"requiredPointsPerQuestion\":1}]}]},"
                + "{\"id\":\"o-ict\",\"kind\":\"BRANCH\",\"code\":\"ICT\",\"name\":\"ICT\",\"sections\":[{\"id\":\"s-ict\",\"subjectCode\":\"INFORMATICS\","
                + "\"blocks\":[{\"id\":\"b-ict\",\"questionType\":\"TRUE_FALSE\",\"questionCount\":2,\"itemShape\":{\"statements\":4},\"requiredPointsPerQuestion\":1}]}]}]}]}";
        ExamStructureDocument tinDoc = new ExamStructureCodec(MAPPER).read(tinJson);
        ExamScoringSheet tinSheet = ScoringDefaults.fromTemplate(source("THPTQG", "THPTQG_INFORMATICS_2025"),
                tinDoc, STANDARD);
        ScoringEvaluation.Result eval = ScoringEvaluation.evaluate(tinDoc, tinSheet, STANDARD,
                ScoringEvaluation.Context.of("THPTQG", "STANDARD", "SUBJECT", dec("10")));

        ScoringEvaluation.EvaluatedCell tfCell = eval.cells().get(1);
        assertThat(tfCell.cell().requiredCount()).isEqualTo(4);
        assertThat(tfCell.cell().onPaperCount()).isEqualTo(6);
        assertThat(tfCell.cellMax()).isEqualByComparingTo("4");
        assertThat(eval.examTotal()).isEqualByComparingTo("10");
        assertThat(eval.checks().scaleMatched()).isTrue();
        assertThat(eval.checks().questionCountMatched()).isTrue();
    }

    // Mục 5.3: Cách nhập "Tổng điểm phần" (GDCD SP2E 26 câu = 5,2 đ → 0,2 đ/câu) + câu chùm nhiều dạng V-SAT.
    @Test
    void partTotalInputModeAndMixedClusterChildRules() {
        ExamStructureDocument gdcdDoc = doc("{\"id\":\"b1\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":26}");
        ExamScoringSheet partTotalSheet = new ExamScoringSheet(source("SP2E", "SP2E_ECON_LAW_2026"), null,
                List.of(new ExamScoringSheet.Override(ExamScoringSheet.OverrideScope.PART, "p1", "TOAN",
                        QuestionType.SINGLE_CHOICE, ScoringRule.fixed(null), null,
                        ExamScoringSheet.InputMode.PART_TOTAL, dec("5.2"), ScoringStatus.OFFICIAL, "GDCD SP2E")),
                List.of(), ScoringSettings.defaults());
        ScoringEvaluation.Result eval = ScoringEvaluation.evaluate(gdcdDoc, partTotalSheet, STANDARD,
                ScoringEvaluation.Context.minimal("SP2E"));
        assertThat(eval.cells().getFirst().maxPerQuestion()).isEqualByComparingTo("0.2");
        assertThat(eval.cells().getFirst().cellMax()).isEqualByComparingTo("5.2");
        assertThat(eval.blocking()).isFalse();

        // Câu chùm nhiều dạng (V-SAT Tiếng Anh câu 8-15): 2 Đ/S (bảng 0/1/2/3/6) + 6 TN 1 đáp án (6 đ)
        ExamStructureDocument cluster = doc("{\"id\":\"b1\",\"questionType\":\"QUESTION_SET\",\"questionCount\":8,"
                + "\"setCount\":1,\"setSize\":8,\"childConditions\":["
                + "{\"from\":1,\"to\":2,\"answerType\":\"TRUE_FALSE\",\"itemShape\":{\"statements\":4}},"
                + "{\"from\":3,\"to\":8,\"answerType\":\"SINGLE_CHOICE\"}]}");
        ExamScoringSheet vsatSheet = ScoringDefaults.fromTemplate(source("VSAT", "VSAT_SUBJECT_ANH"), cluster, STANDARD);
        ScoringEvaluation.Result vsatEval = ScoringEvaluation.evaluate(cluster, vsatSheet, STANDARD,
                ScoringEvaluation.Context.minimal("VSAT"));
        assertThat(vsatEval.cells()).extracting(c -> c.cell().questionType())
                .containsExactly(QuestionType.TRUE_FALSE, QuestionType.SINGLE_CHOICE);
        ScoringRule blockRule = vsatEval.rulesByBlock().get("b1");
        assertThat(ScoringRules.apply(blockRule.forChild(QuestionType.TRUE_FALSE),
                ScoringRules.Tally.units(4, 3, false)).earned()).isEqualByComparingTo("3");
        assertThat(ScoringRules.apply(blockRule.forChild(QuestionType.SINGLE_CHOICE),
                ScoringRules.Tally.single(false, true)).earned()).isEqualByComparingTo("6");
    }

    // 08: Thay đổi cấu trúc bước 2 đánh dấu needsReview (chặn công bố) và quay lại thì bỏ cờ.
    @Test
    void scenario08_structureChangeFlagsNeedsReviewAndBlocksPublish() {
        String a = "{\"id\":\"b1\",\"questionType\":\"TRUE_FALSE\",\"questionCount\":4,\"itemShape\":{\"statements\":%d}}";
        String b = "{\"id\":\"b2\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":10}";
        ExamStructureDocument before = doc(a.formatted(4) + "," + b);
        ExamStructureDocument after = doc(a.formatted(3) + "," + b);

        ExamScoringSheet initial = ScoringDefaults.fromTemplate(source("THPTQG", null), before, STANDARD);
        ExamScoringSheet stamped = ScoringSync.reconcile(initial, before);
        ExamScoringSheet changed = ScoringSync.reconcile(stamped, after);

        ScoringEvaluation.Result res = ScoringEvaluation.evaluate(after, changed, STANDARD,
                ScoringEvaluation.Context.minimal("THPTQG"));
        assertThat(res.cells().get(0).needsReview()).isTrue();
        assertThat(res.cells().get(1).needsReview()).isFalse();
        assertThat(res.blocking()).isTrue();
        assertThat(res.allIssues()).extracting(ScoringEvaluation.Issue::code)
                .contains("SCORING_NEEDS_REVIEW", "SCORING_LEVELS_SIZE");

        ExamScoringSheet reverted = ScoringSync.reconcile(changed, before);
        assertThat(reverted.findTrack("p1", "TOAN", QuestionType.TRUE_FALSE).orElseThrow().isNeedsReview()).isFalse();
    }

    // Tương thích bản chụp cũ: WHOLE_ITEM + multiAnswer {oneCorrect, missing, mixed} + settings cũ có scale/roundingMode.
    @Test
    void legacySnapshotsDeserializeAndGradeIdenticallyWithoutRounding() throws Exception {
        ScoringRule legacyWhole = MAPPER.readValue(
                "{\"mode\":\"WHOLE_ITEM\",\"points\":0.5,\"wrongPoints\":0,\"blankPoints\":0}", ScoringRule.class);
        assertThat(legacyWhole.mode()).isEqualTo(ScoringMode.FIXED_POINTS);
        assertThat(ScoringRules.apply(legacyWhole, ScoringRules.Tally.single(false, true)).earned())
                .isEqualByComparingTo("0.5");

        ScoringRule legacyMulti = MAPPER.readValue(
                "{\"mode\":\"MULTI_ANSWER\",\"points\":0.25,\"multiAnswer\":{\"oneCorrect\":0.125,\"missing\":0,\"mixed\":0},\"blankPoints\":0}",
                ScoringRule.class);
        assertThat(ScoringRules.apply(legacyMulti, ScoringRules.Tally.choices(1, 0, 3)).earned())
                .isEqualByComparingTo("0.125");
        assertThat(ScoringRules.apply(legacyMulti, ScoringRules.Tally.choices(2, 0, 3)).earned())
                .isEqualByComparingTo("0");
        assertThat(ScoringRules.apply(legacyMulti, ScoringRules.Tally.choices(1, 1, 3)).earned())
                .isEqualByComparingTo("0");

        ScoringSettings oldSettings = MAPPER.readValue("{\"scale\":1,\"roundingMode\":\"HALF_EVEN\",\"bandBasis\":"
                + "\"ROUNDED\",\"bands\":[{\"from\":0,\"to\":5,\"label\":\"A\"}]}", ScoringSettings.class);
        assertThat(oldSettings.bands()).extracting(ScoringSettings.Band::label).containsExactly("A");
        assertThat(MAPPER.writeValueAsString(oldSettings)).isEqualTo("{\"bands\":[{\"from\":0,\"to\":5,\"label\":\"A\"}]}");
    }

    // Lead chốt #7 (uninote hsca, old.md): H-SCA Tiếng Anh tách Nghe (35) & Đọc (40) thành 2 phần riêng, không gộp thang 10.
    @Test
    void hscaEnglishScoresAndShowsListeningAndReadingSeparatelyWithoutMerging() {
        ExamStructureDocument hscaAnh = new ExamStructureCodec(MAPPER).read("""
                {"parts":[
                  {"id":"p-nghe","name":"Nghe","order":1,"questionCount":35,"maxPoints":35,"sections":[
                    {"id":"s-nghe","subjectCode":"ANH","questionCount":35,"blocks":[
                      {"id":"b1","questionType":"SINGLE_CHOICE","questionCount":8,"requiredPointsPerQuestion":1},
                      {"id":"b2","questionType":"QUESTION_SET","questionCount":12,"setCount":3,"setSize":4,"childAnswerType":"SINGLE_CHOICE","requiredPointsPerQuestion":1},
                      {"id":"b3","questionType":"QUESTION_SET","questionCount":15,"setCount":3,"setSize":5,"childAnswerType":"SINGLE_CHOICE","requiredPointsPerQuestion":1}
                    ]}]},
                  {"id":"p-doc","name":"Đọc","order":2,"questionCount":40,"maxPoints":40,"sections":[
                    {"id":"s-doc","subjectCode":"ANH","questionCount":40,"blocks":[
                      {"id":"b4","questionType":"QUESTION_SET","questionCount":40,"setCount":4,"setSize":10,"childAnswerType":"SINGLE_CHOICE","requiredPointsPerQuestion":1}
                    ]}]}
                ]}
                """);
        ExamScoringSheet sheet = ScoringDefaults.fromTemplate(source("HSCA", "HSCA_SUBJECT_ANH"), hscaAnh, STANDARD);
        ScoringEvaluation.Result eval = ScoringEvaluation.evaluate(hscaAnh, sheet, STANDARD,
                new ScoringEvaluation.Context("HSCA", "STANDARD", "SUBJECT", dec("75"), sheet));

        assertThat(eval.setupMode()).isEqualTo(ScoringEvaluation.SetupMode.BY_PART);
        assertThat(eval.units()).hasSize(2);
        assertThat(eval.units().get(0).name()).isEqualTo("Nghe");
        assertThat(eval.units().get(0).actualTotal()).isEqualByComparingTo("35");
        assertThat(eval.units().get(0).targetScale()).isEqualByComparingTo("35");
        assertThat(eval.units().get(0).scaleMatch()).isTrue();
        assertThat(eval.units().get(1).name()).isEqualTo("Đọc");
        assertThat(eval.units().get(1).actualTotal()).isEqualByComparingTo("40");
        assertThat(eval.units().get(1).targetScale()).isEqualByComparingTo("40");
        assertThat(eval.units().get(1).scaleMatch()).isTrue();
        assertThat(eval.examTotal()).isNull();
        assertThat(eval.examTargetScale()).isNull();
        assertThat(eval.checks().scaleMatched()).isTrue();
        assertThat(eval.checks().canCompleteStep3()).isTrue();
    }

    @Test
    void partTotalOnMultiAnswerScalesTablesProportionallySoGradingMatchesNewMax() {
        ExamStructureDocument doc = new ExamStructureCodec(MAPPER).read("""
                {"parts":[{"id":"p1","name":"Phần 1","order":1,"questionCount":5,"maxPoints":2.5,"sections":[
                  {"id":"s1","subjectCode":"TOAN","questionCount":5,"blocks":[
                    {"id":"b1","questionType":"MULTIPLE_CHOICE","questionCount":5}
                  ]}
                ]}]}
                """);
        ScoringRule baseMulti = ScoringRule.hscaMultiAnswer(dec("0.25"));
        ExamScoringSheet sheet = new ExamScoringSheet(
                source("HSCA", null),
                null,
                List.of(new ExamScoringSheet.Override(
                        ExamScoringSheet.OverrideScope.PART, "p1", "TOAN", QuestionType.MULTIPLE_CHOICE,
                        ScoringDefaults.shellForPartTotal(baseMulti), null,
                        ExamScoringSheet.InputMode.PART_TOTAL, dec("2.5"),
                        ScoringStatus.CONVENTION, "Tổng phần 2,5 đ cho 5 câu")),
                List.of(),
                ScoringSettings.defaults());

        ScoringEvaluation.Result eval = ScoringEvaluation.evaluate(doc, sheet, STANDARD,
                new ScoringEvaluation.Context("HSCA", "STANDARD", "SUBJECT", dec("2.5"), sheet));
        ScoringRule effective = eval.cells().getFirst().effectiveRule();
        assertThat(effective.points()).isEqualByComparingTo("0.5");
        assertThat(ScoringRules.apply(effective, ScoringRules.Tally.choices(2, 0, 2)).earned())
                .isEqualByComparingTo("0.5");
        assertThat(ScoringRules.apply(effective, ScoringRules.Tally.choices(2, 0, 2)).outcome())
                .isEqualTo(ScoringRules.Outcome.CORRECT);
        assertThat(ScoringRules.apply(effective, ScoringRules.Tally.choices(1, 0, 2)).earned())
                .isEqualByComparingTo("0.25");
    }

    @Test
    void mirrorSkipsOmittedBlocksPreservingNullAndCustomPoints() {
        ExamStructureDocument doc = new ExamStructureCodec(MAPPER).read("""
                {"parts":[{"id":"p1","name":"Ngữ văn","order":1,"questionCount":10,"maxPoints":10,"sections":[
                  {"id":"s1","subjectCode":"VAN","questionCount":10,"blocks":[
                    {"id":"b-active","questionType":"SINGLE_CHOICE","questionCount":10},
                    {"id":"b-omitted-null","questionType":"ESSAY","questionCount":1,"omitted":true},
                    {"id":"b-omitted-4","questionType":"ESSAY","questionCount":1,"omitted":true,"requiredPointsPerQuestion":4}
                  ]}
                ]}]}
                """);
        ExamScoringSheet sheet = new ExamScoringSheet(
                source("SP2E", null), null, List.of(), List.of(), ScoringSettings.defaults());

        ExamStructureDocument mirrored = ScoringSync.mirror(doc, sheet, STANDARD,
                ScoringEvaluation.Context.minimal("SP2E"));

        List<vn.unicom.thi360.exam.domain.QuestionBlock> blocks = mirrored.parts().getFirst().sections().getFirst().blocks();
        assertThat(blocks.get(0).requiredPointsPerQuestion()).isEqualByComparingTo("0.2");
        assertThat(blocks.get(1).requiredPointsPerQuestion()).isNull();
        assertThat(blocks.get(2).requiredPointsPerQuestion()).isEqualByComparingTo("4");
    }

    @Test
    void partTotalNonTerminatingSplitKeepsExactFractionAcrossJsonAndRules() throws Exception {
        ExamStructureDocument doc = new ExamStructureCodec(MAPPER).read("""
                {"parts":[{"id":"p1","name":"Phần 1","order":1,"questionCount":7,"maxPoints":10,"sections":[
                  {"id":"s1","subjectCode":"TOAN","questionCount":7,"blocks":[
                    {"id":"b-sc","questionType":"SINGLE_CHOICE","questionCount":7}
                  ]}
                ]}]}
                """);
        ExamScoringSheet sheet = new ExamScoringSheet(
                source("THPTQG", null),
                null,
                List.of(new ExamScoringSheet.Override(
                        ExamScoringSheet.OverrideScope.PART, "p1", "TOAN", QuestionType.SINGLE_CHOICE,
                        ScoringDefaults.shellForPartTotal(ScoringRule.fixed(dec("1"))), null,
                        ExamScoringSheet.InputMode.PART_TOTAL, dec("10"),
                        ScoringStatus.CONVENTION, "Tổng 10 đ chia 7 câu")),
                List.of(),
                ScoringSettings.defaults());

        ScoringEvaluation.Result eval = ScoringEvaluation.evaluate(doc, sheet, STANDARD,
                new ScoringEvaluation.Context("THPTQG", "STANDARD", "SUBJECT", dec("10"), sheet));
        ScoringRule effective = eval.rulesByBlock().get("b-sc");
        assertThat(effective.hasExactSplit()).isTrue();
        assertThat(effective.splitTotal()).isEqualByComparingTo("10");
        assertThat(effective.splitCount()).isEqualTo(7);

        // JSON round-trip (như khi đóng băng vào exam_version / attempt_item.scoring_rule) giữ nguyên tỷ số chính xác.
        ScoringRule roundTripped = MAPPER.readValue(MAPPER.writeValueAsString(effective), ScoringRule.class);
        assertThat(roundTripped.hasExactSplit()).isTrue();
        assertThat(roundTripped.splitTotal()).isEqualByComparingTo("10");
        assertThat(roundTripped.splitCount()).isEqualTo(7);

        ScoringRules.Scored scored = ScoringRules.apply(roundTripped, ScoringRules.Tally.single(false, true));
        assertThat(scored.numerator()).isEqualByComparingTo("10");
        assertThat(scored.divisor()).isEqualTo(7);
        assertThat(scored.outcome()).isEqualTo(ScoringRules.Outcome.CORRECT);

        // PER_UNIT chia không hết (10 đ / 7 câu, mỗi câu 4 ý đúng đủ 4 ý → 40/28 = 10/7).
        ScoringRule perUnitEffective = ScoringEvaluation.applyPartTotal(
                ScoringRule.perUnit(dec("1"), null), ExamScoringSheet.InputMode.PART_TOTAL, dec("10"), 7);
        ScoringRules.Scored puScored = ScoringRules.apply(perUnitEffective, ScoringRules.Tally.units(4, 4, false));
        assertThat(puScored.numerator()).isEqualByComparingTo("40");
        assertThat(puScored.divisor()).isEqualTo(28);

        // MULTI_ANSWER chia không hết (đủ đáp án đúng → 10/7 chính xác).
        ScoringRule multiEffective = ScoringEvaluation.applyPartTotal(
                ScoringRule.hscaMultiAnswer(dec("1")), ExamScoringSheet.InputMode.PART_TOTAL, dec("10"), 7);
        ScoringRules.Scored maScored = ScoringRules.apply(multiEffective, ScoringRules.Tally.choices(2, 0, 2));
        assertThat(maScored.numerator()).isEqualByComparingTo("10");
        assertThat(maScored.divisor()).isEqualTo(7);
        assertThat(maScored.outcome()).isEqualTo(ScoringRules.Outcome.CORRECT);
    }

    @Test
    void thptqgLiteraturePreservesBlockPointsAndSplitsOnlyWhenPartTotalChanges() {
        ExamStructureDocument doc = new ExamStructureCodec(MAPPER).read("""
                {"parts":[{"id":"p1","name":"Ngữ văn","order":1,"questionCount":7,"maxPoints":10,"sections":[
                  {"id":"s1","subjectCode":"VAN","questionCount":7,"blocks":[
                    {"id":"b1","name":"Đọc hiểu","questionType":"QUESTION_SET","questionCount":5,"setCount":1,"setSize":5,"childAnswerType":"ESSAY","requiredPointsPerQuestion":0.8},
                    {"id":"b2","name":"Viết đoạn văn","questionType":"ESSAY","questionCount":1,"requiredPointsPerQuestion":2},
                    {"id":"b3","name":"Viết bài văn","questionType":"ESSAY","questionCount":1,"requiredPointsPerQuestion":4}
                  ]}
                ]}]}
                """);
        ExamScoringSheet sheet = ScoringDefaults.fromTemplate(source("THPTQG", "THPTQG_LITERATURE_2025"), doc, STANDARD);
        ScoringEvaluation.Context ctx = new ScoringEvaluation.Context("THPTQG", "STANDARD", "SUBJECT", dec("10"), sheet);

        ScoringEvaluation.Result eval = ScoringEvaluation.evaluate(doc, sheet, STANDARD, ctx);
        ScoringEvaluation.EvaluatedCell cell = eval.cells().getFirst();
        assertThat(cell.inputMode()).isEqualTo(ExamScoringSheet.InputMode.PART_TOTAL);
        assertThat(cell.partTotal()).isEqualByComparingTo("10");
        assertThat(cell.cellMax()).isEqualByComparingTo("10");
        assertThat(cell.preservesBlockPoints()).isTrue();
        assertThat(cell.blockPoints()).extracting(ScoringEvaluation.BlockPoint::pointsPerQuestion)
                .containsExactly(dec("0.8"), dec("2"), dec("4"));
        assertThat(cell.issues()).extracting(ScoringEvaluation.Issue::code)
                .doesNotContain("SCORING_TOTAL_SPLIT_INEXACT");
        assertThat(eval.checks().scaleMatched()).isTrue();
        assertThat(eval.checks().canCompleteStep3()).isTrue();

        assertThat(eval.rulesByBlock().get("b1").points()).isEqualByComparingTo("0.8");
        assertThat(eval.rulesByBlock().get("b2").points()).isEqualByComparingTo("2");
        assertThat(eval.rulesByBlock().get("b3").points()).isEqualByComparingTo("4");

        // ScoringSync.mirror giữ nguyên 0.8 / 2 / 4 khi tổng khối active đã bằng 10.
        ExamStructureDocument mirrored = ScoringSync.mirror(doc, sheet, STANDARD, ctx);
        var blocks = mirrored.parts().getFirst().sections().getFirst().blocks();
        assertThat(blocks.get(0).requiredPointsPerQuestion()).isEqualByComparingTo("0.8");
        assertThat(blocks.get(1).requiredPointsPerQuestion()).isEqualByComparingTo("2");
        assertThat(blocks.get(2).requiredPointsPerQuestion()).isEqualByComparingTo("4");

        // Người soạn đổi partTotal 10 -> 12 (khác tổng cũ) -> chia đều 12/7 cho cả 3 khối.
        ExamScoringSheet changed = sheet.withOverrides(List.of(new ExamScoringSheet.Override(
                ExamScoringSheet.OverrideScope.PART, "p1", "VAN", QuestionType.ESSAY,
                ScoringDefaults.shellForPartTotal(ScoringRule.manual(dec("1"))), null,
                ExamScoringSheet.InputMode.PART_TOTAL, dec("12"), ScoringStatus.OFFICIAL, "Đổi tổng 12")));
        ScoringEvaluation.Result eval12 = ScoringEvaluation.evaluate(doc, changed, STANDARD,
                new ScoringEvaluation.Context("THPTQG", "STANDARD", "SUBJECT", dec("12"), changed));
        assertThat(eval12.cells().getFirst().preservesBlockPoints()).isFalse();
        assertThat(eval12.rulesByBlock().get("b1").hasExactSplit()).isTrue();
        assertThat(eval12.rulesByBlock().get("b1").splitTotal()).isEqualByComparingTo("12");
        assertThat(eval12.rulesByBlock().get("b1").splitCount()).isEqualTo(7);

        ExamStructureDocument mirrored12 = ScoringSync.mirror(doc, changed, STANDARD,
                new ScoringEvaluation.Context("THPTQG", "STANDARD", "SUBJECT", dec("12"), changed));
        var blocks12 = mirrored12.parts().getFirst().sections().getFirst().blocks();
        BigDecimal expectedEach = ScoringEvaluation.splitTotal(dec("12"), 7);
        assertThat(blocks12.get(0).requiredPointsPerQuestion()).isEqualByComparingTo(expectedEach);
        assertThat(blocks12.get(1).requiredPointsPerQuestion()).isEqualByComparingTo(expectedEach);
        assertThat(blocks12.get(2).requiredPointsPerQuestion()).isEqualByComparingTo(expectedEach);
    }

    @Test
    void partTotalPreservedBlockPointsApplyPerBlockRuleToGrading() {
        ExamStructureDocument doc = new ExamStructureCodec(MAPPER).read("""
                {"parts":[{"id":"p1","name":"Phần I","order":1,"questionCount":10,"maxPoints":3.5,"sections":[
                  {"id":"s1","subjectCode":"TOAN","questionCount":10,"blocks":[
                    {"id":"b1","name":"Nhóm 1","questionType":"SINGLE_CHOICE","questionCount":4,"requiredPointsPerQuestion":0.5},
                    {"id":"b2","name":"Nhóm 2","questionType":"SINGLE_CHOICE","questionCount":6,"requiredPointsPerQuestion":0.25}
                  ]}
                ]}]}
                """);
        ExamScoringSheet sheet = new ExamScoringSheet(
                source("THPTQG", null), null,
                List.of(new ExamScoringSheet.Override(
                        ExamScoringSheet.OverrideScope.PART, "p1", "TOAN", QuestionType.SINGLE_CHOICE,
                        ScoringDefaults.shellForPartTotal(ScoringRule.fixed(dec("0.25"))), null,
                        ExamScoringSheet.InputMode.PART_TOTAL, dec("3.5"), ScoringStatus.CONVENTION, "Tổng 3,5")),
                List.of(), ScoringSettings.defaults());

        ScoringEvaluation.Result eval = ScoringEvaluation.evaluate(doc, sheet, STANDARD,
                ScoringEvaluation.Context.minimal("THPTQG"));
        assertThat(eval.cells().getFirst().preservesBlockPoints()).isTrue();
        assertThat(ScoringRules.apply(eval.rulesByBlock().get("b1"), ScoringRules.Tally.single(false, true)).earned())
                .isEqualByComparingTo("0.5");
        assertThat(ScoringRules.apply(eval.rulesByBlock().get("b2"), ScoringRules.Tally.single(false, true)).earned())
                .isEqualByComparingTo("0.25");
    }

    @Test
    void subjectPoolPartsCollapseToRequiredCountForBcaAndQda() {
        // BCA phần 3: kho 4 môn × 15 câu trắc nghiệm (60 câu trên kho), thí sinh làm 1 môn = 15 câu / 15 điểm.
        ExamStructureDocument bcaDoc = new ExamStructureCodec(MAPPER).read("""
                {"parts":[
                  {"id":"p1","order":1,"name":"Tự luận Ngữ văn","questionCount":1,"questionCountRequired":1,"maxPoints":25,
                   "sections":[{"id":"s1","subjectCode":"VAN","questionCount":1,
                     "blocks":[{"id":"b-van","questionType":"ESSAY","questionCount":1,"requiredPointsPerQuestion":25}]}]},
                  {"id":"p3","order":3,"name":"Trắc nghiệm tự chọn","questionCount":15,"questionCountRequired":15,"maxPoints":15,
                   "codeSource":{"source":"GLOBAL_LIST"},
                   "subjectPool":[
                     {"id":"s-ly","subjectCode":"LY","questionCount":15,"blocks":[{"id":"b-ly","questionType":"SINGLE_CHOICE","questionCount":15,"requiredPointsPerQuestion":1}]},
                     {"id":"s-hoa","subjectCode":"HOA","questionCount":15,"blocks":[{"id":"b-hoa","questionType":"SINGLE_CHOICE","questionCount":15,"requiredPointsPerQuestion":1}]},
                     {"id":"s-sinh","subjectCode":"SINH","questionCount":15,"blocks":[{"id":"b-sinh","questionType":"SINGLE_CHOICE","questionCount":15,"requiredPointsPerQuestion":1}]},
                     {"id":"s-dia","subjectCode":"DIA","questionCount":15,"blocks":[{"id":"b-dia","questionType":"SINGLE_CHOICE","questionCount":15,"requiredPointsPerQuestion":1}]}
                   ]}
                ]}
                """);
        ExamScoringSheet bcaSheet = ScoringDefaults.fromTemplate(
                new ExamScoringSheet.Source("BCA_FULL", "BCA", "FULL", null, null, null, null), bcaDoc, STANDARD);
        ScoringEvaluation.Result bcaEval = ScoringEvaluation.evaluate(bcaDoc, bcaSheet, STANDARD,
                ScoringEvaluation.Context.of("BCA", "STANDARD", "FULL", dec("40")));

        var bcaPart3 = bcaEval.units().get(1);
        assertThat(bcaPart3.questionCount()).isEqualTo(15);
        assertThat(bcaPart3.actualTotal()).isEqualByComparingTo("15");
        assertThat(bcaPart3.targetScale()).isEqualByComparingTo("15");
        assertThat(bcaPart3.scaleMatch()).isTrue();
        assertThat(bcaPart3.subjectCodes()).containsExactly("LY", "HOA", "SINH", "DIA");
        assertThat(bcaEval.checks().questionCountMatched()).isTrue();
        assertThat(bcaEval.checks().scaleMatched()).isTrue();
        assertThat(bcaEval.checks().canCompleteStep3()).isTrue();
        assertThat(bcaEval.pointsByBlock().get("b-ly")).isEqualByComparingTo("1");
        assertThat(bcaEval.pointsByBlock().get("b-sinh")).isEqualByComparingTo("1");

        // Ghi đè phần 3 lên 2 đ/câu → tổng 30/15, lệch thang và khóa bước 3; cả 4 khối kho đều nhận 2 đ/câu.
        ExamScoringSheet bcaOverridden = bcaSheet.withOverrides(List.of(new ExamScoringSheet.Override(
                ExamScoringSheet.OverrideScope.PART, "p3", null, QuestionType.SINGLE_CHOICE,
                ScoringRule.fixed(dec("2")), null, ExamScoringSheet.InputMode.PER_QUESTION, null,
                ScoringStatus.CONVENTION, "Thử ghi đè")));
        ScoringEvaluation.Result bcaMismatch = ScoringEvaluation.evaluate(bcaDoc, bcaOverridden, STANDARD,
                ScoringEvaluation.Context.of("BCA", "STANDARD", "FULL", dec("40")));
        assertThat(bcaMismatch.units().get(1).actualTotal()).isEqualByComparingTo("30");
        assertThat(bcaMismatch.units().get(1).scaleMatch()).isFalse();
        assertThat(bcaMismatch.checks().canCompleteStep3()).isFalse();
        assertThat(bcaMismatch.pointsByBlock().get("b-dia")).isEqualByComparingTo("2");

        // QDA phần 3: kho 6 môn (175 câu trên kho, 2 dạng SINGLE_CHOICE + SHORT_ANSWER), thí sinh làm 50 câu / 50 điểm.
        ExamStructureDocument qdaDoc = new ExamStructureCodec(MAPPER).read("""
                {"parts":[
                  {"id":"p3","order":3,"name":"Khoa học hoặc Tiếng Anh","questionCount":50,"questionCountRequired":50,"maxPoints":50,
                   "codeSource":{"source":"GLOBAL_LIST"},
                   "subjectPool":[
                     {"id":"s-ly","subjectCode":"LY","questionCount":25,"blocks":[
                       {"id":"b-ly-sc","questionType":"SINGLE_CHOICE","questionCount":24,"requiredPointsPerQuestion":1},
                       {"id":"b-ly-sa","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":1}]},
                     {"id":"s-hoa","subjectCode":"HOA","questionCount":25,"blocks":[
                       {"id":"b-hoa-sc","questionType":"SINGLE_CHOICE","questionCount":24,"requiredPointsPerQuestion":1},
                       {"id":"b-hoa-sa","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":1}]},
                     {"id":"s-sinh","subjectCode":"SINH","questionCount":25,"blocks":[
                       {"id":"b-sinh-sc","questionType":"SINGLE_CHOICE","questionCount":24,"requiredPointsPerQuestion":1},
                       {"id":"b-sinh-sa","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":1}]},
                     {"id":"s-su","subjectCode":"SU","questionCount":25,"blocks":[
                       {"id":"b-su-sc","questionType":"SINGLE_CHOICE","questionCount":25,"requiredPointsPerQuestion":1}]},
                     {"id":"s-dia","subjectCode":"DIA","questionCount":25,"blocks":[
                       {"id":"b-dia-sc","questionType":"SINGLE_CHOICE","questionCount":25,"requiredPointsPerQuestion":1}]},
                     {"id":"s-anh","subjectCode":"ANH","questionCount":50,"blocks":[
                       {"id":"b-anh-sc","questionType":"SINGLE_CHOICE","questionCount":50,"requiredPointsPerQuestion":1}]}
                   ]}
                ]}
                """);
        ExamScoringSheet qdaSheet = ScoringDefaults.fromTemplate(
                new ExamScoringSheet.Source("QDA_FULL", "QDA", "FULL", null, null, null, null), qdaDoc, STANDARD);
        ScoringEvaluation.Result qdaEval = ScoringEvaluation.evaluate(qdaDoc, qdaSheet, STANDARD,
                ScoringEvaluation.Context.of("QDA", "STANDARD", "FULL", dec("50")));

        assertThat(qdaEval.cells()).hasSize(2);
        assertThat(qdaEval.cells()).extracting(c -> c.cell().questionType())
                .containsExactly(QuestionType.SINGLE_CHOICE, QuestionType.SHORT_ANSWER);
        assertThat(qdaEval.cells()).extracting(c -> c.cell().requiredCount()).containsExactly(48, 2);
        assertThat(qdaEval.cells()).extracting(c -> c.cell().onPaperCount()).containsExactly(172, 3);
        var qdaUnit = qdaEval.units().getFirst();
        assertThat(qdaUnit.questionCount()).isEqualTo(50);
        assertThat(qdaUnit.actualTotal()).isEqualByComparingTo("50");
        assertThat(qdaUnit.targetScale()).isEqualByComparingTo("50");
        assertThat(qdaUnit.scaleMatch()).isTrue();
        assertThat(qdaUnit.subjectCodes()).containsExactly("LY", "HOA", "SINH", "SU", "DIA", "ANH");
        assertThat(qdaEval.checks().questionCountMatched()).isTrue();
        assertThat(qdaEval.checks().scaleMatched()).isTrue();
        assertThat(qdaEval.checks().canCompleteStep3()).isTrue();
        assertThat(qdaEval.pointsByBlock().get("b-anh-sc")).isEqualByComparingTo("1");
        assertThat(qdaEval.pointsByBlock().get("b-sinh-sa")).isEqualByComparingTo("1");
    }

    @Test
    void collapsedSubjectPoolPreservesPerBlockPointsWhenMatchingOneChoiceTotal() {
        // Review 2c: BCA kho 4 môn, mỗi môn 10 câu × 1đ + 5 câu × 2đ = 20đ → tổng mặc định 20 (không phải 80),
        // giữ nguyên điểm từng khối cho cả 4 môn, không báo "Lệch thang"; chỉ chia đều khi tác giả đổi tổng phần.
        ExamStructureDocument bcaDoc = new ExamStructureCodec(MAPPER).read("""
                {"parts":[
                  {"id":"p3","order":3,"name":"Trắc nghiệm tự chọn","questionCount":15,"questionCountRequired":15,"maxPoints":20,
                   "codeSource":{"source":"GLOBAL_LIST"},
                   "subjectPool":[
                     {"id":"s-ly","subjectCode":"LY","questionCount":15,"blocks":[
                       {"id":"b-ly-1","name":"Nhận biết","questionType":"SINGLE_CHOICE","questionCount":10,"requiredPointsPerQuestion":1},
                       {"id":"b-ly-2","name":"Vận dụng","questionType":"SINGLE_CHOICE","questionCount":5,"requiredPointsPerQuestion":2}]},
                     {"id":"s-hoa","subjectCode":"HOA","questionCount":15,"blocks":[
                       {"id":"b-hoa-1","name":"Nhận biết","questionType":"SINGLE_CHOICE","questionCount":10,"requiredPointsPerQuestion":1},
                       {"id":"b-hoa-2","name":"Vận dụng","questionType":"SINGLE_CHOICE","questionCount":5,"requiredPointsPerQuestion":2}]},
                     {"id":"s-sinh","subjectCode":"SINH","questionCount":15,"blocks":[
                       {"id":"b-sinh-1","name":"Nhận biết","questionType":"SINGLE_CHOICE","questionCount":10,"requiredPointsPerQuestion":1},
                       {"id":"b-sinh-2","name":"Vận dụng","questionType":"SINGLE_CHOICE","questionCount":5,"requiredPointsPerQuestion":2}]},
                     {"id":"s-dia","subjectCode":"DIA","questionCount":15,"blocks":[
                       {"id":"b-dia-1","name":"Nhận biết","questionType":"SINGLE_CHOICE","questionCount":10,"requiredPointsPerQuestion":1},
                       {"id":"b-dia-2","name":"Vận dụng","questionType":"SINGLE_CHOICE","questionCount":5,"requiredPointsPerQuestion":2}]}
                   ]}
                ]}
                """);
        ExamScoringSheet bcaSheet = ScoringDefaults.fromTemplate(
                new ExamScoringSheet.Source("BCA_FULL", "BCA", "FULL", null, null, null, null), bcaDoc, STANDARD);
        ScoringEvaluation.Result eval = ScoringEvaluation.evaluate(bcaDoc, bcaSheet, STANDARD,
                new ScoringEvaluation.Context("BCA", "STANDARD", "FULL", dec("20"), bcaSheet));

        assertThat(eval.cells()).hasSize(1);
        ScoringEvaluation.EvaluatedCell cell = eval.cells().getFirst();
        assertThat(cell.inputMode()).isEqualTo(ExamScoringSheet.InputMode.PART_TOTAL);
        assertThat(cell.partTotal()).isEqualByComparingTo("20");
        assertThat(cell.cellMax()).isEqualByComparingTo("20");
        assertThat(cell.preservesBlockPoints()).isTrue();
        assertThat(cell.blockPoints()).extracting(ScoringEvaluation.BlockPoint::questionCount)
                .containsExactly(10, 5);
        assertThat(cell.blockPoints()).extracting(ScoringEvaluation.BlockPoint::pointsPerQuestion)
                .containsExactly(dec("1"), dec("2"));
        assertThat(cell.issues()).extracting(ScoringEvaluation.Issue::code)
                .doesNotContain("SCORING_TOTAL_SPLIT_INEXACT");

        var unit = eval.units().getFirst();
        assertThat(unit.questionCount()).isEqualTo(15);
        assertThat(unit.actualTotal()).isEqualByComparingTo("20");
        assertThat(unit.targetScale()).isEqualByComparingTo("20");
        assertThat(unit.scaleMatch()).isTrue();
        assertThat(eval.checks().scaleMatched()).isTrue();
        assertThat(eval.checks().canCompleteStep3()).isTrue();
        assertThat(eval.blocking()).isFalse();

        // Mọi khối của cả 4 môn đều giữ đúng 1đ / 2đ khi chấm và khi mirror lại cấu trúc.
        for (String subj : List.of("ly", "hoa", "sinh", "dia")) {
            assertThat(eval.pointsByBlock().get("b-" + subj + "-1")).isEqualByComparingTo("1");
            assertThat(eval.pointsByBlock().get("b-" + subj + "-2")).isEqualByComparingTo("2");
            assertThat(eval.rulesByBlock().get("b-" + subj + "-1").points()).isEqualByComparingTo("1");
            assertThat(eval.rulesByBlock().get("b-" + subj + "-2").points()).isEqualByComparingTo("2");
        }
        ExamStructureDocument mirrored = ScoringSync.mirror(bcaDoc, bcaSheet, STANDARD,
                new ScoringEvaluation.Context("BCA", "STANDARD", "FULL", dec("20"), bcaSheet));
        for (var sec : mirrored.parts().getFirst().subjectPool()) {
            assertThat(sec.blocks().get(0).requiredPointsPerQuestion()).isEqualByComparingTo("1");
            assertThat(sec.blocks().get(1).requiredPointsPerQuestion()).isEqualByComparingTo("2");
        }

        // Khi tác giả đổi tổng phần 20 → 30 (khác tổng hiện tại) thì chia đều 30/15 = 2 đ/câu cho mọi khối.
        ExamScoringSheet changed = bcaSheet.withOverrides(List.of(new ExamScoringSheet.Override(
                ExamScoringSheet.OverrideScope.PART, "p3", null, QuestionType.SINGLE_CHOICE,
                ScoringDefaults.shellForPartTotal(ScoringRule.fixed(dec("1"))), null,
                ExamScoringSheet.InputMode.PART_TOTAL, dec("30"), ScoringStatus.CONVENTION, "Đổi tổng 30")));
        ScoringEvaluation.Result eval30 = ScoringEvaluation.evaluate(bcaDoc, changed, STANDARD,
                ScoringEvaluation.Context.of("BCA", "STANDARD", "FULL", dec("30")));
        assertThat(eval30.cells().getFirst().preservesBlockPoints()).isFalse();
        assertThat(eval30.pointsByBlock().get("b-ly-1")).isEqualByComparingTo("2");
        assertThat(eval30.pointsByBlock().get("b-dia-2")).isEqualByComparingTo("2");
    }

    @Test
    void mixedTypeSubjectPoolBlocksDifferentPerQuestionPointsAndIsOrderIndependent() {
        // Review 2a + 2b: QDA với thứ tự kho SU, DIA, LY, HOA, SINH, ANH (đặt môn thuần TN lên trước KHTN).
        ExamStructureDocument qdaReordered = new ExamStructureCodec(MAPPER).read("""
                {"parts":[
                  {"id":"p3","order":3,"name":"Khoa học hoặc Tiếng Anh","questionCount":50,"questionCountRequired":50,"maxPoints":50,
                   "codeSource":{"source":"GLOBAL_LIST"},
                   "subjectPool":[
                     {"id":"s-su","subjectCode":"SU","questionCount":25,"blocks":[
                       {"id":"b-su-sc","questionType":"SINGLE_CHOICE","questionCount":25,"requiredPointsPerQuestion":1}]},
                     {"id":"s-dia","subjectCode":"DIA","questionCount":25,"blocks":[
                       {"id":"b-dia-sc","questionType":"SINGLE_CHOICE","questionCount":25,"requiredPointsPerQuestion":1}]},
                     {"id":"s-ly","subjectCode":"LY","questionCount":25,"blocks":[
                       {"id":"b-ly-sc","questionType":"SINGLE_CHOICE","questionCount":24,"requiredPointsPerQuestion":1},
                       {"id":"b-ly-sa","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":1}]},
                     {"id":"s-hoa","subjectCode":"HOA","questionCount":25,"blocks":[
                       {"id":"b-hoa-sc","questionType":"SINGLE_CHOICE","questionCount":24,"requiredPointsPerQuestion":1},
                       {"id":"b-hoa-sa","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":1}]},
                     {"id":"s-sinh","subjectCode":"SINH","questionCount":25,"blocks":[
                       {"id":"b-sinh-sc","questionType":"SINGLE_CHOICE","questionCount":24,"requiredPointsPerQuestion":1},
                       {"id":"b-sinh-sa","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":1}]},
                     {"id":"s-anh","subjectCode":"ANH","questionCount":50,"blocks":[
                       {"id":"b-anh-sc","questionType":"SINGLE_CHOICE","questionCount":50,"requiredPointsPerQuestion":1}]}
                   ]}
                ]}
                """);

        // 1. Mặc định đồng nhất 1 đ/câu: không chặn, số câu theo dạng vẫn ổn định 48 TN / 2 TLN dù SU, DIA đứng đầu.
        ExamScoringSheet defaultSheet = ScoringDefaults.fromTemplate(
                new ExamScoringSheet.Source("QDA_FULL", "QDA", "FULL", null, null, null, null),
                qdaReordered, STANDARD);
        ScoringEvaluation.Result uniformEval = ScoringEvaluation.evaluate(qdaReordered, defaultSheet, STANDARD,
                ScoringEvaluation.Context.of("QDA", "STANDARD", "FULL", dec("50")));
        assertThat(uniformEval.cells()).extracting(c -> c.cell().questionType())
                .containsExactly(QuestionType.SINGLE_CHOICE, QuestionType.SHORT_ANSWER);
        assertThat(uniformEval.cells()).extracting(c -> c.cell().requiredCount()).containsExactly(48, 2);
        assertThat(uniformEval.cells()).extracting(c -> c.cell().onPaperCount()).containsExactly(172, 3);
        assertThat(uniformEval.checks().scaleMatched()).isTrue();
        assertThat(uniformEval.checks().canCompleteStep3()).isTrue();
        assertThat(uniformEval.blocking()).isFalse();
        assertThat(uniformEval.allIssues()).extracting(ScoringEvaluation.Issue::code)
                .doesNotContain(ScoringEvaluation.ISSUE_POOL_TYPE_POINTS_MISMATCH);

        // 2. Đặt điểm/câu lệch giữa TN (tổng 46 → 46/48 đ/câu) và TLN (tổng 4 → 2 đ/câu):
        // dù tổng 46 + 4 = 50 khớp thang nhưng KHXH/ANH chỉ đạt 50×46/48 = 47,92 → PHẢI chặn bước 3!
        ExamScoringSheet splitMismatchSheet = defaultSheet.withOverrides(List.of(
                new ExamScoringSheet.Override(ExamScoringSheet.OverrideScope.PART, "p3", null,
                        QuestionType.SINGLE_CHOICE, ScoringDefaults.shellForPartTotal(ScoringRule.fixed(dec("1"))),
                        null, ExamScoringSheet.InputMode.PART_TOTAL, dec("46"), ScoringStatus.CONVENTION, "TN 46đ"),
                new ExamScoringSheet.Override(ExamScoringSheet.OverrideScope.PART, "p3", null,
                        QuestionType.SHORT_ANSWER, ScoringDefaults.shellForPartTotal(ScoringRule.fixed(dec("1"))),
                        null, ExamScoringSheet.InputMode.PART_TOTAL, dec("4"), ScoringStatus.CONVENTION, "TLN 4đ")));
        ScoringEvaluation.Result splitBlocked = ScoringEvaluation.evaluate(qdaReordered, splitMismatchSheet, STANDARD,
                ScoringEvaluation.Context.of("QDA", "STANDARD", "FULL", dec("50")));
        assertThat(splitBlocked.units().getFirst().actualTotal()).isEqualByComparingTo("50");
        assertThat(splitBlocked.checks().scaleMatched()).isTrue();
        assertThat(splitBlocked.checks().canCompleteStep3()).isFalse();
        assertThat(splitBlocked.blocking()).isTrue();
        assertThat(splitBlocked.allIssues()).extracting(ScoringEvaluation.Issue::code)
                .contains(ScoringEvaluation.ISSUE_POOL_TYPE_POINTS_MISMATCH);

        // 3. Đặt điểm/câu theo PER_QUESTION khác nhau (TN 1đ, TLN 2đ): cũng chặn bước 3.
        ExamScoringSheet perQuestionMismatch = defaultSheet.withOverrides(List.of(
                new ExamScoringSheet.Override(ExamScoringSheet.OverrideScope.PART, "p3", null,
                        QuestionType.SHORT_ANSWER, ScoringRule.fixed(dec("2")), null,
                        ExamScoringSheet.InputMode.PER_QUESTION, null, ScoringStatus.CONVENTION, "TLN 2đ")));
        ScoringEvaluation.Result perQBlocked = ScoringEvaluation.evaluate(qdaReordered, perQuestionMismatch, STANDARD,
                ScoringEvaluation.Context.of("QDA", "STANDARD", "FULL", dec("52")));
        assertThat(perQBlocked.checks().canCompleteStep3()).isFalse();
        assertThat(perQBlocked.blocking()).isTrue();
        assertThat(perQBlocked.allIssues()).extracting(ScoringEvaluation.Issue::code)
                .contains(ScoringEvaluation.ISSUE_POOL_TYPE_POINTS_MISMATCH);

        // 4. Kho trộn dạng mà mọi tổ hợp môn hợp lệ có CÙNG cơ cấu dạng câu (cả 3 môn đều 24 TN + 1 TLN = 25 câu, làm 50):
        // đặt TN 1đ và TLN 2đ thì mọi lựa chọn đều 52đ → KHÔNG chặn.
        ExamStructureDocument uniformCompPool = new ExamStructureCodec(MAPPER).read("""
                {"parts":[
                  {"id":"p3","order":3,"name":"Khoa học đồng cơ cấu","questionCount":50,"questionCountRequired":50,"maxPoints":52,
                   "codeSource":{"source":"GLOBAL_LIST"},
                   "subjectPool":[
                     {"id":"s-ly","subjectCode":"LY","questionCount":25,"blocks":[
                       {"id":"b-ly-sc","questionType":"SINGLE_CHOICE","questionCount":24,"requiredPointsPerQuestion":1},
                       {"id":"b-ly-sa","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":2}]},
                     {"id":"s-hoa","subjectCode":"HOA","questionCount":25,"blocks":[
                       {"id":"b-hoa-sc","questionType":"SINGLE_CHOICE","questionCount":24,"requiredPointsPerQuestion":1},
                       {"id":"b-hoa-sa","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":2}]},
                     {"id":"s-sinh","subjectCode":"SINH","questionCount":25,"blocks":[
                       {"id":"b-sinh-sc","questionType":"SINGLE_CHOICE","questionCount":24,"requiredPointsPerQuestion":1},
                       {"id":"b-sinh-sa","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":2}]}
                   ]}
                ]}
                """);
        ExamScoringSheet uniformCompSheet = ScoringDefaults.fromTemplate(
                new ExamScoringSheet.Source("QDA_CUSTOM", "QDA", "FULL", null, null, null, null),
                uniformCompPool, STANDARD);
        ScoringEvaluation.Result uniformCompEval = ScoringEvaluation.evaluate(uniformCompPool, uniformCompSheet,
                STANDARD, ScoringEvaluation.Context.of("QDA", "STANDARD", "FULL", dec("52")));
        assertThat(uniformCompEval.checks().canCompleteStep3()).isTrue();
        assertThat(uniformCompEval.blocking()).isFalse();
        assertThat(uniformCompEval.allIssues()).extracting(ScoringEvaluation.Issue::code)
                .doesNotContain(ScoringEvaluation.ISSUE_POOL_TYPE_POINTS_MISMATCH);
    }

    @Test
    void collapsedSubjectPoolMergesOmittedBlocksAndClearsConflictingUnits() {
        // Review mục 3: gộp đủ onPaperCount/blockIds cho các ô bị bỏ cùng dạng và trả unitsPerQuestion=null khi số ý
        // giữa các môn trong kho khác nhau (4 ý vs 3 ý), không ép bậc thang 4 ý theo môn đầu tiên.
        ExamStructureDocument poolDoc = new ExamStructureCodec(MAPPER).read("""
                {"parts":[
                  {"id":"p3","order":3,"name":"Kho tự chọn","questionCount":4,"questionCountRequired":4,"maxPoints":4,
                   "subjectPool":[
                     {"id":"s-1","subjectCode":"LY","questionCount":4,"blocks":[
                       {"id":"b-1-tf","questionType":"TRUE_FALSE","questionCount":4,"itemShape":{"statements":4},"requiredPointsPerQuestion":1},
                       {"id":"b-1-es","questionType":"ESSAY","questionCount":1,"omitted":true}]},
                     {"id":"s-2","subjectCode":"HOA","questionCount":4,"blocks":[
                       {"id":"b-2-tf","questionType":"TRUE_FALSE","questionCount":4,"itemShape":{"statements":3},"requiredPointsPerQuestion":1},
                       {"id":"b-2-es","questionType":"ESSAY","questionCount":2,"omitted":true}]}
                   ]}
                ]}
                """);
        List<ScoringPositions.Cell> cells = ScoringPositions.cells(poolDoc);
        assertThat(cells).hasSize(2);
        ScoringPositions.Cell tfCell = cells.stream()
                .filter(c -> c.questionType() == QuestionType.TRUE_FALSE).findFirst().orElseThrow();
        assertThat(tfCell.unitsPerQuestion()).isNull();
        assertThat(tfCell.requiredCount()).isEqualTo(4);
        assertThat(tfCell.onPaperCount()).isEqualTo(8);

        ScoringPositions.Cell essayCell = cells.stream()
                .filter(c -> c.questionType() == QuestionType.ESSAY).findFirst().orElseThrow();
        assertThat(essayCell.omitted()).isTrue();
        assertThat(essayCell.onPaperCount()).isEqualTo(3);
        assertThat(essayCell.blockIds()).containsExactlyInAnyOrder("b-1-es", "b-2-es");
    }

    @Test
    void hsaScienceChoiceOptionWithMultipleTypesAndBcaOptionBranchesScoreByOneBranchOnly() {
        // 1. HSA phần 3 dùng options (không dùng subjectPool): nhánh Khoa học (SUBJECT_CHOICE, chọn 3/5 môn = 17+17+16=50,
        // gồm cả SINGLE_CHOICE và SHORT_ANSWER) vs nhánh Tiếng Anh (50 SINGLE_CHOICE) → tổng 50/50, không cộng thành 85/50!
        ExamStructureDocument hsaDoc = new ExamStructureCodec(MAPPER).read("""
                {"parts":[
                  {"id":"p3","order":3,"name":"Khoa học hoặc Tiếng Anh","questionCount":50,"questionCountRequired":50,"maxPoints":50,
                   "participation":{"mode":"CHOICE","choose":1},
                   "options":[
                     {"id":"opt-sci","kind":"SUBJECT_CHOICE","code":"SCIENCE","name":"Khoa học","chooseSubjects":3,"countsByPick":[17,17,16],
                      "sections":[
                        {"id":"s-ly","subjectCode":"LY","questionCount":17,"blocks":[
                          {"id":"b-ly-sc","questionType":"SINGLE_CHOICE","questionCount":16,"requiredPointsPerQuestion":1},
                          {"id":"b-ly-sa","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":1}]},
                        {"id":"s-hoa","subjectCode":"HOA","questionCount":17,"blocks":[
                          {"id":"b-hoa-sc","questionType":"SINGLE_CHOICE","questionCount":16,"requiredPointsPerQuestion":1},
                          {"id":"b-hoa-sa","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":1}]},
                        {"id":"s-sinh","subjectCode":"SINH","questionCount":17,"blocks":[
                          {"id":"b-sinh-sc","questionType":"SINGLE_CHOICE","questionCount":16,"requiredPointsPerQuestion":1},
                          {"id":"b-sinh-sa","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":1}]},
                        {"id":"s-su","subjectCode":"SU","questionCount":17,"blocks":[
                          {"id":"b-su-sc","questionType":"SINGLE_CHOICE","questionCount":17,"requiredPointsPerQuestion":1}]},
                        {"id":"s-dia","subjectCode":"DIA","questionCount":17,"blocks":[
                          {"id":"b-dia-sc","questionType":"SINGLE_CHOICE","questionCount":17,"requiredPointsPerQuestion":1}]}
                      ]},
                     {"id":"opt-en","kind":"SUBJECT","code":"ANH","name":"Tiếng Anh",
                      "sections":[
                        {"id":"s-anh","subjectCode":"ANH","questionCount":50,"blocks":[
                          {"id":"b-anh-sc","questionType":"SINGLE_CHOICE","questionCount":50,"requiredPointsPerQuestion":1}]}
                      ]}
                   ]}
                ]}
                """);
        ExamScoringSheet hsaSheet = ScoringDefaults.fromTemplate(
                new ExamScoringSheet.Source("HSA_FULL", "HSA", "FULL", null, null, null, null), hsaDoc, STANDARD);
        ScoringEvaluation.Result hsaEval = ScoringEvaluation.evaluate(hsaDoc, hsaSheet, STANDARD,
                ScoringEvaluation.Context.of("HSA", "STANDARD", "FULL", dec("50")));

        var hsaUnit = hsaEval.units().getFirst();
        assertThat(hsaUnit.questionCount()).isEqualTo(50);
        assertThat(hsaUnit.actualTotal()).isEqualByComparingTo("50");
        assertThat(hsaUnit.targetScale()).isEqualByComparingTo("50");
        assertThat(hsaUnit.scaleMatch()).isTrue();
        assertThat(hsaUnit.subjectCodes()).contains("LY", "HOA", "SINH", "SU", "DIA", "ANH");
        assertThat(hsaEval.checks().questionCountMatched()).isTrue();
        assertThat(hsaEval.checks().scaleMatched()).isTrue();
        assertThat(hsaEval.checks().canCompleteStep3()).isTrue();
        assertThat(hsaEval.pointsByBlock().get("b-ly-sa")).isEqualByComparingTo("1");
        assertThat(hsaEval.pointsByBlock().get("b-anh-sc")).isEqualByComparingTo("1");

        // 2. BCA phần tự chọn dạng options (không dùng subjectPool): 4 nhánh CA1..CA4 mỗi nhánh 15 câu → tổng 15/15 (không 60/15).
        ExamStructureDocument bcaOptionsDoc = new ExamStructureCodec(MAPPER).read("""
                {"parts":[
                  {"id":"p3","order":3,"name":"Trắc nghiệm tự chọn","questionCount":15,"questionCountRequired":15,"maxPoints":15,
                   "participation":{"mode":"CHOICE","choose":1},
                   "options":[
                     {"id":"o-ca1","kind":"COMBINATION","code":"CA1","name":"CA1","sections":[{"id":"s-ly","subjectCode":"LY","questionCount":15,"blocks":[{"id":"b-ly","questionType":"SINGLE_CHOICE","questionCount":15,"requiredPointsPerQuestion":1}]}]},
                     {"id":"o-ca2","kind":"COMBINATION","code":"CA2","name":"CA2","sections":[{"id":"s-hoa","subjectCode":"HOA","questionCount":15,"blocks":[{"id":"b-hoa","questionType":"SINGLE_CHOICE","questionCount":15,"requiredPointsPerQuestion":1}]}]},
                     {"id":"o-ca3","kind":"COMBINATION","code":"CA3","name":"CA3","sections":[{"id":"s-sinh","subjectCode":"SINH","questionCount":15,"blocks":[{"id":"b-sinh","questionType":"SINGLE_CHOICE","questionCount":15,"requiredPointsPerQuestion":1}]}]},
                     {"id":"o-ca4","kind":"COMBINATION","code":"CA4","name":"CA4","sections":[{"id":"s-dia","subjectCode":"DIA","questionCount":15,"blocks":[{"id":"b-dia","questionType":"SINGLE_CHOICE","questionCount":15,"requiredPointsPerQuestion":1}]}]}
                   ]}
                ]}
                """);
        ExamScoringSheet bcaOptSheet = ScoringDefaults.fromTemplate(
                new ExamScoringSheet.Source("BCA_FULL", "BCA", "FULL", null, null, null, null), bcaOptionsDoc, STANDARD);
        ScoringEvaluation.Result bcaOptEval = ScoringEvaluation.evaluate(bcaOptionsDoc, bcaOptSheet, STANDARD,
                ScoringEvaluation.Context.of("BCA", "STANDARD", "FULL", dec("15")));
        var bcaOptUnit = bcaOptEval.units().getFirst();
        assertThat(bcaOptUnit.questionCount()).isEqualTo(15);
        assertThat(bcaOptUnit.actualTotal()).isEqualByComparingTo("15");
        assertThat(bcaOptUnit.targetScale()).isEqualByComparingTo("15");
        assertThat(bcaOptUnit.scaleMatch()).isTrue();
        assertThat(bcaOptEval.checks().scaleMatched()).isTrue();
        assertThat(bcaOptEval.checks().canCompleteStep3()).isTrue();
    }

    @Test
    void partTotalPreservedBlocksUseMaxBlockPointsForMultiAnswerPenaltyCap() throws Exception {
        // Phần có 2 nhóm MULTIPLE_CHOICE khác điểm (2×1đ + 2×3đ = 8đ), PART_TOTAL = 8 giữ điểm từng nhóm:
        // trần wrongPenalty hiệu lực phải là max(1, 3) = 3 (không phải 8/4 = 2).
        ExamStructureDocument doc = new ExamStructureCodec(MAPPER).read("""
                {"parts":[
                  {"id":"p1","order":1,"name":"Phần I","questionCount":4,"maxPoints":8,
                   "sections":[
                     {"id":"s1","subjectCode":"TOAN","questionCount":4,"blocks":[
                       {"id":"b1","name":"Nhóm dễ","questionType":"MULTIPLE_CHOICE","questionCount":2,"requiredPointsPerQuestion":1},
                       {"id":"b2","name":"Nhóm khó","questionType":"MULTIPLE_CHOICE","questionCount":2,"requiredPointsPerQuestion":3}
                     ]}
                   ]}
                ]}
                """);
        ScoringRule.MultiAnswerConfig ma25 = new ScoringRule.MultiAnswerConfig(
                Map.of(2, List.of(dec("0.5"), dec("1"))),
                ScoringRule.WrongSelectionPolicy.DEDUCT_PER_WRONG,
                dec("2.5"));
        ScoringRule baseRule25 = new ScoringRule(ScoringMode.MULTI_ANSWER, dec("1"), null, null, ma25, null, dec("0"), null);

        Map<String, ScoringPositions.Position> posByBlock = new java.util.LinkedHashMap<>();
        ScoringPositions.of(doc).forEach(p -> posByBlock.put(p.blockId(), p));
        ScoringPositions.Cell cell = ScoringPositions.cells(doc).getFirst();
        assertThat(ScoringEvaluation.partTotalMaxPerQuestion(cell, posByBlock, baseRule25, dec("8")))
                .isEqualByComparingTo("3");
        // Đổi tổng phần sang 10 (không khớp 2×1 + 2×3 = 8) → chia đều 10/4 = 2.5.
        assertThat(ScoringEvaluation.partTotalMaxPerQuestion(cell, posByBlock, baseRule25, dec("10")))
                .isEqualByComparingTo("2.5");

        ExamScoringSheet sheet25 = new ExamScoringSheet(
                new ExamScoringSheet.Source("CUSTOM", "HSCA", "SUBJECT", null, "TOAN", null, null),
                null,
                List.of(new ExamScoringSheet.Override(
                        ExamScoringSheet.OverrideScope.PART, "p1", "TOAN", QuestionType.MULTIPLE_CHOICE,
                        baseRule25, null, ExamScoringSheet.InputMode.PART_TOTAL, dec("8"),
                        ScoringStatus.CONVENTION, "Giữ điểm từng nhóm")),
                List.of(), null);
        ScoringEvaluation.Result eval25 = ScoringEvaluation.evaluate(doc, sheet25, STANDARD,
                ScoringEvaluation.Context.of("HSCA", "STANDARD", "SUBJECT", dec("8")));
        assertThat(eval25.cells().getFirst().preservesBlockPoints()).isTrue();
        assertThat(eval25.cells().getFirst().issues()).extracting(ScoringEvaluation.Issue::code)
                .doesNotContain("SCORING_MULTI_PENALTY_EXCEEDS_MAX");

        ScoringRule.MultiAnswerConfig ma35 = new ScoringRule.MultiAnswerConfig(
                Map.of(2, List.of(dec("0.5"), dec("1"))),
                ScoringRule.WrongSelectionPolicy.DEDUCT_PER_WRONG,
                dec("3.5"));
        ScoringRule baseRule35 = new ScoringRule(ScoringMode.MULTI_ANSWER, dec("1"), null, null, ma35, null, dec("0"), null);
        ExamScoringSheet sheet35 = sheet25.withOverrides(List.of(new ExamScoringSheet.Override(
                ExamScoringSheet.OverrideScope.PART, "p1", "TOAN", QuestionType.MULTIPLE_CHOICE,
                baseRule35, null, ExamScoringSheet.InputMode.PART_TOTAL, dec("8"),
                ScoringStatus.CONVENTION, "Vượt trần 3đ")));
        ScoringEvaluation.Result eval35 = ScoringEvaluation.evaluate(doc, sheet35, STANDARD,
                ScoringEvaluation.Context.of("HSCA", "STANDARD", "SUBJECT", dec("8")));
        assertThat(eval35.cells().getFirst().issues()).extracting(ScoringEvaluation.Issue::code)
                .contains("SCORING_MULTI_PENALTY_EXCEEDS_MAX");

        // Deserializer: chuỗi wrongPolicy lạ (vd. IGNORE từ client cũ) ném InvalidFormatException kèm đường dẫn trường.
        assertThatThrownBy(() -> MAPPER.readValue(
                "{\"mode\":\"MULTI_ANSWER\",\"points\":1,\"multiAnswer\":{\"wrongPolicy\":\"IGNORE\"}}",
                ScoringRule.class))
                .isInstanceOf(com.fasterxml.jackson.databind.exc.InvalidFormatException.class)
                .satisfies(ex -> {
                    var ife = (com.fasterxml.jackson.databind.exc.InvalidFormatException) ex;
                    assertThat(ife.getPath()).extracting(com.fasterxml.jackson.databind.JsonMappingException.Reference::getFieldName)
                            .containsExactly("multiAnswer", "wrongPolicy");
                });
    }
}
