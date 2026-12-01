package vn.unicom.thi360.exam.domain.solver;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.domain.solver.oracle.BruteForceOracle;
import vn.unicom.thi360.exam.domain.solver.oracle.OracleCase;
import vn.unicom.thi360.exam.domain.solver.oracle.OracleCase.Category;
import vn.unicom.thi360.exam.domain.solver.oracle.RandomCaseGenerator;
import vn.unicom.thi360.exam.domain.solver.oracle.WitnessValidator;
import vn.unicom.thi360.exam.domain.solver.oracle.WitnessValidator.Violation;

class TsaSolverOracleTest {

    private static final long SEED = 0x75A2026L;
    private static final int TOTAL_CASES = 2_000;
    private static final int MIN_PER_CATEGORY = 400;

    private final BruteForceOracle oracle = new BruteForceOracle();
    private final WitnessValidator validator = new WitnessValidator();
    private final PaperSolver solver = new PaperSolver();

    @Test
    @DisplayName("AC-1: đối chiếu bộ giải với oracle vét cạn trên ≥ 2.000 ca TSA ngẫu nhiên")
    void solverMatchesOracleOnTsaCases() {
        List<OracleCase> cases = new RandomCaseGenerator(SEED)
                .generateTsa(TOTAL_CASES, MIN_PER_CATEGORY);
        assertThat(cases).hasSizeGreaterThanOrEqualTo(TOTAL_CASES);

        Category[] tsaCategories = {
            Category.TSA_RANGED_SET_TOTAL,
            Category.TSA_ANSWER_TERMS,
            Category.TSA_TOPIC_MATRIX,
            Category.TSA_COMBINED
        };
        Map<Category, int[]> counts = new EnumMap<>(Category.class);
        for (Category c : tsaCategories) {
            counts.put(c, new int[4]); // [cases, oracleValid, oracleInvalid, solverAgree]
        }

        List<String> mismatches = new ArrayList<>();
        List<String> witnessViolations = new ArrayList<>();
        int totalOracleValid = 0;
        int totalOracleInvalid = 0;

        for (OracleCase testCase : cases) {
            Map<String, BruteForceOracle.Eval> expected =
                    oracle.evaluateAll(testCase.parts(), testCase.source());
            SolveOutcome outcome = solver.solveAll(testCase.parts(), testCase.source(),
                    SolveMode.check());
            int[] bucket = counts.get(testCase.category());
            bucket[0]++;

            boolean oracleAllValid =
                    expected.values().stream().allMatch(BruteForceOracle.Eval::valid);
            SolveStatus expectedStatus = oracleAllValid ? SolveStatus.VALID : SolveStatus.INVALID;
            if (oracleAllValid) {
                bucket[1]++;
                totalOracleValid++;
            } else {
                bucket[2]++;
                totalOracleInvalid++;
            }

            if (outcome.status() == expectedStatus) {
                bucket[3]++;
            } else {
                mismatches.add("case " + testCase.id() + " [" + testCase.category()
                        + "]: outcome " + outcome.status() + " != oracle " + expectedStatus);
            }

            if (outcome.status() == SolveStatus.UNCONFIRMED) {
                mismatches.add("case " + testCase.id() + ": solver returned UNCONFIRMED");
                continue;
            }

            for (PathResult result : outcome.results()) {
                BruteForceOracle.Eval eval = expected.get(BruteForceOracle.pathKey(result.path()));
                if (eval == null) {
                    mismatches.add("case " + testCase.id() + ": no oracle eval for path "
                            + BruteForceOracle.pathKey(result.path()));
                    continue;
                }
                if (result.status() != eval.status()) {
                    mismatches.add("case " + testCase.id() + ": path "
                            + BruteForceOracle.pathKey(result.path()) + " solver="
                            + result.status() + " oracle=" + eval.status());
                    continue;
                }
                if (eval.valid()) {
                    List<Violation> violations = validator.validate(result, testCase.source());
                    for (Violation v : violations) {
                        witnessViolations.add("case " + testCase.id() + " "
                                + BruteForceOracle.pathKey(result.path()) + ": " + v);
                    }
                }
            }
        }

        System.out.printf("[tsa-oracle] seed=0x%X total=%d oracleValid=%d oracleInvalid=%d%n",
                SEED, cases.size(), totalOracleValid, totalOracleInvalid);
        for (Category c : tsaCategories) {
            int[] b = counts.get(c);
            System.out.printf(
                    "[tsa-oracle] %-22s cases=%d oracleVALID=%d oracleINVALID=%d agree=%d%n",
                    c, b[0], b[1], b[2], b[3]);
            assertThat(b[0]).as("count %s", c).isGreaterThanOrEqualTo(MIN_PER_CATEGORY);
            assertThat(b[1]).as("oracleVALID %s", c).isGreaterThan(0);
            assertThat(b[2]).as("oracleINVALID %s", c).isGreaterThan(0);
        }

        assertThat(mismatches).as("solver/oracle mismatches").isEmpty();
        assertThat(witnessViolations).as("witness violations").isEmpty();
    }

