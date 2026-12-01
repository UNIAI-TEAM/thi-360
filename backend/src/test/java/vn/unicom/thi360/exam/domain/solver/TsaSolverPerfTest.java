package vn.unicom.thi360.exam.domain.solver;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.domain.solver.oracle.SteppingClock;
import vn.unicom.thi360.exam.domain.solver.oracle.WitnessValidator;

@Tag("perf")
class TsaSolverPerfTest {

    private static final String[] GRADES = {"G10", "G11", "G12"};
    private static final String[] DIFFS = {"NB", "TH", "VD"};
    private static final String[] SA_FORMATS = {"INTEGER", "DECIMAL", "FRACTION"};

    private final WitnessValidator validator = new WitnessValidator();

    @Test
    @DisplayName("AC-6: TSA FULL 100 câu (≥5 ứng viên/vị trí, ≥6 chùm/môn) giải < 5 giây ở 20 hạt giống")
    void tsaFull100QuestionsBasePools20Seeds() {
        runSuite("base", 8, 12, 1L, 20);
    }

    @Test
    @DisplayName("AC-6: TSA FULL 100 câu (200 ứng viên mỗi dòng) giải < 5 giây ở 20 hạt giống")
    void tsaFull100Questions200CandidatesPerLine20Seeds() {
        runSuite("200", 200, 200, 101L, 20);
    }

