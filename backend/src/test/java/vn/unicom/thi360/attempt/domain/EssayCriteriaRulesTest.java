package vn.unicom.thi360.attempt.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.domain.grading.EssayCriteriaRules;
import vn.unicom.thi360.attempt.domain.grading.EssayCriteriaRules.CriterionScore;
import vn.unicom.thi360.attempt.domain.grading.RubricScale;
import vn.unicom.thi360.attempt.domain.grading.RubricScale.Scale;
import vn.unicom.thi360.attempt.domain.grading.RubricScale.Weight;

class EssayCriteriaRulesTest {

    private static final List<String> THREE_IDS = List.of("c1", "c2", "c3");
    private static final Scale TEN_EQUAL_THREE = RubricScale.of(
            new BigDecimal("10"),
            List.of(new Weight(BigDecimal.ONE), new Weight(BigDecimal.ONE), new Weight(BigDecimal.ONE)));

    private static final List<String> TWO_IDS = List.of("c1", "c2");
    private static final Scale EIGHTH_ONE_TWO = RubricScale.of(
            new BigDecimal("0.125"),
            List.of(new Weight(BigDecimal.ONE), new Weight(new BigDecimal("2"))));

    private static CriterionScore score(String id, String points) {
        return new CriterionScore(id, points == null ? null : new BigDecimal(points));
    }

    @Test
    void acceptsValidFullAndPartialScoresOnHundredthUnit() {
        Optional<String> full = EssayCriteriaRules.checkFinal(
                List.of(score("c1", "3.34"), score("c2", "3.33"), score("c3", "3.33")),
                new BigDecimal("10"),
                TEN_EQUAL_THREE,
                THREE_IDS);
        assertTrue(full.isEmpty());

        // Kiểm bội theo giá trị: 3.3400 và 10.0000 hợp lệ với đơn vị 0,01; không phụ thuộc thứ tự danh sách điểm.
        Optional<String> trailingZerosReordered = EssayCriteriaRules.checkFinal(
                List.of(score("c3", "3.3300"), score("c1", "3.3400"), score("c2", "3.3300")),
                new BigDecimal("10.0000"),
                TEN_EQUAL_THREE,
                THREE_IDS);
        assertTrue(trailingZerosReordered.isEmpty());
    }

    @Test
    void rejectsCriterionExceedingScaledMax() {
        Optional<String> result = EssayCriteriaRules.checkFinal(
                List.of(score("c1", "3.35"), score("c2", "3.33"), score("c3", "3.32")),
                new BigDecimal("10"),
                TEN_EQUAL_THREE,
                THREE_IDS);
        assertEquals(Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_INVALID), result);