    @Test
    @DisplayName("AC-1 bổ sung: cùng mã dạng tập định dạng rời nhau (EXACT + AT_LEAST, REST)")
    void oracleAndSolverAgreeOnSameCodeDisjointFormatTerms() {
        SubjectQuota.AnswerQuotas aq = new SubjectQuota.AnswerQuotas(
                List.of(
                        new DimensionQuota("SHORT_ANSWER", 1),
                        new DimensionQuota("SHORT_ANSWER", 1)),
                QuotaUnit.COUNT,
                List.of(
                        new AnswerTerm(Set.of("INTEGER"), false),
                        new AnswerTerm(Set.of("DECIMAL", "FRACTION"), true)));
        SubjectQuota quota = new SubjectQuota(aq, null);
        SectionOnPath sec = new SectionOnPath("MATH", "sec-fmt", 3, quota,
                List.of(GroupQuota.single("g1", 3)));

        PathCandidate intSa = sa("int", "INTEGER");
        PathCandidate decSa = sa("dec", "DECIMAL");
        PathCandidate textSa = sa("text", "TEXT");
        PathCandidate mc = PathCandidate.standalone("mc", 1, "MULTIPLE_CHOICE", "G10", "NB",
                BigDecimal.ONE);

        // Không có đơn vị REST hợp lệ (TEXT bị chặn khỏi REST vì SHORT_ANSWER có EXACT)
        CandidateSource inadmissible = g -> List.of(intSa, decSa, textSa);
        assertThat(oracle.solveSubpath(List.of(sec), inadmissible)).isFalse();
        PathResult resBad = solver.solvePath(SolvePath.of(0, List.of(sec)), inadmissible,
                SolveMode.check());
        assertThat(resBad.status()).isEqualTo(SolveStatus.INVALID);

        // MULTIPLE_CHOICE không có EXACT nên vào REST hợp lệ
        CandidateSource validPool = g -> List.of(intSa, decSa, mc);
        assertThat(oracle.solveSubpath(List.of(sec), validPool)).isTrue();
        PathResult resGood = solver.solvePath(SolvePath.of(0, List.of(sec)), validPool,
                SolveMode.check());
        assertThat(resGood.status()).isEqualTo(SolveStatus.VALID);
        assertThat(validator.validate(resGood, validPool)).isEmpty();
    }

