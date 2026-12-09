package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.spi.ScoringRule;
import vn.unicom.thi360.exam.spi.ScoringRules;
import vn.unicom.thi360.exam.spi.ScoringSettings;

/**
 * UNI-3077: chấm thử cộng phân số chính xác như chấm thật (1/3 + 1/3 + 1/3 = 1, không lệch 0,9999999999) và không
 * trả số ở dạng khoa học (1E+1).
 */
class ExamScoringServiceTrialTest {

    @Test
    void trialSumAddsRepeatingFractionsExactlyAndMatchesBand() {
        ScoringRule perThird = ScoringRule.perUnit(BigDecimal.ONE, null);
        BigInteger num = BigInteger.ZERO;
        BigInteger den = BigInteger.ONE;
        for (int i = 0; i < 3; i++) {
            ScoringRules.Scored scored = ScoringRules.apply(perThird, ScoringRules.Tally.units(3, 1, false));
            assertThat(scored.earned()).isEqualTo(new BigDecimal("0.3333333333"));
            BigInteger[] added = ExamScoringService.addFraction(num, den, scored.numerator(), scored.divisor());
            num = added[0];
            den = added[1];
        }
        BigDecimal total = ExamScoringService.fractionToDecimal(num, den);
        assertThat(total).isEqualTo(BigDecimal.ONE);
        assertThat(total.toString()).isEqualTo("1");

        ScoringSettings settings = new ScoringSettings(List.of(
                new ScoringSettings.Band(BigDecimal.ONE, BigDecimal.TEN, "Đạt")));
        assertThat(settings.bandOf(total)).isEqualTo("Đạt");
    }

    @Test
    void plainDecimalAvoidsScientificNotationForMultiplesOfTen() {
        ScoringRules.Scored ten = ScoringRules.apply(
                ScoringRule.fixed(new BigDecimal("10.00")), ScoringRules.Tally.single(false, true));
        assertThat(ten.earned().toString()).isEqualTo("10");

        BigInteger[] sum = ExamScoringService.addFraction(BigInteger.ZERO, BigInteger.ONE, new BigDecimal("10.00"), 1);
        BigDecimal total = ExamScoringService.fractionToDecimal(sum[0], sum[1]);
        assertThat(total.toString()).isEqualTo("10");

        BigInteger[] oneThird = ExamScoringService.addFraction(BigInteger.ZERO, BigInteger.ONE, BigDecimal.ONE, 3);
        assertThat(ExamScoringService.fractionToDecimal(oneThird[0], oneThird[1]))
                .isEqualTo(new BigDecimal("0.3333333333"));

        BigInteger[] threeEighths = ExamScoringService.addFraction(
                BigInteger.ZERO, BigInteger.ONE, new BigDecimal("0.125"), 1);
        threeEighths = ExamScoringService.addFraction(threeEighths[0], threeEighths[1], new BigDecimal("0.25"), 1);
        assertThat(ExamScoringService.fractionToDecimal(threeEighths[0], threeEighths[1]))
                .isEqualTo(new BigDecimal("0.375"));
    }

    @Test
    void trialSumForPartTotalTenOverSevenReachesExactTen() {
        ScoringRule base = ScoringRule.fixed(BigDecimal.ONE);
        ScoringRule partTotalRule = new ScoringRule(base.mode(),
                vn.unicom.thi360.exam.domain.scoring.ScoringEvaluation.splitTotal(BigDecimal.TEN, 7),
                null, null, null, BigDecimal.ZERO, BigDecimal.ZERO, null, BigDecimal.TEN, 7);

        BigInteger num = BigInteger.ZERO;
        BigInteger den = BigInteger.ONE;
        BigInteger maxNum = BigInteger.ZERO;
        BigInteger maxDen = BigInteger.ONE;
        for (int i = 0; i < 7; i++) {
            ScoringRules.Scored scored = ScoringRules.apply(partTotalRule, ScoringRules.Tally.single(false, true));
            BigInteger[] added = ExamScoringService.addFraction(num, den, scored.numerator(), scored.divisor());
            num = added[0];
            den = added[1];
            BigInteger[] addedMax = ExamScoringService.addFraction(
                    maxNum, maxDen, partTotalRule.splitTotal(), partTotalRule.splitCount());
            maxNum = addedMax[0];
            maxDen = addedMax[1];
        }
        BigDecimal total = ExamScoringService.fractionToDecimal(num, den);
        BigDecimal max = ExamScoringService.fractionToDecimal(maxNum, maxDen);
        assertThat(total).isEqualTo(BigDecimal.TEN);
        assertThat(total.toString()).isEqualTo("10");
        assertThat(max).isEqualTo(BigDecimal.TEN);

        ScoringSettings settings = new ScoringSettings(List.of(
                new ScoringSettings.Band(new BigDecimal("9"), BigDecimal.TEN, "Xuất sắc")));
        assertThat(settings.bandOf(total)).isEqualTo("Xuất sắc");
    }