        // Vượt trần ở c2 (3.337 > 3.33) đồng thời sai bước 0,01.
        assertEquals(
                Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_INVALID),
                EssayCriteriaRules.checkFinal(
                        List.of(score("c1", "3.333"), score("c2", "3.337"), score("c3", "3.33")),
                        new BigDecimal("10"),
                        TEN_EQUAL_THREE,
                        THREE_IDS));
    }

    @Test
    void rejectsCriterionNotMultipleOfHundredthUnit() {
        // Mọi điểm đều nằm trong trần [3.34, 3.33, 3.33], đúng tổng 9.99 (bội 0,01); chỉ vi phạm bước 0,01.
        Optional<String> result = EssayCriteriaRules.checkFinal(
                List.of(score("c1", "3.333"), score("c2", "3.33"), score("c3", "3.327")),
                new BigDecimal("9.99"),
                TEN_EQUAL_THREE,
                THREE_IDS);
        assertEquals(Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_INVALID), result);
    }

    @Test
    void rejectsNegativeCriterionScore() {
        Optional<String> result = EssayCriteriaRules.checkFinal(
                List.of(score("c1", "-0.01"), score("c2", "3.33"), score("c3", "3.33")),
                new BigDecimal("6.65"),
                TEN_EQUAL_THREE,
                THREE_IDS);
        assertEquals(Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_INVALID), result);
    }

    @Test
    void rejectsSumMismatchAgainstQuestionPoints() {
        Optional<String> result = EssayCriteriaRules.checkFinal(
                List.of(score("c1", "3.34"), score("c2", "3.33"), score("c3", "3.33")),
                new BigDecimal("9"),
                TEN_EQUAL_THREE,
                THREE_IDS);
        assertEquals(Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_SUM_MISMATCH), result);
    }

    @Test
    void rejectsMissingExtraDuplicateOrBlankIds() {
        assertEquals(
                Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_INVALID),
                EssayCriteriaRules.checkFinal(
                        List.of(score("c1", "3.34"), score("c2", "3.33")),
                        new BigDecimal("6.67"),
                        TEN_EQUAL_THREE,
                        THREE_IDS));

        assertEquals(
                Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_INVALID),
                EssayCriteriaRules.checkFinal(
                        List.of(score("c1", "3.34"), score("c2", "3.33"), score("c3", "3.33"), score("c4", "0")),
                        new BigDecimal("10"),
                        TEN_EQUAL_THREE,
                        THREE_IDS));

        assertEquals(
                Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_INVALID),
                EssayCriteriaRules.checkFinal(
                        List.of(score("c1", "3.34"), score("c1", "3.33"), score("c3", "3.33")),
                        new BigDecimal("10"),
                        TEN_EQUAL_THREE,
                        THREE_IDS));

        assertEquals(
                Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_INVALID),
                EssayCriteriaRules.checkFinal(List.of(), BigDecimal.ZERO, TEN_EQUAL_THREE, THREE_IDS));

        assertEquals(
                Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_INVALID),
                EssayCriteriaRules.checkFinal(
                        List.of(score("c1", null), score("c2", "3.33"), score("c3", "3.33")),
                        new BigDecimal("6.66"),
                        TEN_EQUAL_THREE,
                        THREE_IDS));
    }

    @Test
    void enforcesTenThousandthUnitValidAndCapOverflow() {
        assertTrue(EssayCriteriaRules.checkFinal(
                        List.of(score("c1", "0.0417"), score("c2", "0.0833")),
                        new BigDecimal("0.125"),
                        EIGHTH_ONE_TWO,
                        TWO_IDS)
                .isEmpty());

        // Vượt trần (0.04175 > 0.0417 hoặc 0.08335 > 0.0833) đồng thời sai bước 0,0001.
        assertEquals(
                Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_INVALID),
                EssayCriteriaRules.checkFinal(
                        List.of(score("c1", "0.04175"), score("c2", "0.08325")),
                        new BigDecimal("0.125"),
                        EIGHTH_ONE_TWO,
                        TWO_IDS));

        assertEquals(
                Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_INVALID),
                EssayCriteriaRules.checkFinal(
                        List.of(score("c1", "0.04165"), score("c2", "0.08335")),
                        new BigDecimal("0.125"),
                        EIGHTH_ONE_TWO,
                        TWO_IDS));
    }

    @Test
    void rejectsCriterionNotMultipleOfTenThousandthUnit() {
        // Mọi điểm đều nằm trong trần [0.0417, 0.0833], đúng tổng 0.1249 (bội 0,0001); chỉ vi phạm bước 0,0001.
        Optional<String> result = EssayCriteriaRules.checkFinal(
                List.of(score("c1", "0.04165"), score("c2", "0.08325")),
                new BigDecimal("0.1249"),
                EIGHTH_ONE_TWO,
                TWO_IDS);
        assertEquals(Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_INVALID), result);
    }

    @Test
    void enforcesZeroScaledCapAndEmptyRubric() {
        Scale tiny = RubricScale.of(
                new BigDecimal("0.01"),
                List.of(new Weight(BigDecimal.ONE), new Weight(BigDecimal.ONE), new Weight(BigDecimal.ONE)));
        assertTrue(EssayCriteriaRules.checkFinal(
                        List.of(score("c1", "0.01"), score("c2", "0"), score("c3", "0")),
                        new BigDecimal("0.01"),
                        tiny,
                        THREE_IDS)
                .isEmpty());
        assertEquals(
                Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_INVALID),
                EssayCriteriaRules.checkFinal(
                        List.of(score("c1", "0"), score("c2", "0.01"), score("c3", "0")),
                        new BigDecimal("0.01"),
                        tiny,
                        THREE_IDS));

        Scale emptyScale = RubricScale.of(new BigDecimal("10"), List.of());
        assertTrue(EssayCriteriaRules.checkFinal(List.of(), new BigDecimal("8"), emptyScale, List.of()).isEmpty());
        assertEquals(
                Optional.of(EssayCriteriaRules.ESSAY_CRITERIA_INVALID),
                EssayCriteriaRules.checkFinal(List.of(score("c1", "8")), new BigDecimal("8"), emptyScale, List.of()));
    }

    @Test
    void rejectsMismatchedScaleAndRubricIdsDefinition() {
        assertThrows(
                IllegalArgumentException.class,
                () -> EssayCriteriaRules.checkFinal(List.of(), BigDecimal.TEN, TEN_EQUAL_THREE, TWO_IDS));
    }
}