    @Test
    @DisplayName("AC-6: đề TSA FULL vô nghiệm (thiếu ô chuyên đề / tổng chùm) kết luận INVALID < 5 giây")
    void tsaFullInfeasibleProvesInvalidWithinBudget() {
        PaperSolver solver = new PaperSolver();

        TsaFixture missingCell = buildTsaFixture(new Random(777L), 8, 12, true, false);
        long t0 = System.nanoTime();
        PathResult resCell = solver.solvePath(missingCell.path, missingCell.source,
                SolveMode.generate(1L));
        long msCell = (System.nanoTime() - t0) / 1_000_000;
        System.out.printf("PERF tsa-infeasible-cell ms=%d status=%s reason=%s%n",
                msCell, resCell.status(), resCell.reason());
        assertThat(resCell.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(msCell).isLessThan(5_000);

        TsaFixture badSetTotal = buildTsaFixture(new Random(888L), 8, 12, false, true);
        long t1 = System.nanoTime();
        PathResult resSet = solver.solvePath(badSetTotal.path, badSetTotal.source,
                SolveMode.generate(2L));
        long msSet = (System.nanoTime() - t1) / 1_000_000;
        System.out.printf("PERF tsa-infeasible-settotal ms=%d status=%s reason=%s%n",
                msSet, resSet.status(), resSet.reason());
        assertThat(resSet.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(msSet).isLessThan(5_000);
    }

    @Test
    @DisplayName("AC-6: hết hạn giữa chừng trên đề TSA FULL trả UNCONFIRMED/DEADLINE_EXCEEDED, không bao giờ INVALID")
    void tsaFullTightDeadlineReturnsUnconfirmedNeverWrongInvalid() {
        TsaFixture fixture = buildTsaFixture(new Random(999L), 200, 200, false, false);
        SolverLimits shortClockLimits = new SolverLimits(200, 20_000, Duration.ofMillis(92), 8);
        SteppingClock clock = new SteppingClock(1);
        PaperSolver clockSolver = new PaperSolver(shortClockLimits, clock);

        PathResult res = clockSolver.solvePath(fixture.path, fixture.source, SolveMode.generate(1L));
        System.out.printf("PERF tsa-deadline status=%s reason=%s%n", res.status(), res.reason());
        assertThat(res.status()).isEqualTo(SolveStatus.UNCONFIRMED);
        assertThat(res.reason()).isEqualTo(SolveReason.DEADLINE_EXCEEDED);

        SolverLimits tinyWallLimits = new SolverLimits(200, 20_000, Duration.ofMillis(1), 8);
        PaperSolver wallSolver = new PaperSolver(tinyWallLimits, Clock.systemUTC());
        long t0 = System.nanoTime();
        PathResult wallRes = wallSolver.solvePath(fixture.path, fixture.source,
                SolveMode.generate(2L));
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertThat(wallRes.status()).isIn(SolveStatus.VALID, SolveStatus.UNCONFIRMED);
        if (wallRes.status() == SolveStatus.UNCONFIRMED) {
            assertThat(wallRes.reason()).isEqualTo(SolveReason.DEADLINE_EXCEEDED);
        }
        assertThat(ms).isLessThan(5_000);
    }

    private void runSuite(String label, int singlePoolSize, int setPoolSize, long firstSeed,
            int seedCount) {
        PaperSolver solver = new PaperSolver();
        TsaFixture fixture = buildTsaFixture(new Random(firstSeed * 31L + 7L), singlePoolSize,
                setPoolSize, false, false);
        long[] durations = new long[seedCount];
        long maxMs = 0;

        for (int i = 0; i < seedCount; i++) {
            long seed = firstSeed + i;
            long t0 = System.nanoTime();
            PathResult result = solver.solvePath(fixture.path, fixture.source,
                    SolveMode.generate(seed));
            long ms = (System.nanoTime() - t0) / 1_000_000;
            durations[i] = ms;
            if (ms > maxMs) {
                maxMs = ms;
            }
            System.out.printf("PERF tsa seed=%d ms=%d status=%s%n", seed, ms, result.status());
            assertThat(result.status()).as("suite=%s seed=%d", label, seed)
                    .isEqualTo(SolveStatus.VALID);
            assertThat(ms).as("suite=%s seed=%d", label, seed).isLessThan(5_000);
            assertThat(validator.validate(result, fixture.source))
                    .as("witness suite=%s seed=%d", label, seed).isEmpty();
        }

        Arrays.sort(durations);
        long median = durations[durations.length / 2];
        System.out.printf("PERF tsa-%s summary max=%d ms median=%d ms%n", label, maxMs, median);
    }

    private record TsaFixture(SolvePath path, CandidateSource source) {
    }

    private static TsaFixture buildTsaFixture(Random rng, int singlePoolSize, int setPoolSize,
            boolean omitPhysCellSupply, boolean impossibleChemSetTotal) {
        List<SectionOnPath> sections = new ArrayList<>();
        Map<String, List<PathCandidate>> pools = new HashMap<>();

        List<GroupQuota> mathGroups = new ArrayList<>(40);
        for (int i = 0; i < 40; i++) {
            String gid = "MATH-pos-" + i;
            mathGroups.add(GroupQuota.single(gid, 1));
            List<PathCandidate> pool = new ArrayList<>(singlePoolSize);
            String at = i < 24 ? "SINGLE_CHOICE" : "SHORT_ANSWER";
            String fmt = "SHORT_ANSWER".equals(at) ? SA_FORMATS[i % SA_FORMATS.length] : null;
            for (int k = 0; k < singlePoolSize; k++) {
                String g = GRADES[(i + k) % GRADES.length];
                String d = DIFFS[(i + k) % DIFFS.length];
                pool.add(new PathCandidate(gid + "-q" + k, 1, null, null, List.of(
                        new CountingUnit(null, at, g, d, List.of("math-n" + (i % 10)), List.of(),
                                BigDecimal.ONE, at, fmt, g, d))));
            }
            Collections.shuffle(pool, rng);
            pools.put(gid, pool);
        }
        sections.add(new SectionOnPath("MATH", "SEC-MATH", 40, SubjectQuota.NONE, mathGroups));

        GroupQuota readGroup = GroupQuota.set("READ-set", 2, 10, null);
        List<PathCandidate> readPool = new ArrayList<>(setPoolSize);
        for (int i = 0; i < setPoolSize; i++) {
            List<CountingUnit> cu = new ArrayList<>(10);
            for (int c = 0; c < 10; c++) {
                cu.add(new CountingUnit("read-" + i + "-c" + c, "SINGLE_CHOICE",
                        GRADES[c % GRADES.length], DIFFS[c % DIFFS.length],
                        List.of("read-n" + (c % 5)), List.of(), BigDecimal.ONE,
                        "SINGLE_CHOICE", null, GRADES[c % GRADES.length], DIFFS[c % DIFFS.length]));
            }
            readPool.add(new PathCandidate("read-s" + i, 1, "read-s" + i, null, cu));
        }
        Collections.shuffle(readPool, rng);
        pools.put(readGroup.groupId(), readPool);
        sections.add(new SectionOnPath("READING", "SEC-READ", 20, SubjectQuota.NONE,
                List.of(readGroup)));

        sections.add(buildScienceSection("PHYS", 14, new int[] {5, 5, 4}, 11, rng, setPoolSize,
                pools, omitPhysCellSupply, false));
        sections.add(buildScienceSection("CHEM", 13, new int[] {5, 4, 4}, 13, rng, setPoolSize,
                pools, false, impossibleChemSetTotal));
        sections.add(buildScienceSection("BIO", 13, new int[] {4, 4, 5}, 11, rng, setPoolSize,
                pools, false, false));

        return new TsaFixture(SolvePath.of(0, sections),
                g -> pools.getOrDefault(g.groupId(), List.of()));
    }

    private static SectionOnPath buildScienceSection(String code, int total, int[] seedSetSizes,
            int topicRows, Random rng, int setPoolSize, Map<String, List<PathCandidate>> pools,
            boolean omitFirstCellSupply, boolean impossibleSetTotal) {
        String gid = code + "-sets";
        GroupQuota group = GroupQuota.rangedSet(gid, total,
                new GroupQuota.SetRange(3, 3, 4, 5), null);

        List<TopicCell> topicMatrix = new ArrayList<>(topicRows * 3);
        int[] rowMins = new int[topicRows];
        int remaining = total;
        for (int r = 0; r < topicRows && remaining > 0; r++) {
            rowMins[r]++;
            remaining--;
        }
        for (int r = 0; r < topicRows && remaining > 0; r++) {
            rowMins[r]++;
            remaining--;
        }

        List<CountingUnit> seedUnits = new ArrayList<>(total);
        int idx = 0;
        for (int r = 0; r < topicRows; r++) {
            String rowId = code + "-row" + r;
            String node = code + "-n" + r;
            String rowGrade = GRADES[r % GRADES.length];
            int need = rowMins[r];
            for (int dIdx = 0; dIdx < 3; dIdx++) {
                String diff = DIFFS[dIdx];
                int cellMin = (need > 0 && dIdx == r % 3) ? need : 0;
                topicMatrix.add(new TopicCell(rowId, Set.of(node), rowGrade, diff, cellMin));
                for (int k = 0; k < cellMin; k++) {
                    String at = idx < 3 ? "SHORT_ANSWER" : "SINGLE_CHOICE";
                    String fmt = "SHORT_ANSWER".equals(at)
                            ? SA_FORMATS[idx % SA_FORMATS.length] : null;
                    String actualNode = (omitFirstCellSupply && r == 0) ? code + "-other" : node;
                    seedUnits.add(new CountingUnit(null, at, rowGrade, diff, List.of(actualNode),
                            List.of(), BigDecimal.ONE, at, fmt, rowGrade, diff));
                    idx++;
                }
            }
        }

        Map<String, Integer> gradeCount = new HashMap<>();
        Map<String, Integer> diffCount = new HashMap<>();
        for (CountingUnit u : seedUnits) {
            gradeCount.merge(u.gradeCode(), 1, Integer::sum);
            diffCount.merge(u.difficultyCode(), 1, Integer::sum);
        }
        List<DimensionQuota> gradeQuotas = new ArrayList<>();
        for (String g : GRADES) {
            int v = gradeCount.getOrDefault(g, 0);
            if (v > 0) {
                gradeQuotas.add(new DimensionQuota(g, v));
            }
        }
        List<DimensionQuota> diffQuotas = new ArrayList<>();
        for (String d : DIFFS) {
            int v = diffCount.getOrDefault(d, 0);
            if (v > 0) {
                diffQuotas.add(new DimensionQuota(d, v));
            }
        }

        SubjectQuota.AnswerQuotas aq = new SubjectQuota.AnswerQuotas(
                List.of(new DimensionQuota("SHORT_ANSWER", 1)),
                QuotaUnit.COUNT,
                List.of(new AnswerTerm(Set.of("INTEGER", "DECIMAL", "FRACTION"), true)));
        SubjectQuota quota = new SubjectQuota(
                aq,
                new MatrixQuota.Separate(gradeQuotas, diffQuotas, QuotaUnit.COUNT),
                List.of(), List.of(), List.of(), false, topicMatrix);

        List<PathCandidate> pool = new ArrayList<>(setPoolSize);
        int cursor = 0;
        for (int s = 0; s < seedSetSizes.length; s++) {
            int sz = seedSetSizes[s];
            List<CountingUnit> cu = new ArrayList<>(sz);
            for (int c = 0; c < sz; c++) {
                CountingUnit base = seedUnits.get(cursor++);
                cu.add(new CountingUnit(code + "-seed-" + s + "-c" + c, base.answerType(),
                        base.gradeCode(), base.difficultyCode(), base.mapidIds(), List.of(),
                        BigDecimal.ONE, base.quotaAnswerType(), base.answerFormat(),
                        base.ownGradeCode(), base.ownDifficultyCode()));
            }
            pool.add(new PathCandidate(code + "-seed-set-" + s, 1, code + "-seed-set-" + s, null,
                    cu));
        }

        for (int i = seedSetSizes.length; i < setPoolSize; i++) {
            int sz = (i % 2 == 0) ? 4 : 5;
            List<CountingUnit> cu = new ArrayList<>(sz);
            for (int c = 0; c < sz; c++) {
                int r = (i + c) % topicRows;
                String rowGrade = GRADES[r % GRADES.length];
                String diff = DIFFS[r % DIFFS.length];
                String node = omitFirstCellSupply && r == 0 ? code + "-other" : code + "-n" + r;
                String at = c == 0 ? "SHORT_ANSWER" : "SINGLE_CHOICE";
                String fmt = "SHORT_ANSWER".equals(at)
                        ? SA_FORMATS[(i + c) % SA_FORMATS.length] : null;
                cu.add(new CountingUnit(code + "-n-" + i + "-c" + c, at, rowGrade, diff,
                        List.of(node), List.of(), BigDecimal.ONE, at, fmt, rowGrade, diff));
            }
            pool.add(new PathCandidate(code + "-set-" + i, 1, code + "-set-" + i, null, cu));
        }

        Collections.shuffle(pool, rng);
        pools.put(gid, pool);

        SectionOnPath.SetTotal setTotal = impossibleSetTotal
                ? new SectionOnPath.SetTotal(1, 2)
                : new SectionOnPath.SetTotal(2, 3);
        return new SectionOnPath(code, "SEC-" + code, total, quota, List.of(group), null, setTotal);
    }
}
