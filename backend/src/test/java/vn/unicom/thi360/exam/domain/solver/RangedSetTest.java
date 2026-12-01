package vn.unicom.thi360.exam.domain.solver;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.G10;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.G11;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.NB;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.SA;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.SC;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.TH;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.dim;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.path;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.set;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.source;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.unit;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.domain.solver.oracle.SteppingClock;

class RangedSetTest {

    private static final long[] TEN_SEEDS = {1L, 2L, 3L, 7L, 13L, 42L, 99L, 256L, 1024L, 9999L};
    private static final long[] FIVE_SEEDS = {1L, 7L, 42L, 101L, 999L};

    private final PaperSolver solver = new PaperSolver();

    private static PathCandidate setOfSize(String id, int size, String answerType, String grade, String diff) {
        CountingUnit[] units = new CountingUnit[size];
        for (int i = 0; i < size; i++) {
            units[i] = new CountingUnit(id + ":" + i, answerType, grade, diff, List.of(), List.of(), null);
        }
        return set(id, units);
    }

    private static PathCandidate setOfSize(String id, int size) {
        return setOfSize(id, size, SC, G10, NB);
    }

    private static PathCandidate single(String id) {
        return new PathCandidate(id, 1, null, null, List.of(unit(SC, G10, NB)));
    }

    private static SectionOnPath section(String subjectCode, int count, SubjectQuota quota,
            SectionOnPath.SetTotal setTotal, GroupQuota... groups) {
        return new SectionOnPath(subjectCode, subjectCode + "-S", count, quota, List.of(groups), null, setTotal);
    }

    private static SectionOnPath section(int count, SectionOnPath.SetTotal setTotal, GroupQuota... groups) {
        return section("LY", count, SubjectQuota.NONE, setTotal, groups);
    }

    private static List<SolveMode> modesWith(long... seeds) {
        List<SolveMode> modes = new ArrayList<>(seeds.length + 1);
        modes.add(SolveMode.check());
        for (long seed : seeds) {
            modes.add(SolveMode.generate(seed));
        }
        return modes;
    }

    @Test
    void ac2_crossGroupSetTotalAlwaysPicksPairAndSingleAcrossCheckAndTenSeeds() {
        GroupQuota groupA = GroupQuota.rangedSet("group-a", 9, new GroupQuota.SetRange(2, 3, 3, 5), null);
        GroupQuota groupB = GroupQuota.rangedSet("group-b", 5, new GroupQuota.SetRange(1, 1, 5, 5), null);
        SectionOnPath ly = section(14, new SectionOnPath.SetTotal(2, 3), groupA, groupB);

        List<PathCandidate> poolA = List.of(
                setOfSize("a3-1", 3), setOfSize("a3-2", 3), setOfSize("a3-3", 3),
                setOfSize("a4", 4), setOfSize("a5", 5));
        List<PathCandidate> poolB = List.of(setOfSize("b5", 5));
        CandidateSource src = source(Map.of("group-a", poolA, "group-b", poolB));

        for (SolveMode mode : modesWith(TEN_SEEDS)) {
            PathResult result = solver.solvePath(path(ly), src, mode);
            assertThat(result.status()).as("mode %s", mode).isEqualTo(SolveStatus.VALID);
            List<GroupWitness> groups = result.witness().getFirst().groups();
            List<QuestionPick> picksA = groups.get(0).picks();
            List<QuestionPick> picksB = groups.get(1).picks();
            assertThat(picksA).extracting(QuestionPick::questionId).containsExactlyInAnyOrder("a4", "a5");
            assertThat(picksB).extracting(QuestionPick::questionId).containsExactly("b5");
            assertThat(picksA.size() + picksB.size()).isEqualTo(3);
        }
    }

