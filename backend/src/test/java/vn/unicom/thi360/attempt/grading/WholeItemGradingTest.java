package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.domain.grading.ExactRational;
import vn.unicom.thi360.attempt.domain.grading.GradingPolicies;
import vn.unicom.thi360.attempt.domain.grading.GradingPolicy;
import vn.unicom.thi360.attempt.domain.grading.ItemGradeResult;
import vn.unicom.thi360.attempt.domain.grading.ItemGrader;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class WholeItemGradingTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final GradingPolicy TSA = GradingPolicies.forKind("TSA");
    private static final GradingPolicy THPTQG = GradingPolicies.forKind("THPTQG");
    private static final GradingPolicy VSAT = GradingPolicies.forKind("VSAT");
    private static final Set<ItemOutcome> WHOLE_OUTCOMES =
            Set.of(ItemOutcome.CORRECT, ItemOutcome.WRONG, ItemOutcome.BLANK);

    @Test
    void trueFalsePerStatementUnderTsaAndThptqg() throws Exception {
        JsonNode snapshot = MAPPER.readTree("""
                {
                  "type": "TRUE_FALSE",
                  "points": 1.0,
                  "body": {
                    "scoringMethod": "PER_STATEMENT",
                    "statements": [
                      {"id": "s1", "content": "1", "answer": true,  "points": 0.25},
                      {"id": "s2", "content": "2", "answer": false, "points": 0.25},
                      {"id": "s3", "content": "3", "answer": true,  "points": 0.25},
                      {"id": "s4", "content": "4", "answer": false, "points": 0.25}
                    ]
                  }
                }
                """);

        ItemGradeResult tsaAllRight = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false)),
                BigDecimal.ONE,
                TSA);
        assertWholeTrueFalse(tsaAllRight, ItemOutcome.CORRECT, "1.00", 4);

        ItemGradeResult tsaThreeOfFourWithOneWrong = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", true)),
                BigDecimal.ONE,
                TSA);
        assertWholeTrueFalse(tsaThreeOfFourWithOneWrong, ItemOutcome.WRONG, "0", 3);

        ItemGradeResult tsaThreeRightOneBlank = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true)),
                BigDecimal.ONE,
                TSA);
        assertWholeTrueFalse(tsaThreeRightOneBlank, ItemOutcome.WRONG, "0", 3);

        ItemGradeResult tsaZeroMatched = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("s1", false, "s2", true, "s3", false, "s4", true)),
                BigDecimal.ONE,
                TSA);
        assertWholeTrueFalse(tsaZeroMatched, ItemOutcome.WRONG, "0", 0);

        ItemGradeResult tsaEmptyMap = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of()),
                BigDecimal.ONE,
                TSA);
        assertWholeTrueFalse(tsaEmptyMap, ItemOutcome.BLANK, "0", 0);

        ItemGradeResult tsaNullAnswer = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                null,
                BigDecimal.ONE,
                TSA);
        assertWholeTrueFalse(tsaNullAnswer, ItemOutcome.BLANK, "0", 0);

        ItemGradeResult thptqgThreeOfFour = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", true)),
                BigDecimal.ONE,
                THPTQG);
        assertThat(thptqgThreeOfFour.outcome()).isEqualTo(ItemOutcome.PARTIAL);
        assertThat(thptqgThreeOfFour.earnedPoints()).isEqualByComparingTo("0.75");
        assertThat(thptqgThreeOfFour.gradingDetail()).containsEntry("scoringMethod", "PER_STATEMENT");

        ItemGradeResult thptqgTwoOfFour = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false)),
                BigDecimal.ONE,
                THPTQG);
        assertThat(thptqgTwoOfFour.outcome()).isEqualTo(ItemOutcome.PARTIAL);
        assertThat(thptqgTwoOfFour.earnedPoints()).isEqualByComparingTo("0.50");
    }

    @Test
    void trueFalseCountTableUnderTsaAndThptqg() throws Exception {
        JsonNode snapshot = MAPPER.readTree("""
                {
                  "type": "TRUE_FALSE",
                  "points": 1.0,
                  "body": {
                    "scoringMethod": "COUNT_TABLE",
                    "statements": [
                      {"id": "a", "content": "a", "answer": true},
                      {"id": "b", "content": "b", "answer": false},
                      {"id": "c", "content": "c", "answer": true},
                      {"id": "d", "content": "d", "answer": false}
                    ]
                  }
                }
                """);

        ItemGradeResult tsaAllRight = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", false)),
                BigDecimal.ONE,
                TSA);
        assertWholeTrueFalse(tsaAllRight, ItemOutcome.CORRECT, "1.00", 4);

        ItemGradeResult tsaThreeOfFourWrong = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", true)),
                BigDecimal.ONE,
                TSA);
        assertWholeTrueFalse(tsaThreeOfFourWrong, ItemOutcome.WRONG, "0", 3);

        ItemGradeResult tsaThreeOfFourBlank = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true)),
                BigDecimal.ONE,
                TSA);
        assertWholeTrueFalse(tsaThreeOfFourBlank, ItemOutcome.WRONG, "0", 3);

        ItemGradeResult tsaAllBlank = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of()),
                BigDecimal.ONE,
                TSA);
        assertWholeTrueFalse(tsaAllBlank, ItemOutcome.BLANK, "0", 0);

        ItemGradeResult thptqgOne = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("a", true)),
                BigDecimal.ONE,
                THPTQG);
        assertThat(thptqgOne.outcome()).isEqualTo(ItemOutcome.PARTIAL);
        assertThat(thptqgOne.earnedPoints()).isEqualByComparingTo("0.10");

        ItemGradeResult thptqgTwo = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false)),
                BigDecimal.ONE,
                THPTQG);
        assertThat(thptqgTwo.outcome()).isEqualTo(ItemOutcome.PARTIAL);
        assertThat(thptqgTwo.earnedPoints()).isEqualByComparingTo("0.25");

        ItemGradeResult thptqgThree = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true)),
                BigDecimal.ONE,
                THPTQG);
        assertThat(thptqgThree.outcome()).isEqualTo(ItemOutcome.PARTIAL);
        assertThat(thptqgThree.earnedPoints()).isEqualByComparingTo("0.50");
        assertThat(thptqgThree.gradingDetail()).containsEntry("scoringMethod", "COUNT_TABLE");

        ItemGradeResult thptqgFour = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", false)),
                BigDecimal.ONE,
                THPTQG);
        assertThat(thptqgFour.outcome()).isEqualTo(ItemOutcome.CORRECT);
        assertThat(thptqgFour.earnedPoints()).isEqualByComparingTo("1.00");
    }

    @Test
    void trueFalseThreeStatementsUnderTsa() throws Exception {
        for (String method : List.of("PER_STATEMENT", "COUNT_TABLE")) {
            JsonNode snapshot = MAPPER.readTree("""
                    {
                      "type": "TRUE_FALSE",
                      "points": 1.0,
                      "body": {
                        "scoringMethod": "%s",
                        "statements": [
                          {"id": "s1", "content": "1", "answer": true},
                          {"id": "s2", "content": "2", "answer": false},
                          {"id": "s3", "content": "3", "answer": true}
                        ]
                      }
                    }
                    """.formatted(method));

            ItemGradeResult allRight = ItemGrader.grade(
                    QuestionType.TRUE_FALSE,
                    snapshot,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true)),
                    BigDecimal.ONE,
                    TSA);
            assertWholeTrueFalse(allRight, ItemOutcome.CORRECT, "1.00", 3);

            ItemGradeResult twoWrongThird = ItemGrader.grade(
                    QuestionType.TRUE_FALSE,
                    snapshot,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", false)),
                    BigDecimal.ONE,
                    TSA);
            assertWholeTrueFalse(twoWrongThird, ItemOutcome.WRONG, "0", 2);

            ItemGradeResult twoBlankThird = ItemGrader.grade(
                    QuestionType.TRUE_FALSE,
                    snapshot,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false)),
                    BigDecimal.ONE,
                    TSA);
            assertWholeTrueFalse(twoBlankThird, ItemOutcome.WRONG, "0", 2);

            ItemGradeResult allBlank = ItemGrader.grade(
                    QuestionType.TRUE_FALSE,
                    snapshot,
                    null,
                    BigDecimal.ONE,
                    TSA);
            assertWholeTrueFalse(allBlank, ItemOutcome.BLANK, "0", 0);
        }
    }

    @Test
    void matchingPerPairAndDuplicateRightUnderTsaAndOtherKinds() throws Exception {
        JsonNode noReuseSnapshot = MAPPER.readTree("""
                {
                  "type": "MATCHING",
                  "points": 1.0,
                  "body": {
                    "reuseRight": false,
                    "pairs": [
                      {"leftId": "l1", "rightId": "r1", "points": 0.25},
                      {"leftId": "l2", "rightId": "r2", "points": 0.25},
                      {"leftId": "l3", "rightId": "r3", "points": 0.25},
                      {"leftId": "l4", "rightId": "r4", "points": 0.25}
                    ]
                  }
                }
                """);

        ItemGradeResult tsaAllRight = ItemGrader.grade(
                QuestionType.MATCHING,
                noReuseSnapshot,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3", "l4", "r4")),
                BigDecimal.ONE,
                TSA);
        assertWholeMatching(tsaAllRight, ItemOutcome.CORRECT, "1.00", 4, 4);

        ItemGradeResult tsaThreeOfFourWrong = ItemGrader.grade(
                QuestionType.MATCHING,
                noReuseSnapshot,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3", "l4", "r1_other")),
                BigDecimal.ONE,
                TSA);
        assertWholeMatching(tsaThreeOfFourWrong, ItemOutcome.WRONG, "0", 3, 4);

        ItemGradeResult tsaThreeOfFourBlank = ItemGrader.grade(
                QuestionType.MATCHING,
                noReuseSnapshot,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3")),
                BigDecimal.ONE,
                TSA);
        assertWholeMatching(tsaThreeOfFourBlank, ItemOutcome.WRONG, "0", 3, 4);

        // With reuseRight=false, duplicate rightId disqualifies matching on those lefts
        ItemGradeResult tsaDupRightNoReuse = ItemGrader.grade(
                QuestionType.MATCHING,
                noReuseSnapshot,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r1", "l3", "r3", "l4", "r4")),
                BigDecimal.ONE,
                TSA);
        assertWholeMatching(tsaDupRightNoReuse, ItemOutcome.WRONG, "0", 2, 4);

        for (AnswerValue blankAns : new AnswerValue[] {
                new AnswerValue.Matching(Map.of()),
                null,
                new AnswerValue.Matching(Map.of("stray", "r1"))}) {
            ItemGradeResult tsaBlank = ItemGrader.grade(
                    QuestionType.MATCHING, noReuseSnapshot, blankAns, BigDecimal.ONE, TSA);
            assertThat(tsaBlank.outcome()).isEqualTo(ItemOutcome.BLANK);
            assertThat(tsaBlank.earnedPoints()).isEqualByComparingTo("0");
        }

        // THPTQG and VSAT retain per-pair partial scoring and pointsEarned in pairResults
        for (GradingPolicy legacyPolicy : List.of(THPTQG, VSAT)) {
            ItemGradeResult legacyThreeOfFour = ItemGrader.grade(
                    QuestionType.MATCHING,
                    noReuseSnapshot,
                    new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3")),
                    BigDecimal.ONE,
                    legacyPolicy);
            assertThat(legacyThreeOfFour.outcome()).isEqualTo(ItemOutcome.PARTIAL);
            assertThat(legacyThreeOfFour.earnedPoints()).isEqualByComparingTo("0.75");
            assertThat(pairResults(legacyThreeOfFour))
                    .hasSize(4)
                    .allSatisfy(entry -> assertThat(entry).containsKey("pointsEarned"));
        }

        JsonNode reuseSnapshot = MAPPER.readTree("""
                {
                  "type": "MATCHING",
                  "points": 1.0,
                  "body": {
                    "reuseRight": true,
                    "pairs": [
                      {"leftId": "l1", "rightId": "r1", "points": 0.3},
                      {"leftId": "l2", "rightId": "r1", "points": 0.3},
                      {"leftId": "l3", "rightId": "r2", "points": 0.4}
                    ]
                  }
                }
                """);

        ItemGradeResult tsaReuseRightCorrect = ItemGrader.grade(
                QuestionType.MATCHING,
                reuseSnapshot,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r1", "l3", "r2")),
                BigDecimal.ONE,
                TSA);
        assertWholeMatching(tsaReuseRightCorrect, ItemOutcome.CORRECT, "1.00", 3, 3);

        ItemGradeResult tsaReuseRightWrongOne = ItemGrader.grade(
                QuestionType.MATCHING,
                reuseSnapshot,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r1", "l3", "r1")),
                BigDecimal.ONE,
                TSA);
        assertWholeMatching(tsaReuseRightWrongOne, ItemOutcome.WRONG, "0", 2, 3);
    }

    @Test
    void questionSetRollUpWithWholeItemChildren() throws Exception {
        JsonNode tfChild = MAPPER.readTree("""
                {
                  "type": "TRUE_FALSE",
                  "points": 1.0,
                  "body": {
                    "scoringMethod": "PER_STATEMENT",
                    "statements": [
                      {"id": "s1", "content": "1", "answer": true,  "points": 0.25},
                      {"id": "s2", "content": "2", "answer": false, "points": 0.25},
                      {"id": "s3", "content": "3", "answer": true,  "points": 0.25},
                      {"id": "s4", "content": "4", "answer": false, "points": 0.25}
                    ]
                  }
                }
                """);
        JsonNode matchChild = MAPPER.readTree("""
                {
                  "type": "MATCHING",
                  "points": 1.0,
                  "body": {
                    "reuseRight": false,
                    "pairs": [
                      {"leftId": "l1", "rightId": "r1", "points": 0.33},
                      {"leftId": "l2", "rightId": "r2", "points": 0.33},
                      {"leftId": "l3", "rightId": "r3", "points": 0.34}
                    ]
                  }
                }
                """);
        JsonNode scChild = MAPPER.readTree("""
                {
                  "type": "SINGLE_CHOICE",
                  "points": 1.0,
                  "body": {
                    "options": [
                      {"id": "a", "content": "A", "correct": true},
                      {"id": "b", "content": "B", "correct": false},
                      {"id": "c", "content": "C", "correct": false},
                      {"id": "d", "content": "D", "correct": false}
                    ]
                  }
                }
                """);

        // (a) TF 3/4 wrong, MATCHING right, SC right -> 2
        ItemGradeResult aTf = ItemGrader.grade(
                QuestionType.TRUE_FALSE, tfChild,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", true)),
                BigDecimal.ONE, TSA);
        ItemGradeResult aMatch = ItemGrader.grade(
                QuestionType.MATCHING, matchChild,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3")),
                BigDecimal.ONE, TSA);
        ItemGradeResult aSc = ItemGrader.grade(
                QuestionType.SINGLE_CHOICE, scChild, new AnswerValue.SingleChoice("a"), BigDecimal.ONE, TSA);
        assertWholeTrueFalse(aTf, ItemOutcome.WRONG, "0", 3);
        assertWholeMatching(aMatch, ItemOutcome.CORRECT, "1.00", 3, 3);
        ItemGradeResult rolledA = ItemGrader.rollUpQuestionSet(List.of(aTf, aMatch, aSc), new BigDecimal("3"));
        assertThat(rolledA.outcome()).isEqualTo(ItemOutcome.PARTIAL);
        assertThat(rolledA.earnedPoints()).isEqualByComparingTo("2.00");

        // (b) TF right, MATCHING 2/3 wrong, SC right -> 2
        ItemGradeResult bTf = ItemGrader.grade(
                QuestionType.TRUE_FALSE, tfChild,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false)),
                BigDecimal.ONE, TSA);
        ItemGradeResult bMatch = ItemGrader.grade(
                QuestionType.MATCHING, matchChild,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r4")),
                BigDecimal.ONE, TSA);
        assertWholeTrueFalse(bTf, ItemOutcome.CORRECT, "1.00", 4);
        assertWholeMatching(bMatch, ItemOutcome.WRONG, "0", 2, 3);
        ItemGradeResult rolledB = ItemGrader.rollUpQuestionSet(List.of(bTf, bMatch, aSc), new BigDecimal("3"));
        assertThat(rolledB.outcome()).isEqualTo(ItemOutcome.PARTIAL);
        assertThat(rolledB.earnedPoints()).isEqualByComparingTo("2.00");

        // (c) All blank -> 0, BLANK
        ItemGradeResult cTf = ItemGrader.grade(QuestionType.TRUE_FALSE, tfChild, null, BigDecimal.ONE, TSA);
        ItemGradeResult cMatch = ItemGrader.grade(QuestionType.MATCHING, matchChild, null, BigDecimal.ONE, TSA);
        ItemGradeResult cSc = ItemGrader.grade(QuestionType.SINGLE_CHOICE, scChild, null, BigDecimal.ONE, TSA);
        assertThat(cTf.outcome()).isEqualTo(ItemOutcome.BLANK);
        assertThat(cMatch.outcome()).isEqualTo(ItemOutcome.BLANK);
        assertThat(cSc.outcome()).isEqualTo(ItemOutcome.BLANK);
        ItemGradeResult rolledC = ItemGrader.rollUpQuestionSet(List.of(cTf, cMatch, cSc), new BigDecimal("3"));
        assertThat(rolledC.outcome()).isEqualTo(ItemOutcome.BLANK);
        assertThat(rolledC.earnedPoints()).isEqualByComparingTo("0");

        // (d) All right -> 3, CORRECT
        ItemGradeResult rolledD = ItemGrader.rollUpQuestionSet(List.of(bTf, aMatch, aSc), new BigDecimal("3"));
        assertThat(rolledD.outcome()).isEqualTo(ItemOutcome.CORRECT);
        assertThat(rolledD.earnedPoints()).isEqualByComparingTo("3.00");
    }

    @Test
    void shortAnswerExactMatchCommaVsDot() throws Exception {
        JsonNode commaOnly = MAPPER.readTree("""
                {
                  "type": "SHORT_ANSWER",
                  "points": 1.0,
                  "body": {
                    "answers": ["0,25"]
                  }
                }
                """);

        ItemGradeResult commaMatch = ItemGrader.grade(
                QuestionType.SHORT_ANSWER, commaOnly, new AnswerValue.ShortAnswer("0,25"), BigDecimal.ONE, TSA);
        assertThat(commaMatch.outcome()).isEqualTo(ItemOutcome.CORRECT);
        assertThat(commaMatch.earnedPoints()).isEqualByComparingTo("1");

        ItemGradeResult dotMismatch = ItemGrader.grade(
                QuestionType.SHORT_ANSWER, commaOnly, new AnswerValue.ShortAnswer("0.25"), BigDecimal.ONE, TSA);
        assertThat(dotMismatch.outcome()).isEqualTo(ItemOutcome.WRONG);
        assertThat(dotMismatch.earnedPoints()).isEqualByComparingTo("0");

        JsonNode bothAccepted = MAPPER.readTree("""
                {
                  "type": "SHORT_ANSWER",
                  "points": 1.0,
                  "body": {
                    "answers": ["0,25", "0.25"]
                  }
                }
                """);

        ItemGradeResult bothComma = ItemGrader.grade(
                QuestionType.SHORT_ANSWER, bothAccepted, new AnswerValue.ShortAnswer("0,25"), BigDecimal.ONE, TSA);
        assertThat(bothComma.outcome()).isEqualTo(ItemOutcome.CORRECT);
        assertThat(bothComma.earnedPoints()).isEqualByComparingTo("1");

        ItemGradeResult bothDot = ItemGrader.grade(
                QuestionType.SHORT_ANSWER, bothAccepted, new AnswerValue.ShortAnswer("0.25"), BigDecimal.ONE, TSA);
        assertThat(bothDot.outcome()).isEqualTo(ItemOutcome.CORRECT);
        assertThat(bothDot.earnedPoints()).isEqualByComparingTo("1");
    }

    @Test
    void twoPointItemsFromSharedDatasetNotRescaled() throws Exception {
        JsonNode dataset;
        try (InputStream in = getClass().getResourceAsStream("/attempt/tsa-grading/two-point-items.json")) {
            assertThat(in).as("/attempt/tsa-grading/two-point-items.json must exist on test classpath").isNotNull();
            dataset = MAPPER.readTree(in);
        }

        JsonNode standaloneTf = dataset.path("standaloneTrueFalse");
        JsonNode standaloneMatch = dataset.path("standaloneMatching");
        JsonNode questionSet = dataset.path("questionSet");
        JsonNode childTf = questionSet.path("body").path("children").get(0);
        JsonNode childSc = questionSet.path("body").path("children").get(1);

        assertThat(standaloneTf.path("points").decimalValue()).isEqualByComparingTo("2");
        assertThat(standaloneMatch.path("points").decimalValue()).isEqualByComparingTo("2");
        assertThat(childTf.path("points").decimalValue()).isEqualByComparingTo("2");
        assertThat(childSc.path("points").decimalValue()).isEqualByComparingTo("1");

        BigDecimal two = standaloneTf.path("points").decimalValue();
        ItemGradeResult tfRight = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                standaloneTf,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false)),
                two,
                TSA);
        assertWholeTrueFalse(tfRight, ItemOutcome.CORRECT, "2.00", 4);

        ItemGradeResult tfFromSnapshotPoints = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                standaloneTf,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false)),
                null,
                TSA);
        assertWholeTrueFalse(tfFromSnapshotPoints, ItemOutcome.CORRECT, "2.00", 4);

        ItemGradeResult tfWrong = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                standaloneTf,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", true)),
                two,
                TSA);
        assertWholeTrueFalse(tfWrong, ItemOutcome.WRONG, "0", 3);

        BigDecimal matchMax = standaloneMatch.path("points").decimalValue();
        ItemGradeResult matchRight = ItemGrader.grade(
                QuestionType.MATCHING,
                standaloneMatch,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3")),
                matchMax,
                TSA);
        assertWholeMatching(matchRight, ItemOutcome.CORRECT, "2.00", 3, 3);

        ItemGradeResult matchWrong = ItemGrader.grade(
                QuestionType.MATCHING,
                standaloneMatch,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r4")),
                matchMax,
                TSA);
        assertWholeMatching(matchWrong, ItemOutcome.WRONG, "0", 2, 3);

        BigDecimal childTfMax = childTf.path("points").decimalValue();
        BigDecimal childScMax = childSc.path("points").decimalValue();

        ItemGradeResult childTfRight = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                childTf,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", false)),
                childTfMax,
                TSA);
        assertWholeTrueFalse(childTfRight, ItemOutcome.CORRECT, "2.00", 4);

        ItemGradeResult childTfWrong = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                childTf,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", true)),
                childTfMax,
                TSA);
        assertWholeTrueFalse(childTfWrong, ItemOutcome.WRONG, "0", 3);

        ItemGradeResult childScRight = ItemGrader.grade(
                QuestionType.SINGLE_CHOICE,
                childSc,
                new AnswerValue.SingleChoice("opt1"),
                childScMax,
                TSA);
        ItemGradeResult childScWrong = ItemGrader.grade(
                QuestionType.SINGLE_CHOICE,
                childSc,
                new AnswerValue.SingleChoice("opt2"),
                childScMax,
                TSA);

        ItemGradeResult rolledBothRight = ItemGrader.rollUpQuestionSet(
                List.of(childTfRight, childScRight), questionSet.path("points").decimalValue());
        assertThat(rolledBothRight.outcome()).isEqualTo(ItemOutcome.CORRECT);
        assertThat(rolledBothRight.earnedPoints()).isEqualByComparingTo("3.00");
        assertThat(rolledBothRight.pointsMax()).isEqualByComparingTo("3.00");

        ItemGradeResult rolledTwoPlusZero = ItemGrader.rollUpQuestionSet(
                List.of(childTfRight, childScWrong), questionSet.path("points").decimalValue());
        assertThat(rolledTwoPlusZero.outcome()).isEqualTo(ItemOutcome.PARTIAL);
        assertThat(rolledTwoPlusZero.earnedPoints()).isEqualByComparingTo("2.00");
        assertThat(rolledTwoPlusZero.exactEarnedPoints()).isEqualTo(ExactRational.of(2, 1));

        ItemGradeResult rolledZeroPlusOne = ItemGrader.rollUpQuestionSet(
                List.of(childTfWrong, childScRight), questionSet.path("points").decimalValue());
        assertThat(rolledZeroPlusOne.outcome()).isEqualTo(ItemOutcome.PARTIAL);
        assertThat(rolledZeroPlusOne.earnedPoints()).isEqualByComparingTo("1.00");
    }

    private static void assertWholeTrueFalse(
            ItemGradeResult result, ItemOutcome expectedOutcome, String expectedPoints, int expectedMatched) {
        assertThat(result.outcome()).isIn(WHOLE_OUTCOMES).isEqualTo(expectedOutcome);
        assertThat(result.earnedPoints()).isEqualByComparingTo(expectedPoints);
        assertThat(result.gradingDetail()).doesNotContainKey("scoringMethod");
        assertThat(result.gradingDetail()).containsEntry("matchedCount", expectedMatched);
    }

    private static void assertWholeMatching(
            ItemGradeResult result,
            ItemOutcome expectedOutcome,
            String expectedPoints,
            int expectedMatched,
            int expectedPairCount) {
        assertThat(result.outcome()).isIn(WHOLE_OUTCOMES).isEqualTo(expectedOutcome);
        assertThat(result.earnedPoints()).isEqualByComparingTo(expectedPoints);
        assertThat(result.gradingDetail()).doesNotContainKey("scoringMethod");
        assertThat(result.gradingDetail()).containsEntry("matchedCount", expectedMatched);
        assertThat(result.gradingDetail()).containsEntry("pairCount", expectedPairCount);
        assertThat(pairResults(result))
                .hasSize(expectedPairCount)
                .allSatisfy(entry -> {
                    assertThat(entry).containsKeys("leftId", "matched");
                    assertThat(entry).doesNotContainKey("pointsEarned");
                });
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> pairResults(ItemGradeResult result) {
        return (List<Map<String, Object>>) result.gradingDetail().get("pairResults");
    }
}
