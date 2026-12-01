package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.domain.grading.ExactRational;
import vn.unicom.thi360.attempt.domain.grading.GradingPolicies;
import vn.unicom.thi360.attempt.domain.grading.GradingPolicy;
import vn.unicom.thi360.attempt.domain.grading.ItemGradeResult;
import vn.unicom.thi360.attempt.domain.grading.ItemGrader;
import vn.unicom.thi360.questionbank.domain.QuestionBody;
import vn.unicom.thi360.questionbank.domain.QuestionBodyValidator;
import vn.unicom.thi360.questionbank.domain.QuestionInput;
import vn.unicom.thi360.questionbank.spi.QuestionAssetResolver;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class WholeItemGradingTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final GradingPolicy TSA = GradingPolicies.forKind("TSA");
    private static final GradingPolicy THPTQG = GradingPolicies.forKind("THPTQG");
    private static final GradingPolicy VSAT = GradingPolicies.forKind("VSAT");
    private static final Set<ItemOutcome> WHOLE_OUTCOMES =
            Set.of(ItemOutcome.CORRECT, ItemOutcome.WRONG, ItemOutcome.BLANK);

    private static final String TF_PER_STATEMENT_JSON = """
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
            """;

    private static final String TF_COUNT_TABLE_JSON = """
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
            """;

    private static final String TF_THREE_STATEMENTS_TEMPLATE = """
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
            """;

    private static final String MATCHING_NO_REUSE_JSON = """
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
            """;

    private static final String MATCHING_REUSE_JSON = """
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
            """;

    private static final String SET_MATCH_CHILD_JSON = """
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
            """;

    private static final String SET_SC_CHILD_JSON = """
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
            """;

    @Test
    void trueFalsePerStatementUnderTsaAndThptqg() throws Exception {
        JsonNode snapshot = MAPPER.readTree(TF_PER_STATEMENT_JSON);

        ItemGradeResult tsaThreeOfFourWithOneWrong = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", true)),
                BigDecimal.ONE,
                TSA);
        ItemGradeResult tsaThreeRightOneBlank = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true)),
                BigDecimal.ONE,
                TSA);
        ItemGradeResult tsaAllRight = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false)),
                BigDecimal.ONE,
                TSA);
        ItemGradeResult tsaZeroMatched = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("s1", false, "s2", true, "s3", false, "s4", true)),
                BigDecimal.ONE,
                TSA);
        ItemGradeResult tsaEmptyMap = ItemGrader.grade(
                QuestionType.TRUE_FALSE, snapshot, new AnswerValue.TrueFalse(Map.of()), BigDecimal.ONE, TSA);
        ItemGradeResult tsaNullAnswer = ItemGrader.grade(
                QuestionType.TRUE_FALSE, snapshot, null, BigDecimal.ONE, TSA);

        ItemGradeResult thptqgThreeOfFour = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", true)),
                BigDecimal.ONE,
                THPTQG);
        ItemGradeResult thptqgTwoOfFour = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false)),
                BigDecimal.ONE,
                THPTQG);

        SoftAssertions.assertSoftly(softly -> {
            assertWholeTrueFalseOutcomeAndPoints(
                    softly, "tsaThreeOfFourWithOneWrong", tsaThreeOfFourWithOneWrong, ItemOutcome.WRONG, "0", 3);
            assertWholeTrueFalseOutcomeAndPoints(
                    softly, "tsaThreeRightOneBlank", tsaThreeRightOneBlank, ItemOutcome.WRONG, "0", 3);
            assertWholeTrueFalseOutcomeAndPoints(
                    softly, "tsaAllRight", tsaAllRight, ItemOutcome.CORRECT, "1.00", 4);
            assertWholeTrueFalseOutcomeAndPoints(
                    softly, "tsaZeroMatched", tsaZeroMatched, ItemOutcome.WRONG, "0", 0);
            assertWholeTrueFalseOutcomeAndPoints(
                    softly, "tsaEmptyMap", tsaEmptyMap, ItemOutcome.BLANK, "0", 0);
            assertWholeTrueFalseOutcomeAndPoints(
                    softly, "tsaNullAnswer", tsaNullAnswer, ItemOutcome.BLANK, "0", 0);

            softly.assertThat(thptqgThreeOfFour.outcome()).isEqualTo(ItemOutcome.PARTIAL);
            softly.assertThat(thptqgThreeOfFour.earnedPoints()).isEqualByComparingTo("0.75");
            softly.assertThat(thptqgThreeOfFour.gradingDetail()).containsEntry("scoringMethod", "PER_STATEMENT");
            softly.assertThat(thptqgTwoOfFour.outcome()).isEqualTo(ItemOutcome.PARTIAL);
            softly.assertThat(thptqgTwoOfFour.earnedPoints()).isEqualByComparingTo("0.50");
        });
    }

    @Test
    void trueFalseCountTableUnderTsaAndThptqg() throws Exception {
        JsonNode snapshot = MAPPER.readTree(TF_COUNT_TABLE_JSON);

        ItemGradeResult tsaThreeOfFourWrong = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", true)),
                BigDecimal.ONE,
                TSA);
        ItemGradeResult tsaThreeOfFourBlank = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true)),
                BigDecimal.ONE,
                TSA);
        ItemGradeResult tsaAllRight = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", false)),
                BigDecimal.ONE,
                TSA);
        ItemGradeResult tsaAllBlank = ItemGrader.grade(
                QuestionType.TRUE_FALSE, snapshot, new AnswerValue.TrueFalse(Map.of()), BigDecimal.ONE, TSA);

        ItemGradeResult thptqgOne = ItemGrader.grade(
                QuestionType.TRUE_FALSE, snapshot, new AnswerValue.TrueFalse(Map.of("a", true)), BigDecimal.ONE, THPTQG);
        ItemGradeResult thptqgTwo = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false)),
                BigDecimal.ONE,
                THPTQG);
        ItemGradeResult thptqgThree = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true)),
                BigDecimal.ONE,
                THPTQG);
        ItemGradeResult thptqgFour = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                snapshot,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", false)),
                BigDecimal.ONE,
                THPTQG);

        SoftAssertions.assertSoftly(softly -> {
            assertWholeTrueFalseOutcomeAndPoints(
                    softly, "tsaThreeOfFourWrong", tsaThreeOfFourWrong, ItemOutcome.WRONG, "0", 3);
            assertWholeTrueFalseOutcomeAndPoints(
                    softly, "tsaThreeOfFourBlank", tsaThreeOfFourBlank, ItemOutcome.WRONG, "0", 3);
            assertWholeTrueFalseOutcomeAndPoints(
                    softly, "tsaAllRight", tsaAllRight, ItemOutcome.CORRECT, "1.00", 4);
            assertWholeTrueFalseOutcomeAndPoints(
                    softly, "tsaAllBlank", tsaAllBlank, ItemOutcome.BLANK, "0", 0);

            softly.assertThat(thptqgOne.outcome()).isEqualTo(ItemOutcome.PARTIAL);
            softly.assertThat(thptqgOne.earnedPoints()).isEqualByComparingTo("0.10");
            softly.assertThat(thptqgTwo.outcome()).isEqualTo(ItemOutcome.PARTIAL);
            softly.assertThat(thptqgTwo.earnedPoints()).isEqualByComparingTo("0.25");
            softly.assertThat(thptqgThree.outcome()).isEqualTo(ItemOutcome.PARTIAL);
            softly.assertThat(thptqgThree.earnedPoints()).isEqualByComparingTo("0.50");
            softly.assertThat(thptqgThree.gradingDetail()).containsEntry("scoringMethod", "COUNT_TABLE");
            softly.assertThat(thptqgFour.outcome()).isEqualTo(ItemOutcome.CORRECT);
            softly.assertThat(thptqgFour.earnedPoints()).isEqualByComparingTo("1.00");
        });
    }

    @Test
    void trueFalseThreeStatementsUnderTsa() throws Exception {
        // PER_STATEMENT fails softly with outcome/points on base before COUNT_TABLE runs without scoreTable.
        for (String method : List.of("PER_STATEMENT", "COUNT_TABLE")) {
            JsonNode snapshot = MAPPER.readTree(TF_THREE_STATEMENTS_TEMPLATE.formatted(method));

            ItemGradeResult twoWrongThird = ItemGrader.grade(
                    QuestionType.TRUE_FALSE,
                    snapshot,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", false)),
                    BigDecimal.ONE,
                    TSA);
            ItemGradeResult twoBlankThird = ItemGrader.grade(
                    QuestionType.TRUE_FALSE,
                    snapshot,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false)),
                    BigDecimal.ONE,
                    TSA);
            ItemGradeResult allRight = ItemGrader.grade(
                    QuestionType.TRUE_FALSE,
                    snapshot,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true)),
                    BigDecimal.ONE,
                    TSA);
            ItemGradeResult allBlank = ItemGrader.grade(
                    QuestionType.TRUE_FALSE, snapshot, null, BigDecimal.ONE, TSA);

            SoftAssertions.assertSoftly(softly -> {
                assertWholeTrueFalseOutcomeAndPoints(
                        softly, method + ":twoWrongThird", twoWrongThird, ItemOutcome.WRONG, "0", 2);
                assertWholeTrueFalseOutcomeAndPoints(
                        softly, method + ":twoBlankThird", twoBlankThird, ItemOutcome.WRONG, "0", 2);
                assertWholeTrueFalseOutcomeAndPoints(
                        softly, method + ":allRight", allRight, ItemOutcome.CORRECT, "1.00", 3);
                assertWholeTrueFalseOutcomeAndPoints(
                        softly, method + ":allBlank", allBlank, ItemOutcome.BLANK, "0", 0);
            });
        }
    }

    @Test
    void matchingPerPairUnderTsaAndOtherKinds() throws Exception {
        JsonNode noReuseSnapshot = MAPPER.readTree(MATCHING_NO_REUSE_JSON);

        ItemGradeResult tsaThreeOfFourWrong = ItemGrader.grade(
                QuestionType.MATCHING,
                noReuseSnapshot,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3", "l4", "r1_other")),
                BigDecimal.ONE,
                TSA);
        ItemGradeResult tsaThreeOfFourBlank = ItemGrader.grade(
                QuestionType.MATCHING,
                noReuseSnapshot,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3")),
                BigDecimal.ONE,
                TSA);
        ItemGradeResult tsaAllRight = ItemGrader.grade(
                QuestionType.MATCHING,
                noReuseSnapshot,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3", "l4", "r4")),
                BigDecimal.ONE,
                TSA);

        SoftAssertions.assertSoftly(softly -> {
            assertWholeMatchingOutcomeAndPoints(
                    softly, "tsaThreeOfFourWrong", tsaThreeOfFourWrong, ItemOutcome.WRONG, "0", 3, 4);
            assertWholeMatchingOutcomeAndPoints(
                    softly, "tsaThreeOfFourBlank", tsaThreeOfFourBlank, ItemOutcome.WRONG, "0", 3, 4);
            assertWholeMatchingOutcomeAndPoints(
                    softly, "tsaAllRight", tsaAllRight, ItemOutcome.CORRECT, "1.00", 4, 4);

            for (AnswerValue blankAns : new AnswerValue[] {
                    new AnswerValue.Matching(Map.of()),
                    null,
                    new AnswerValue.Matching(Map.of("stray", "r1"))}) {
                ItemGradeResult tsaBlank = ItemGrader.grade(
                        QuestionType.MATCHING, noReuseSnapshot, blankAns, BigDecimal.ONE, TSA);
                softly.assertThat(tsaBlank.outcome()).isEqualTo(ItemOutcome.BLANK);
                softly.assertThat(tsaBlank.earnedPoints()).isEqualByComparingTo("0");
            }

            // THPTQG and VSAT retain per-pair partial scoring and pointsEarned in pairResults
            for (GradingPolicy legacyPolicy : List.of(THPTQG, VSAT)) {
                ItemGradeResult legacyThreeOfFour = ItemGrader.grade(
                        QuestionType.MATCHING,
                        noReuseSnapshot,
                        new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3")),
                        BigDecimal.ONE,
                        legacyPolicy);
                softly.assertThat(legacyThreeOfFour.outcome()).isEqualTo(ItemOutcome.PARTIAL);
                softly.assertThat(legacyThreeOfFour.earnedPoints()).isEqualByComparingTo("0.75");
                List<Map<String, Object>> legacyPairs = pairResults(legacyThreeOfFour);
                softly.assertThat(legacyPairs).hasSize(4);
                if (legacyPairs != null) {
                    for (Map<String, Object> entry : legacyPairs) {
                        softly.assertThat(entry).containsKey("pointsEarned");
                    }
                }
            }
        });
    }

    @Test
    void matchingDuplicateRightUnderTsa() throws Exception {
        JsonNode noReuseSnapshot = MAPPER.readTree(MATCHING_NO_REUSE_JSON);
        JsonNode reuseSnapshot = MAPPER.readTree(MATCHING_REUSE_JSON);

        // With reuseRight=false, duplicate rightId disqualifies matching on those lefts
        ItemGradeResult tsaDupRightNoReuse = ItemGrader.grade(
                QuestionType.MATCHING,
                noReuseSnapshot,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r1", "l3", "r3", "l4", "r4")),
                BigDecimal.ONE,
                TSA);
        ItemGradeResult tsaReuseRightWrongOne = ItemGrader.grade(
                QuestionType.MATCHING,
                reuseSnapshot,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r1", "l3", "r1")),
                BigDecimal.ONE,
                TSA);
        ItemGradeResult tsaReuseRightCorrect = ItemGrader.grade(
                QuestionType.MATCHING,
                reuseSnapshot,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r1", "l3", "r2")),
                BigDecimal.ONE,
                TSA);

        SoftAssertions.assertSoftly(softly -> {
            assertWholeMatchingOutcomeAndPoints(
                    softly, "tsaDupRightNoReuse", tsaDupRightNoReuse, ItemOutcome.WRONG, "0", 2, 4);
            assertWholeMatchingOutcomeAndPoints(
                    softly, "tsaReuseRightWrongOne", tsaReuseRightWrongOne, ItemOutcome.WRONG, "0", 2, 3);
            assertWholeMatchingOutcomeAndPoints(
                    softly, "tsaReuseRightCorrect", tsaReuseRightCorrect, ItemOutcome.CORRECT, "1.00", 3, 3);
        });
    }

    @Test
    void questionSetRollUpWithWholeItemChildren() throws Exception {
        JsonNode tfChild = MAPPER.readTree(TF_PER_STATEMENT_JSON);
        JsonNode matchChild = MAPPER.readTree(SET_MATCH_CHILD_JSON);
        JsonNode scChild = MAPPER.readTree(SET_SC_CHILD_JSON);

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
        ItemGradeResult rolledA = ItemGrader.rollUpQuestionSet(List.of(aTf, aMatch, aSc), new BigDecimal("3"));

        // (b) TF right, MATCHING 2/3 wrong, SC right -> 2
        ItemGradeResult bTf = ItemGrader.grade(
                QuestionType.TRUE_FALSE, tfChild,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false)),
                BigDecimal.ONE, TSA);
        ItemGradeResult bMatch = ItemGrader.grade(
                QuestionType.MATCHING, matchChild,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r4")),
                BigDecimal.ONE, TSA);
        ItemGradeResult rolledB = ItemGrader.rollUpQuestionSet(List.of(bTf, bMatch, aSc), new BigDecimal("3"));

        // (c) All blank -> 0, BLANK
        ItemGradeResult cTf = ItemGrader.grade(QuestionType.TRUE_FALSE, tfChild, null, BigDecimal.ONE, TSA);
        ItemGradeResult cMatch = ItemGrader.grade(QuestionType.MATCHING, matchChild, null, BigDecimal.ONE, TSA);
        ItemGradeResult cSc = ItemGrader.grade(QuestionType.SINGLE_CHOICE, scChild, null, BigDecimal.ONE, TSA);
        ItemGradeResult rolledC = ItemGrader.rollUpQuestionSet(List.of(cTf, cMatch, cSc), new BigDecimal("3"));

        // (d) All right -> 3, CORRECT
        ItemGradeResult rolledD = ItemGrader.rollUpQuestionSet(List.of(bTf, aMatch, aSc), new BigDecimal("3"));

        SoftAssertions.assertSoftly(softly -> {
            assertWholeTrueFalseOutcomeAndPoints(softly, "aTf", aTf, ItemOutcome.WRONG, "0", 3);
            softly.assertThat(rolledA.outcome()).as("rolledA outcome").isEqualTo(ItemOutcome.PARTIAL);
            softly.assertThat(rolledA.earnedPoints()).as("rolledA earnedPoints").isEqualByComparingTo("2.00");
            assertWholeMatchingOutcomeAndPoints(softly, "aMatch", aMatch, ItemOutcome.CORRECT, "1.00", 3, 3);
            softly.assertThat(aSc.outcome()).isEqualTo(ItemOutcome.CORRECT);
            softly.assertThat(aSc.earnedPoints()).isEqualByComparingTo("1.00");

            assertWholeMatchingOutcomeAndPoints(softly, "bMatch", bMatch, ItemOutcome.WRONG, "0", 2, 3);
            softly.assertThat(rolledB.outcome()).as("rolledB outcome").isEqualTo(ItemOutcome.PARTIAL);
            softly.assertThat(rolledB.earnedPoints()).as("rolledB earnedPoints").isEqualByComparingTo("2.00");
            assertWholeTrueFalseOutcomeAndPoints(softly, "bTf", bTf, ItemOutcome.CORRECT, "1.00", 4);

            softly.assertThat(cTf.outcome()).isEqualTo(ItemOutcome.BLANK);
            softly.assertThat(cMatch.outcome()).isEqualTo(ItemOutcome.BLANK);
            softly.assertThat(cSc.outcome()).isEqualTo(ItemOutcome.BLANK);
            softly.assertThat(rolledC.outcome()).isEqualTo(ItemOutcome.BLANK);
            softly.assertThat(rolledC.earnedPoints()).isEqualByComparingTo("0");

            softly.assertThat(rolledD.outcome()).isEqualTo(ItemOutcome.CORRECT);
            softly.assertThat(rolledD.earnedPoints()).isEqualByComparingTo("3.00");
        });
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
        JsonNode dataset = loadTwoPointDataset();
        JsonNode standaloneTf = dataset.path("standaloneTrueFalse");
        JsonNode standaloneMatch = dataset.path("standaloneMatching");
        JsonNode questionSet = dataset.path("questionSet");
        JsonNode childTf = questionSet.path("body").path("children").get(0);
        JsonNode childSc = questionSet.path("body").path("children").get(1);

        assertDatasetItemReady("standaloneTrueFalse", standaloneTf);
        assertDatasetItemReady("standaloneMatching", standaloneMatch);
        assertDatasetItemReady("questionSet", questionSet);

        assertThat(standaloneTf.path("points").decimalValue()).isEqualByComparingTo("2");
        assertThat(standaloneMatch.path("points").decimalValue()).isEqualByComparingTo("2");
        assertThat(childTf.path("points").decimalValue()).isEqualByComparingTo("2");
        assertThat(childSc.path("points").decimalValue()).isEqualByComparingTo("1");

        BigDecimal two = standaloneTf.path("points").decimalValue();
        ItemGradeResult tfWrong = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                standaloneTf,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", true)),
                two,
                TSA);
        ItemGradeResult tfRight = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                standaloneTf,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false)),
                two,
                TSA);
        ItemGradeResult tfFromSnapshotPoints = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                standaloneTf,
                new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false)),
                null,
                TSA);

        BigDecimal matchMax = standaloneMatch.path("points").decimalValue();
        ItemGradeResult matchWrong = ItemGrader.grade(
                QuestionType.MATCHING,
                standaloneMatch,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r4")),
                matchMax,
                TSA);
        ItemGradeResult matchRight = ItemGrader.grade(
                QuestionType.MATCHING,
                standaloneMatch,
                new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3")),
                matchMax,
                TSA);

        BigDecimal childTfMax = childTf.path("points").decimalValue();
        BigDecimal childScMax = childSc.path("points").decimalValue();
        ItemGradeResult childTfWrong = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                childTf,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", true)),
                childTfMax,
                TSA);
        ItemGradeResult childTfRight = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                childTf,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", false)),
                childTfMax,
                TSA);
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

        ItemGradeResult rolledZeroPlusOne = ItemGrader.rollUpQuestionSet(
                List.of(childTfWrong, childScRight), questionSet.path("points").decimalValue());
        ItemGradeResult rolledBothRight = ItemGrader.rollUpQuestionSet(
                List.of(childTfRight, childScRight), questionSet.path("points").decimalValue());
        ItemGradeResult rolledTwoPlusZero = ItemGrader.rollUpQuestionSet(
                List.of(childTfRight, childScWrong), questionSet.path("points").decimalValue());

        ItemGradeResult thptqgChildTfFourOfFour = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                childTf,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", false)),
                childTfMax,
                THPTQG);
        ItemGradeResult thptqgChildTfThreeOfFour = ItemGrader.grade(
                QuestionType.TRUE_FALSE,
                childTf,
                new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", true)),
                childTfMax,
                THPTQG);

        SoftAssertions.assertSoftly(softly -> {
            assertWholeTrueFalseOutcomeAndPoints(softly, "tfWrong", tfWrong, ItemOutcome.WRONG, "0", 3);
            assertWholeMatchingOutcomeAndPoints(softly, "matchWrong", matchWrong, ItemOutcome.WRONG, "0", 2, 3);
            assertWholeTrueFalseOutcomeAndPoints(softly, "childTfWrong", childTfWrong, ItemOutcome.WRONG, "0", 3);
            softly.assertThat(rolledZeroPlusOne.outcome()).as("rolledZeroPlusOne outcome").isEqualTo(ItemOutcome.PARTIAL);
            softly.assertThat(rolledZeroPlusOne.earnedPoints())
                    .as("rolledZeroPlusOne earnedPoints")
                    .isEqualByComparingTo("1.00");

            assertWholeTrueFalseOutcomeAndPoints(softly, "tfRight", tfRight, ItemOutcome.CORRECT, "2.00", 4);
            assertWholeTrueFalseOutcomeAndPoints(
                    softly, "tfFromSnapshotPoints", tfFromSnapshotPoints, ItemOutcome.CORRECT, "2.00", 4);
            assertWholeMatchingOutcomeAndPoints(softly, "matchRight", matchRight, ItemOutcome.CORRECT, "2.00", 3, 3);
            assertWholeTrueFalseOutcomeAndPoints(softly, "childTfRight", childTfRight, ItemOutcome.CORRECT, "2.00", 4);

            softly.assertThat(childScRight.outcome()).isEqualTo(ItemOutcome.CORRECT);
            softly.assertThat(childScRight.earnedPoints()).isEqualByComparingTo("1.00");
            softly.assertThat(childScWrong.outcome()).isEqualTo(ItemOutcome.WRONG);
            softly.assertThat(childScWrong.earnedPoints()).isEqualByComparingTo("0");

            softly.assertThat(rolledBothRight.outcome()).isEqualTo(ItemOutcome.CORRECT);
            softly.assertThat(rolledBothRight.earnedPoints()).isEqualByComparingTo("3.00");
            softly.assertThat(rolledBothRight.pointsMax()).isEqualByComparingTo("3.00");

            softly.assertThat(rolledTwoPlusZero.outcome()).isEqualTo(ItemOutcome.PARTIAL);
            softly.assertThat(rolledTwoPlusZero.earnedPoints()).isEqualByComparingTo("2.00");
            softly.assertThat(rolledTwoPlusZero.exactEarnedPoints()).isEqualTo(ExactRational.of(2, 1));

            softly.assertThat(thptqgChildTfFourOfFour.outcome()).isEqualTo(ItemOutcome.CORRECT);
            softly.assertThat(thptqgChildTfFourOfFour.earnedPoints()).isEqualByComparingTo("2.00");
            softly.assertThat(thptqgChildTfFourOfFour.gradingDetail()).containsEntry("scoringMethod", "COUNT_TABLE");

            softly.assertThat(thptqgChildTfThreeOfFour.outcome()).isEqualTo(ItemOutcome.PARTIAL);
            softly.assertThat(thptqgChildTfThreeOfFour.earnedPoints()).isEqualByComparingTo("1.00");
            softly.assertThat(thptqgChildTfThreeOfFour.gradingDetail()).containsEntry("scoringMethod", "COUNT_TABLE");
        });
    }

    @Test
    void wholeItemTrueFalseGradingDetailOmitsScoringMethod() throws Exception {
        JsonNode perStmt = MAPPER.readTree(TF_PER_STATEMENT_JSON);
        JsonNode countTable = MAPPER.readTree(TF_COUNT_TABLE_JSON);
        JsonNode threePerStmt = MAPPER.readTree(TF_THREE_STATEMENTS_TEMPLATE.formatted("PER_STATEMENT"));
        JsonNode setTfChild = perStmt;
        JsonNode dataset = loadTwoPointDataset();
        JsonNode standaloneTf = dataset.path("standaloneTrueFalse");
        JsonNode childTf = dataset.path("questionSet").path("body").path("children").get(0);
        BigDecimal two = standaloneTf.path("points").decimalValue();
        BigDecimal childTfMax = childTf.path("points").decimalValue();

        // Check PER_STATEMENT and 4-statement COUNT_TABLE before 3-statement COUNT_TABLE without scoreTable.
        SoftAssertions.assertSoftly(softly -> {
            assertWholeTrueFalseDetailKeys(softly, "perStmt:allRight", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, perStmt,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false)),
                    BigDecimal.ONE, TSA), 4);
            assertWholeTrueFalseDetailKeys(softly, "perStmt:threeWrong", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, perStmt,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", true)),
                    BigDecimal.ONE, TSA), 3);
            assertWholeTrueFalseDetailKeys(softly, "perStmt:threeBlank", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, perStmt,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true)),
                    BigDecimal.ONE, TSA), 3);
            assertWholeTrueFalseDetailKeys(softly, "perStmt:zeroMatched", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, perStmt,
                    new AnswerValue.TrueFalse(Map.of("s1", false, "s2", true, "s3", false, "s4", true)),
                    BigDecimal.ONE, TSA), 0);
            assertWholeTrueFalseDetailKeys(softly, "perStmt:emptyMap", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, perStmt,
                    new AnswerValue.TrueFalse(Map.of()), BigDecimal.ONE, TSA), 0);
            assertWholeTrueFalseDetailKeys(softly, "perStmt:null", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, perStmt, null, BigDecimal.ONE, TSA), 0);

            assertWholeTrueFalseDetailKeys(softly, "countTable:allRight", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, countTable,
                    new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", false)),
                    BigDecimal.ONE, TSA), 4);
            assertWholeTrueFalseDetailKeys(softly, "countTable:threeWrong", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, countTable,
                    new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", true)),
                    BigDecimal.ONE, TSA), 3);
            assertWholeTrueFalseDetailKeys(softly, "countTable:threeBlank", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, countTable,
                    new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true)),
                    BigDecimal.ONE, TSA), 3);
            assertWholeTrueFalseDetailKeys(softly, "countTable:allBlank", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, countTable,
                    new AnswerValue.TrueFalse(Map.of()), BigDecimal.ONE, TSA), 0);

            assertWholeTrueFalseDetailKeys(softly, "threePerStmt:allRight", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, threePerStmt,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true)),
                    BigDecimal.ONE, TSA), 3);
            assertWholeTrueFalseDetailKeys(softly, "threePerStmt:twoWrong", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, threePerStmt,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", false)),
                    BigDecimal.ONE, TSA), 2);
            assertWholeTrueFalseDetailKeys(softly, "threePerStmt:twoBlank", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, threePerStmt,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false)),
                    BigDecimal.ONE, TSA), 2);
            assertWholeTrueFalseDetailKeys(softly, "threePerStmt:allBlank", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, threePerStmt, null, BigDecimal.ONE, TSA), 0);

            assertWholeTrueFalseDetailKeys(softly, "setChildTf:wrong", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, setTfChild,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", true)),
                    BigDecimal.ONE, TSA), 3);
            assertWholeTrueFalseDetailKeys(softly, "setChildTf:right", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, setTfChild,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false)),
                    BigDecimal.ONE, TSA), 4);

            assertWholeTrueFalseDetailKeys(softly, "twoPtStandaloneTf:right", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, standaloneTf,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false)),
                    two, TSA), 4);
            assertWholeTrueFalseDetailKeys(softly, "twoPtStandaloneTf:snapshotPoints", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, standaloneTf,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false)),
                    null, TSA), 4);
            assertWholeTrueFalseDetailKeys(softly, "twoPtStandaloneTf:wrong", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, standaloneTf,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", true)),
                    two, TSA), 3);
            assertWholeTrueFalseDetailKeys(softly, "twoPtChildTf:right", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, childTf,
                    new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", false)),
                    childTfMax, TSA), 4);
            assertWholeTrueFalseDetailKeys(softly, "twoPtChildTf:wrong", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, childTf,
                    new AnswerValue.TrueFalse(Map.of("a", true, "b", false, "c", true, "d", true)),
                    childTfMax, TSA), 3);
        });

        JsonNode threeCountTable = MAPPER.readTree(TF_THREE_STATEMENTS_TEMPLATE.formatted("COUNT_TABLE"));
        SoftAssertions.assertSoftly(softly -> {
            assertWholeTrueFalseDetailKeys(softly, "threeCountTable:allRight", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, threeCountTable,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true)),
                    BigDecimal.ONE, TSA), 3);
            assertWholeTrueFalseDetailKeys(softly, "threeCountTable:twoWrong", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, threeCountTable,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", false)),
                    BigDecimal.ONE, TSA), 2);
            assertWholeTrueFalseDetailKeys(softly, "threeCountTable:twoBlank", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, threeCountTable,
                    new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false)),
                    BigDecimal.ONE, TSA), 2);
            assertWholeTrueFalseDetailKeys(softly, "threeCountTable:allBlank", ItemGrader.grade(
                    QuestionType.TRUE_FALSE, threeCountTable, null, BigDecimal.ONE, TSA), 0);
        });
    }

    @Test
    void wholeItemMatchingGradingDetailOmitsScoringMethodAndPairPointsEarned() throws Exception {
        JsonNode noReuseSnapshot = MAPPER.readTree(MATCHING_NO_REUSE_JSON);
        JsonNode reuseSnapshot = MAPPER.readTree(MATCHING_REUSE_JSON);
        JsonNode setMatchChild = MAPPER.readTree(SET_MATCH_CHILD_JSON);
        JsonNode standaloneMatch = loadTwoPointDataset().path("standaloneMatching");
        BigDecimal matchMax = standaloneMatch.path("points").decimalValue();

        SoftAssertions.assertSoftly(softly -> {
            assertWholeMatchingDetailKeys(softly, "noReuse:allRight", ItemGrader.grade(
                    QuestionType.MATCHING, noReuseSnapshot,
                    new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3", "l4", "r4")),
                    BigDecimal.ONE, TSA), 4, 4);
            assertWholeMatchingDetailKeys(softly, "noReuse:threeWrong", ItemGrader.grade(
                    QuestionType.MATCHING, noReuseSnapshot,
                    new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3", "l4", "r1_other")),
                    BigDecimal.ONE, TSA), 3, 4);
            assertWholeMatchingDetailKeys(softly, "noReuse:threeBlank", ItemGrader.grade(
                    QuestionType.MATCHING, noReuseSnapshot,
                    new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3")),
                    BigDecimal.ONE, TSA), 3, 4);
            assertWholeMatchingDetailKeys(softly, "noReuse:dupRight", ItemGrader.grade(
                    QuestionType.MATCHING, noReuseSnapshot,
                    new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r1", "l3", "r3", "l4", "r4")),
                    BigDecimal.ONE, TSA), 2, 4);

            assertWholeMatchingDetailKeys(softly, "reuse:correct", ItemGrader.grade(
                    QuestionType.MATCHING, reuseSnapshot,
                    new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r1", "l3", "r2")),
                    BigDecimal.ONE, TSA), 3, 3);
            assertWholeMatchingDetailKeys(softly, "reuse:wrongOne", ItemGrader.grade(
                    QuestionType.MATCHING, reuseSnapshot,
                    new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r1", "l3", "r1")),
                    BigDecimal.ONE, TSA), 2, 3);

            assertWholeMatchingDetailKeys(softly, "setChildMatch:right", ItemGrader.grade(
                    QuestionType.MATCHING, setMatchChild,
                    new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3")),
                    BigDecimal.ONE, TSA), 3, 3);
            assertWholeMatchingDetailKeys(softly, "setChildMatch:wrong", ItemGrader.grade(
                    QuestionType.MATCHING, setMatchChild,
                    new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r4")),
                    BigDecimal.ONE, TSA), 2, 3);

            assertWholeMatchingDetailKeys(softly, "twoPtMatch:right", ItemGrader.grade(
                    QuestionType.MATCHING, standaloneMatch,
                    new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3")),
                    matchMax, TSA), 3, 3);
            assertWholeMatchingDetailKeys(softly, "twoPtMatch:wrong", ItemGrader.grade(
                    QuestionType.MATCHING, standaloneMatch,
                    new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r4")),
                    matchMax, TSA), 2, 3);
        });
    }

    private JsonNode loadTwoPointDataset() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/attempt/tsa-grading/two-point-items.json")) {
            assertThat(in).as("/attempt/tsa-grading/two-point-items.json must exist on test classpath").isNotNull();
            return MAPPER.readTree(in);
        }
    }

    private static void assertDatasetItemReady(String label, JsonNode itemNode) throws Exception {
        QuestionBody body = MAPPER.treeToValue(itemNode.path("body"), QuestionBody.class);
        QuestionType type = QuestionType.valueOf(itemNode.path("type").asText());
        BigDecimal points = itemNode.path("points").decimalValue();
        String content = itemNode.path("content").asText(null);
        QuestionInput input = new QuestionInput(type, body, points, content, null, List.of(), List.of());
        QuestionBodyValidator.ReadinessResult readiness = QuestionBodyValidator.validateReady(
                input,
                new QuestionBodyValidator.ClassificationRequirement(true, true, true),
                true,
                QuestionAssetResolver.none());
        assertThat(readiness.ready()).as("%s readiness errors=%s", label, readiness.errors()).isTrue();
        assertThat(readiness.errors()).as("%s errors", label).isEmpty();
    }

    private static void assertWholeTrueFalseOutcomeAndPoints(
            SoftAssertions softly,
            String label,
            ItemGradeResult result,
            ItemOutcome expectedOutcome,
            String expectedPoints,
            int expectedMatched) {
        softly.assertThat(result.outcome())
                .as(label + " outcome")
                .isIn(WHOLE_OUTCOMES)
                .isEqualTo(expectedOutcome);
        softly.assertThat(result.earnedPoints())
                .as(label + " earnedPoints")
                .isEqualByComparingTo(expectedPoints);
        softly.assertThat(result.gradingDetail())
                .as(label + " matchedCount")
                .containsEntry("matchedCount", expectedMatched);
    }

    private static void assertWholeMatchingOutcomeAndPoints(
            SoftAssertions softly,
            String label,
            ItemGradeResult result,
            ItemOutcome expectedOutcome,
            String expectedPoints,
            int expectedMatched,
            int expectedPairCount) {
        softly.assertThat(result.outcome())
                .as(label + " outcome")
                .isIn(WHOLE_OUTCOMES)
                .isEqualTo(expectedOutcome);
        softly.assertThat(result.earnedPoints())
                .as(label + " earnedPoints")
                .isEqualByComparingTo(expectedPoints);
        assertMatchingPairMetadata(softly, label, result, expectedMatched, expectedPairCount);
    }

    private static void assertWholeTrueFalseDetailKeys(
            SoftAssertions softly, String label, ItemGradeResult result, int expectedMatched) {
        softly.assertThat(result.gradingDetail())
                .as(label + " omits scoringMethod")
                .doesNotContainKey("scoringMethod");
        softly.assertThat(result.gradingDetail())
                .as(label + " matchedCount")
                .containsEntry("matchedCount", expectedMatched);
    }

    private static void assertWholeMatchingDetailKeys(
            SoftAssertions softly,
            String label,
            ItemGradeResult result,
            int expectedMatched,
            int expectedPairCount) {
        softly.assertThat(result.gradingDetail())
                .as(label + " omits scoringMethod")
                .doesNotContainKey("scoringMethod");
        List<Map<String, Object>> pairs =
                assertMatchingPairMetadata(softly, label, result, expectedMatched, expectedPairCount);
        if (pairs != null) {
            for (int i = 0; i < pairs.size(); i++) {
                softly.assertThat(pairs.get(i))
                        .as(label + " pairResults[" + i + "] omits pointsEarned")
                        .doesNotContainKey("pointsEarned");
            }
        }
    }

    private static List<Map<String, Object>> assertMatchingPairMetadata(
            SoftAssertions softly,
            String label,
            ItemGradeResult result,
            int expectedMatched,
            int expectedPairCount) {
        softly.assertThat(result.gradingDetail())
                .as(label + " matchedCount")
                .containsEntry("matchedCount", expectedMatched);
        softly.assertThat(result.gradingDetail())
                .as(label + " pairCount")
                .containsEntry("pairCount", expectedPairCount);
        List<Map<String, Object>> pairs = pairResults(result);
        softly.assertThat(pairs).as(label + " pairResults size").hasSize(expectedPairCount);
        if (pairs != null) {
            for (int i = 0; i < pairs.size(); i++) {
                softly.assertThat(pairs.get(i))
                        .as(label + " pairResults[" + i + "] keys")
                        .containsKeys("leftId", "matched");
            }
        }
        return pairs;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> pairResults(ItemGradeResult result) {
        return (List<Map<String, Object>>) result.gradingDetail().get("pairResults");
    }
}
