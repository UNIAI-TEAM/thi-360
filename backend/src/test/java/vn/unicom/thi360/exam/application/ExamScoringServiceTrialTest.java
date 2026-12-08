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
                ScoringRule.whole(new BigDecimal("10.00")), ScoringRules.Tally.single(false, true));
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
}