    @Test
    void thptqgLiteraturePartTotalHasNoPointsMismatchInCheckRules() {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var doc = new vn.unicom.thi360.exam.domain.ExamStructureCodec(mapper).read("""
                {"parts":[{"id":"p1","name":"Ngữ văn","order":1,"questionCount":7,"maxPoints":10,"sections":[
                  {"id":"s1","subjectCode":"VAN","questionCount":7,"blocks":[
                    {"id":"b1","name":"Đọc hiểu","questionType":"QUESTION_SET","questionCount":5,"setCount":1,"setSize":5,"childAnswerType":"ESSAY","requiredPointsPerQuestion":0.8},
                    {"id":"b2","name":"Đoạn văn","questionType":"ESSAY","questionCount":1,"requiredPointsPerQuestion":2},
                    {"id":"b3","name":"Bài văn","questionType":"ESSAY","questionCount":1,"requiredPointsPerQuestion":4}
                  ]}
                ]}]}
                """);
        var catalog = vn.unicom.thi360.exam.domain.scoring.ScoringCatalog.standard();
        var source = new vn.unicom.thi360.exam.domain.scoring.ExamScoringSheet.Source(
                "THPTQG", "THPTQG_LITERATURE_2025", null, null, null, null, null);
        var sheet = vn.unicom.thi360.exam.domain.scoring.ScoringDefaults.fromTemplate(source, doc, catalog);
        var ctx = new vn.unicom.thi360.exam.domain.scoring.ScoringEvaluation.Context(
                "THPTQG", "STANDARD", "SUBJECT", BigDecimal.TEN, sheet);
        var eval = vn.unicom.thi360.exam.domain.scoring.ScoringEvaluation.evaluate(doc, sheet, catalog, ctx);
        var mirrored = vn.unicom.thi360.exam.domain.scoring.ScoringSync.mirror(doc, sheet, catalog, ctx);

        var exam = new vn.unicom.thi360.exam.domain.Exam(
                java.util.UUID.randomUUID(), "LIT-CHECK", "Ngữ văn 2025", null, "SUBJECT", "SHARED",
                120, BigDecimal.TEN, "RAW", java.time.Instant.now(), java.util.UUID.randomUUID());
        exam.applyStructureSummary(7, true, false, 0);
        var path = new vn.unicom.thi360.exam.domain.solver.SolvePath(
                0L,
                List.of(),
                List.of(new vn.unicom.thi360.exam.domain.solver.SectionOnPath("VAN", "s1", 7, null, List.of())),
                List.of(),
                List.of());
        var pathResult = new vn.unicom.thi360.exam.domain.solver.PathResult(
                path, vn.unicom.thi360.exam.domain.solver.SolveStatus.VALID, null, null, null,
                List.of(), List.of(), null);

        var rulesWithExact = new ExamCheckRules(mapper, exam, mirrored, java.util.Map.of(), java.util.Map.of(),
                ExamCheckRules.TemplateFacts.NONE, "THPTQG", null, eval.rulesByBlock());
        var rulesFallback = new ExamCheckRules(mapper, exam, mirrored, java.util.Map.of(), java.util.Map.of(),
                ExamCheckRules.TemplateFacts.NONE, "THPTQG", null);

        for (var checker : List.of(rulesWithExact, rulesFallback)) {
            List<String> codes = checker.path(pathResult).stream()
                    .map(node -> node.path("code").asText()).toList();
            assertThat(codes).doesNotContain("PART_POINTS_MISMATCH", "POINTS_TOTAL_MISMATCH");
        }
    }
}