    @Test
    @DisplayName("Kiểm chứng tay oracle và WitnessValidator cho mọi quy tắc mới của TSA")
    void oracleAndValidatorEnforceAllTsaRules() {
        GroupQuota ranged = GroupQuota.rangedSet("rg", 7,
                new GroupQuota.SetRange(2, 2, 3, 4), null);
        SectionOnPath secRanged = new SectionOnPath("PHYS", "sec-r", 7, SubjectQuota.NONE,
                List.of(ranged), null, new SectionOnPath.SetTotal(2, 2));
        PathCandidate s3a = setCand("s3a", 3);
        PathCandidate s4a = setCand("s4a", 4);
        PathCandidate s2a = setCand("s2a", 2);
        CandidateSource rangedSrc = g -> List.of(s2a, s3a, s4a);
        assertThat(oracle.solveSubpath(List.of(secRanged), rangedSrc)).isTrue();

        PathResult rangedValid = PathResult.valid(SolvePath.of(0, List.of(secRanged)),
                List.of(new SubjectWitness("PHYS", 7, List.of(new GroupWitness("rg",
                        List.of(new QuestionPick("s3a", 1), new QuestionPick("s4a", 1)))))));
        assertThat(validator.validate(rangedValid, rangedSrc)).isEmpty();

        SectionOnPath badSetTotal = new SectionOnPath("PHYS", "sec-r2", 7, SubjectQuota.NONE,
                List.of(ranged), null, new SectionOnPath.SetTotal(3, 3));
        assertThat(oracle.solveSubpath(List.of(badSetTotal), rangedSrc)).isFalse();
        PathResult rangedBadTotal = PathResult.valid(SolvePath.of(0, List.of(badSetTotal)),
                rangedValid.witness());
        assertThat(codes(validator.validate(rangedBadTotal, rangedSrc)))
                .contains("SECTION_SET_TOTAL");

        PathResult badRangedSize = PathResult.valid(SolvePath.of(0, List.of(secRanged)),
                List.of(new SubjectWitness("PHYS", 7, List.of(new GroupWitness("rg",
                        List.of(new QuestionPick("s2a", 1), new QuestionPick("s3a", 1)))))));
        assertThat(codes(validator.validate(badRangedSize, rangedSrc)))
                .contains("RANGED_SET_SIZE_MISMATCH", "GROUP_COUNT_MISMATCH");

        TopicCell cell1 = new TopicCell("r1", Set.of("n1", "n2"), "G12", "VD", 1);
        TopicCell cell2 = new TopicCell("r2", Set.of("n2"), "G12", "VD", 1);
        SubjectQuota topicQuota = new SubjectQuota(null, null, List.of(), List.of(), List.of(),
                false, List.of(cell1, cell2));
        SectionOnPath secTopic = new SectionOnPath("CHEM", "sec-t", 2, topicQuota,
                List.of(GroupQuota.single("gt", 2)));

        PathCandidate onlyOwn = new PathCandidate("u1", 1, null, null,
                List.of(new CountingUnit(null, "SINGLE_CHOICE", "G10", "NB", List.of("n2"),
                        List.of(), BigDecimal.ONE, "SINGLE_CHOICE", null, "G12", "VD")));
        PathCandidate missingOwn = new PathCandidate("u2", 1, null, null,
                List.of(new CountingUnit(null, "SINGLE_CHOICE", "G12", "VD", List.of("n2"),
                        List.of(), BigDecimal.ONE, "SINGLE_CHOICE", null, null, null)));
        PathCandidate secondOwn = new PathCandidate("u3", 1, null, null,
                List.of(new CountingUnit(null, "SINGLE_CHOICE", "G12", "VD", List.of("n1"),
                        List.of(), BigDecimal.ONE, "SINGLE_CHOICE", null, "G12", "VD")));

        // u1 khớp cả 2 ô nhưng chỉ đếm cho tối đa 1 ô; u2 thiếu own* nên không khớp ô nào
        assertThat(oracle.solveSubpath(List.of(secTopic), g -> List.of(onlyOwn, missingOwn)))
                .isFalse();
        assertThat(oracle.solveSubpath(List.of(secTopic), g -> List.of(onlyOwn, secondOwn)))
                .isTrue();

        CandidateSource topicSrc = g -> List.of(onlyOwn, secondOwn);
        PathResult goodTopicWitness = PathResult.valid(SolvePath.of(0, List.of(secTopic)),
                List.of(new SubjectWitness("CHEM", 2, List.of(new GroupWitness("gt", List.of(
                        new QuestionPick("u1", 1, List.of(
                                new TopicAssignment("TOPIC_MATRIX", "sec-t", "r2/VD", 0))),
                        new QuestionPick("u3", 1, List.of(
                                new TopicAssignment("TOPIC_MATRIX", "sec-t", "r1/VD", 0)))))))));
        assertThat(validator.validate(goodTopicWitness, topicSrc)).isEmpty();

        PathResult doubleAssigned = PathResult.valid(SolvePath.of(0, List.of(secTopic)),
                List.of(new SubjectWitness("CHEM", 2, List.of(new GroupWitness("gt", List.of(
                        new QuestionPick("u1", 1, List.of(
                                new TopicAssignment("TOPIC_MATRIX", "sec-t", "r1/VD", 0),
                                new TopicAssignment("TOPIC_MATRIX", "sec-t", "r2/VD", 0))),
                        new QuestionPick("u3", 1, List.of())))))));
        assertThat(codes(validator.validate(doubleAssigned, topicSrc)))
                .contains("TOPIC_MATRIX_DOUBLE_ASSIGNED", "TOPIC_MATRIX_UNDER_MIN");
    }