    @Test
    void ac2_removingPairLeavesOnlyFourSetsInvalidWithSetTotalQuotaRef() {
        GroupQuota groupA = GroupQuota.rangedSet("group-a", 9, new GroupQuota.SetRange(2, 3, 3, 5), null);
        GroupQuota groupB = GroupQuota.rangedSet("group-b", 5, new GroupQuota.SetRange(1, 1, 5, 5), null);
        SectionOnPath ly = section(14, new SectionOnPath.SetTotal(2, 3), groupA, groupB);

        List<PathCandidate> poolA = List.of(setOfSize("a3-1", 3), setOfSize("a3-2", 3), setOfSize("a3-3", 3));
        List<PathCandidate> poolB = List.of(setOfSize("b5", 5));

        PathResult result = solver.solvePath(
                path(ly), source(Map.of("group-a", poolA, "group-b", poolB)), SolveMode.check());

        assertThat(result.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(result.failingQuota()).isEqualTo(new QuotaRef("LY", "LY-S", "SET_TOTAL", "2-3"));
    }

    @Test
    void ac3_fourteenWithThreeSetsSizedFourToFiveSelectsFiveFiveFour() {
        GroupQuota sci = GroupQuota.rangedSet("sci", 14, new GroupQuota.SetRange(3, 3, 4, 5), null);
        List<PathCandidate> pool = List.of(setOfSize("s1", 5), setOfSize("s2", 5), setOfSize("s3", 4));
        Map<String, PathCandidate> byId = Map.of("s1", pool.get(0), "s2", pool.get(1), "s3", pool.get(2));

        PathResult result = solver.solvePath(path(section(14, null, sci)), source(pool), SolveMode.check());

        assertThat(result.status()).isEqualTo(SolveStatus.VALID);
        List<QuestionPick> picks = result.witness().getFirst().groups().getFirst().picks();
        assertThat(picks).extracting(QuestionPick::questionId).containsExactlyInAnyOrder("s1", "s2", "s3");
        int totalUnits = picks.stream().mapToInt(p -> byId.get(p.questionId()).units().size()).sum();
        assertThat(totalUnits).isEqualTo(14);
    }

    @Test
    void ac3_threeSetsOfFiveCannotSumToFourteenInvalidAtGroup() {
        GroupQuota sci = GroupQuota.rangedSet("sci", 14, new GroupQuota.SetRange(3, 3, 4, 5), null);
        List<PathCandidate> pool = List.of(setOfSize("f1", 5), setOfSize("f2", 5), setOfSize("f3", 5));

        PathResult result = solver.solvePath(path(section(14, null, sci)), source(pool), SolveMode.check());

        assertThat(result.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(result.groupId()).isEqualTo("sci");
    }

    @Test
    void ac3_twoSetsSizedFiveToSevenTotalTwelveIsValid() {
        GroupQuota g20 = GroupQuota.rangedSet("g20", 12, new GroupQuota.SetRange(2, 2, 5, 7), null);
        List<PathCandidate> exactPair = List.of(setOfSize("a", 5), setOfSize("b", 7));
        PathResult resExact = solver.solvePath(
                path(section(12, null, g20)), source(exactPair), SolveMode.check());
        assertThat(resExact.status()).isEqualTo(SolveStatus.VALID);
        assertThat(resExact.witness().getFirst().groups().getFirst().picks())
                .extracting(QuestionPick::questionId)
                .containsExactlyInAnyOrder("a", "b");

        List<PathCandidate> mixedPool = List.of(
                setOfSize("p5", 5), setOfSize("p6a", 6), setOfSize("p6b", 6), setOfSize("p7", 7));
        Map<String, PathCandidate> byId = new HashMap<>();
        mixedPool.forEach(c -> byId.put(c.questionId(), c));
        for (SolveMode mode : modesWith(FIVE_SEEDS)) {
            PathResult resMixed = solver.solvePath(path(section(12, null, g20)), source(mixedPool), mode);
            assertThat(resMixed.status()).isEqualTo(SolveStatus.VALID);
            List<QuestionPick> picks = resMixed.witness().getFirst().groups().getFirst().picks();
            assertThat(picks).hasSize(2);
            assertThat(picks).allSatisfy(p ->
                    assertThat(byId.get(p.questionId()).units().size()).isBetween(5, 7));
            assertThat(picks.stream().mapToInt(p -> byId.get(p.questionId()).units().size()).sum()).isEqualTo(12);
        }
    }

    @Test
    void nullSetTotalDoesNotBoundCombinedSetCount() {
        GroupQuota groupA = GroupQuota.rangedSet("group-a", 9, new GroupQuota.SetRange(2, 3, 3, 5), null);
        GroupQuota groupB = GroupQuota.rangedSet("group-b", 5, new GroupQuota.SetRange(1, 1, 5, 5), null);
        SectionOnPath ly = section(14, null, groupA, groupB);

        List<PathCandidate> poolA = List.of(setOfSize("a3-1", 3), setOfSize("a3-2", 3), setOfSize("a3-3", 3));
        List<PathCandidate> poolB = List.of(setOfSize("b5", 5));

        PathResult result = solver.solvePath(
                path(ly), source(Map.of("group-a", poolA, "group-b", poolB)), SolveMode.check());

        assertThat(result.status()).isEqualTo(SolveStatus.VALID);
        List<GroupWitness> groups = result.witness().getFirst().groups();
        assertThat(groups.get(0).picks()).hasSize(3);
        assertThat(groups.get(1).picks()).hasSize(1);
    }

    @Test
    void boundaryOneSetAndTwentySets() {
        GroupQuota one = GroupQuota.rangedSet("g1", 2, new GroupQuota.SetRange(1, 1, 2, 2), null);
        PathResult resOne = solver.solvePath(
                path(section(2, null, one)), source(List.of(setOfSize("s0", 2))), SolveMode.check());
        assertThat(resOne.status()).isEqualTo(SolveStatus.VALID);
        assertThat(resOne.witness().getFirst().groups().getFirst().picks()).hasSize(1);

        GroupQuota twenty = GroupQuota.rangedSet("g20", 40, new GroupQuota.SetRange(20, 20, 2, 2), null);
        List<PathCandidate> twentyPool = IntStream.range(0, 20)
                .mapToObj(i -> setOfSize("t" + i, 2))
                .toList();
        PathResult resTwenty = solver.solvePath(
                path(section(40, null, twenty)), source(twentyPool), SolveMode.check());
        assertThat(resTwenty.status()).isEqualTo(SolveStatus.VALID);
        assertThat(resTwenty.witness().getFirst().groups().getFirst().picks()).hasSize(20);

        List<PathCandidate> nineteenPool = twentyPool.subList(0, 19);
        PathResult resShort = solver.solvePath(
                path(section(40, null, twenty)), source(nineteenPool), SolveMode.check());
        assertThat(resShort.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(resShort.groupId()).isEqualTo("g20");
    }

    @Test
    void setsOutsideSizeRangeAreNeverSelected() {
        GroupQuota ranged = GroupQuota.rangedSet("ranged", 9, new GroupQuota.SetRange(2, 3, 4, 5), null);
        List<PathCandidate> outOfRange = List.of(
                setOfSize("small-1", 3), setOfSize("small-2", 3), setOfSize("small-3", 3),
                setOfSize("big", 6));
        List<PathCandidate> mixed = new ArrayList<>(outOfRange);
        mixed.add(setOfSize("ok-4", 4));
        mixed.add(setOfSize("ok-5", 5));

        for (SolveMode mode : modesWith(FIVE_SEEDS)) {
            PathResult valid = solver.solvePath(path(section(9, null, ranged)), source(mixed), mode);
            assertThat(valid.status()).isEqualTo(SolveStatus.VALID);
            assertThat(valid.witness().getFirst().groups().getFirst().picks())
                    .extracting(QuestionPick::questionId)
                    .containsExactlyInAnyOrder("ok-4", "ok-5");
        }

        PathResult invalid = solver.solvePath(path(section(9, null, ranged)), source(outOfRange), SolveMode.check());
        assertThat(invalid.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(invalid.groupId()).isEqualTo("ranged");
    }

    @Test
    void childAnswerTypeStillFiltersRangedSet() {
        GroupQuota filtered = GroupQuota.rangedSet("filtered", 8, new GroupQuota.SetRange(2, 2, 4, 4), SC);
        List<PathCandidate> wrongType = List.of(
                setOfSize("sa1", 4, SA, G10, NB),
                setOfSize("sa2", 4, SA, G10, NB));

        PathResult invalid = solver.solvePath(
                path(section(8, null, filtered)), source(wrongType), SolveMode.check());
        assertThat(invalid.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(invalid.groupId()).isEqualTo("filtered");

        List<PathCandidate> withValidType = new ArrayList<>(wrongType);
        withValidType.add(setOfSize("sc1", 4, SC, G10, NB));
        withValidType.add(setOfSize("sc2", 4, SC, G10, NB));
        PathResult valid = solver.solvePath(
                path(section(8, null, filtered)), source(withValidType), SolveMode.check());
        assertThat(valid.status()).isEqualTo(SolveStatus.VALID);
        assertThat(valid.witness().getFirst().groups().getFirst().picks())
                .extracting(QuestionPick::questionId)
                .containsExactlyInAnyOrder("sc1", "sc2");
    }

    @Test
    void setTotalCountsAllSetKindsAndExcludesSingleGroups() {
        GroupQuota fixedSet = GroupQuota.set("fixed", 1, 3, null);
        GroupQuota ranged = GroupQuota.rangedSet("ranged", 5, new GroupQuota.SetRange(1, 2, 2, 5), null);
        GroupQuota singles = GroupQuota.single("singles", 4);
        SectionOnPath withFixedAndRanged = section(12, new SectionOnPath.SetTotal(2, 2), fixedSet, ranged, singles);

        List<PathCandidate> fixedPool = List.of(setOfSize("f3", 3));
        List<PathCandidate> singlePool = IntStream.range(0, 4).mapToObj(i -> single("q" + i)).toList();
        List<PathCandidate> rangedPairOnly = List.of(setOfSize("r2", 2), setOfSize("r3", 3));
        List<PathCandidate> rangedWithSingle = new ArrayList<>(rangedPairOnly);
        rangedWithSingle.add(setOfSize("r5", 5));

        for (SolveMode mode : modesWith(FIVE_SEEDS)) {
            PathResult valid = solver.solvePath(path(withFixedAndRanged),
                    source(Map.of("fixed", fixedPool, "ranged", rangedWithSingle, "singles", singlePool)),
                    mode);
            assertThat(valid.status()).isEqualTo(SolveStatus.VALID);
            assertThat(valid.witness().getFirst().groups().get(1).picks())
                    .extracting(QuestionPick::questionId)
                    .containsExactly("r5");
        }

        PathResult invalidSetPlusRanged = solver.solvePath(path(withFixedAndRanged),
                source(Map.of("fixed", fixedPool, "ranged", rangedPairOnly, "singles", singlePool)),
                SolveMode.check());
        assertThat(invalidSetPlusRanged.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(invalidSetPlusRanged.failingQuota()).isEqualTo(new QuotaRef("LY", "LY-S", "SET_TOTAL", "2-2"));

        GroupQuota flex = new GroupQuota("flex", GroupQuota.GroupKind.FLEXIBLE_SET, 4, null, null, null,
                null, null, List.of(), List.of(), null, null);
        GroupQuota rangedOne = GroupQuota.rangedSet("ranged-one", 4, new GroupQuota.SetRange(1, 1, 4, 4), null);
        GroupQuota twoSingles = GroupQuota.single("singles-two", 2);
        SectionOnPath withFlexAndRanged = section(10, new SectionOnPath.SetTotal(2, 2), flex, rangedOne, twoSingles);

        List<PathCandidate> flexPairOnly = List.of(setOfSize("fl2a", 2), setOfSize("fl2b", 2));
        List<PathCandidate> flexWithFour = new ArrayList<>(flexPairOnly);
        flexWithFour.add(setOfSize("fl4", 4));
        List<PathCandidate> rangedFourPool = List.of(setOfSize("r4", 4));
        List<PathCandidate> twoSinglePool = List.of(single("s0"), single("s1"));

        for (SolveMode mode : modesWith(FIVE_SEEDS)) {
            PathResult validFlex = solver.solvePath(path(withFlexAndRanged),
                    source(Map.of("flex", flexWithFour, "ranged-one", rangedFourPool, "singles-two", twoSinglePool)),
                    mode);
            assertThat(validFlex.status()).isEqualTo(SolveStatus.VALID);
            assertThat(validFlex.witness().getFirst().groups().get(0).picks())
                    .extracting(QuestionPick::questionId)
                    .containsExactly("fl4");
        }

        PathResult invalidFlexPlusRanged = solver.solvePath(path(withFlexAndRanged),
                source(Map.of("flex", flexPairOnly, "ranged-one", rangedFourPool, "singles-two", twoSinglePool)),
                SolveMode.check());
        assertThat(invalidFlexPlusRanged.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(invalidFlexPlusRanged.failingQuota()).isEqualTo(new QuotaRef("LY", "LY-S", "SET_TOTAL", "2-2"));
    }

    @Test
    void deadlineDuringRangedSetSearchReturnsUnconfirmedNeverInvalid() {
        SubjectQuota matrix = new SubjectQuota(null, new MatrixQuota.Separate(
                List.of(dim(G10, 10), dim(G11, 10)),
                List.of(dim(NB, 10), dim(TH, 10))));
        GroupQuota groupA = GroupQuota.rangedSet("ra", 10, new GroupQuota.SetRange(2, 3, 3, 5), null);
        GroupQuota groupB = GroupQuota.rangedSet("rb", 10, new GroupQuota.SetRange(2, 3, 3, 5), null);
        SectionOnPath sec = section("LY", 20, matrix, new SectionOnPath.SetTotal(4, 5), groupA, groupB);

        List<PathCandidate> poolA = new ArrayList<>();
        List<PathCandidate> poolB = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            poolA.add(setOfSize("a4-" + i, 4, SC, G10, NB));
            poolA.add(setOfSize("a3-" + i, 3, SC, G11, TH));
            poolB.add(setOfSize("b4-" + i, 4, SC, G10, TH));
            poolB.add(setOfSize("b3-" + i, 3, SC, G11, NB));
        }
        poolA.add(setOfSize("a5-0", 5, SC, G10, NB));
        poolA.add(setOfSize("a5-1", 5, SC, G10, NB));
        poolB.add(setOfSize("b5-0", 5, SC, G11, TH));
        poolB.add(setOfSize("b5-1", 5, SC, G11, TH));

        SteppingClock clock = new SteppingClock(5);
        PaperSolver limited = new PaperSolver(
                new SolverLimits(200, 20_000, Duration.ofMillis(50), 8), clock);
        PathResult result = limited.solvePath(
                path(sec), source(Map.of("ra", poolA, "rb", poolB)), SolveMode.check());

        assertThat(clock.ticks()).isGreaterThan(1);
        assertThat(result.status()).isEqualTo(SolveStatus.UNCONFIRMED);
        assertThat(result.reason()).isEqualTo(SolveReason.DEADLINE_EXCEEDED);
    }

    @Test
    void mergedSectionsBlameTheSectionWhoseSetTotalFails() {
        SectionOnPath ok = new SectionOnPath("LY", "LY-S0", 4, SubjectQuota.NONE,
                List.of(GroupQuota.set("g0", 1, 4, null)), null, new SectionOnPath.SetTotal(1, 2));
        SectionOnPath failing = new SectionOnPath("LY", "LY-S1", 4, SubjectQuota.NONE,
                List.of(GroupQuota.rangedSet("g1", 4, new GroupQuota.SetRange(1, 2, 2, 4), null)), null,
                new SectionOnPath.SetTotal(1, 1));
        PathCandidate four = setOfSize("s4", 4);
        Map<String, List<PathCandidate>> pools = Map.of(
                "g0", List.of(four), "g1", List.of(four, setOfSize("s2a", 2), setOfSize("s2b", 2)));

        PathResult result = new PaperSolver().solvePath(SolvePath.of(0, List.of(ok, failing)),
                g -> pools.get(g.groupId()), SolveMode.check());

        assertThat(result.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(result.failingQuota()).isEqualTo(new QuotaRef("LY", "LY-S1", "SET_TOTAL", "1-1"));
    }

    @Test
    void deadlineInsideTheSetCountScanIsUnconfirmed() {
        GroupQuota flexible = new GroupQuota("flex", GroupQuota.GroupKind.FLEXIBLE_SET, 200,
                null, null, null, null, null, List.of(), List.of(), null, null);
        SectionOnPath section = new SectionOnPath("LY", "LY-S", 200, SubjectQuota.NONE,
                List.of(flexible), null, new SectionOnPath.SetTotal(201, 201));
        List<PathCandidate> pool = IntStream.range(0, 500).mapToObj(i -> setOfSize("s" + i, 1)).toList();
        int[] checks = {0};
        java.time.Clock clock = new java.time.Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneId.of("UTC"); }
            @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public java.time.Instant instant() {
                boolean inScan = StackWalker.getInstance().walk(frames -> frames.anyMatch(f ->
                        f.getClassName().equals(SubproblemSolver.class.getName())
                                && f.getMethodName().equals("setCounts")));
                return inScan && ++checks[0] >= 2 ? java.time.Instant.EPOCH.plusSeconds(60) : java.time.Instant.EPOCH;
            }
        };

        PathResult result = new PaperSolver(SolverLimits.defaults(), clock)
                .solvePath(path(section), g -> pool, SolveMode.check());

        assertThat(checks[0]).isGreaterThanOrEqualTo(2);
        assertThat(result.status()).isEqualTo(SolveStatus.UNCONFIRMED);
        assertThat(result.reason()).isEqualTo(SolveReason.DEADLINE_EXCEEDED);
    }
}
