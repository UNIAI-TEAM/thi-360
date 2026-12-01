package vn.unicom.thi360.exam.domain.solver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.G10;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.NB;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.SA;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.SC;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.dim;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.path;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.source;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class AnswerAtLeastTest {

    private static final String TF = "TRUE_FALSE";
    private static final String MC = "MULTIPLE_CHOICE";
    private static final String INTEGER = "INTEGER";
    private static final String DECIMAL = "DECIMAL";
    private static final String FRACTION = "FRACTION";
    private static final String TEXT = "TEXT";
    private static final String QUANTITATIVE_KEY = "SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}";
    private static final long[] SEEDS = {1L, 7L, 42L, 101L, 999L};

    private final PaperSolver solver = new PaperSolver();

    private static PathCandidate single(String id, String answerType, String format) {
        CountingUnit unit = new CountingUnit(null, answerType, G10, NB, List.of(), List.of(), null,
                answerType, format, null, null);
        return new PathCandidate(id, 1, null, null, List.of(unit));
    }

    private static CountingUnit child(String childId, String answerType, String format) {
        return new CountingUnit(childId, answerType, G10, NB, List.of(), List.of(), null,
                answerType, format, null, null);
    }

    private static PathCandidate set(String id, CountingUnit... units) {
        return new PathCandidate(id, 1, id, null, List.of(units));
    }

    private static AnswerTerm exact(String... formats) {
        return formats.length == 0 ? AnswerTerm.EXACT_ANY : new AnswerTerm(Set.of(formats), false);
    }

    private static AnswerTerm atLeast(String... formats) {
        return new AnswerTerm(Set.of(formats), true);
    }

    private static SubjectQuota.AnswerQuotas quotas(List<DimensionQuota> items, List<AnswerTerm> terms) {
        return new SubjectQuota.AnswerQuotas(items, QuotaUnit.COUNT, terms);
    }

    private static SectionOnPath section(String subjectCode, int count, SubjectQuota.AnswerQuotas answerQuotas,
            GroupQuota... groups) {
        return new SectionOnPath(subjectCode, subjectCode + "-S", count,
                new SubjectQuota(answerQuotas, null), List.of(groups));
    }

    private static boolean unitMatches(String code, Set<String> formats, CountingUnit unit) {
        if (!code.equals(unit.quotaAnswerType())) {
            return false;
        }
        if (formats.isEmpty()) {
            return true;
        }
        return unit.answerFormat() != null && formats.contains(unit.answerFormat());
    }

    private static List<CountingUnit> collectWitnessUnits(PathResult result, Map<String, PathCandidate> byId) {
        List<CountingUnit> units = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        for (SubjectWitness sw : result.witness()) {
            for (GroupWitness gw : sw.groups()) {
                for (QuestionPick pick : gw.picks()) {
                    assertThat(seenIds.add(pick.questionId())).as("trùng questionId %s", pick.questionId()).isTrue();
                    PathCandidate cand = byId.get(pick.questionId());
                    assertThat(cand).as("ứng viên %s không có trong nguồn", pick.questionId()).isNotNull();
                    for (CountingUnit unit : cand.units()) {
                        if (unit.childId() != null) {
                            assertThat(seenIds.add(unit.childId())).as("trùng childId %s", unit.childId()).isTrue();
                        }
                        units.add(unit);
                    }
                }
            }
        }
        return units;
    }

    private static Map<String, PathCandidate> indexPool(List<PathCandidate> pool) {
        Map<String, PathCandidate> byId = new HashMap<>();
        for (PathCandidate cand : pool) {
            byId.put(cand.questionId(), cand);
        }
        return byId;
    }

    private static void assertWitnessSatisfies(PathResult result, List<PathCandidate> pool,
            SubjectQuota.AnswerQuotas quotas, int expectedTotal) {
        assertThat(result.status()).isEqualTo(SolveStatus.VALID);
        List<CountingUnit> units = collectWitnessUnits(result, indexPool(pool));
        assertThat(units).hasSize(expectedTotal);

        List<DimensionQuota> items = quotas.items();
        List<AnswerTerm> terms = quotas.terms();
        Set<String> exactCodes = new HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            if (!terms.get(i).atLeast()) {
                exactCodes.add(items.get(i).code());
            }
        }

        int[] counts = new int[items.size()];
        int exactSum = 0;
        for (int i = 0; i < items.size(); i++) {
            if (!terms.get(i).atLeast()) {
                exactSum += items.get(i).quota();
            }
        }

        int restCount = 0;
        for (CountingUnit unit : units) {
            int exactMatches = 0;
            boolean atLeastMatch = false;
            for (int i = 0; i < items.size(); i++) {
                if (!unitMatches(items.get(i).code(), terms.get(i).formats(), unit)) {
                    continue;
                }
                counts[i]++;
                if (terms.get(i).atLeast()) {
                    atLeastMatch = true;
                } else {
                    exactMatches++;
                }
            }
            assertThat(exactMatches).as("đơn vị khớp nhiều hơn một mục EXACT").isLessThanOrEqualTo(1);
            if (exactMatches == 0) {
                restCount++;
                boolean eligibleForRest = atLeastMatch || !exactCodes.contains(unit.quotaAnswerType());
                assertThat(eligibleForRest)
                        .as("đơn vị (%s/%s) không hợp lệ cho phần REST",
                                unit.quotaAnswerType(), unit.answerFormat())
                        .isTrue();
            }
        }

        for (int i = 0; i < items.size(); i++) {
            if (terms.get(i).atLeast()) {
                if (items.get(i).quota() > 0) {
                    assertThat(counts[i]).as("mục AT_LEAST %s", items.get(i).code())
                            .isGreaterThanOrEqualTo(items.get(i).quota());
                }
            } else {
                assertThat(counts[i]).as("mục EXACT %s", items.get(i).code())
                        .isEqualTo(items.get(i).quota());
            }
        }
        assertThat(restCount).isEqualTo(expectedTotal - exactSum);
    }

    @Nested
    class GroupA_ExactAndAtLeast {

        private final SubjectQuota.AnswerQuotas quota = quotas(
                List.of(dim(SC, 10), dim(SA, 1)),
                List.of(exact(), atLeast(INTEGER, DECIMAL, FRACTION)));

        @Test
        void tenSingleTwoNumericOneTrueFalseIsValid() {
            List<PathCandidate> pool = new ArrayList<>();
            IntStream.range(0, 10).forEach(i -> pool.add(single("sc" + i, SC, null)));
            pool.add(single("sa-int", SA, INTEGER));
            pool.add(single("sa-dec", SA, DECIMAL));
            pool.add(single("tf0", TF, null));

            PathResult result = solver.solvePath(
                    path(section("HOA", 13, quota, GroupQuota.single("g", 13))),
                    source(pool), SolveMode.check());

            assertWitnessSatisfies(result, pool, quota, 13);
        }

        @Test
        void elevenSingleAndTwoNumericIsInvalid() {
            List<PathCandidate> pool = new ArrayList<>();
            IntStream.range(0, 11).forEach(i -> pool.add(single("sc" + i, SC, null)));
            pool.add(single("sa0", SA, INTEGER));
            pool.add(single("sa1", SA, DECIMAL));

            PathResult result = solver.solvePath(
                    path(section("HOA", 13, quota, GroupQuota.single("g", 13))),
                    source(pool), SolveMode.check());

            assertThat(result.status()).isEqualTo(SolveStatus.INVALID);
        }

        @Test
        void eleventhSingleAsSetChildIsInvalid() {
            List<PathCandidate> singles = IntStream.range(0, 10)
                    .mapToObj(i -> single("sc" + i, SC, null))
                    .toList();
            PathCandidate badSet = set("set-bad",
                    child("set-bad:0", SC, null),
                    child("set-bad:1", SA, DECIMAL),
                    child("set-bad:2", SA, FRACTION));
            SectionOnPath sec = section("HOA", 13, quota,
                    GroupQuota.single("singles", 10),
                    GroupQuota.set("sets", 1, 3, null));

            PathResult bad = solver.solvePath(path(sec),
                    source(Map.of("singles", singles, "sets", List.of(badSet))),
                    SolveMode.check());
            assertThat(bad.status()).isEqualTo(SolveStatus.INVALID);

            PathCandidate goodSet = set("set-good",
                    child("set-good:0", TF, null),
                    child("set-good:1", SA, DECIMAL),
                    child("set-good:2", SA, FRACTION));
            List<PathCandidate> combinedPool = new ArrayList<>(singles);
            combinedPool.add(goodSet);
            PathResult good = solver.solvePath(path(sec),
                    source(Map.of("singles", singles, "sets", List.of(goodSet))),
                    SolveMode.check());
            assertWitnessSatisfies(good, combinedPool, quota, 13);
        }

        @Test
        void noNumericOrOnlyTextShortAnswerIsInvalid() {
            List<PathCandidate> noNumericPool = new ArrayList<>();
            IntStream.range(0, 10).forEach(i -> noNumericPool.add(single("sc" + i, SC, null)));
            IntStream.range(0, 3).forEach(i -> noNumericPool.add(single("tf" + i, TF, null)));

            PathResult noNumeric = solver.solvePath(
                    path(section("HOA", 13, quota, GroupQuota.single("g", 13))),
                    source(noNumericPool), SolveMode.check());
            assertThat(noNumeric.status()).isEqualTo(SolveStatus.INVALID);
            assertThat(noNumeric.failingQuota())
                    .isEqualTo(new QuotaRef("HOA", "HOA-S", "ANSWER_AT_LEAST", QUANTITATIVE_KEY));

            List<PathCandidate> textOnlyPool = new ArrayList<>();
            IntStream.range(0, 10).forEach(i -> textOnlyPool.add(single("sc" + i, SC, null)));
            IntStream.range(0, 3).forEach(i -> textOnlyPool.add(single("txt" + i, SA, TEXT)));

            PathResult textOnly = solver.solvePath(
                    path(section("HOA", 13, quota, GroupQuota.single("g", 13))),
                    source(textOnlyPool), SolveMode.check());
            assertThat(textOnly.status()).isEqualTo(SolveStatus.INVALID);
            assertThat(textOnly.failingQuota())
                    .isEqualTo(new QuotaRef("HOA", "HOA-S", "ANSWER_AT_LEAST", QUANTITATIVE_KEY));
        }
    }

    @Nested
    class GroupB_OnlyAtLeastScienceTemplate {

        private final SubjectQuota.AnswerQuotas quota = quotas(
                List.of(dim(SA, 1)),
                List.of(atLeast(INTEGER, DECIMAL, FRACTION)));

        @Test
        void setWithOneDecimalAndOneUnformattedShortAnswerIsValid() {
            PathCandidate cand = set("s1",
                    child("s1:0", SA, DECIMAL),
                    child("s1:1", SA, null));
            List<PathCandidate> pool = List.of(cand);

            PathResult result = solver.solvePath(
                    path(section("LY", 2, quota, GroupQuota.set("sets", 1, 2, null))),
                    source(pool), SolveMode.check());

            assertWitnessSatisfies(result, pool, quota, 2);
        }

        @Test
        void setWithTwoUnformattedShortAnswerChildrenIsInvalid() {
            PathCandidate cand = set("s2",
                    child("s2:0", SA, null),
                    child("s2:1", SA, null));

            PathResult result = solver.solvePath(
                    path(section("LY", 2, quota, GroupQuota.set("sets", 1, 2, null))),
                    source(List.of(cand)), SolveMode.check());

            assertThat(result.status()).isEqualTo(SolveStatus.INVALID);
            assertThat(result.failingQuota())
                    .isEqualTo(new QuotaRef("LY", "LY-S", "ANSWER_AT_LEAST", QUANTITATIVE_KEY));
        }
    }

    @Nested
    class GroupC_MultipleExactAndAtLeast {

        private final SubjectQuota.AnswerQuotas quota = quotas(
                List.of(dim(SC, 5), dim(TF, 4), dim(SA, 2)),
                List.of(exact(), exact(), atLeast(INTEGER, DECIMAL, FRACTION)));

        @Test
        void exactFiveFourAndAtLeastTwoNumericIsValid() {
            List<PathCandidate> poolTwoNumeric = new ArrayList<>();
            IntStream.range(0, 5).forEach(i -> poolTwoNumeric.add(single("sc" + i, SC, null)));
            IntStream.range(0, 4).forEach(i -> poolTwoNumeric.add(single("tf" + i, TF, null)));
            poolTwoNumeric.add(single("sa0", SA, INTEGER));
            poolTwoNumeric.add(single("sa1", SA, FRACTION));
            poolTwoNumeric.add(single("mc0", MC, null));
            poolTwoNumeric.add(single("mc1", MC, null));

            PathResult resTwo = solver.solvePath(
                    path(section("SINH", 13, quota, GroupQuota.single("g", 13))),
                    source(poolTwoNumeric), SolveMode.check());
            assertWitnessSatisfies(resTwo, poolTwoNumeric, quota, 13);

            List<PathCandidate> poolThreeNumeric = new ArrayList<>();
            IntStream.range(0, 5).forEach(i -> poolThreeNumeric.add(single("sc" + i, SC, null)));
            IntStream.range(0, 4).forEach(i -> poolThreeNumeric.add(single("tf" + i, TF, null)));
            IntStream.range(0, 3).forEach(i -> poolThreeNumeric.add(single("sa" + i, SA, DECIMAL)));
            poolThreeNumeric.add(single("mc0", MC, null));

            PathResult resThree = solver.solvePath(
                    path(section("SINH", 13, quota, GroupQuota.single("g", 13))),
                    source(poolThreeNumeric), SolveMode.check());
            assertWitnessSatisfies(resThree, poolThreeNumeric, quota, 13);
        }

        @Test
        void onlyThreeNumericForFourRestWithoutOtherTypesIsInvalid() {
            List<PathCandidate> pool = new ArrayList<>();
            IntStream.range(0, 6).forEach(i -> pool.add(single("sc" + i, SC, null)));
            IntStream.range(0, 5).forEach(i -> pool.add(single("tf" + i, TF, null)));
            IntStream.range(0, 3).forEach(i -> pool.add(single("sa" + i, SA, INTEGER)));

            PathResult result = solver.solvePath(
                    path(section("SINH", 13, quota, GroupQuota.single("g", 13))),
                    source(pool), SolveMode.check());

            assertThat(result.status()).isEqualTo(SolveStatus.INVALID);
        }
    }

    @Nested
    class GroupD_DisjointFormatExactAndCounterfactual {

        private final SubjectQuota.AnswerQuotas quota = quotas(
                List.of(dim(SA, 5), dim(SA, 5)),
                List.of(exact(INTEGER), exact(DECIMAL)));

        @Test
        void sixIntegerAndSixDecimalSatisfiesExactCountsAcrossCheckAndFiveSeeds() {
            List<PathCandidate> pool = new ArrayList<>();
            IntStream.range(0, 6).forEach(i -> pool.add(single("int" + i, SA, INTEGER)));
            IntStream.range(0, 6).forEach(i -> pool.add(single("dec" + i, SA, DECIMAL)));

            List<SolveMode> modes = new ArrayList<>();
            modes.add(SolveMode.check());
            for (long seed : SEEDS) {
                modes.add(SolveMode.generate(seed));
            }
            Map<String, PathCandidate> byId = indexPool(pool);
            for (SolveMode mode : modes) {
                PathResult result = solver.solvePath(
                        path(section("TOAN", 10, quota, GroupQuota.single("g", 10))),
                        source(pool), mode);
                assertWitnessSatisfies(result, pool, quota, 10);
                List<CountingUnit> picked = collectWitnessUnits(result, byId);
                assertThat(picked.stream().filter(u -> INTEGER.equals(u.answerFormat())).count()).isEqualTo(5);
                assertThat(picked.stream().filter(u -> DECIMAL.equals(u.answerFormat())).count()).isEqualTo(5);
            }
        }

        @Test
        void twelveIntegerWithoutDecimalIsInvalid() {
            List<PathCandidate> pool = IntStream.range(0, 12)
                    .mapToObj(i -> single("int" + i, SA, INTEGER))
                    .toList();

            PathResult result = solver.solvePath(
                    path(section("TOAN", 10, quota, GroupQuota.single("g", 10))),
                    source(pool), SolveMode.check());

            assertThat(result.status()).isEqualTo(SolveStatus.INVALID);
        }

        @Test
        void tenFixedIdsCounterfactual() {
            List<PathCandidate> allInteger = IntStream.range(0, 10)
                    .mapToObj(i -> single("q" + i, SA, INTEGER))
                    .toList();
            PathResult invalid = solver.solvePath(
                    path(section("TOAN", 10, quota, GroupQuota.single("g", 10))),
                    source(allInteger), SolveMode.check());
            assertThat(invalid.status()).isEqualTo(SolveStatus.INVALID);

            List<PathCandidate> splitFiveAndFive = new ArrayList<>(10);
            for (int i = 0; i < 10; i++) {
                splitFiveAndFive.add(single("q" + i, SA, i < 5 ? INTEGER : DECIMAL));
            }
            Map<String, PathCandidate> byId = indexPool(splitFiveAndFive);
            List<SolveMode> modes = new ArrayList<>();
            modes.add(SolveMode.check());
            for (long seed : SEEDS) {
                modes.add(SolveMode.generate(seed));
            }
            for (SolveMode mode : modes) {
                PathResult valid = solver.solvePath(
                        path(section("TOAN", 10, quota, GroupQuota.single("g", 10))),
                        source(splitFiveAndFive), mode);
                assertWitnessSatisfies(valid, splitFiveAndFive, quota, 10);
                List<CountingUnit> picked = collectWitnessUnits(valid, byId);
                assertThat(picked.stream().filter(u -> INTEGER.equals(u.answerFormat())).count()).isEqualTo(5);
                assertThat(picked.stream().filter(u -> DECIMAL.equals(u.answerFormat())).count()).isEqualTo(5);
            }
        }
    }

    @Nested
    class GroupE_AtLeastZero {

        @Test
        void atLeastZeroImposesNoRequirementAndDoesNotForbidType() {
            SubjectQuota.AnswerQuotas quota = quotas(
                    List.of(dim(SC, 2), dim(SA, 0)),
                    List.of(exact(), atLeast(INTEGER, DECIMAL, FRACTION)));

            List<PathCandidate> withoutSa = List.of(
                    single("sc0", SC, null), single("sc1", SC, null),
                    single("tf0", TF, null), single("tf1", TF, null));
            PathResult resWithout = solver.solvePath(
                    path(section("LY", 4, quota, GroupQuota.single("g", 4))),
                    source(withoutSa), SolveMode.check());
            assertWitnessSatisfies(resWithout, withoutSa, quota, 4);

            List<PathCandidate> withSa = List.of(
                    single("sc0", SC, null), single("sc1", SC, null),
                    single("sa0", SA, INTEGER), single("sa1", SA, DECIMAL));
            PathResult resWith = solver.solvePath(
                    path(section("LY", 4, quota, GroupQuota.single("g", 4))),
                    source(withSa), SolveMode.check());
            assertWitnessSatisfies(resWith, withSa, quota, 4);
        }

        @Test
        void atLeastZeroStillMakesMatchingFormatEligibleForRest() {
            SubjectQuota.AnswerQuotas quota = quotas(
                    List.of(dim(SA, 1), dim(SA, 0)),
                    List.of(exact(INTEGER), atLeast(DECIMAL)));

            List<PathCandidate> eligible = List.of(
                    single("i0", SA, INTEGER), single("d0", SA, DECIMAL), single("d1", SA, DECIMAL));
            PathResult valid = solver.solvePath(
                    path(section("LY", 3, quota, GroupQuota.single("g", 3))),
                    source(eligible), SolveMode.check());
            assertWitnessSatisfies(valid, eligible, quota, 3);

            List<PathCandidate> ineligible = List.of(
                    single("i0", SA, INTEGER), single("t0", SA, TEXT), single("t1", SA, TEXT));
            PathResult invalid = solver.solvePath(
                    path(section("LY", 3, quota, GroupQuota.single("g", 3))),
                    source(ineligible), SolveMode.check());
            assertThat(invalid.status()).isEqualTo(SolveStatus.INVALID);
        }
    }

    @Nested
    class GroupF_LegacyTwoArgEquivalence {

        @Test
        void prepProducesSameKeysQuotasAndRefsForCountAndPercent() {
            QuotaApportioner apportioner = new LargestRemainderApportioner();
            List<DimensionQuota> countItems = List.of(dim(SC, 7), dim(SA, 3));
            List<DimensionQuota> percentItems = List.of(dim(SC, 65), dim(SA, 35));

            for (var spec : List.of(
                    Map.entry(QuotaUnit.COUNT, countItems),
                    Map.entry(QuotaUnit.PERCENT, percentItems))) {
                QuotaUnit unit = spec.getKey();
                List<DimensionQuota> items = spec.getValue();
                int total = unit == QuotaUnit.COUNT ? 10 : 17;

                SubjectQuota.AnswerQuotas twoArg = new SubjectQuota.AnswerQuotas(items, unit);
                SubjectQuota.AnswerQuotas explicit = new SubjectQuota.AnswerQuotas(
                        items, unit, Collections.nCopies(items.size(), AnswerTerm.EXACT_ANY));

                SectionOnPath sLegacy = section("MATH", total, twoArg, GroupQuota.single("g", total));
                SectionOnPath sExplicit = section("MATH", total, explicit, GroupQuota.single("g", total));

                List<PathCandidate> pool = List.of(single("q0", SC, null), single("q1", SA, INTEGER));
                Prep.SubproblemContext ctxLegacy = Prep.prepare(
                        new Prep.Subproblem("MATH", total, List.of(sLegacy)),
                        List.of(pool), apportioner, () -> {}, new String[1], new String[1]);
                Prep.SubproblemContext ctxExplicit = Prep.prepare(
                        new Prep.Subproblem("MATH", total, List.of(sExplicit)),
                        List.of(pool), apportioner, () -> {}, new String[1], new String[1]);

                assertThat(ctxLegacy).isNotNull();
                assertThat(ctxExplicit).isNotNull();
                List<Prep.Requirement> legacyAnswerReqs = ctxLegacy.reqs().subList(
                        ctxLegacy.subjectBlocks()[0][0], ctxLegacy.subjectBlocks()[0][1]);
                List<Prep.Requirement> explicitAnswerReqs = ctxExplicit.reqs().subList(
                        ctxExplicit.subjectBlocks()[0][0], ctxExplicit.subjectBlocks()[0][1]);

                assertThat(explicitAnswerReqs).hasSameSizeAs(legacyAnswerReqs);
                for (int i = 0; i < legacyAnswerReqs.size(); i++) {
                    Prep.Requirement lr = legacyAnswerReqs.get(i);
                    Prep.Requirement er = explicitAnswerReqs.get(i);
                    assertThat(er.kind()).isEqualTo(lr.kind());
                    assertThat(er.key()).isEqualTo(lr.key()).startsWith("ans:");
                    assertThat(er.quota()).isEqualTo(lr.quota());
                    assertThat(er.minimum()).isFalse();
                }
                assertThat(ctxExplicit.reqRefs().subList(
                        ctxExplicit.subjectBlocks()[0][0], ctxExplicit.subjectBlocks()[0][1]))
                        .containsExactlyElementsOf(ctxLegacy.reqRefs().subList(
                                ctxLegacy.subjectBlocks()[0][0], ctxLegacy.subjectBlocks()[0][1]));
            }
        }

        @Test
        void solverMatchesLegacyOnCountAndPercent() {
            List<DimensionQuota> countItems = List.of(dim(SC, 3), dim(SA, 2));
            List<DimensionQuota> percentItems = List.of(dim(SC, 60), dim(SA, 40));

            List<PathCandidate> validPool = List.of(
                    single("sc0", SC, null), single("sc1", SC, null), single("sc2", SC, null),
                    single("sa0", SA, INTEGER), single("sa1", SA, TEXT));
            List<PathCandidate> invalidPool = List.of(
                    single("sc0", SC, null), single("sc1", SC, null), single("sc2", SC, null),
                    single("sc3", SC, null), single("sa0", SA, INTEGER));

            for (var spec : List.of(
                    Map.entry(QuotaUnit.COUNT, countItems),
                    Map.entry(QuotaUnit.PERCENT, percentItems))) {
                QuotaUnit unit = spec.getKey();
                List<DimensionQuota> items = spec.getValue();
                SubjectQuota.AnswerQuotas legacy = new SubjectQuota.AnswerQuotas(items, unit);
                SubjectQuota.AnswerQuotas explicit = new SubjectQuota.AnswerQuotas(
                        items, unit, Collections.nCopies(items.size(), AnswerTerm.EXACT_ANY));

                for (List<PathCandidate> pool : List.of(validPool, invalidPool)) {
                    for (SolveMode mode : List.of(SolveMode.check(), SolveMode.generate(7L))) {
                        PathResult resLegacy = solver.solvePath(
                                path(section("MATH", 5, legacy, GroupQuota.single("g", 5))),
                                source(pool), mode);
                        PathResult resExplicit = solver.solvePath(
                                path(section("MATH", 5, explicit, GroupQuota.single("g", 5))),
                                source(pool), mode);

                        assertThat(resExplicit.status()).isEqualTo(resLegacy.status());
                        assertThat(resExplicit.reason()).isEqualTo(resLegacy.reason());
                        assertThat(resExplicit.failingQuota()).isEqualTo(resLegacy.failingQuota());
                        assertThat(resExplicit.witness()).isEqualTo(resLegacy.witness());
                    }
                }
            }
        }
    }

    @Nested
    class GroupG_RestSemantics {

        private final SubjectQuota.AnswerQuotas quota = quotas(
                List.of(dim(SA, 1), dim(SA, 1)),
                List.of(exact(INTEGER), atLeast(DECIMAL)));

        @Test
        void elevenTextShortAnswerCannotEnterRestIsInvalid() {
            List<PathCandidate> pool = new ArrayList<>();
            pool.add(single("int0", SA, INTEGER));
            pool.add(single("dec0", SA, DECIMAL));
            IntStream.range(0, 11).forEach(i -> pool.add(single("txt" + i, SA, TEXT)));

            PathResult result = solver.solvePath(
                    path(section("HOA", 13, quota, GroupQuota.single("g", 13))),
                    source(pool), SolveMode.check());

            assertThat(result.status()).isEqualTo(SolveStatus.INVALID);
        }

        @Test
        void elevenTrueFalseEnterRestIsValid() {
            List<PathCandidate> pool = new ArrayList<>();
            pool.add(single("int0", SA, INTEGER));
            pool.add(single("dec0", SA, DECIMAL));
            IntStream.range(0, 11).forEach(i -> pool.add(single("tf" + i, TF, null)));

            PathResult result = solver.solvePath(
                    path(section("HOA", 13, quota, GroupQuota.single("g", 13))),
                    source(pool), SolveMode.check());

            assertWitnessSatisfies(result, pool, quota, 13);
        }

        @Test
        void oneIntegerAndTwelveDecimalIsValid() {
            List<PathCandidate> pool = new ArrayList<>();
            pool.add(single("int0", SA, INTEGER));
            IntStream.range(0, 12).forEach(i -> pool.add(single("dec" + i, SA, DECIMAL)));

            PathResult result = solver.solvePath(
                    path(section("HOA", 13, quota, GroupQuota.single("g", 13))),
                    source(pool), SolveMode.check());

            assertWitnessSatisfies(result, pool, quota, 13);
        }

        @Test
        void decimalAsSetChildWithTrueFalseIsValid() {
            List<PathCandidate> singles = new ArrayList<>();
            singles.add(single("int0", SA, INTEGER));
            IntStream.range(0, 9).forEach(i -> singles.add(single("tf" + i, TF, null)));
            PathCandidate setCand = set("s1",
                    child("s1:0", SA, DECIMAL),
                    child("s1:1", TF, null),
                    child("s1:2", TF, null));
            List<PathCandidate> combined = new ArrayList<>(singles);
            combined.add(setCand);

            SectionOnPath sec = section("HOA", 13, quota,
                    GroupQuota.single("singles", 10),
                    GroupQuota.set("sets", 1, 3, null));
            PathResult result = solver.solvePath(path(sec),
                    source(Map.of("singles", singles, "sets", List.of(setCand))),
                    SolveMode.check());

            assertWitnessSatisfies(result, combined, quota, 13);
        }

        @Test
        void changingSetChildDecimalToTextIsInvalid() {
            List<PathCandidate> singles = new ArrayList<>();
            singles.add(single("int0", SA, INTEGER));
            IntStream.range(0, 9).forEach(i -> singles.add(single("tf" + i, TF, null)));
            PathCandidate setCand = set("s1",
                    child("s1:0", SA, TEXT),
                    child("s1:1", TF, null),
                    child("s1:2", TF, null));

            SectionOnPath sec = section("HOA", 13, quota,
                    GroupQuota.single("singles", 10),
                    GroupQuota.set("sets", 1, 3, null));
            PathResult result = solver.solvePath(path(sec),
                    source(Map.of("singles", singles, "sets", List.of(setCand))),
                    SolveMode.check());

            assertThat(result.status()).isEqualTo(SolveStatus.INVALID);
        }
    }

    @Nested
    class ConstructorValidation {

        @Test
        void rejectsIntersectingSameTypeAndAtLeastWithPercent() {
            assertThrows(IllegalArgumentException.class, () -> new SubjectQuota.AnswerQuotas(
                    List.of(dim(SA, 2), dim(SA, 3)),
                    QuotaUnit.COUNT,
                    List.of(exact(INTEGER, DECIMAL), exact(DECIMAL, FRACTION))));

            assertThrows(IllegalArgumentException.class, () -> new SubjectQuota.AnswerQuotas(
                    List.of(dim(SA, 2), dim(SA, 3)),
                    QuotaUnit.COUNT,
                    List.of(exact(), exact(INTEGER))));

            assertThrows(IllegalArgumentException.class, () -> new SubjectQuota.AnswerQuotas(
                    List.of(dim(SA, 2), dim(SA, 3)),
                    QuotaUnit.COUNT,
                    List.of(exact(INTEGER), exact())));

            assertThrows(IllegalArgumentException.class, () -> new SubjectQuota.AnswerQuotas(
                    List.of(dim(SA, 2), dim(SA, 3)),
                    QuotaUnit.COUNT,
                    List.of(exact(), exact())));

            assertThrows(IllegalArgumentException.class, () -> new SubjectQuota.AnswerQuotas(
                    List.of(dim(SA, 2), dim(SA, 1)),
                    QuotaUnit.COUNT,
                    List.of(exact(INTEGER, DECIMAL), atLeast(DECIMAL))));

            assertThrows(IllegalArgumentException.class, () -> new SubjectQuota.AnswerQuotas(
                    List.of(dim(SA, 2), dim(SA, 1)),
                    QuotaUnit.COUNT,
                    List.of(exact(), atLeast(INTEGER))));

            assertThrows(IllegalArgumentException.class, () -> new SubjectQuota.AnswerQuotas(
                    List.of(dim(SA, 2), dim(SA, 1)),
                    QuotaUnit.COUNT,
                    List.of(exact(INTEGER), atLeast())));

            assertThrows(IllegalArgumentException.class, () -> new SubjectQuota.AnswerQuotas(
                    List.of(dim(SA, 50)),
                    QuotaUnit.PERCENT,
                    List.of(atLeast(INTEGER))));
        }

        @Test
        void allowsDisjointSameTypeAndDifferentTypes() {
            assertDoesNotThrow(() -> new SubjectQuota.AnswerQuotas(
                    List.of(dim(SA, 5), dim(SA, 5)),
                    QuotaUnit.COUNT,
                    List.of(exact(INTEGER), exact(DECIMAL))));

            assertDoesNotThrow(() -> new SubjectQuota.AnswerQuotas(
                    List.of(dim(SA, 1), dim(SA, 1)),
                    QuotaUnit.COUNT,
                    List.of(exact(INTEGER), atLeast(DECIMAL))));

            assertDoesNotThrow(() -> new SubjectQuota.AnswerQuotas(
                    List.of(dim(SC, 10), dim(SA, 1)),
                    QuotaUnit.COUNT,
                    List.of(exact(), atLeast(INTEGER, DECIMAL, FRACTION))));
        }
    }

    @Test
    void jointFailureOfTwoLaterAtLeastItemsNeverBlamesASatisfiedEarlierItem() {
        SubjectQuota.AnswerQuotas answers = new SubjectQuota.AnswerQuotas(
                List.of(dim(SC, 1), dim(SA, 1), dim(SA, 1), dim(SA, 1)), QuotaUnit.COUNT,
                List.of(exact(), atLeast(INTEGER), atLeast(DECIMAL), atLeast(FRACTION)));
        SubjectQuota quota = new SubjectQuota(answers, new MatrixQuota.Separate(
                List.of(dim("G10", 2), dim("G11", 1)), List.of(dim("NB", 3)), QuotaUnit.COUNT));
        SectionOnPath section = new SectionOnPath("HOA", "HOA-S", 3, quota,
                List.of(GroupQuota.single("ga", 2), GroupQuota.single("gb", 1)));
        Map<String, List<PathCandidate>> pools = Map.of(
                "ga", List.of(graded("sc0", SC, null, "G10"), graded("saInt", SA, INTEGER, "G10")),
                "gb", List.of(graded("tf0", "TRUE_FALSE", null, "G11"), graded("saDec", SA, DECIMAL, "G10"),
                        graded("saFrac", SA, FRACTION, "G10")));

        PathResult result = new PaperSolver().solvePath(path(section), g -> pools.get(g.groupId()), SolveMode.check());

        assertThat(result.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(result.failingQuota())
                .isEqualTo(new QuotaRef("HOA", "HOA-S", "ANSWER_AT_LEAST", "SHORT_ANSWER{DECIMAL}"));
    }

    private static PathCandidate graded(String id, String type, String format, String grade) {
        return new PathCandidate(id, 1, null, null, List.of(new CountingUnit(null, type, grade, "NB", List.of(),
                List.of(), null, null, format, null, null)));
    }
}