    @Test
    @DisplayName("danh sách toàn \"Đúng\" (hai và ba tham số) có tổng nhỏ hơn số câu: oracle, bộ giải, validator cùng từ chối")
    void exactOnlyListsBelowTotalAreInfeasibleEverywhere() {
        List<PathCandidate> pool = List.of(sa("i1", "INTEGER"), sa("i2", "INTEGER"),
                new PathCandidate("tf1", 1, null, null, List.of(CountingUnit.standalone("TRUE_FALSE", "G10", "NB", BigDecimal.ONE))),
                new PathCandidate("tf2", 1, null, null, List.of(CountingUnit.standalone("TRUE_FALSE", "G10", "NB", BigDecimal.ONE))));
        CandidateSource src = g -> pool;
        List<SubjectQuota.AnswerQuotas> lists = List.of(
                new SubjectQuota.AnswerQuotas(List.of(new DimensionQuota("SHORT_ANSWER", 2)), QuotaUnit.COUNT),
                new SubjectQuota.AnswerQuotas(List.of(new DimensionQuota("SHORT_ANSWER", 2)), QuotaUnit.COUNT,
                        List.of(new AnswerTerm(Set.of("INTEGER"), false))));
        for (SubjectQuota.AnswerQuotas aq : lists) {
            SectionOnPath sec = new SectionOnPath("MATH", "sec-x", 4, new SubjectQuota(aq, null),
                    List.of(GroupQuota.single("g", 4)));
            assertThat(oracle.solveSubpath(List.of(sec), src)).isFalse();
            assertThat(solver.solvePath(SolvePath.of(0, List.of(sec)), src, SolveMode.check()).status())
                    .isEqualTo(SolveStatus.INVALID);
            PathResult forged = PathResult.valid(SolvePath.of(0, List.of(sec)), List.of(new SubjectWitness("MATH", 4,
                    List.of(new GroupWitness("g", List.of(new QuestionPick("i1", 1), new QuestionPick("i2", 1),
                            new QuestionPick("tf1", 1), new QuestionPick("tf2", 1)))))));
            assertThat(codes(validator.validate(forged, src))).contains("SUBJECT_ANSWER_UNDECLARED");
        }
    }

    private static PathCandidate sa(String id, String format) {
        return new PathCandidate(id, 1, null, null, List.of(
                new CountingUnit(null, "SHORT_ANSWER", "G10", "NB", List.of(), List.of(),
                        BigDecimal.ONE, "SHORT_ANSWER", format, "G10", "NB")));
    }

    private static PathCandidate setCand(String id, int size) {
        List<CountingUnit> units = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            units.add(new CountingUnit(id + "-c" + i, "SINGLE_CHOICE", "G10", "NB", List.of(),
                    List.of(), BigDecimal.ONE, "SINGLE_CHOICE", null, "G10", "NB"));
        }
        return new PathCandidate(id, 1, id, null, units);
    }

    private static Set<String> codes(List<Violation> violations) {
        Set<String> out = new HashSet<>();
        for (Violation v : violations) {
            out.add(v.code());
        }
        return out;
    }
}
